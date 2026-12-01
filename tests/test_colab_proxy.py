from types import SimpleNamespace

import pytest
import requests

from comfy_backend import colab as colab_mod
from comfy_backend.broker import BrokerLink
from comfy_backend.colab import Colab, ColabKeepalive, TimedSession
from comfy_backend.schema import Problem


@pytest.mark.parametrize(
    "url",
    [
        "https://8080-gpu-l4-example.asia-southeast1.prod.r.colab.dev",
        "https://colab.research.google.com/tun/m/runtime",
    ],
)
def test_runtime_proxy_accepts_google_owned_https_origin(url):
    runtime = SimpleNamespace(runtime_proxy_info=SimpleNamespace(url=url))
    assert Colab._url(runtime, "status.json") == url + "/api/contents/content/status.json"


@pytest.mark.parametrize(
    "url",
    [
        "https://8080-gpu-l4-example.asia-southeast1.prod.r.colab.dev.example.org",
        "https://random.colab.dev",
        "http://8080-gpu-l4-example.asia-southeast1.prod.r.colab.dev",
        "https://8080-gpu-l4-example.asia-southeast1.prod.r.colab.dev:444",
        "https://user@8080-gpu-l4-example.asia-southeast1.prod.r.colab.dev",
    ],
)
def test_runtime_proxy_rejects_unexpected_origins(url):
    runtime = SimpleNamespace(runtime_proxy_info=SimpleNamespace(url=url))
    with pytest.raises(Problem) as error:
        Colab._url(runtime, "status.json")
    assert error.value.code == "colab_proxy"


def test_only_gpu_allocate_post_uses_long_timeout(monkeypatch):
    calls = []
    monkeypatch.setattr(
        requests.Session, "request", lambda self, method, url, **kw: calls.append(kw["timeout"])
    )
    session = TimedSession()
    root = "https://colab.research.google.com/tun/m/"
    session.request("POST", root + "assign?variant=GPU&accelerator=L4")
    session.request("GET", root + "assign")
    session.request("POST", root + "unassign/123")
    assert calls == [(7, 210), (7, 30), (7, 30)]


def test_fixed_broker_uses_exact_https_path(tmp_path, monkeypatch):
    seen = []

    def probe(url):
        seen.append(url)
        return True

    monkeypatch.setattr(BrokerLink, "_probe", staticmethod(probe))
    link = BrokerLink(tmp_path, 8766, "https://example.net/xi-broker/")
    assert link.ensure() == "https://example.net/xi-broker"
    assert seen == ["http://127.0.0.1:8766", "https://example.net/xi-broker"]
    for invalid in (
        "http://example.net/path",
        "https://example.net/../cc",
        "https://example.net/path?next=1",
        "https://x@example.net",
    ):
        with pytest.raises(ValueError):
            BrokerLink(tmp_path, 8766, invalid)


def test_colab_client_closes_timed_session(monkeypatch):
    sessions = []

    class TrackingSession(TimedSession):
        def __init__(self):
            super().__init__()
            self.closed = False
            sessions.append(self)

        def close(self):
            self.closed = True
            super().close()

    class FakeClient:
        colab_domain = "https://colab.research.google.com"

        def __init__(self, domain, session):
            self.session = session

        def get_consumption_user_info(self):
            return SimpleNamespace(
                paid_compute_units_balance=5, consumption_rate_hourly=1.0, assignments_count=1
            )

        def list_assignments(self):
            return [SimpleNamespace(endpoint="ep-1")]

        def _issue_request(self, url, method="GET", headers=None):
            return None

    monkeypatch.setattr(colab_mod, "TimedSession", TrackingSession)
    monkeypatch.setattr(colab_mod, "Client", FakeClient)

    google = SimpleNamespace(access=lambda svc: ("tok", 3600))
    c = Colab(google)
    assert c.usage()["balance"] == 5
    assert c.lookup("ep-1").endpoint == "ep-1"
    ColabKeepalive(c)._touch_tunnel_keepalive("ep-1")
    assert len(sessions) == 3
    assert all(s.closed for s in sessions)
