import json
import time
from types import SimpleNamespace

from fastapi.testclient import TestClient
from test_api import (
    BINDINGS,
    HEADERS,
    TOKEN,
    Accounts,
    StubBroker,
    StubColab,
    StubDrive,
    wait_for_launch,
)

from comfy_backend import worker as worker_mod
from comfy_backend.api import create_api
from comfy_backend.controller import Controller
from comfy_backend.store import Store
from comfy_backend.worker import Worker


def _make_worker(tmp_path, *, dev_mode=False, cpu_only=False):
    root = tmp_path / "worker"
    root.mkdir(parents=True, exist_ok=True)
    comfy = root / "ComfyUI"
    (comfy / "custom_nodes").mkdir(parents=True, exist_ok=True)
    (comfy / "main.py").write_text("# stub comfy\n", encoding="utf-8")
    constraints = root / "constraints.txt"
    constraints.write_text("torch==2.6.0\n", encoding="utf-8")
    w = Worker(
        root,
        {
            "session_id": "11111111-1111-1111-1111-111111111111",
            "gpu": "CPU" if cpu_only else "L4",
            "mode": "download_only" if cpu_only else "comfyui",
            "dev_mode": dev_mode,
            "idle_minutes": 30,
            "max_runtime_minutes": 240,
            "folders": {},
            "model_kinds": ["loras"],
            "worker_key": "k" * 32,
            "password": "p" * 32,
        },
    )
    w.comfy_dir = comfy
    w.comfy_python = root / "venv" / "bin" / "python"
    w.comfy_constraints = constraints
    w.comfy_cmd = ["python", "main.py"]
    w.uv = "/usr/local/bin/uv"
    w.state["state"] = "running"
    return w


class _FakeProc:
    def __init__(self):
        self.terminated = False
        self.alive = True

    def poll(self):
        return None if self.alive else 0

    def terminate(self):
        self.terminated = True
        self.alive = False

    def wait(self, timeout=None):
        self.alive = False
        return 0

    def kill(self):
        self.alive = False


def test_worker_comfy_logs_tail_and_sources(tmp_path):
    w = _make_worker(tmp_path)
    (w.root / "comfyui.log").write_text("\n".join(f"line-{i}" for i in range(1, 16)), encoding="utf-8")

    code, res = w.read_comfy_logs(source="comfyui", tail=5)
    assert code == 200
    assert res["lines"] == 5
    assert res["truncated"] is True
    assert res["text"].splitlines() == ["line-11", "line-12", "line-13", "line-14", "line-15"]

    code, missing = w.read_comfy_logs(source="plugin_deps", tail=20)
    assert code == 200
    assert missing == {"source": "plugin_deps", "lines": 0, "text": "", "truncated": False}

    code, bad = w.read_comfy_logs(source="etc_passwd", tail=10)
    assert code == 422
    assert "Unknown log source" in bad["error"]


def test_worker_restart_comfy_sets_guard_and_restarts(tmp_path, monkeypatch):
    w = _make_worker(tmp_path)
    old_proc = _FakeProc()
    new_proc = _FakeProc()
    w.comfy = old_proc
    seen_guard = []

    def fake_spawn(name, cmd, cwd=None):
        assert name == "comfyui"
        seen_guard.append(w.restarting_comfy)
        return new_proc

    monkeypatch.setattr(w, "spawn", fake_spawn)
    monkeypatch.setattr(w, "record", lambda *a, **kw: None)
    monkeypatch.setattr(worker_mod, "local_json", lambda port, path, timeout=2: {"queue_running": []})

    code, res = w.restart_comfy(timeout_seconds=30)
    assert code == 200
    assert res["ok"] is True
    assert res["restarted"] is True
    assert old_proc.terminated is True
    assert w.comfy is new_proc
    assert seen_guard == [True]
    assert w.restarting_comfy is False


