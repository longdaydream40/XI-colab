import json
from unittest.mock import Mock

import pytest
import requests

from comfy_backend import drive
from comfy_backend.schema import Binding, Mappings, Problem


def response(status, value=None, retry_after=None):
    reply = requests.Response()
    reply.status_code = status
    reply._content = json.dumps(value or {}).encode()
    reply._content_consumed = True
    if retry_after is not None:
        reply.headers["Retry-After"] = retry_after
    return reply


@pytest.fixture
def client(monkeypatch):
    google = Mock()
    google.access.return_value = ("fake-drive-token", 3000)
    direct = Mock()
    pause = Mock()
    monkeypatch.setattr(drive.requests, "request", direct)
    monkeypatch.setattr(drive.time, "sleep", pause)
    return drive.Drive(google), direct, pause


def test_preflight_reuses_one_session_and_recovers_from_read_timeout(client, monkeypatch):
    drv, direct, pause = client
    folder = {
        "id": "testroot123",
        "name": "root",
        "mimeType": drive.FOLDER,
        "capabilities": {"canListChildren": True, "canAddChildren": True},
    }
    logs = {**folder, "id": "testlogs123", "name": "logs"}
    session = requests.Session()
    session.request = Mock(
        side_effect=[requests.ReadTimeout(), response(200, folder), response(200, {"files": [logs]})]
    )
    session.close = Mock()
    factory = Mock(return_value=session)
    monkeypatch.setattr(drive.requests, "Session", factory)
    config = Mappings(folders={"logs": Binding(folder_id=folder["id"], relative="logs")})
    check = drv.check(config)
    assert check["ok"] and check["folders"]["logs"]["id"] == logs["id"]
    assert session.request.call_count == 3
    assert session.request.call_args_list[0] == session.request.call_args_list[1]
    assert session.request.call_args.kwargs["allow_redirects"] is False
    pause.assert_called_once_with(0.25)
    factory.assert_called_once_with()
    session.close.assert_called_once_with()
    direct.assert_not_called()
    direct.return_value = response(200, folder)
    drv._get(folder["id"])
    direct.assert_called_once()


def test_read_retries_two_transient_errors_and_honors_short_retry_after(client):
    drv, direct, pause = client
    direct.side_effect = [response(429, retry_after="2"), response(503), response(200, {"id": "ok"})]
    assert drv._call("GET", drive.DRIVE_FILES) == {"id": "ok"}
    assert direct.call_count == 3
    assert [call.args[0] for call in pause.call_args_list] == [2, 0.5]


@pytest.mark.parametrize(
    ("status", "code", "retry_after"),
    [
        (401, "drive_denied", None),
        (403, "drive_denied", None),
        (404, "drive_missing", None),
        (429, "drive_unavailable", "60"),
        (503, "drive_unavailable", "Wed, 21 Oct 2015 07:28:00 GMT"),
    ],
)
def test_permanent_errors_or_long_retry_after_do_not_retry(client, status, code, retry_after):
    drv, direct, pause = client
    direct.return_value = response(status, retry_after=retry_after)
    with pytest.raises(Problem) as error:
        drv._call("GET", drive.DRIVE_FILES)
    assert error.value.code == code
    direct.assert_called_once()
    pause.assert_not_called()


@pytest.mark.parametrize("failure", [requests.ReadTimeout(), response(503)])
def test_writes_are_never_retried(client, failure):
    drv, direct, pause = client
    direct.side_effect = [failure]
    with pytest.raises(Problem, match="usable response"):
        drv._call("POST", drive.DRIVE_FILES, json={"name": "logs"})
    direct.assert_called_once()
    pause.assert_not_called()


def test_persistent_get_failure_is_bounded(client):
    drv, direct, pause = client
    direct.side_effect = requests.ConnectionError("test only")
    with pytest.raises(Problem) as error:
        drv._call("GET", drive.DRIVE_FILES)
    assert error.value.code == "drive_unavailable"
    assert direct.call_count == 3 and pause.call_count == 2
