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
        }
    )
    w.root = root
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