def test_worker_sync_node_files_and_path_traversal_guard(tmp_path):
    w = _make_worker(tmp_path)
    code, res = w.sync_node_files(
        "ComfyUI-Agent-Test",
        [
            {"path": "__init__.py", "content": "NODE_CLASS_MAPPINGS = {}\n"},
            {"path": "sub/helper.py", "content": "VALUE = 42\n"},
        ],
        restart=False,
    )
    assert code == 200
    assert res["written"] == ["__init__.py", "sub/helper.py"]
    node_dir = w.comfy_dir / "custom_nodes" / "ComfyUI-Agent-Test"
    assert (node_dir / "__init__.py").read_text(encoding="utf-8") == "NODE_CLASS_MAPPINGS = {}\n"
    assert (node_dir / "sub" / "helper.py").read_text(encoding="utf-8") == "VALUE = 42\n"

    # Delete file cleanly
    code, del_res = w.sync_node_files(
        "ComfyUI-Agent-Test",
        [{"path": "sub/helper.py", "delete": True}],
        restart=False,
    )
    assert code == 200
    assert del_res["deleted"] == ["sub/helper.py"]
    assert not (node_dir / "sub" / "helper.py").exists()

    # Path traversal and .git writes must be rejected
    for bad_path in ("../escape.py", ".git/config", "/etc/passwd", "a\\b.py"):
        code, err = w.sync_node_files("ComfyUI-Agent-Test", [{"path": bad_path, "content": "x"}])
        assert code == 422, f"Expected 422 for {bad_path}, got {code}: {err}"

    # Invalid node directory name rejected
    code, _ = w.sync_node_files("../bad", [{"path": "x.py", "content": "1"}])
    assert code == 422


def test_worker_sync_core_requires_dev_mode(tmp_path):
    w_safe = _make_worker(tmp_path / "safe", dev_mode=False)
    code, res = w_safe.sync_core_files([{"path": "nodes.py", "content": "# patched\n"}])
    assert code == 403
    assert "dev_mode" in res["error"]

    w_dev = _make_worker(tmp_path / "dev", dev_mode=True)
    code, res = w_dev.sync_core_files([{"path": "extra/patch.py", "content": "OK = True\n"}])
    assert code == 200
    assert res["written"] == ["extra/patch.py"]
    assert (w_dev.comfy_dir / "extra" / "patch.py").read_text(encoding="utf-8") == "OK = True\n"


def test_worker_install_runtime_pip_constraints_and_safety(tmp_path, monkeypatch):
    w = _make_worker(tmp_path)
    invoked = []

    def fake_run(cmd, timeout, message, cwd=None, log_name=None):
        invoked.append(list(cmd))
        return b""

    monkeypatch.setattr(w, "run", fake_run)

    # Rejects core GPU package overrides and unsafe CLI flags
    for bad_pkg in ("torch>=2.7", "triton==3.0", "--extra-index-url https://evil.test", "pkg;rm -rf /"):
        code, _ = w.install_runtime_pip([bad_pkg])
        assert code == 422

    # Valid package uses uv pip install --constraint constraints.txt
    code, res = w.install_runtime_pip(["einops>=0.7.0", "omegaconf"])
    assert code == 200
    assert res["installed"] == ["einops>=0.7.0", "omegaconf"]
    assert invoked and "--constraint" in invoked[0]
    assert w.comfy_constraints in invoked[0]


def _boot_running_gpu_session(tmp_path, monkeypatch, *, dev_mode=False):
    store = Store(tmp_path / "state")
    colab = StubColab()
    ctl = Controller(store, Accounts(), StubDrive(), colab, StubBroker(), dev_mode=dev_mode)
    monkeypatch.setattr(ctl, "_workbench_reachable", lambda url, password: True)
    api = TestClient(create_api(ctl, TOKEN), headers=HEADERS)

    assert api.put("/v1/mappings", json=BINDINGS).status_code == 200
    assert api.post("/v1/session/start", json={"gpu": "L4"}).status_code == 202
    wait_for_launch(ctl)
    sid = api.get("/v1/state").json()["sessions"][0]["id"]
    ctl.colab.status = {
        "updated_at": time.time(),
        "session_id": sid,
        "state": "running",
        "detail": "ready",
        "progress": 100,
        "url": "https://demo-run.trycloudflare.com",
        "gpu_name": "NVIDIA L4",
        "mode": "comfyui",
        "mounts": ["logs", "loras"],
        "tasks": {},
    }
    ctl.tick()
    assert api.get("/v1/state").json()["session"]["phase"] == "running"
    return ctl, api, sid


