import json
import logging
import os
import threading
import time
from types import SimpleNamespace
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from comfy_backend import store as store_mod
from comfy_backend.api import create_api
from comfy_backend.broker import broker_app
from comfy_backend.controller import Controller
from comfy_backend.drive import BUNDLE, FOLDER, REQUIREMENTS, Drive
from comfy_backend.google import COLAB_SCOPES, DRIVE_SCOPE, Google, OAuthClient
from comfy_backend.schema import Binding, Mappings, Problem, Start
from comfy_backend.store import Store

TOKEN = "a" * 45
HEADERS = {"Authorization": f"Bearer {TOKEN}"}
BINDINGS = {"folders": {"logs": {"folder_id": "archive001"}, "loras": {"folder_id": "loras00001"}}}


class Accounts:
    account = "drive@example.test"

    def status(self):
        return {"drive": self.account, "colab": "colab@example.test"}

    def access(self, service):
        assert service == "drive"
        return "short-drive-token", 3500


class StubDrive:
    def __init__(self):
        self.fail = False
        self.archived = []
        self.check_count = 0

    def check(self, config):
        self.check_count += 1
        return {
            "ok": not self.fail,
            "errors": {"logs": "Missing"} if self.fail else {},
            "folders": {
                kind: {"id": val.folder_id, "name": kind, "writable": True}
                for kind, val in config.folders.items()
            },
        }

    def resolve(self, binding, write):
        assert write
        return {"id": binding.folder_id}

    def archive(self, folder, row):
        self.archived.append((folder, row.copy()))


class StubColab:
    def __init__(self):
        self.balance = 12
        self.requests = []
        self.released = []
        self.boot = None
        self.boots = {}
        self.status = None
        self.statuses = {}
        self.lose_response = False
        self.allocated = False
        self.endpoints = {}
        self.fail_503_times = 0

    def usage(self):
        return {
            "balance": self.balance,
            "units_per_hour": 1.5,
            "active_assignments": len(self.endpoints) or (1 if self.allocated else 0),
            "source": "colab_account",
        }

    def allocate(self, session_id, gpu, high_memory):
        self.requests.append((session_id, gpu, high_memory))
        if self.fail_503_times > 0:
            self.fail_503_times -= 1
            raise Problem("colab_allocation_503", f"Google returned HTTP 503 while allocating {gpu}.", 503)
        self.allocated = True
        if self.lose_response:
            raise TimeoutError
        ep = "owned" if not self.endpoints else f"owned-{len(self.endpoints) + 1}"
        self.endpoints[ep] = True
        return SimpleNamespace(endpoint=ep)

    def bootstrap(self, assignment, config):
        assert assignment.endpoint in self.endpoints
        self.boot = config
        self.boots[config["session_id"]] = config

    def lookup(self, endpoint):
        if endpoint == "owned" and not self.allocated:
            return None
        return SimpleNamespace(endpoint=endpoint) if self.endpoints.get(endpoint) else None

    def remote_json(self, assignment, filename):
        assert assignment.endpoint in self.endpoints
        assert filename.startswith("xicolab-")
        return self.statuses.get(assignment.endpoint, self.status)

    def release(self, endpoint):
        self.endpoints.pop(endpoint, None)
        if endpoint == "owned":
            self.allocated = False
        self.released.append(endpoint)

    def reconcile(self, session_id, gpu, high_memory):
        if self.requests and (session_id, gpu, high_memory) == self.requests[-1]:
            return "owned" if self.allocated else None
        return None


class StubBroker:
    def ensure(self):
        return "https://broker.example.test"

    def close(self):
        pass


@pytest.fixture
def setup(tmp_path, monkeypatch):
    store = Store(tmp_path / "state")
    ctl = Controller(store, Accounts(), StubDrive(), StubColab(), StubBroker())
    monkeypatch.setattr(ctl, "_workbench_reachable", lambda url, password: True)
    client = TestClient(create_api(ctl, TOKEN), headers=HEADERS)
    return ctl, client


def wait_for_launch(ctl):
    for _ in range(300):
        if not ctl.in_progress:
            return
        time.sleep(0.01)
    pytest.fail("launch thread did not finish")


