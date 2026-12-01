import base64
import json
import re
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import quote, urlencode, urlsplit
from uuid import UUID

import requests
import websocket
from colab_cli.client import (
    Accelerator,
    Assignment,
    Client,
    ColabRequestError,
    Prod,
    Shape,
    TooManyAssignmentsError,
    Variant,
    resolve_assign_shape,
)
from colab_cli.runtime import ColabRuntime
from websocket import ABNF

from .schema import Problem


class TimedSession(requests.Session):
    def request(self, method, url, **kwargs):
        allocating = method == "POST" and urlsplit(url).path == "/tun/m/assign"
        kwargs.setdefault("timeout", (7, 210 if allocating else 30))
        kwargs.setdefault("allow_redirects", False)
        return super().request(method, url, **kwargs)


class ColabKeepalive:
    """Maintains an official Colab Runtime Proxy WebSocket & tunnel keep-alive strictly while a session is active."""

    def __init__(self, colab):
        self._colab = colab
        self._lock = threading.Lock()
        self._stop = threading.Event()
        self._thread = None
        self._endpoint = None
        self._proxy_url = None
        self._proxy_token = None
        self._ws = None
        self._session_id = uuid.uuid4().hex
        self._kernel_id = None

    def touch(self, assignment):
        if not assignment or not getattr(assignment, "endpoint", None):
            return
        proxy = getattr(assignment, "runtime_proxy_info", None)
        if not proxy or not getattr(proxy, "url", None) or not getattr(proxy, "token", None):
            return
        base = self._colab._proxy_base(assignment)
        with self._lock:
            changed_ep = self._endpoint != assignment.endpoint
            if changed_ep:
                self._close_ws_locked()
                self._kernel_id = None
                self._session_id = uuid.uuid4().hex
            self._endpoint = assignment.endpoint
            self._proxy_url = base
            self._proxy_token = proxy.token
            if self._thread is None or not self._thread.is_alive():
                self._stop.clear()
                self._thread = threading.Thread(target=self._run, daemon=True)
                self._thread.start()

    def stop(self):
        self._stop.set()
        with self._lock:
            self._endpoint = None
            self._proxy_url = None
            self._proxy_token = None
            self._kernel_id = None
            self._close_ws_locked()
            thread = self._thread
            self._thread = None
        if thread and thread.is_alive() and thread is not threading.current_thread():
            thread.join(timeout=3)

    def _close_ws_locked(self):
        ws = self._ws
        self._ws = None
        if ws is not None:
            try:
                ws.close(timeout=1)
            except Exception:
                pass

    def _headers(self, token):
        return {
            "Accept": "application/json",
            "Content-Type": "application/json",
            "X-Colab-Client-Agent": "vscode",
            "X-Colab-Runtime-Proxy-Token": token,
            "Authorization": f"Bearer {token}",
        }

    def _resolve_kernel(self, base, token):
        headers = self._headers(token)
        params = {"authuser": "0", "colab-runtime-proxy-token": token}
        r = requests.get(
            f"{base}/api/kernels",
            headers=headers,
            params=params,
            timeout=(6, 12),
            allow_redirects=False,
        )
        if r.status_code != 200:
            return None
        kernels = r.json() if r.text else []
        if isinstance(kernels, list):
            known = [str(k.get("id")) for k in kernels if isinstance(k, dict) and k.get("id")]
            if known:
                if self._kernel_id in known:
                    return self._kernel_id
                return known[0]
        pr = requests.post(
            f"{base}/api/kernels",
            headers=headers,
            params=params,
            json={"name": "python3"},
            timeout=(6, 12),
            allow_redirects=False,
        )
        if pr.status_code in (200, 201):
            return str((pr.json() or {}).get("id") or "") or None
        return None

    def _open_ws(self, base, token, kernel_id):
        ws_base = "wss://" + base[len("https://") :]
        qs = urlencode(
            {
                "session_id": self._session_id,
                "token": token,
                "colab-runtime-proxy-token": token,
                "authuser": "0",
            }
        )
        ws_url = f"{ws_base}/api/kernels/{kernel_id}/channels?{qs}"
        headers = [
            f"X-Colab-Runtime-Proxy-Token: {token}",
            f"Authorization: Bearer {token}",
            "X-Colab-Client-Agent: vscode",
            "User-Agent: XIcolab/1.2",
        ]
        return websocket.create_connection(
            ws_url,
            timeout=15.0,
            origin=base,
            header=headers,
            enable_multithread=True,
        )

    @staticmethod
    def _drain_frames(ws, wait_s=1.0, stop_msg_id=""):
        deadline = time.monotonic() + max(0.05, wait_s)
        while True:
            rem = deadline - time.monotonic()
            if rem <= 0:
                return True
            try:
                ws.settimeout(min(rem, 1.0))
                opcode, frame = ws.recv_data(control_frame=True)
                if opcode == ABNF.OPCODE_CLOSE:
                    return False
                if stop_msg_id and opcode == ABNF.OPCODE_TEXT and frame:
                    txt = (
                        frame.decode("utf-8", errors="replace")
                        if isinstance(frame, (bytes, bytearray))
                        else str(frame)
                    )
                    if stop_msg_id in txt and '"execute_reply"' in txt:
                        return True
            except websocket.WebSocketTimeoutException:
                return True
            except Exception:
                return False

    def _send_heartbeat(self, ws):
        msg_id = uuid.uuid4().hex
        msg = {
            "channel": "shell",
            "header": {
                "msg_id": msg_id,
                "username": "xicolab",
                "session": self._session_id,
                "date": datetime.now(timezone.utc).isoformat().replace("+00:00", "Z"),
                "msg_type": "execute_request",
                "version": "5.3",
            },
            "parent_header": {},
            "metadata": {},
            "content": {
                "code": "_xicolab_hb = 1",
                "silent": False,
                "store_history": False,
                "user_expressions": {},
                "allow_stdin": False,
                "stop_on_error": False,
            },
        }
        try:
            ws.settimeout(10.0)
            ws.ping("xicolab")
            ws.send(json.dumps(msg))
            return self._drain_frames(ws, wait_s=2.0, stop_msg_id=msg_id)
        except Exception:
            return False

    def _touch_tunnel_keepalive(self, endpoint):
        try:
            with self._colab._client() as client:
                keepalive_url = (
                    f"{client.colab_domain.rstrip('/')}/tun/m/{quote(endpoint, safe='')}/keep-alive/"
                )
                client._issue_request(
                    keepalive_url,
                    method="GET",
                    headers={"X-Colab-Tunnel": "Google"},
                )
        except Exception:
            pass

    def _run(self):
        connected_url = None
        connected_token = None
        last_hb = 0.0
        last_tunnel = 0.0
        while not self._stop.is_set():
            with self._lock:
                ep, base, token, ws = self._endpoint, self._proxy_url, self._proxy_token, self._ws
            if not ep or not base or not token:
                break
            now = time.monotonic()
            if now - last_tunnel >= 45.0:
                self._touch_tunnel_keepalive(ep)
                last_tunnel = time.monotonic()
            if ws is not None and (
                not getattr(ws, "connected", False)
                or connected_url != base
                or connected_token != token
            ):
                with self._lock:
                    self._close_ws_locked()
                ws = None
            if ws is None:
                try:
                    kid = self._resolve_kernel(base, token)
                    if kid and not self._stop.is_set():
                        new_ws = self._open_ws(base, token, kid)
                        if self._send_heartbeat(new_ws):
                            with self._lock:
                                if self._stop.is_set() or self._endpoint != ep:
                                    try:
                                        new_ws.close(timeout=1)
                                    except Exception:
                                        pass
                                    continue
                                self._close_ws_locked()
                                self._ws = new_ws
                                self._kernel_id = kid
                            connected_url, connected_token = base, token
                            last_hb = time.monotonic()
                            continue
                        try:
                            new_ws.close(timeout=1)
                        except Exception:
                            pass
                except Exception:
                    pass
                self._stop.wait(4.0)
                continue
            if time.monotonic() - last_hb >= 25.0:
                if self._send_heartbeat(ws):
                    last_hb = time.monotonic()
                else:
                    with self._lock:
                        self._close_ws_locked()
                    self._stop.wait(2.0)
                    continue
            else:
                if not self._drain_frames(ws, wait_s=1.0):
                    with self._lock:
                        self._close_ws_locked()
                    self._stop.wait(2.0)
                    continue
            self._stop.wait(1.0)
        with self._lock:
            self._close_ws_locked()