def test_api_hot_reload_endpoints_and_dev_mode_gate(tmp_path, monkeypatch):
    ctl, api, sid = _boot_running_gpu_session(tmp_path, monkeypatch, dev_mode=False)

    caps = api.get("/v1/capabilities").json()
    assert caps["hot_reload"] is True
    assert caps["dev_mode"] is False
    assert ctl.colab.boot["dev_mode"] is False

    # Core sync is blocked with 403 when dev_mode=False
    denied = api.post("/v1/comfy/core/sync", json={"files": [{"path": "nodes.py", "content": "x"}]})
    assert denied.status_code == 403
    assert denied.json()["code"] == "dev_mode_disabled"

    # Mock worker_call for restart, logs, node sync, pip
    calls = []

    def fake_worker_call(current, cmd, data, read_timeout=15):
        calls.append((cmd, data, read_timeout))
        if cmd == "comfy_logs":
            return {"source": data["source"], "lines": 2, "text": "a\nb", "truncated": False}
        if cmd == "restart_comfy":
            return {"ok": True, "restarted": True, "port": 8188}
        if cmd == "sync_node":
            return {"ok": True, "node": data["node_name"], "written": ["__init__.py"], "deleted": [], "restarted": data["restart"]}
        if cmd == "pip_install":
            return {"ok": True, "installed": data["packages"], "restarted": data["restart"]}
        return {"ok": True}

    monkeypatch.setattr(ctl, "_worker_call", fake_worker_call)

    # Empty POST body to /v1/comfy/restart works cleanly
    r_restart = api.post("/v1/comfy/restart")
    assert r_restart.status_code == 200
    assert r_restart.json()["restarted"] is True
    assert r_restart.json()["session_id"] == sid

    # Logs endpoint
    r_logs = api.get(f"/v1/sessions/{sid}/comfy/logs?source=comfyui&tail=50")
    assert r_logs.status_code == 200
    assert r_logs.json()["text"] == "a\nb"

    # Node sync endpoint
    r_sync = api.post(
        "/v1/comfy/nodes/ComfyUI-Demo/sync",
        json={"files": [{"path": "__init__.py", "content": "pass\n"}], "restart": True},
    )
    assert r_sync.status_code == 200
    assert r_sync.json()["node"] == "ComfyUI-Demo"
    assert r_sync.json()["restarted"] is True

    # Pip install endpoint
    r_pip = api.post("/v1/comfy/pip", json={"packages": ["einops>=0.7.0"], "restart": False})
    assert r_pip.status_code == 200
    assert r_pip.json()["installed"] == ["einops>=0.7.0"]

    # ComfyUI HTTP proxy endpoint
    monkeypatch.setattr(
        "comfy_backend.controller.requests.request",
        lambda method, url, **kw: SimpleNamespace(
            status_code=200,
            headers={"Content-Type": "application/json"},
            json=lambda: {"system": {"comfyui_version": "0.3"}},
            text='{"system":{"comfyui_version":"0.3"}}',
        ),
    )
    r_proxy = api.post("/v1/comfy/proxy", json={"method": "GET", "path": "/system_stats"})
    assert r_proxy.status_code == 200
    assert r_proxy.json()["status"] == 200
    assert r_proxy.json()["data"]["system"]["comfyui_version"] == "0.3"

    # Proxy rejects path traversal or non-leading-slash paths
    assert api.post("/v1/comfy/proxy", json={"method": "GET", "path": "http://evil.test"}).status_code == 422