def test_control_plane_full_lifecycle(setup, monkeypatch):
    ctl, api = setup
    assert api.get("/v1/ping").json()["ok"]
    caps = api.get("/v1/capabilities").json()
    assert caps["gpu_choices"] == ["CPU", "T4", "L4", "G4", "A100", "H100"]
    assert caps["download_filename_defaults"] is True
    assert caps["cpu_download_mode"] is True
    assert caps["max_parallel_sessions"] >= 2
    assert api.put("/v1/mappings", json=BINDINGS).status_code == 200
    preflight = api.post("/v1/preflight").json()
    request = {"gpu": "L4", "preflight_id": preflight["id"]}
    assert api.post("/v1/session/start", json=request).status_code == 202
    wait_for_launch(ctl)
    assert ctl.drive.check_count == 2
    assert ctl.colab.boot["folders"]["loras"]["id"] == "loras00001"
    assert ctl.colab.boot["broker_token"] and len(ctl.colab.boot["password"]) >= 32
    assert not {"refresh_token", "colab_token", "civitai_key"} & ctl.colab.boot.keys()
    ctl.colab.status = dict(
        updated_at=time.time(),
        state="running",
        detail="ready",
        progress=100,
        url="https://verified-run.trycloudflare.com",
        tasks={},
        mounts=["loras", "logs"],
    )
    ctl.tick()
    state = api.get("/v1/state").json()
    assert state["session"]["phase"] == "running"
    assert state["usage"]["source"] == "colab_account"
    assert ctl.colab.boot["password"] not in str(state)
    workbench = api.get("/v1/workbench").json()
    assert workbench == {
        "url": ctl.colab.status["url"],
        "username": "xicolab",
        "password": ctl.colab.boot["password"],
    }
    assert api.put("/v1/secrets", json={"civitai_key": "fake-test-only-key"}).json()["civitai_key"]
    calls = []

    def worker_call(_, cmd, spec):
        calls.append((cmd, spec))
        return {"id": spec["id"]} if cmd == "download" else {"ok": True}

    monkeypatch.setattr(ctl, "_worker_call", worker_call)
    assert api.put("/v1/session/idle", json={"minutes": 10}).json()["idle_minutes"] == 10
    task = api.post(
        "/v1/downloads",
        json={
            "source": "civitai",
            "target": "loras",
            "filename": "model.safetensors",
            "version_id": 10,
            "file_id": 1,
        },
    )
    assert task.status_code == 202
    assert calls[-1][1]["credential"] == "fake-test-only-key"
    feedback = api.post(
        "/v1/feedback", json={"text": "model done fake-test-only-key", "category": "issue"}
    ).json()
    assert api.get("/v1/archives/" + feedback["id"]).json()["state"] == "queued_for_drive"
    assert api.post("/v1/session/stop").json()["phase"] == "stopping"
    ctl.colab.status = {"state": "drained", "flush": "confirmed"}
    ctl.tick()
    assert ctl.colab.released == ["owned"]
    assert api.get("/v1/state").json()["session"]["release_confirmed"] is True
    assert api.get("/v1/workbench").status_code == 409
    assert not ctl.store.get("leases.json")
    while ctl.store.get("outbox.json"):
        ctl.flush_archives()
    assert api.get("/v1/archives/" + feedback["id"]).json()["state"] == "saved_to_drive"
    row = next(r for _, r in ctl.drive.archived if r["event"] == "feedback")
    assert row["text"] == "model done [redacted]"
    assert "workbench_url" not in row["session"]
    if os.name != "nt":
        assert (ctl.store.path / "download-secrets.json").stat().st_mode & 0o777 == 0o600


def test_workbench_is_published_only_after_public_auth_probe(setup, monkeypatch):
    ctl, api = setup
    api.put("/v1/mappings", json=BINDINGS).raise_for_status()
    preflight = api.post("/v1/preflight").json()
    api.post("/v1/session/start", json={"gpu": "L4", "preflight_id": preflight["id"]}).raise_for_status()
    wait_for_launch(ctl)
    url = "https://verified-run.trycloudflare.com"
    ctl.colab.status = dict(
        updated_at=time.time(), state="running", detail="ready", progress=100, url=url
    )
    monkeypatch.setattr(ctl, "_workbench_reachable", lambda url, password: False)
    ctl.tick()
    assert ctl.public()["phase"] == "booting" and ctl.public()["progress"] == 94
    assert ctl.public()["detail"] == "waiting_public_tunnel"
    assert not ctl.public().get("error")
    assert api.get("/v1/workbench").status_code == 409
    monkeypatch.setattr(
        ctl, "_workbench_reachable", lambda addr, password: addr == url and bool(password)
    )
    ctl.tick()
    assert ctl.public()["phase"] == "running" and not ctl.public()["error"]
    assert api.get("/v1/workbench").json()["url"] == url


