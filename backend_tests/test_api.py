import time
from types import SimpleNamespace
from urllib.parse import parse_qs, urlsplit
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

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
        self.status = None
        self.lose_response = False
        self.allocated = False

    def usage(self):
        return {
            "balance": self.balance,
            "units_per_hour": 1.5,
            "active_assignments": 1,
            "source": "colab_account",
        }

    def allocate(self, session_id, gpu, high_memory):
        self.requests.append((session_id, gpu, high_memory))
        self.allocated = True
        if self.lose_response:
            raise TimeoutError
        return SimpleNamespace(endpoint="owned")

    def bootstrap(self, assignment, config):
        assert assignment.endpoint == "owned"
        self.boot = config

    def lookup(self, endpoint):
        assert endpoint == "owned"
        return SimpleNamespace(endpoint=endpoint) if self.allocated else None

    def remote_json(self, assignment, filename):
        assert assignment.endpoint == "owned"
        assert filename.startswith("easycolab-")
        return self.status

    def release(self, endpoint):
        assert endpoint == "owned"
        self.allocated = False
        self.released.append(endpoint)

    def reconcile(self, session_id, gpu, high_memory):
        assert (session_id, gpu, high_memory) == self.requests[-1]
        return "owned" if self.allocated else None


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
    assert caps["gpu_choices"] == ["T4", "L4", "G4", "A100", "H100"]
    assert caps["download_filename_defaults"] is True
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
        "username": "easycolab",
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
    assert ctl.store.get("lease.json") is None
    while ctl.store.get("outbox.json"):
        ctl.flush_archives()
    assert api.get("/v1/archives/" + feedback["id"]).json()["state"] == "saved_to_drive"
    row = next(r for _, r in ctl.drive.archived if r["event"] == "feedback")
    assert row["text"] == "model done [redacted]"
    assert "workbench_url" not in row["session"]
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
    assert "before the workbench was ready" in ctl.public()["error"]
    assert ctl.store.get("lease.json") is None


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
    r = app.post("/token", data=data, auth=("easycolab-worker", "broker"))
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