def test_api_core_sync_allowed_in_dev_mode(tmp_path, monkeypatch):
    ctl, api, sid = _boot_running_gpu_session(tmp_path, monkeypatch, dev_mode=True)
    assert api.get("/v1/capabilities").json()["dev_mode"] is True
    assert ctl.colab.boot["dev_mode"] is True

    monkeypatch.setattr(
        ctl,
        "_worker_call",
        lambda current, cmd, data, read_timeout=15: {
            "ok": True,
            "written": ["nodes.py"],
            "deleted": [],
            "restarted": True,
        },
    )
    res = api.post(
        f"/v1/sessions/{sid}/comfy/core/sync",
        json={"files": [{"path": "nodes.py", "content": "# updated\n"}], "restart": True},
    )
    assert res.status_code == 200
    assert res.json()["written"] == ["nodes.py"]
    assert res.json()["restarted"] is True


def test_api_large_sync_payload_up_to_2mb_succeeds_and_over_limit_rejected(tmp_path, monkeypatch):
    ctl, api, sid = _boot_running_gpu_session(tmp_path, monkeypatch, dev_mode=True)
    monkeypatch.setattr(
        ctl,
        "_worker_call",
        lambda current, cmd, data, read_timeout=15: {
            "ok": True,
            "node": data.get("node_name"),
            "written": [f["path"] for f in data["files"]],
            "deleted": [],
            "restarted": False,
        },
    )

    large_content = "x" * 200_000
    r_node = api.post(
        "/v1/comfy/nodes/ComfyUI-Large/sync",
        json={"files": [{"path": "big.py", "content": large_content}], "restart": False},
    )
    assert r_node.status_code == 200
    assert r_node.json()["written"] == ["big.py"]

    r_core = api.post(
        f"/v1/sessions/{sid}/comfy/core/sync",
        json={"files": [{"path": "big_core.py", "content": large_content}], "restart": False},
    )
    assert r_core.status_code == 200
    assert r_core.json()["written"] == ["big_core.py"]

    # Non-sync routes still reject > 128 KB Content-Length cleanly with 413
    r_small_route = api.post(
        "/v1/feedback",
        content=b"a" * 130_000,
        headers={"Content-Type": "application/json"},
    )
    assert r_small_route.status_code == 413
    assert r_small_route.json()["code"] == "body_too_large"

    # Sync routes reject > 2 MB Content-Length cleanly with 413
    r_over_2mb = api.post(
        "/v1/comfy/nodes/ComfyUI-Large/sync",
        content=b"a" * 2_000_001,
        headers={"Content-Type": "application/json"},
    )
    assert r_over_2mb.status_code == 413
    assert r_over_2mb.json()["code"] == "body_too_large"


