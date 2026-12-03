import base64
import hashlib
import io
import json
import shutil
import subprocess
import tarfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace
from unittest.mock import Mock

import pytest
import requests

from comfy_backend import transfer
from comfy_backend.worker import (
    Worker,
    WorkerError,
    free_port,
    nginx_config,
    startup_error,
    tunnel_error,
    unpack,
    valid_quick_tunnel,
)


@pytest.fixture
def worker(tmp_path):
    root = tmp_path / "worker"
    root.mkdir()
    return Worker(root, {"session_id": "123-456", "idle_minutes": 5, "max_runtime_minutes": 30})


def test_archive_package_checks_before_extracting(tmp_path):
    pkg = tmp_path / "bundle.tar.gz"
    with tarfile.open(pkg, "w:gz") as archive:
        member = tarfile.TarInfo("ComfyUI/main.py")
        member.size = 4
        archive.addfile(member, io.BytesIO(b"pass"))
    unpack(pkg, tmp_path / "destination")
    assert (tmp_path / "destination/ComfyUI/main.py").read_text() == "pass"
    with tarfile.open(pkg, "w:gz") as archive:
        member = tarfile.TarInfo("ComfyUI/bad")
        member.type, member.linkname = tarfile.SYMTYPE, "/etc/passwd"
        archive.addfile(member)
    with pytest.raises(WorkerError, match="Unsafe"):
        unpack(pkg, tmp_path / "bad")
    assert not (tmp_path / "bad").exists()


def test_required_model_cache_is_staged_and_preferred(worker, monkeypatch):
    root = worker.root / "mounted"
    root.mkdir()
    (root / "model.safetensors").write_bytes(b"test")
    (root / "extra.safetensors").write_bytes(b"remote-only")
    worker.mounts["text_encoders"] = (root, None, None)
    worker.config.update(
        required_models={"text_encoders": ["model.safetensors"]},
        required_nodes=[],
        model_kinds=["text_encoders"],
    )
    worker.rc = ["rclone"]

    def fetch(args, *_):
        assert args[1:3] == ["copyto", "text_encoders:model.safetensors"]
        args[3].write_bytes(b"test")

    monkeypatch.setattr(worker, "run", fetch)
    monkeypatch.setattr(
        "comfy_backend.worker.shutil.disk_usage", lambda _: SimpleNamespace(free=8 * 1024**3)
    )
    worker.stage_required_models()
    local = worker.root / "fast-models" / "text_encoders"
    assert (local / "model.safetensors").read_bytes() == b"test"
    monkeypatch.setattr(worker, "spawn", lambda *a, **kw: SimpleNamespace(poll=lambda: None))
    monkeypatch.setattr("comfy_backend.worker.local_json", lambda *a, **kw: {})
    worker.start_comfy(worker.root, worker.root / "python")
    config = json.loads((worker.root / "extra_model_paths.yaml").read_text())
    assert list(config) == ["xicolab_drive", "xicolab_fast_disk"]
    assert config["xicolab_fast_disk"] == {"is_default": True, "text_encoders": str(local)}
    # Staged categories are deduplicated from xicolab_drive while un-staged Drive files remain reachable via symlink.
    assert "text_encoders" not in config["xicolab_drive"]
    assert (local / "extra.safetensors").is_symlink()
    assert (local / "extra.safetensors").read_bytes() == b"remote-only"


def test_startup_error_reports_module_without_echoing_log(worker):
    log = worker.root / "comfyui.log"
    log.write_text("secret=value\nModuleNotFoundError: No module named 'comfy.ldm.models'\n")
    assert (
        startup_error(log, 1)
        == "ComfyUI exited during startup (code 1): ModuleNotFoundError (comfy.ldm.models)."
    )


def test_mount_missing_fails_closed(worker, monkeypatch, tmp_path):
    worker.rc = ["rclone"]
    worker.config["folders"] = {"loras": {"id": "folder0001"}}
    worker.config["required_models"] = {}
    (worker.root / "mount-loras.log").write_text("fusermount3: mount failed: Operation not permitted")
    monkeypatch.setattr(worker, "spawn", lambda *args: SimpleNamespace(poll=lambda: 1))
    with pytest.raises(WorkerError, match="Drive mount failed for loras: FUSE permissions"):
        worker.drive_mounts()
    assert not (worker.root / "mnt/loras").is_mount()