def test_start_without_preflight_is_optional_and_manages_keepalive(setup):
    ctl, api = setup
    keepalive_events = []
    ctl.colab.keepalive_touch = lambda a: keepalive_events.append(("touch", a.endpoint))
    ctl.colab.keepalive_stop = lambda: keepalive_events.append(("stop", None))
    assert api.get("/v1/capabilities").json()["optional_preflight"] is True
    # Starting without logs mapping returns 422
    assert api.post("/v1/session/start", json={"gpu": "L4"}).status_code == 422
    api.put("/v1/mappings", json=BINDINGS).raise_for_status()
    # Starting directly without preflight_id succeeds
    resp = api.post("/v1/session/start", json={"gpu": "L4"})
    assert resp.status_code == 202
    wait_for_launch(ctl)
    assert ctl.public()["phase"] == "booting"
    assert ctl.colab.boot["folders"]["loras"]["id"] == "loras00001"
    assert ("touch", "owned") in keepalive_events
    api.post("/v1/session/stop").raise_for_status()
    assert ("stop", None) in keepalive_events


def test_runtime_disappearing_during_boot_is_failed_and_released(setup):
    ctl, api = setup
    api.put("/v1/mappings", json=BINDINGS).raise_for_status()
    preflight = api.post("/v1/preflight").json()
    api.post("/v1/session/start", json={"gpu": "L4", "preflight_id": preflight["id"]}).raise_for_status()
    wait_for_launch(ctl)
    assert ctl.public()["phase"] == "booting"
    ctl.colab.allocated = False
    ctl.tick()
    assert ctl.public()["phase"] == "failed"
    assert ctl.public()["release_confirmed"] is True
    assert "before it became ready" in ctl.public()["error"]
    assert not ctl.store.get("leases.json")


def test_allocation_503_auto_retries_and_succeeds(setup):
    ctl, api = setup
    ctl.alloc_retry_delays = (0.01, 0.01, 0.01)
    ctl.colab.fail_503_times = 2
    api.put("/v1/mappings", json=BINDINGS).raise_for_status()
    resp = api.post("/v1/session/start", json={"gpu": "L4"})
    assert resp.status_code == 202
    wait_for_launch(ctl)
    assert len(ctl.colab.requests) == 3
    assert ctl.public()["phase"] == "booting"
    assert ctl.public()["retry_attempt"] == 2
    assert not ctl.public().get("error")


def test_cpu_download_mode_and_multi_card_parallel_sessions(setup, monkeypatch):
    ctl, api = setup
    ctl.colab.balance = 0
    api.put("/v1/mappings", json=BINDINGS).raise_for_status()
    # CPU download mode starts even with 0 balance
    r_cpu = api.post("/v1/session/start", json={"gpu": "CPU"})
    assert r_cpu.status_code == 202
    cpu_id = r_cpu.json()["id"]
    wait_for_launch(ctl)
    # Start a second GPU card simultaneously once balance > 0
    ctl.colab.balance = 10
    r_gpu = api.post("/v1/session/start", json={"gpu": "L4"})
    assert r_gpu.status_code == 202
    gpu_id = r_gpu.json()["id"]
    wait_for_launch(ctl)
    ctl.colab.statuses["owned"] = dict(
        updated_at=time.time(),
        state="running",
        detail="ready",
        progress=100,
        mode="download_only",
        gpu_name="CPU",
        url="https://cpu-dl.trycloudflare.com",
        tasks={},
        mounts=["loras", "logs"],
    )
    ctl.colab.statuses["owned-2"] = dict(
        updated_at=time.time(),
        state="running",
        detail="ready",
        progress=100,
        mode="comfyui",
        gpu_name="NVIDIA L4",
        url="https://gpu-run.trycloudflare.com",
        tasks={},
        mounts=["loras", "logs"],
    )
    ctl.tick()
    state = api.get("/v1/state").json()
    assert len(state["sessions"]) == 2
    by_id = {s["id"]: s for s in state["sessions"]}
    assert by_id[cpu_id]["mode"] == "download_only"
    assert by_id[cpu_id]["workbench_available"] is False
    assert by_id[gpu_id]["workbench_available"] is True
    # CPU card rejects workbench canvas, GPU card allows it
    assert api.get(f"/v1/sessions/{cpu_id}/workbench").status_code == 409
    assert api.get(f"/v1/sessions/{gpu_id}/workbench").json()["url"] == "https://gpu-run.trycloudflare.com"
    # Auto-download without session_id prefers CPU download card; smart Civitai URL accepted
    sent = []
    monkeypatch.setattr(
        ctl,
        "_worker_call",
        lambda cur, cmd, spec: sent.append((cur["id"], cmd, spec)) or {"id": spec.get("id", "ok")},
    )
    dl = api.post(
        "/v1/downloads",
        json={"source": "auto", "target": "loras", "url": "https://civitai.com/models/98765?modelVersionId=54321"},
    )
    assert dl.status_code == 202
    assert dl.json()["session_id"] == cpu_id
    assert sent[-1][0] == cpu_id and sent[-1][2]["source"] == "civitai" and sent[-1][2]["version_id"] == 54321
    # Stopping CPU card leaves GPU card running
    api.post(f"/v1/sessions/{cpu_id}/stop").raise_for_status()
    ctl.colab.statuses["owned"] = {"state": "drained", "flush": "confirmed"}
    ctl.tick()
    by_id = {s["id"]: s for s in api.get("/v1/state").json()["sessions"]}
    assert by_id[cpu_id]["phase"] == "stopped" and by_id[cpu_id]["release_confirmed"] is True
    assert by_id[gpu_id]["phase"] == "running"
    # Dismissing finished CPU card removes it while active GPU card cannot be dismissed
    assert api.delete(f"/v1/sessions/{gpu_id}").status_code == 409
    assert api.delete(f"/v1/sessions/{cpu_id}").status_code == 200
    assert len(api.get("/v1/state").json()["sessions"]) == 1


