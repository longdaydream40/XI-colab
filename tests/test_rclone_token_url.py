import json
import os
import shutil
import socket
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest
import uvicorn

from comfy_backend.broker import broker_app
from comfy_backend.store import Store
from comfy_backend.worker import Worker


@pytest.mark.skipif(not shutil.which("rclone"), reason="real rclone required")
@pytest.mark.parametrize("mode", ["public_broker", "colab_relay"])
def test_real_rclone_refreshes_using_custom_url(tmp_path, mode):
    store = Store(tmp_path / "state")
    store.put("lease.json", {"token": "test-broker-lease", "until": time.time() + 100})
    exchanged = []

    class FakeGoogle:
        def access(self, service):
            exchanged.append(service)
            return "deliberately-fake-drive-access", 2400

    class FakeDriveProxy(BaseHTTPRequestHandler):
        def do_CONNECT(self):
            # Proof of refresh does not require Google or a live test account.
            self.send_error(502, "Simulation: all Drive API traffic stays local")

        def log_message(self, *args):
            pass

    proxy = ThreadingHTTPServer(("127.0.0.1", 0), FakeDriveProxy)
    threading.Thread(target=proxy.serve_forever, daemon=True).start()
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    sock.listen()
    port = sock.getsockname()[1]
    broker = uvicorn.Server(
        uvicorn.Config(broker_app(store, FakeGoogle()), log_config=None, access_log=False)
    )
    runner = threading.Thread(target=broker.run, kwargs={"sockets": [sock]}, daemon=True)
    runner.start()
    try:
        for _ in range(100):
            if broker.started:
                break
            time.sleep(0.03)
        assert broker.started
        root = tmp_path / "worker"
        root.mkdir()
        worker = Worker(
            root,
            {
                "session_id": "test",
                "max_runtime_minutes": 10,
                "broker_token": "test-broker-lease",
                "broker_url": f"http://127.0.0.1:{port}" if mode == "public_broker" else None,
                "drive_access": {
                    "access_token": "deliberately-fake-drive-access",
                    "expires_at": time.time() + 2400,
                },
                "folders": {"loras": {"id": "fakefolder001"}},
            },
        )
        worker.rclone = shutil.which("rclone")
        if mode == "colab_relay":
            worker.check_broker()
        worker.configure_drive()
        local_proxy = f"http://127.0.0.1:{proxy.server_port}"
        env = {
            **os.environ,
            "HTTPS_PROXY": local_proxy,
            "https_proxy": local_proxy,
            "HTTP_PROXY": local_proxy,
            "http_proxy": local_proxy,
            "NO_PROXY": "127.0.0.1",
            "no_proxy": "127.0.0.1",
        }
        run = subprocess.run(
            [*worker.rc, "lsjson", "loras:", "--retries", "1", "--low-level-retries", "1"],
            env=env,
            capture_output=True,
            timeout=18,
            check=False,
        )
        assert run.returncode != 0  # Upstream list was deliberately blocked.
        assert exchanged == (["drive"] if mode == "public_broker" else []), run.stderr.decode(
            errors="replace"
        )
        lines = (root / "rclone.conf").read_text().splitlines()
        token = json.loads(next(line.partition("=")[2] for line in lines if line.startswith("token =")))
        assert token["access_token"] == "deliberately-fake-drive-access"
        assert token["refresh_token"] == "test-broker-lease"
    finally:
        if "worker" in locals() and mode == "colab_relay":
            worker.cleanup()
        broker.should_exit = True
        runner.join(timeout=4)
        sock.close()
        proxy.shutdown()
        proxy.server_close()
