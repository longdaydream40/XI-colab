from fastapi.testclient import TestClient
from test_api import TOKEN, Accounts, StubBroker, StubColab, StubDrive

from comfy_backend.__main__ import is_private_http_host
from comfy_backend.api import create_api
from comfy_backend.broker import broker_app
from comfy_backend.controller import Controller
from comfy_backend.store import Store


def test_private_http_host_policy():
    for allowed in (
        "127.0.0.1",
        "localhost",
        "::1",
        "100.64.0.1",
        "100.100.10.20",
        "100.127.255.254",
        "10.0.0.5",
        "172.16.0.10",
        "172.31.255.1",
        "192.168.1.50",
    ):
        assert is_private_http_host(allowed), allowed
    for rejected in (
        "0.0.0.0",
        "100.63.255.255",
        "100.128.0.1",
        "172.15.0.1",
        "172.32.0.1",
        "169.254.169.254",
        "203.0.113.10",
        "example.com",
    ):
        assert not is_private_http_host(rejected), rejected


def test_web_ui_served_same_origin_with_strict_security_headers(tmp_path):
    ctl = Controller(Store(tmp_path / "state"), Accounts(), StubDrive(), StubColab(), StubBroker())
    api = TestClient(create_api(ctl, TOKEN))

    index = api.get("/")
    assert index.status_code == 200
    assert index.headers["content-type"].startswith("text/html")
    assert "default-src 'self'" in index.headers["content-security-policy"]
    assert "frame-src https://*.trycloudflare.com" in index.headers["content-security-policy"]
    assert "unsafe-inline" not in index.headers["content-security-policy"]
    assert "frame-ancestors 'none'" in index.headers["content-security-policy"]
    assert index.headers["x-frame-options"] == "DENY"
    assert index.headers["cache-control"] == "no-store"
    assert "access-control-allow-origin" not in index.headers
    assert "/web/styles.css" in index.text and "/web/app.js" in index.text
    assert "/assets/xicolab.png" in index.text
    assert "http://127.0.0.1:8765" in index.text
    assert "plugin-url-input" in index.text and "tab-plugins" in index.text

    css = api.get("/web/styles.css")
    assert css.status_code == 200
    assert css.headers["content-type"].startswith("text/css")
    assert "autumn-techo" in css.text
    assert "obsidian-luxe" in css.text and "peach-souffle" in css.text

    sticker = api.get("/assets/techo/kitten_peek.png")
    assert sticker.status_code == 200
    assert sticker.headers["content-type"].startswith("image/png")
    assert api.get("/assets/techo/xicolab_techo.png").status_code == 200
    assert api.get("/assets/techo/nonexistent.png").status_code == 404
    assert api.get("/assets/techo/..%2Fbrand%2Fxicolab.png").status_code == 404

    js = api.get("/web/app.js")
    assert js.status_code == 200
    assert "javascript" in js.headers["content-type"]
    assert "/v1/state" in js.text and "/workbench" in js.text
    assert "/v1/plugins/inspect" in js.text and "/v1/plugins/install" in js.text

    # Disallow arbitrary files or path traversal
    assert api.get("/web/index.html").status_code == 404
    assert api.get("/web/nonexistent.js").status_code == 404
    assert api.get("/web/..%2Fapi.py").status_code == 404

    # Static shell never weakens /v1/* auth or exposes broker routes
    assert api.get("/v1/state").status_code == 401
    broker = TestClient(broker_app(ctl.store, ctl.google))
    assert broker.get("/").status_code == 404
    assert broker.get("/web/app.js").status_code == 404


def test_static_assets_cache_headers_and_gzip_compression(tmp_path):
    ctl = Controller(Store(tmp_path / "state"), Accounts(), StubDrive(), StubColab(), StubBroker())
    api = TestClient(create_api(ctl, TOKEN))
    gzip_hdrs = {"Accept-Encoding": "gzip"}

    index = api.get("/", headers=gzip_hdrs)
    assert index.status_code == 200
    assert index.headers["cache-control"] == "no-store"
    assert index.headers.get("content-encoding") == "gzip"

    css = api.get("/web/styles.css", headers=gzip_hdrs)
    assert css.status_code == 200
    assert css.headers["cache-control"] == "public, no-cache"
    assert css.headers.get("content-encoding") == "gzip"

    js = api.get("/web/app.js", headers=gzip_hdrs)
    assert js.status_code == 200
    assert js.headers["cache-control"] == "public, no-cache"
    assert js.headers.get("content-encoding") == "gzip"

    icon = api.get("/assets/xicolab.png", headers=gzip_hdrs)
    assert icon.status_code == 200
    assert icon.headers["cache-control"] == "public, max-age=3600"
    assert "content-encoding" not in icon.headers

    sticker = api.get("/assets/techo/kitten_peek.png", headers=gzip_hdrs)
    assert sticker.status_code == 200
    assert sticker.headers["cache-control"] == "public, max-age=3600"
    assert "content-encoding" not in sticker.headers

    ping = api.get("/v1/ping", headers={"Authorization": f"Bearer {TOKEN}", **gzip_hdrs})
    assert ping.status_code == 200
    assert ping.headers["cache-control"] == "no-store"
    assert "content-encoding" not in ping.headers

    cb = api.get("/google/callback?state=invalid")
    assert cb.headers["cache-control"] == "no-store"


def test_web_ui_includes_manual_drive_callback_input(tmp_path):
    ctl = Controller(Store(tmp_path / "state"), Accounts(), StubDrive(), StubColab(), StubBroker())
    api = TestClient(create_api(ctl, TOKEN))
    html = api.get("/").text
    js = api.get("/web/app.js").text
    assert 'id="oauth-drive-callback-wrap"' in html
    assert 'id="input-oauth-callback-url"' in html
    assert 'id="btn-oauth-drive-callback"' in html
    assert "/drive-callback" in js
    assert "oauth_invalid_callback" in js