def test_optional_download_filename_defaults():
    from comfy_backend.schema import Download
    from comfy_backend.transfer import TransferError, model_filename, source_spec

    auto = Download(source="civitai", target="loras", version_id=42).model_dump()
    assert source_spec(auto).endswith("/model-versions/42")
    assert model_filename(auto, "model XL.SAFETENSORS") == "model XL.safetensors"
    assert (
        model_filename({**auto, "filename": "自定义", "file_format": "safetensors"})
        == "自定义.safetensors"
    )
    assert model_filename({**auto, "file_format": "gguf"}) == "model-42.gguf"
    assert model_filename({**auto, "filename": "my.v2"}, "original.gguf") == "my.v2.gguf"
    with pytest.raises(TransferError, match="does not match"):
        source_spec({**auto, "filename": "custom.gguf", "file_format": "pt"})
    with pytest.raises(TransferError, match="determine"):
        model_filename(auto)


def test_invalid_paths_keys_and_preflight_cannot_start(setup):
    ctl, api = setup
    assert api.get("/v1/ping", headers={"Authorization": "Bearer bad"}).status_code == 401
    assert (
        api.get("/v1/openapi.json").json()["components"]["securitySchemes"]["HTTPBearer"]["scheme"]
        == "bearer"
    )
    bad = api.put(
        "/v1/mappings", json={"folders": {"loras": {"folder_id": "valid00001", "relative": "../secret"}}}
    )
    assert bad.status_code == 422 and "../secret" not in bad.text
    bad = api.put("/v1/secrets", json={"pass": "must-not-echo"})
    assert bad.status_code == 422 and "must-not-echo" not in bad.text
    assert (
        api.post("/v1/session/start", json={"gpu": "G4", "preflight_id": str(uuid4())}).status_code
        == 409
    )
    assert api.put("/v1/mappings", json=BINDINGS).status_code == 200
    first = api.post("/v1/preflight").json()["id"]
    assert api.put("/v1/mappings", json=BINDINGS).status_code == 200
    assert api.post("/v1/session/start", json={"gpu": "G4", "preflight_id": first}).status_code == 409
    check = api.post("/v1/preflight").json()
    ctl.drive.fail = True
    assert (
        api.post("/v1/session/start", json={"gpu": "G4", "preflight_id": check["id"]}).status_code == 202
    )
    wait_for_launch(ctl)
    assert ctl.public()["detail"] == "preflight_failed"
    assert not ctl.colab.requests


def test_no_units_no_allocation_and_uncertain_request_reconciles(setup):
    ctl, api = setup
    api.put("/v1/mappings", json=BINDINGS)
    ctl.colab.balance = 0
    check = ctl.preflight()
    ctl.start(Start(gpu="H100", preflight_id=check["id"]))
    wait_for_launch(ctl)
    assert ctl.public()["detail"] == "compute_units_required"
    assert not ctl.colab.requests
    ctl.colab.balance = 1
    ctl.colab.lose_response = True
    ctl.start(Start(gpu="L4", preflight_id=ctl.preflight()["id"]))
    wait_for_launch(ctl)
    assert ctl.public()["phase"] == "release_pending"
    ctl.tick()
    assert ctl.public()["release_confirmed"]
    assert ctl.colab.released == ["owned"] and len(ctl.colab.requests) == 1