def test_idle_watchdog_ignores_busy_queue(worker, monkeypatch):
    running = {"queue_running": [["active"]], "queue_pending": []}
    idle = {"queue_running": [], "queue_pending": []}
    backend = SimpleNamespace(poll=lambda: None)
    worker.comfy = worker.proxy = worker.tunnel = backend
    sampled = iter((running, idle, idle))
    clock = [0]
    monkeypatch.setattr("comfy_backend.worker.time.monotonic", lambda: clock[0])
    monkeypatch.setattr(
        "comfy_backend.worker.time.sleep", lambda seconds: clock.__setitem__(0, clock[0] + 305)
    )
    monkeypatch.setattr(
        "comfy_backend.worker.local_json", lambda _, path: next(sampled) if path == "/queue" else {}
    )
    worker.last_active, worker.hard_deadline = 0, 4000
    transitions = []

    def drain():
        transitions.append(worker.state["stop_reason"])
        worker.done = True

    monkeypatch.setattr(worker, "drain", drain)
    worker.monitor()
    assert transitions == ["idle"] and clock[0] == 915


def test_drive_writeback_uses_real_status_before_stop(worker, monkeypatch):
    worker.mounts["output"] = (worker.root, None, 9000)
    worker.comfy = SimpleNamespace(poll=lambda: None, terminate=lambda: None, wait=lambda timeout: 0)
    values = iter((1, 0))
    monkeypatch.setattr("comfy_backend.worker.time.sleep", lambda _: None)
    monkeypatch.setattr(
        "comfy_backend.worker.local_json",
        lambda p, path, req, **kw: {
            "diskCache": {
                "uploadsQueued": next(values),
                "uploadsInProgress": 0,
                "erroredFiles": 0,
            }
        },
    )
    worker.drain()
    assert worker.state["flush"] == "confirmed"
    assert worker.state["state"] == "drained"


@pytest.mark.skipif(not shutil.which("rclone"), reason="rclone is required")
def test_comfy_settings_survive_shutdown_and_new_runtime(worker, monkeypatch, tmp_path):
    drive = tmp_path / "drive"
    drive.mkdir()
    rc = tmp_path / "rclone.conf"
    rc.write_text(f"[logs]\ntype = alias\nremote = {drive}\n")
    monkeypatch.setattr("comfy_backend.worker.local_json", lambda *a, **kw: {})
    saved = drive / ".xicolab/comfy.settings.json"

    def start(runtime, expected):
        runtime.rc = ["rclone", "--config", str(rc), "--retries", "1"]
        runtime.config.update(
            folders={"logs": {}}, model_kinds=[], required_nodes=[], required_models={}
        )
        path = runtime.root / "user/default/comfy.settings.json"
        proc = Mock()
        proc.poll.return_value = None

        def spawn(*a, **kw):
            assert (path.read_bytes() if path.exists() else None) == expected
            return proc

        monkeypatch.setattr(runtime, "spawn", spawn)
        runtime.start_comfy(runtime.root, runtime.root / "python")
        return path, proc

    path, proc = start(worker, None)
    initial = b'{"theme": 1}'
    proc.wait.side_effect = lambda timeout: path.write_bytes(initial)
    worker.hard_deadline = 0  # Settings still need to be saved after an automatic runtime-limit stop.
    worker.drain()
    proc.terminate.assert_called_once()
    assert worker.state["flush"] == "confirmed"
    assert saved.read_bytes() == initial

    new = Worker(tmp_path / "new-worker", {**worker.config, "session_id": "new"})
    path, _ = start(new, initial)
    updated = b'{"theme": 2}'
    path.write_bytes(updated)
    new.drain()
    assert new.state["flush"] == "confirmed"
    assert saved.read_bytes() == updated

    unchanged = Worker(tmp_path / "unchanged", {**worker.config, "session_id": "unchanged"})
    start(unchanged, updated)
    saved.write_bytes(initial)  # Simulate another runtime saving while this one stays unchanged.
    unchanged.drain()
    assert unchanged.state["flush"] == "confirmed"
    assert saved.read_bytes() == initial