def _assign_params(gpu, high_memory):
    if gpu == "CPU":
        return Variant.DEFAULT, Accelerator.NONE, (Shape.HIGH_RAM if high_memory else None)
    acc = Accelerator(gpu)
    return Variant.GPU, acc, resolve_assign_shape(acc, high_mem=high_memory)


class Colab:
    def __init__(self, google):
        self.google = google
        self._ka_lock = threading.Lock()
        self._keepalives: dict[str, ColabKeepalive] = {}

    def keepalive_touch(self, assignment, session_id="default"):
        with self._ka_lock:
            ka = self._keepalives.get(session_id)
            if ka is None:
                ka = ColabKeepalive(self)
                self._keepalives[session_id] = ka
        ka.touch(assignment)

    def keepalive_stop(self, session_id=None):
        with self._ka_lock:
            if session_id is None:
                targets = list(self._keepalives.values())
                self._keepalives.clear()
            else:
                ka = self._keepalives.pop(session_id, None)
                targets = [ka] if ka else []
        for ka in targets:
            ka.stop()

    @contextmanager
    def _client(self):
        token, _ = self.google.access("colab")
        session = TimedSession()
        session.headers["Authorization"] = f"Bearer {token}"
        try:
            yield Client(Prod(), session)
        finally:
            session.close()

    def usage(self):
        with self._client() as client:
            info = client.get_consumption_user_info()
        return {
            "balance": info.paid_compute_units_balance,
            "units_per_hour": info.consumption_rate_hourly,
            "active_assignments": info.assignments_count,
            "source": "colab_account",
        }

    def allocate(self, session_id, gpu, high_memory):
        variant, accelerator, shape = _assign_params(gpu, high_memory)
        try:
            with self._client() as client:
                return client.assign(
                    UUID(session_id),
                    variant=variant,
                    accelerator=accelerator,
                    shape=shape,
                )
        except TooManyAssignmentsError:
            raise Problem(
                "colab_capacity",
                "Colab declined the selected runtime; check account quota and active instances.",
            ) from None
        except ColabRequestError as error:
            status = error.response.status_code
            code = "colab_allocation_503" if status in (502, 503, 504) else "colab_allocation_http"
            raise Problem(
                code, f"Google returned HTTP {status} while allocating {gpu}.", status if status >= 500 else 502
            ) from None
        except requests.Timeout:
            raise Problem(
                "colab_allocation_timeout", f"Google did not confirm the {gpu} allocation in time.", 502
            ) from None
        except requests.ConnectionError:
            raise Problem(
                "colab_allocation_connection", "Connection to Google failed during allocation.", 502
            ) from None

    def reconcile(self, session_id, gpu, high_memory):
        variant, accelerator, shape = _assign_params(gpu, high_memory)
        with self._client() as client:
            result = client._get_assignment(UUID(session_id), variant, accelerator, shape)
        return result.endpoint if isinstance(result, Assignment) else None

    def lookup(self, endpoint):
        with self._client() as client:
            assignment = next((a for a in client.list_assignments() if a.endpoint == endpoint), None)
        if not assignment:
            return None
        return assignment

    def release(self, endpoint):
        with self._client() as client:
            if not any(a.endpoint == endpoint for a in client.list_assignments()):
                return
            client.unassign(endpoint)
            for _ in range(8):
                if not any(a.endpoint == endpoint for a in client.list_assignments()):
                    return
                time.sleep(2)
        raise Problem("colab_release_unconfirmed", "Colab has not confirmed release; will retry.", 502)

    @staticmethod
    def _proxy_base(assignment):
        proxy = assignment.runtime_proxy_info
        p = urlsplit(proxy.url)
        if (
            p.scheme != "https"
            or p.username
            or p.password
            or not p.hostname
            or p.port not in (None, 443)
            or p.query
            or p.fragment
            or not (
                p.hostname.endswith((".google.com", ".googleusercontent.com", ".googleapis.com"))
                or re.fullmatch(r"8080-[a-z0-9-]+\.[a-z0-9-]+\.prod\.r\.colab\.dev", p.hostname)
            )
        ):
            raise Problem("colab_proxy", "Unexpected Colab runtime endpoint.", 502)
        return proxy.url.rstrip("/")

    @classmethod
    def _url(cls, assignment, filename):
        return f"{cls._proxy_base(assignment)}/api/contents/content/{quote(filename, safe='')}"

    def upload(self, assignment, filename, contents, session=None):
        url = self._url(assignment, filename)
        token = assignment.runtime_proxy_info.token
        client = session or requests
        res = client.put(
            url,
            params={"authuser": "0", "colab-runtime-proxy-token": token},
            json={
                "name": filename,
                "path": f"content/{filename}",
                "type": "file",
                "format": "base64",
                "content": base64.b64encode(contents).decode("ascii"),
                "chunk": 1,
            },
            timeout=(8, 45),
            allow_redirects=False,
        )
        if res.status_code not in (200, 201):
            raise Problem("colab_upload_failed", "The runtime did not accept the bootstrap files.", 502)

    def remote_json(self, assignment, filename):
        res = requests.get(
            self._url(assignment, filename),
            params={
                "authuser": "0",
                "colab-runtime-proxy-token": assignment.runtime_proxy_info.token,
                "content": "1",
            },
            timeout=(7, 15),
            allow_redirects=False,
        )
        if res.status_code == 404:
            return None
        if res.status_code != 200:
            raise Problem("worker_unreachable", "Worker status could not be read from Colab.", 502)
        data = res.json()
        value = data["content"]
        if data.get("format") == "base64":
            value = base64.b64decode(value)
        return value if isinstance(value, dict) else json.loads(value)

    def bootstrap(self, assignment, startup):
        nonce = startup["session_id"].replace("-", "")
        source = Path(__file__).parent
        files = {name: (source / name).read_bytes() for name in ("worker.py", "transfer.py")}
        files["startup.json"] = json.dumps(startup).encode()
        with requests.Session() as session:
            for attempt in range(6):
                try:
                    self.upload(
                        assignment,
                        f"xicolab-{nonce}-worker.py",
                        files["worker.py"],
                        session=session,
                    )
                    break
                except (Problem, requests.RequestException):
                    if attempt == 5:
                        raise
                    time.sleep(1.5 * (attempt + 1))
            remaining = [(name, content) for name, content in files.items() if name != "worker.py"]
            with ThreadPoolExecutor(max_workers=len(remaining)) as executor:
                futures = [
                    executor.submit(
                        self.upload, assignment, f"xicolab-{nonce}-{name}", content, session
                    )
                    for name, content in remaining
                ]
                for future in futures:
                    future.result()
        names = tuple(files)
        launch = f"""import os, shutil, subprocess, sys
from pathlib import Path
root = Path('/content/xicolab-{nonce}')
root.mkdir(mode=0o700, exist_ok=False)
for name in {names!r}:
    target = root / name
    shutil.move('/content/xicolab-{nonce}-' + name, target)
    target.chmod(0o600)
with (root / 'startup.log').open('wb') as log:
    subprocess.Popen([sys.executable, str(root / 'worker.py')], cwd=root, start_new_session=True,
                     stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL)
"""
        self._url(assignment, "worker.py")
        proxy = assignment.runtime_proxy_info
        runtime = ColabRuntime(proxy.url, proxy.token)
        try:
            out = runtime.execute_code(launch, timeout=45)
            if any(row.get("output_type") == "error" for row in out):
                raise Problem(
                    "worker_bootstrap_failed", "Colab kernel could not start the worker.", 502
                )
        finally:
            runtime.stop()
        self.keepalive_touch(assignment, startup["session_id"])