def test_chunked_request_is_bounded_and_body_is_not_echoed(setup):
    _, api = setup
    chunks = iter((b"a" * 70_000, b"b" * 70_000))
    response = api.put("/v1/secrets", content=chunks, headers={"Content-Type": "application/json"})
    assert response.status_code == 413
    assert response.json()["code"] == "body_too_large"


def test_broker_refresh_lease_revoke_and_no_admin_paths(setup):
    ctl, _ = setup
    app = TestClient(broker_app(ctl.store, ctl.google))
    ctl.store.put("lease.json", {"token": "runtime-test-lease", "until": time.time() + 100})
    assert app.get("/v1/state").status_code == 404
    assert app.post("/token", json={}).json()["error"] == "invalid_request"
    assert (
        app.post(
            "/token", data={"grant_type": "authorization_code", "refresh_token": "runtime-test-lease"}
        ).status_code
        == 400
    )
    assert (
        app.post("/token", data={"grant_type": "refresh_token", "refresh_token": "wrong"}).json()[
            "error"
        ]
        == "invalid_grant"
    )
    data = {"grant_type": "refresh_token", "refresh_token": "runtime-test-lease"}
    r = app.post("/token", data=data, auth=("xicolab-worker", "broker"))
    assert r.json() == {"access_token": "short-drive-token", "token_type": "Bearer", "expires_in": 3500}
    assert r.headers["cache-control"] == "no-store"
    ctl.store.remove("lease.json")
    assert app.post("/token", data=data).status_code == 400


def test_two_grants_have_pkce_and_are_never_mixed(setup, monkeypatch):
    ctl, _ = setup
    google = Google(ctl.store)
    google.callback_url = "http://127.0.0.1:8767/google/callback"
    google.clients = {
        n: OAuthClient(client_id=n, client_secret=f"{n}-test-only") for n in ("drive", "colab")
    }
    monkeypatch.setattr(
        google,
        "_code",
        lambda name, _: {
            "email": name + "@example.test",
            "access": name + "-short",
            "refresh": name + "-long",
            "expires": time.time() + 3000,
        },
    )
    login_id, drive_url = google.begin()
    params = parse_qs(urlsplit(drive_url).query)
    assert params["code_challenge_method"] == ["S256"]
    assert DRIVE_SCOPE in params["scope"][0] and "colaboratory" not in params["scope"][0]
    with pytest.raises(Problem):
        google.drive_callback("wrong-state", "some-code")
    google.drive_callback(params["state"][0], "some-code")
    progress = google.progress(login_id)
    assert progress["step"] == "colab"
    second = parse_qs(urlsplit(progress["url"]).query)
    assert set(second["scope"][0].split()) == COLAB_SCOPES
    assert second["code_challenge"] != params["code_challenge"]
    assert google.complete(login_id, "second-code")["colab"] == "colab@example.test"
    assert google.access("drive")[0] == "drive-short"
    assert google.access("colab")[0] == "colab-short"
    with pytest.raises(Problem):
        google.progress(login_id)


def test_drive_resolves_exact_folder_ids_nested_models_and_bundle(monkeypatch):
    drv = Drive(Accounts())
    folder = {
        "id": "parent0001",
        "name": "Root",
        "mimeType": FOLDER,
        "capabilities": {"canListChildren": True, "canAddChildren": True},
    }
    file = {"id": "file00001", "mimeType": "application/octet-stream"}
    mapping = Mappings(
        folders={
            k: Binding(folder_id="parent0001", relative="nested" if k == "loras" else "")
            for k in ("logs", "loras", "bundle")
        },
        bundle_sha256="a" * 64,
        requirements_sha256="b" * 64,
        required_models={"loras": ["example.safetensors"]},
    )
    monkeypatch.setattr(drv, "_get", lambda _: folder)

    def child(parent, name, expected_folder):
        if expected_folder:
            return {**folder, "id": "nested0001", "name": name}
        if name == "example.safetensors":
            assert parent == "nested0001"
        return {
            **file,
            "name": name,
            **(
                {"sha256Checksum": "a" * 64}
                if name == BUNDLE
                else {"sha256Checksum": "b" * 64}
                if name == REQUIREMENTS
                else {}
            ),
        }

    monkeypatch.setattr(drv, "_child", child)
    checked = drv.check(mapping)
    assert checked["ok"] and checked["folders"]["loras"]["id"] == "nested0001"
    changed = mapping.model_copy(update={"requirements_sha256": "c" * 64})
    assert "SHA-256 mismatch" in drv.check(changed)["errors"]["bundle"]