@pytest.mark.parametrize("valid", [True, False])
def test_settings_save_failure_does_not_confirm_drive_flush(worker, monkeypatch, valid):
    worker.config["folders"] = {"logs": {}}
    worker.rc = ["rclone"]
    worker.comfy = SimpleNamespace(poll=lambda: 0)
    path = worker.root / "user/default/comfy.settings.json"
    path.parent.mkdir(parents=True)
    path.write_text('{"theme": "light"}' if valid else '{"theme":')
    run = Mock(return_value=SimpleNamespace(returncode=1))
    monkeypatch.setattr("comfy_backend.worker.subprocess.run", run)
    worker.drain()
    assert run.call_count == int(valid)
    assert worker.state["state"] == "drained"
    assert worker.state["flush"] == "unconfirmed"
    assert any(event["event"] == "comfy_settings_save_failed" for event in worker.state["events"])


class BackingService(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        if self.path == "/queue":
            assert self.headers.get("Authorization") is None
            content = b'{"queue_running": [], "queue_pending": []}'
            self.send_response(200)
            self.end_headers()
            self.wfile.write(content)
        elif self.path == "/ws":
            assert self.headers.get("Upgrade", "").lower() == "websocket"
            self.send_response(101)
            self.send_header("Upgrade", "websocket")
            self.send_header("Connection", "Upgrade")
            self.end_headers()
        else:
            self.send_error(404)


@pytest.mark.skipif(
    not shutil.which("nginx") or not shutil.which("openssl"), reason="nginx and openssl are required"
)
def test_real_nginx_guards_ingress_and_upgrades(worker):
    worker.config["worker_key"] = "runtime-key"
    server = ThreadingHTTPServer(("127.0.0.1", 0), BackingService)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    control, ingress, comfy = worker.admin(), free_port(), server.server_port
    password = "integration-fake-secret-not-real"
    digest = subprocess.run(
        ["openssl", "passwd", "-6", "-stdin"],
        input=password + "\n",
        text=True,
        capture_output=True,
        check=True,
    ).stdout.strip()
    path = worker.root / "nginx.conf"
    path.write_text(nginx_config(worker.root, ingress, comfy, control))
    (worker.root / "users").write_text(f"xicolab:{digest}\n")
    proc = worker.spawn("nginx", ["nginx", "-p", worker.root, "-c", path])
    base = f"http://127.0.0.1:{ingress}"
    auth = ("xicolab", password)
    local_http = requests.Session()
    local_http.trust_env = False
    try:
        Worker.check_ingress(base, base64.b64encode(":".join(auth).encode()).decode())
        assert local_http.get(base + "/queue", auth=("xicolab", "bad"), timeout=3).status_code == 401
        assert (
            local_http.get(
                base + "/queue", auth=auth, headers={"Origin": "https://foreign.example"}, timeout=3
            ).status_code
            == 403
        )
        assert (
            local_http.get(
                base + "/ws",
                auth=auth,
                headers={"Upgrade": "websocket", "Connection": "Upgrade"},
                timeout=3,
            ).status_code
            == 101
        )
        assert (
            local_http.post(
                base + "/_xicolab/idle", auth=auth, json={"minutes": 8}, timeout=3
            ).status_code
            == 401
        )
        assert (
            local_http.post(
                base + "/_xicolab/idle",
                headers={"Authorization": "Bearer runtime-key"},
                json={"minutes": 8},
                timeout=3,
            ).status_code
            == 200
        )
        assert worker.config["idle_minutes"] == 8
    finally:
        local_http.close()
        proc.terminate()
        proc.wait(timeout=6)
        server.shutdown()
        server.server_close()
        worker.control_server.shutdown()
        worker.control_server.server_close()


class FakeResponse:
    status = 200

    def __init__(self, data):
        self.headers = {"Content-Length": str(len(data))}
        self.streamer = io.BytesIO(data)

    def read(self, size):
        return self.streamer.read(size)

    def stream(self, size):
        while chunk := self.read(size):
            yield chunk

    def close(self):
        self.streamer.close()

    def geturl(self):
        return None


@pytest.mark.skipif(not shutil.which("rclone"), reason="real rclone required")
def test_streaming_transfer_and_drive_readback_with_real_rclone(monkeypatch, tmp_path):
    contents = b"GGUF" + b"weights" * 1000
    digest = hashlib.sha256(contents).hexdigest()

    def response(*args):
        return SimpleNamespace(close=lambda: None), FakeResponse(contents)

    monkeypatch.setattr(transfer, "request", response)
    cfg = tmp_path / "rclone.conf"
    cfg.write_text("[disk]\ntype = local\n")
    remote = f"disk:{tmp_path}/"
    data = {
        "source": "direct",
        "url": "https://example.com/model",
        "filename": "sample.gguf",
        "sha256": digest,
    }
    result = transfer.transfer(
        data, None, ["rclone", "--config", str(cfg)], remote, 40960, lambda *x: None, "123"
    )
    assert result == {"filename": "sample.gguf", "bytes": len(contents), "sha256": digest}
    assert (tmp_path / "sample.gguf").read_bytes() == contents
    with pytest.raises(transfer.TransferError, match="already exists"):
        transfer.transfer(
            data, None, ["rclone", "--config", str(cfg)], remote, 40960, lambda *x: None, "123"
        )
    invalid = {**data, "filename": "bad.gguf", "sha256": "0" * 64}
    with pytest.raises(transfer.TransferError, match="SHA-256"):
        transfer.transfer(
            invalid, None, ["rclone", "--config", str(cfg)], remote, 40960, lambda *x: None, "bad"
        )
    assert not list(tmp_path.glob("*.part")) and not (tmp_path / "bad.gguf").exists()
    bare = {"source": "direct", "url": "https://example.com/实际模型.gguf"}
    saved = transfer.transfer(
        bare, None, ["rclone", "--config", str(cfg)], remote, 40960, lambda *x: None, "default"
    )
    assert saved["filename"] == "实际模型.gguf"
    assert (tmp_path / saved["filename"]).read_bytes() == contents
    with pytest.raises(transfer.TransferError, match="does not match"):
        transfer.transfer(
            {**bare, "filename": "mismatch", "file_format": "safetensors"},
            None,
            ["rclone", "--config", str(cfg)],
            remote,
            40960,
            lambda *x: None,
            "mismatch",
        )
    assert not (tmp_path / "mismatch.safetensors").exists()


def test_source_resolves_civitai_exact_file_and_never_accepts_local_targets(monkeypatch):
    version = {
        "files": [
            {
                "id": i,
                "name": f"model-{i}.safetensors",
                "downloadUrl": f"https://civitai.com/api/download/models/8?f={i}",
                "hashes": {"SHA256": str(i) * 64},
            }
            for i in (1, 2)
        ]
    }
    monkeypatch.setattr(
        transfer,
        "request",
        lambda *args: (SimpleNamespace(close=lambda: None), FakeResponse(json.dumps(version).encode())),
    )
    with pytest.raises(transfer.TransferError, match="multiple files"):
        transfer.civitai_file("https://civitai.com/api/v1/model-versions/8", "fake", None)
    url = "https://civitai.com/api/v1/model-versions/8"
    assert transfer.civitai_file(url, "fake", 2)[1:] == ("2" * 64, "model-2.safetensors")
    version["files"][0]["primary"] = True
    assert transfer.civitai_file(url, None, None)[2] == "model-1.safetensors"
    version["files"][1]["name"] = "model-2.gguf"
    assert transfer.civitai_file(url, None, None, "gguf")[2] == "model-2.gguf"
    with pytest.raises(transfer.TransferError, match="not found"):
        transfer.civitai_file(url, "fake", 900)
    for host in ("127.0.0.1", "169.254.169.254", "100.64.0.1", "::1", "192.168.2.1"):
        with pytest.raises(transfer.TransferError, match="public addresses"):
            transfer.public_ips(host)
    with pytest.raises(transfer.TransferError):
        transfer.valid_url("http://example.com/model")


def test_smart_url_normalization_and_civitai_model_page(monkeypatch):
    # Civitai model page with version query
    n1 = transfer.normalize_download(
        {"source": "auto", "target": "loras", "url": "https://civitai.com/models/12345/my-lora?modelVersionId=67890"}
    )
    assert n1["source"] == "civitai" and n1["version_id"] == 67890
    assert transfer.source_spec(n1) == "https://civitai.com/api/v1/model-versions/67890"

    # Civitai model page WITHOUT version query -> resolves to /api/v1/models/<id> and picks latest version
    n2 = transfer.normalize_download(
        {"source": "auto", "target": "loras", "url": "https://civitai.com/models/12345/cool-style"}
    )
    assert n2["source"] == "civitai" and n2["model_id"] == 12345
    assert transfer.source_spec(n2) == "https://civitai.com/api/v1/models/12345"

    model_payload = {
        "id": 12345,
        "modelVersions": [
            {
                "id": 99999,
                "files": [
                    {
                        "id": 77,
                        "name": "cool-style.safetensors",
                        "type": "Model",
                        "primary": True,
                        "downloadUrl": "https://civitai.com/api/download/models/99999",
                        "hashes": {"SHA256": "a" * 64},
                    }
                ],
            }
        ],
    }
    monkeypatch.setattr(
        transfer,
        "request",
        lambda *args: (SimpleNamespace(close=lambda: None), FakeResponse(json.dumps(model_payload).encode())),
    )
    link, digest, fname = transfer.civitai_file(transfer.source_spec(n2), "key", None)
    assert link == "https://civitai.com/api/download/models/99999"
    assert digest == "a" * 64 and fname == "cool-style.safetensors"

    # Civitai direct download link & bare numeric ID
    n3 = transfer.normalize_download(
        {"source": "auto", "target": "loras", "url": "https://civitai.com/api/download/models/88888?type=Model"}
    )
    assert n3["source"] == "civitai" and n3["version_id"] == 88888

    n4 = transfer.normalize_download({"source": "civitai", "target": "loras", "url": "77777"})
    assert n4["source"] == "civitai" and n4["version_id"] == 77777

    # Hugging Face /blob/ URL -> normalized to /resolve/
    n5 = transfer.normalize_download(
        {
            "source": "auto",
            "target": "diffusion_models",
            "url": "https://huggingface.co/org/repo/blob/main/weights/model.safetensors",
        }
    )
    assert n5["source"] == "huggingface" and n5["repo_id"] == "org/repo"
    assert n5["repo_file"] == "weights/model.safetensors"
    assert transfer.source_spec(n5) == "https://huggingface.co/org/repo/resolve/main/weights/model.safetensors"


def test_cpu_worker_mode_health_and_command(tmp_path):
    root = tmp_path / "cpu-worker"
    root.mkdir()
    w = Worker(
        root,
        {
            "session_id": "11111111-2222-3333-4444-555555555555",
            "gpu": "CPU",
            "idle_minutes": 15,
            "max_runtime_minutes": 60,
            "worker_key": "k" * 40,
            "model_kinds": ["loras"],
            "folders": {"loras": {"id": "folder1"}},
        },
    )
    assert w.cpu_only is True
    assert w.state["mode"] == "download_only"
    port = w.admin()
    local_http = requests.Session()
    local_http.trust_env = False
    try:
        q = local_http.get(f"http://127.0.0.1:{port}/queue", timeout=3).json()
        assert q["mode"] == "cpu_download" and q["queue_running"] == []
    finally:
        local_http.close()
        w.cleanup()
    assert w.control_server is None
    # Second cleanup call is a safe no-op
    w.cleanup()


def test_valid_quick_tunnel_validates_and_sanitizes():
    raw = json.dumps(
        {
            "success": True,
            "result": {
                "id": "11111111-2222-3333-4444-555555555555",
                "name": "qt-demo",
                "hostname": "demo-node.trycloudflare.com",
                "account_tag": "00000000000000000000000000000000",
                "secret": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "unexpected": "ignored",
            },
            "errors": [],
        }
    ).encode()
    clean = valid_quick_tunnel(raw)
    assert clean is not None
    parsed = json.loads(clean)
    assert parsed["result"]["hostname"] == "demo-node.trycloudflare.com"
    assert "unexpected" not in parsed["result"]

    bad_host = json.dumps(
        {
            "success": True,
            "result": {
                "id": "11111111-2222-3333-4444-555555555555",
                "hostname": "evil.example.com",
                "account_tag": "a",
                "secret": "b",
            },
        }
    ).encode()
    assert valid_quick_tunnel(bad_host) is None
    assert valid_quick_tunnel(b"not-json") is None


def test_tunnel_error_classifies_common_cloudflared_failures(tmp_path):
    log = tmp_path / "tunnel.log"
    log.write_text("quick tunnel provisioning failed with status 429: [10000] Tunnelstore request failed\n")
    assert (
        tunnel_error(log, 1)
        == "Cloudflare did not establish the public tunnel (code 1: rate limited (HTTP 429))."
    )
    log.write_text("ERR failed to request quick Tunnel: status_code=429 Too Many Requests\n")
    assert (
        tunnel_error(log, 1)
        == "Cloudflare did not establish the public tunnel (code 1: rate limited (HTTP 429))."
    )
    log.write_text('ERR Unable to establish connection error="TLS handshake with edge error: EOF"\n')
    assert (
        tunnel_error(log, None)
        == "Cloudflare did not establish the public tunnel (TLS handshake failed)."
    )
    log.write_text("")
    assert tunnel_error(log, None) == "Cloudflare did not establish the public tunnel."


def test_publish_uses_controller_quick_tunnel_and_switches_protocol(worker, monkeypatch):
    worker.config["password"] = "fake-test-password-1234567890"
    worker.nginx = "nginx"
    worker.cloudflared = "cloudflared"
    monkeypatch.setattr(worker, "admin", lambda: 18001)
    monkeypatch.setattr(worker, "check_ingress", lambda *args: None)
    monkeypatch.setattr(
        "comfy_backend.worker.subprocess.run",
        lambda *args, **kwargs: SimpleNamespace(stdout="$6$hashed\n", returncode=0),
    )
    monkeypatch.setattr("comfy_backend.worker.time.sleep", lambda *_: None)

    supplied_payload = json.dumps(
        {
            "success": True,
            "result": {
                "id": "11111111-2222-3333-4444-555555555555",
                "name": "qt-demo",
                "hostname": "retry-ok-demo.trycloudflare.com",
                "account_tag": "00000000000000000000000000000000",
                "secret": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            },
            "errors": [],
        }
    ).encode()
    worker.quick_tunnel_file.write_bytes(supplied_payload)

    seen_protocols = []
    local_http = requests.Session()
    local_http.trust_env = False

    def fake_spawn(name, cmd, cwd=None):
        if name == "proxy":
            return SimpleNamespace(poll=lambda: None, terminate=lambda: None, wait=lambda timeout=None: 0)
        proto = cmd[cmd.index("--protocol") + 1]
        qs_url = cmd[cmd.index("--quick-service") + 1]
        resp = local_http.post(f"{qs_url}/tunnel", timeout=3)
        assert resp.status_code == 200
        assert resp.json()["result"]["hostname"] == "retry-ok-demo.trycloudflare.com"
        seen_protocols.append(proto)
        if len(seen_protocols) == 1:
            (worker.root / "tunnel.log").write_text(
                'ERR Unable to establish connection error="TLS handshake with edge error: EOF"\n'
            )
            return SimpleNamespace(poll=lambda: 1, terminate=lambda: None, wait=lambda timeout=None: 1)
        (worker.root / "tunnel.log").write_text(
            "INF https://retry-ok-demo.trycloudflare.com\n"
            "INF Registered tunnel connection protocol=quic\n"
        )
        return SimpleNamespace(poll=lambda: None, terminate=lambda: None, wait=lambda timeout=None: 0)

    monkeypatch.setattr(worker, "spawn", fake_spawn)
    try:
        worker.publish()
    finally:
        local_http.close()
    assert not worker.quick_tunnel_file.exists()
    assert seen_protocols == ["http2", "quic"]
    assert worker.state["need_quick_tunnel"] == 0
    assert worker.state["state"] == "running"
    assert worker.state["url"] == "https://retry-ok-demo.trycloudflare.com"


def test_publish_raises_classified_tunnel_error_when_provisioning_rate_limited(worker, monkeypatch):
    worker.config["password"] = "fake-test-password-1234567890"
    worker.nginx = "nginx"
    worker.cloudflared = "cloudflared"
    monkeypatch.setattr(worker, "admin", lambda: 18002)
    monkeypatch.setattr(worker, "check_ingress", lambda *args: None)
    monkeypatch.setattr(
        "comfy_backend.worker.subprocess.run",
        lambda *args, **kwargs: SimpleNamespace(stdout="$6$hashed\n", returncode=0),
    )
    clock = [0.0]
    monkeypatch.setattr("comfy_backend.worker.time.monotonic", lambda: clock[0])
    monkeypatch.setattr(
        "comfy_backend.worker.time.sleep", lambda dt: clock.__setitem__(0, clock[0] + dt)
    )
    monkeypatch.setattr(worker, "spawn", lambda name, cmd, cwd=None: SimpleNamespace(poll=lambda: None))

    def fake_direct():
        return None, "rate limited (HTTP 429)"

    monkeypatch.setattr(worker, "_provision_quick_tunnel_direct", fake_direct)
    with pytest.raises(WorkerError, match=r"rate limited \(HTTP 429\)"):
        worker.publish()
    assert worker.state["need_quick_tunnel"] == 0