def test_worker_restart_comfy_failure_keeps_runtime_alive_in_degraded_state(tmp_path, monkeypatch):
    w = _make_worker(tmp_path)
    old_proc = _FakeProc()
    broken_proc = _FakeProc()
    broken_proc.alive = False
    broken_proc.poll = lambda: 1
    infra_proxy = _FakeProc()
    infra_tunnel = _FakeProc()
    w.comfy = old_proc
    w.proxy = infra_proxy
    w.tunnel = infra_tunnel
    w.processes = [infra_proxy, infra_tunnel, old_proc]
    (w.root / "comfyui.log").write_text("SyntaxError: invalid syntax\n", encoding="utf-8")

    monkeypatch.setattr(w, "spawn", lambda name, cmd, cwd=None: broken_proc)
    code, res = w.restart_comfy(timeout_seconds=30)
    assert code == 500
    assert "SyntaxError" in res["error"]
    assert w.comfy_restart_failed is True
    assert w.restarting_comfy is False
    assert w.state["health"] == "degraded"
    assert old_proc not in w.processes

    # Monitor must NOT self-destruct/drain when comfy died due to failed restart; logs remain readable
    ticks = [0]
    clock = [100.0]
    drained = []

    def fake_sleep(_seconds):
        ticks[0] += 1
        clock[0] += 5.0
        if ticks[0] >= 5:
            w.done = True

    monkeypatch.setattr(worker_mod.time, "monotonic", lambda: clock[0])
    monkeypatch.setattr(worker_mod.time, "sleep", fake_sleep)
    monkeypatch.setattr(w, "drain", lambda: drained.append(w.state.get("stop_reason")))
    w.last_active = 100.0
    w.hard_deadline = 5000.0
    w.monitor()

    assert drained == []
    assert w.activity_blocked is False
    assert w.state["health"] == "degraded"
    log_code, log_body = w.read_comfy_logs("comfyui", tail=20)
    assert log_code == 200 and "SyntaxError" in log_body["text"]

    # Infra failure (proxy dying) STILL triggers worker_health_lost even while comfy_restart_failed=True
    w.done = False
    infra_proxy.alive = False
    ticks[0] = 0

    def fake_sleep_infra(_seconds):
        ticks[0] += 1
        clock[0] += 5.0
        if ticks[0] >= 5:
            w.done = True

    def drain_and_stop():
        drained.append(w.state.get("stop_reason"))
        w.done = True

    monkeypatch.setattr(worker_mod.time, "sleep", fake_sleep_infra)
    monkeypatch.setattr(w, "drain", drain_and_stop)
    w.monitor()
    assert drained == ["worker_health_lost"]

    # Idle timeout STILL triggers drain while comfy_restart_failed=True
    w2 = _make_worker(tmp_path / "idle")
    w2.comfy = broken_proc
    w2.proxy = _FakeProc()
    w2.tunnel = _FakeProc()
    w2.comfy_restart_failed = True
    w2.state["health"] = "degraded"
    w2.config["idle_minutes"] = 5
    clock2 = [0.0]
    drained2 = []
    monkeypatch.setattr(worker_mod.time, "monotonic", lambda: clock2[0])
    monkeypatch.setattr(worker_mod.time, "sleep", lambda _: clock2.__setitem__(0, clock2[0] + 310.0))
    monkeypatch.setattr(
        w2,
        "drain",
        lambda: (drained2.append(w2.state.get("stop_reason")), setattr(w2, "done", True)),
    )
    w2.last_active = 0.0
    w2.hard_deadline = 5000.0
    w2.monitor()
    assert drained2 == ["idle"]

    # Subsequent healthy restart clears comfy_restart_failed and restores health="ok"
    healthy_proc = _FakeProc()
    w2.activity_blocked = False
    monkeypatch.setattr(w2, "spawn", lambda name, cmd, cwd=None: healthy_proc)
    monkeypatch.setattr(worker_mod, "local_json", lambda port, path, timeout=2: {"queue_running": []})
    ok_code, ok_res = w2.restart_comfy(timeout_seconds=30)
    assert ok_code == 200 and ok_res["restarted"] is True
    assert w2.comfy_restart_failed is False
    assert w2.state["health"] == "ok"


def test_worker_restart_comfy_timeout_sets_degraded_state(tmp_path, monkeypatch):
    w = _make_worker(tmp_path)
    hanging_proc = _FakeProc()
    clock = [0.0]

    monkeypatch.setattr(w, "spawn", lambda name, cmd, cwd=None: hanging_proc)
    monkeypatch.setattr(worker_mod.time, "monotonic", lambda: clock[0])
    monkeypatch.setattr(worker_mod.time, "sleep", lambda _: clock.__setitem__(0, clock[0] + 10.0))

    def fail_queue(*_a, **_kw):
        raise OSError("not ready")

    monkeypatch.setattr(worker_mod, "local_json", fail_queue)
    code, res = w.restart_comfy(timeout_seconds=15)
    assert code == 504
    assert "timeout" in res["error"].lower()
    assert w.comfy_restart_failed is True
    assert w.restarting_comfy is False
    assert w.state["health"] == "degraded"