def test_drive_refuses_name_ambiguity_and_shortcuts(monkeypatch):
    drv = Drive(Accounts())
    monkeypatch.setattr(drv, "_list", lambda *a, **kw: {"files": [{"id": "one"}, {"id": "two"}]})
    with pytest.raises(Problem, match="Multiple"):
        drv._child("id", "someone's files", True)
    monkeypatch.setattr(
        drv, "_list", lambda *a, **kw: {"files": [{"mimeType": "application/vnd.google-apps.shortcut"}]}
    )
    with pytest.raises(Problem, match="regular binary"):
        drv._child("id", "shortcut.bin", False)


def test_store_put_overwrite_and_events_malformed_and_rotation(tmp_path, monkeypatch):
    st = Store(tmp_path / "state")
    # Repeated overwrites must succeed atomically on Windows and POSIX
    st.put("config.json", {"v": 1})
    st.put("config.json", {"v": 2})
    assert st.get("config.json") == {"v": 2}

    # Malformed JSON lines in events.jsonl are skipped cleanly
    events_file = st.path / "events.jsonl"
    events_file.write_text(
        '{"event":"a"}\n{corrupt-json\n\n{"event":"b"}\nnot-json\n{"event":"c"}\n',
        encoding="utf-8",
    )
    assert [e["event"] for e in st.events(2)] == ["b", "c"]
    assert [e["event"] for e in st.events(10)] == ["a", "b", "c"]

    # Atomic rotation when events.jsonl exceeds cap
    monkeypatch.setattr(store_mod, "EVENTS_MAX_BYTES", 200)
    monkeypatch.setattr(store_mod, "EVENTS_RETAIN_LINES", 5)
    for i in range(15):
        st.event("sid", f"ev-{i}", payload="x" * 30)
    lines = events_file.read_text(encoding="utf-8").splitlines()
    assert len(lines) <= 5
    assert st.events(5)[-1]["event"] == "ev-14"


def test_unhandled_exception_is_logged_and_sanitized(setup, monkeypatch, caplog):
    ctl, _ = setup
    monkeypatch.setattr(ctl, "mappings", lambda *a, **kw: (_ for _ in ()).throw(RuntimeError("secret-db-err")))
    api = TestClient(create_api(ctl, TOKEN), headers=HEADERS, raise_server_exceptions=False)
    with caplog.at_level(logging.ERROR, logger="xicolab.api"):
        resp = api.get("/v1/mappings")
    assert resp.status_code == 500
    assert resp.json()["code"] == "internal_error"
    assert resp.headers["cache-control"] == "no-store"
    assert resp.headers["x-content-type-options"] == "nosniff"
    assert "secret-db-err" not in resp.text
    assert any(rec.name == "xicolab.api" and "Unhandled error" in rec.getMessage() for rec in caplog.records)


def test_google_oauth_does_not_hold_store_lock_during_http(tmp_path, monkeypatch):
    store = Store(tmp_path / "state")
    google = Google(store)
    google.clients = {"drive": OAuthClient(client_id="cid", client_secret="sec")}
    store.put(
        "grants.json",
        {
            "drive": {
                "email": "u@example.test",
                "access": "old-tok",
                "refresh": "ref-tok",
                "expires": time.time() - 10,
            }
        },
    )
    entered = threading.Event()
    release = threading.Event()

    def slow_exchange(name, data):
        entered.set()
        assert release.wait(timeout=3)
        return {"access_token": "new-tok", "expires_in": 3600}

    monkeypatch.setattr(google, "_exchange", slow_exchange)
    result = {}

    def refresh_worker():
        result["val"] = google.access("drive")

    t = threading.Thread(target=refresh_worker)
    t.start()
    assert entered.wait(timeout=2)
    # store.lock must be free while _exchange blocks on HTTP
    acquired = store.lock.acquire(blocking=False)
    try:
        assert acquired is True
    finally:
        if acquired:
            store.lock.release()
    release.set()
    t.join(timeout=3)
    assert result["val"][0] == "new-tok"


def test_drive_multipart_boundaries_are_random(monkeypatch):
    drv = Drive(Accounts())
    boundaries = []
    monkeypatch.setattr(drv, "_match", lambda *a, **kw: None)

    def fake_call(method, url, **kw):
        ctype = kw.get("headers", {}).get("Content-Type", "")
        boundaries.append(ctype)
        return {"id": "f1", "name": "demo.json"}

    monkeypatch.setattr(drv, "_call", fake_call)
    drv.upload_file("folder1", "demo.json", b'{"a":1}')
    drv.upload_file("folder1", "demo.json", b'{"a":1}')
    assert len(boundaries) == 2
    assert boundaries[0] != boundaries[1]
    assert all("boundary=xicolab_upload_" in b for b in boundaries)


