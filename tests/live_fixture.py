"""Isolated multi-client smoke & screenshot fixture; no Google, Colab or Drive network calls."""

import sys
import time
from pathlib import Path

import uvicorn
from test_api import TOKEN, Accounts, StubBroker, StubColab, StubDrive

from comfy_backend.api import create_api
from comfy_backend.controller import Controller
from comfy_backend.store import Store


def main():
    state, host, port = sys.argv[1:4]
    ctl = Controller(Store(Path(state)), Accounts(), StubDrive(), StubColab(), StubBroker())
    ctl._workbench_reachable = lambda url, password: True
    ctl.colab.status = {
        "updated_at": time.time(),
        "state": "running",
        "detail": "ready",
        "progress": 100,
        "url": "https://fixture-run.trycloudflare.com",
    }
    uvicorn.run(create_api(ctl, TOKEN), host=host, port=int(port), access_log=False, log_level="warning")


if __name__ == "__main__":
    main()
