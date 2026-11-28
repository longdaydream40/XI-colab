import argparse
import getpass
import ipaddress
import logging
import os
import re
import secrets
import threading
from pathlib import Path
from urllib.parse import urlsplit

import uvicorn

from .api import create_api
from .broker import BrokerLink, ColabBroker, broker_app
from .colab import Colab
from .controller import Controller
from .drive import Drive
from .google import Google
from .store import Store

try:
    import fcntl
except ImportError:  # pragma: no cover - Windows fallback
    fcntl = None

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8765
_PRIVATE_HTTP_NETWORKS = (
    ipaddress.IPv4Network("127.0.0.0/8"),
    ipaddress.IPv4Network("100.64.0.0/10"),  # Tailscale CGNAT
    ipaddress.IPv4Network("10.0.0.0/8"),
    ipaddress.IPv4Network("172.16.0.0/12"),
    ipaddress.IPv4Network("192.168.0.0/16"),
)


def is_private_http_host(host: str) -> bool:
    normalized = host.strip().lower().strip("[]")
    if normalized == "localhost":
        return True
    try:
        addr = ipaddress.ip_address(normalized)
    except ValueError:
        return False
    if addr.is_loopback:
        return True
    return isinstance(addr, ipaddress.IPv4Address) and any(
        addr in net for net in _PRIVATE_HTTP_NETWORKS
    )


def paths():
    state = Path(os.environ.get("XDG_STATE_HOME", Path.home() / ".local/state"))
    return state / "xicolab-comfy"


def main():
    os.umask(0o077)
    cli = argparse.ArgumentParser(description="XIcolab ComfyUI control server")
    cli.add_argument("command", choices=("serve", "pair"))
    cli.add_argument("--state", type=Path, default=paths())
    cli.add_argument("--host", default=DEFAULT_HOST)
    cli.add_argument("--port", type=int, default=DEFAULT_PORT)
    cli.add_argument("--broker-port", type=int, default=8766)
    cli.add_argument("--broker-public-url", default=os.getenv("XICOLAB_BROKER_URL", ""))
    cli.add_argument("--cloudflared", default=os.getenv("XICOLAB_CLOUDFLARED", ""))
    cli.add_argument(
        "--drive-oauth-config", type=Path, default=os.getenv("XICOLAB_DRIVE_OAUTH_CONFIG")
    )
    cli.add_argument("--google-callback", default=os.getenv("XICOLAB_GOOGLE_CALLBACK", ""))
    cli.add_argument("--tls-cert", default=os.getenv("XICOLAB_TLS_CERT"))
    cli.add_argument("--tls-key", default=os.getenv("XICOLAB_TLS_KEY"))
    cli.add_argument(
        "--dev-mode",
        action="store_true",
        default=os.getenv("XICOLAB_DEV_MODE", "").lower() in ("1", "true", "yes"),
        help="Allow controlled ComfyUI core source file syncing on running GPU instances.",
    )
    args = cli.parse_args()
    if not is_private_http_host(args.host) and not (args.tls_cert and args.tls_key):
        cli.error(
            "Bind to loopback (127.0.0.1), a Tailscale IP (100.64.0.0/10), a private LAN IP "
            "(10/8, 172.16/12, 192.168/16), or configure --tls-cert and --tls-key."
        )
    store = Store(args.state)
    with (store.path / "controller.lock").open("a") as lock:
        if fcntl is not None:
            try:
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except BlockingIOError:
                cli.error("Another controller is using this state directory.")
        if args.command == "pair":
            if not os.isatty(0):
                cli.error("pair requires a private interactive terminal")
            key = getpass.getpass("Control token, or Enter to generate: ") or secrets.token_urlsafe(36)
            if not re.fullmatch(r"[A-Za-z0-9_-]{32,128}", key):
                cli.error("token must use 32-128 URL-safe ASCII characters")
            store.put("pairing-secret.json", {"token": key})
            print("Control token - save in the client password store:", key)
            return
        pair = store.get("pairing-secret.json")
        if not pair:
            cli.error("Run `python -m comfy_backend pair` in a private terminal first.")
        if bool(args.tls_cert) != bool(args.tls_key) or args.port == args.broker_port:
            cli.error("Supply both TLS files when enabled, and distinct control/broker ports.")
        logging.getLogger("colab_cli").setLevel(logging.ERROR)
        logging.getLogger("jupyter_kernel_client").setLevel(logging.CRITICAL)
        logging.getLogger("uvicorn.error").setLevel(logging.CRITICAL)
        google = Google(store, args.drive_oauth_config, args.google_callback)
        colab = Colab(google)
        broker = (
            BrokerLink(store.path, args.broker_port, args.broker_public_url, args.cloudflared)
            if args.broker_public_url
            else ColabBroker(google, colab)
        )
        controller = Controller(store, google, Drive(google), colab, broker, dev_mode=args.dev_mode)
        api = create_api(controller, pair["token"])
        services = []

        def isolated(app, port):
            service = uvicorn.Server(
                uvicorn.Config(
                    app,
                    host="127.0.0.1",
                    port=port,
                    access_log=False,
                    log_config=None,
                    timeout_keep_alive=5,
                    lifespan="off",
                )
            )
            thread = threading.Thread(target=service.run, daemon=True)
            thread.start()
            services.append((service, thread))

        callback = urlsplit(args.google_callback)
        if (
            callback.scheme == "http"
            and callback.hostname in ("127.0.0.1", "localhost")
            and not (
                args.host == "127.0.0.1" and args.port == (callback.port or 80) and not args.tls_cert
            )
        ):
            from fastapi import FastAPI

            callback_port = callback.port or 80
            if callback_port in (args.port, args.broker_port):
                cli.error("The loopback OAuth callback needs its own port, e.g. 8767.")
            login_api = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
            route = next(
                route for route in api.routes if getattr(route, "path", "") == "/google/callback"
            )
            login_api.add_api_route("/google/callback", route.endpoint, methods=["GET"])
            isolated(login_api, callback_port)
        isolated(broker_app(store, google), args.broker_port)
        try:
            uvicorn.run(
                api,
                host=args.host,
                port=args.port,
                access_log=False,
                log_config=None,
                timeout_keep_alive=5,
                ssl_certfile=args.tls_cert,
                ssl_keyfile=args.tls_key,
            )
        finally:
            for service, thread in services:
                service.should_exit = True
                thread.join(timeout=6)


if __name__ == "__main__":
    main()