def test_tick_runs_multiple_active_sessions_concurrently(setup, monkeypatch):
    ctl, api = setup
    api.put("/v1/mappings", json=BINDINGS).raise_for_status()
    r1 = api.post("/v1/session/start", json={"gpu": "CPU"})
    r2 = api.post("/v1/session/start", json={"gpu": "L4"})
    assert r1.status_code == 202 and r2.status_code == 202
    wait_for_launch(ctl)

    barrier = threading.Barrier(2, timeout=2.0)
    ticked = []

    def parallel_tick(sid):
        barrier.wait()
        ticked.append(sid)

    monkeypatch.setattr(ctl, "_tick_session", parallel_tick)
    ctl.tick()
    assert set(ticked) == {r1.json()["id"], r2.json()["id"]}


def test_loop_only_spawns_archive_flush_when_outbox_non_empty(setup, monkeypatch):
    ctl, _ = setup
    flushed = []
    monkeypatch.setattr(ctl, "tick", lambda: None)
    monkeypatch.setattr(ctl, "flush_archives", lambda: flushed.append(True))

    calls = [0]

    def fake_wait(_interval):
        calls[0] += 1
        if calls[0] == 1:
            ctl.store.put("outbox.json", {"k": {"folder": "f", "row": {}, "drive_email": "a"}})
        else:
            ctl.quit.set()
        return ctl.quit.is_set()

    monkeypatch.setattr(ctl.quit, "wait", fake_wait)
    ctl._loop()
    # Allow daemon flush thread spawned on second iteration to finish
    deadline = time.time() + 2.0
    while not flushed and time.time() < deadline:
        time.sleep(0.01)
    assert len(flushed) == 1


def test_google_drive_callback_never_exposes_transient_failed_during_exchange(tmp_path, monkeypatch):
    store = Store(tmp_path / "state")
    google = Google(store)
    google.callback_url = "http://127.0.0.1:8765/google/callback"
    google.clients = {
        "drive": OAuthClient(client_id="drive-cid", client_secret="drive-sec"),
        "colab": OAuthClient(client_id="colab-cid", client_secret="colab-sec"),
    }
    login_id, _ = google.begin()
    state = google.flow["state"]

    entered = threading.Event()
    release = threading.Event()

    def slow_code(name, code):
        assert name == "drive" and code == "auth-code-1" and google._active_verifier
        entered.set()
        assert release.wait(timeout=3)
        return {
            "email": "u@example.test",
            "scopes": ["openid"],
            "access": "drive-tok",
            "refresh": "drive-ref",
            "expires": time.time() + 3600,
        }

    monkeypatch.setattr(google, "_code", slow_code)
    err = []

    def run_cb():
        try:
            google.drive_callback(state, "auth-code-1")
        except Exception as exc:
            err.append(exc)

    t = threading.Thread(target=run_cb)
    t.start()
    assert entered.wait(timeout=2)
    # Polling progress while token exchange is in flight must stay on "drive", never "failed"
    assert google.progress(login_id)["step"] == "drive"
    release.set()
    t.join(timeout=3)
    assert not err
    prog = google.progress(login_id)
    assert prog["step"] == "colab" and prog["url"]