def test_comfy_proxy_streams_caps_size_and_closes_response(tmp_path, monkeypatch):
    ctl, api, _ = _boot_running_gpu_session(tmp_path, monkeypatch, dev_mode=False)
    captured = {}

    class _StreamingResp:
        status_code = 200
        headers = {"Content-Type": "text/plain; charset=utf-8"}
        encoding = "utf-8"

        def __init__(self):
            self.closed = False
            self.chunks_read = 0

        def iter_content(self, chunk_size=16_384):
            for _ in range(40):  # 40 * 16 KiB = 640 KiB > 262_144 limit
                self.chunks_read += 1
                yield b"A" * chunk_size

        def close(self):
            self.closed = True

    # 400 KiB JSON /object_info exceeds legacy 256 KiB cap and must parse cleanly without truncation
    big_json_bytes = json.dumps({"KSampler": {"blob": "x" * 400_000}}).encode("utf-8")

    class _LargeJsonResp:
        status_code = 200
        headers = {"Content-Type": "application/json; charset=utf-8"}
        encoding = "utf-8"

        def __init__(self):
            self.closed = False

        def iter_content(self, chunk_size=16_384):
            for i in range(0, len(big_json_bytes), chunk_size):
                yield big_json_bytes[i : i + chunk_size]

        def close(self):
            self.closed = True

    json_resp = _LargeJsonResp()
    monkeypatch.setattr("comfy_backend.controller.requests.request", lambda method, url, **kw: json_resp)
    res_json = api.post("/v1/comfy/proxy", json={"method": "GET", "path": "/object_info"})
    assert res_json.status_code == 200
    assert res_json.json()["truncated"] is False
    assert "KSampler" in res_json.json()["data"]
    assert json_resp.closed is True

    # Streaming response exceeding cap truncates cleanly and closes response early
    monkeypatch.setattr("comfy_backend.controller.COMFY_PROXY_MAX_BYTES", 262_144)
    fake_resp = _StreamingResp()

    def fake_request(method, url, **kw):
        captured.update(kw)
        return fake_resp

    monkeypatch.setattr("comfy_backend.controller.requests.request", fake_request)
    res = api.post("/v1/comfy/proxy", json={"method": "GET", "path": "/huge"})
    assert res.status_code == 200
    assert res.json()["truncated"] is True
    assert captured.get("stream") is True
    assert fake_resp.closed is True
    assert fake_resp.chunks_read < 40
    assert len(res.json()["data"]) == 65536


def test_worker_pip_spec_wildcards_markers_and_core_parens():
    assert worker_mod._valid_pip_spec("numpy==1.26.*") == "numpy==1.26.*"
    assert worker_mod._valid_pip_spec("torch(>=2.0)") is None
    assert (
        worker_mod._valid_pip_spec("onnxruntime-gpu>=1.17; sys_platform == 'linux'", allow_markers=True)
        == "onnxruntime-gpu>=1.17; sys_platform == 'linux'"
    )
    assert worker_mod._valid_pip_spec("onnxruntime-gpu; sys_platform == 'linux'") is None
    assert worker_mod._valid_pip_spec("foo; --index-url https://evil.test", allow_markers=True) is None


def test_worker_monitor_recovers_after_slow_restart_timeout(tmp_path, monkeypatch):
    w = _make_worker(tmp_path)
    slow_proc = _FakeProc()
    w.comfy = slow_proc
    w.proxy = _FakeProc()
    w.tunnel = _FakeProc()
    w.comfy_restart_failed = True
    w.state["health"] = "degraded"
    w.config["idle_minutes"] = 5

    clock = [0.0]
    drained = []

    def fake_local_json(port, path, data=None, timeout=12):
        if path == "/queue":
            return {"queue_running": [["active-job"]], "queue_pending": []}
        return {"job-1": {}}

    def fake_sleep(_seconds):
        clock[0] += 400.0
        if clock[0] >= 800.0:
            w.done = True

    monkeypatch.setattr(worker_mod, "local_json", fake_local_json)
    monkeypatch.setattr(worker_mod.time, "monotonic", lambda: clock[0])
    monkeypatch.setattr(worker_mod.time, "sleep", fake_sleep)
    monkeypatch.setattr(w, "drain", lambda: drained.append(w.state.get("stop_reason")))
    w.last_active = 0.0
    w.hard_deadline = 5000.0
    w.monitor()

    assert w.comfy_restart_failed is False
    assert w.state["health"] == "ok"
    assert w.state["busy"] is True
    assert drained == []