def test_manual_drive_callback_endpoint_parses_full_url_and_guards_errors(tmp_path, monkeypatch):
    store = Store(tmp_path / "state")
    google = Google(store)
    google.callback_url = "http://127.0.0.1:8767/google/callback"
    google.clients = {
        "drive": OAuthClient(client_id="drive-cid", client_secret="drive-sec"),
        "colab": OAuthClient(client_id="colab-cid", client_secret="colab-sec"),
    }

    def fake_code(name, code):
        assert name == "drive" and code == "4/0A-sample-auth-code"
        return {
            "email": "drive@example.test",
            "scopes": ["openid"],
            "access": "drive-tok",
            "refresh": "drive-ref",
            "expires": time.time() + 3600,
        }

    monkeypatch.setattr(google, "_code", fake_code)
    ctl = Controller(store, google, StubDrive(), StubColab(), StubBroker())
    api = TestClient(create_api(ctl, TOKEN))

    # Start login flow
    started = api.post("/v1/google/login", headers=HEADERS)
    assert started.status_code == 201
    login_id = started.json()["id"]
    state = google.flow["state"]

    # Unauthenticated request must be rejected
    assert (
        api.post(
            f"/v1/google/login/{login_id}/drive-callback",
            json={"callback_url": f"http://127.0.0.1:8767/google/callback?state={state}&code=abc"},
        ).status_code
        == 401
    )

    # Missing code/state -> 422 oauth_invalid_callback (does not break flow)
    bad_fmt = api.post(
        f"/v1/google/login/{login_id}/drive-callback",
        headers=HEADERS,
        json={"callback_url": "http://127.0.0.1:8767/google/callback?foo=bar"},
    )
    assert bad_fmt.status_code == 422 and bad_fmt.json()["code"] == "oauth_invalid_callback"

    # Wrong state -> 400 oauth_invalid_state (does not break flow)
    wrong_state = api.post(
        f"/v1/google/login/{login_id}/drive-callback",
        headers=HEADERS,
        json={"callback_url": f"http://127.0.0.1:8767/google/callback?state={'z' * 32}&code=abc"},
    )
    assert wrong_state.status_code == 400 and wrong_state.json()["code"] == "oauth_invalid_state"

    # Full browser URL pasted from 127.0.0.1:8767 -> transitions to step=colab
    ok = api.post(
        f"/v1/google/login/{login_id}/drive-callback",
        headers=HEADERS,
        json={
            "callback_url": (
                f"http://127.0.0.1:8767/google/callback?state={state}"
                "&code=4%2F0A-sample-auth-code&scope=email%20openid"
            )
        },
    )
    assert ok.status_code == 200
    body = ok.json()
    assert body["step"] == "colab" and body["url"].startswith("https://accounts.google.com/")

    # Submitting again once already on colab step is safely idempotent
    ok2 = api.post(
        f"/v1/google/login/{login_id}/drive-callback",
        headers=HEADERS,
        json={"callback_url": f"state={state}&code=ignored"},
    )
    assert ok2.status_code == 200 and ok2.json()["step"] == "colab"


def test_controller_provisions_quick_tunnel_for_booting_worker_and_preserves_fail_progress(
    setup, monkeypatch
):
    ctl, _ = setup
    sid = "11111111-2222-3333-4444-555555555555"
    ctl._save_sessions(
        {
            sid: {
                "id": sid,
                "phase": "booting",
                "detail": "starting_and_verifying_comfyui",
                "progress": 70,
                "gpu": "T4",
                "mode": "comfyui",
                "endpoint": "ep-1",
                "password": "pw",
                "booted_at": time.time(),
                "max_runtime_minutes": 120,
                "idle_minutes": 30,
                "folders": {},
                "at": time.time(),
            }
        }
    )

    uploaded = []
    monkeypatch.setattr(
        ctl.colab, "upload", lambda ep, name, data: uploaded.append((ep, name, data)), raising=False
    )
    monkeypatch.setattr(ctl.quit, "wait", lambda _s: False)

    calls = [0]
    good_payload = {
        "success": True,
        "result": {
            "id": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            "name": "qt-ctl",
            "hostname": "ctl-assisted-demo.trycloudflare.com",
            "account_tag": "00000000000000000000000000000000",
            "secret": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        },
        "errors": [],
    }

    class FakeResp:
        def __init__(self, code, payload):
            self.status_code = code
            self.content = json.dumps(payload).encode()

    class FakeSession:
        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def post(self, *args, **kwargs):
            calls[0] += 1
            if calls[0] == 1:
                return FakeResp(429, {"success": False, "errors": [{"code": 10000}]})
            return FakeResp(200, good_payload)

    monkeypatch.setattr("comfy_backend.controller.requests.Session", FakeSession)
    ctl.tunnel_provisions[sid] = 1
    ctl._provision_quick_tunnel_for_worker(sid, "assignment-1", 1)
    assert calls[0] == 2
    assert len(uploaded) == 1
    assert uploaded[0][1] == f"xicolab-{sid.replace('-', '')}-tunnel.json"
    assert json.loads(uploaded[0][2])["result"]["hostname"] == "ctl-assisted-demo.trycloudflare.com"

    # Worker failure must preserve final progress/events rather than staying stuck on earlier poll
    current = ctl._get_session(sid)
    ctl._worker_status(
        sid,
        current,
        {
            "state": "failed",
            "detail": "startup_failed",
            "progress": 88,
            "events": [{"event": "checking_authenticated_tunnel", "at": 100}],
            "error": "Cloudflare did not establish the public tunnel (rate limited (HTTP 429)).",
            "updated_at": time.time(),
        },
    )
    updated = ctl._get_session(sid)
    assert updated["phase"] == "release_pending"
    assert updated["detail"] == "worker_failed"
    assert updated["progress"] == 88
    assert updated["events"][-1]["event"] == "checking_authenticated_tunnel"
