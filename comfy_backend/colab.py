import base64
import json
import re
import time
from pathlib import Path
from urllib.parse import quote, urlsplit
from uuid import UUID

import requests
from colab_cli.client import (
    Accelerator,
    Assignment,
    Client,
    ColabRequestError,
    Prod,
    TooManyAssignmentsError,
    Variant,
    resolve_assign_shape,
)
from colab_cli.runtime import ColabRuntime

from .schema import Problem


class TimedSession(requests.Session):
    def request(self, method, url, **kwargs):
        allocating = method == "POST" and urlsplit(url).path == "/tun/m/assign"
        # Colab can take several minutes to provision a GPU. A short read timeout
        # interrupts a valid allocation while ordinary account requests stay bounded.
        kwargs.setdefault("timeout", (7, 210 if allocating else 30))
        kwargs.setdefault("allow_redirects", False)
        return super().request(method, url, **kwargs)


class Colab:
    def __init__(self, google):
        self.google = google

    def _client(self):
        token, _ = self.google.access("colab")
        session = TimedSession()
        session.headers["Authorization"] = f"Bearer {token}"
        return Client(Prod(), session)

    def usage(self):
        info = self._client().get_consumption_user_info()
        return {
            "balance": info.paid_compute_units_balance,
            "units_per_hour": info.consumption_rate_hourly,
            "active_assignments": info.assignments_count,
            "source": "colab_account",
        }

    def allocate(self, session_id, gpu, high_memory):
        try:
            return self._client().assign(
                UUID(session_id),
                variant=Variant.GPU,
                accelerator=Accelerator(gpu),
                shape=resolve_assign_shape(Accelerator(gpu), high_mem=high_memory),
            )
        except TooManyAssignmentsError:
            raise Problem(
                "colab_capacity",
                "Colab declined the selected GPU; check account quota and active instances.",
            ) from None
        except ColabRequestError as error:
            status = error.response.status_code
            raise Problem(
                "colab_allocation_http", f"Google returned HTTP {status} while allocating {gpu}.", 502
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
        acc = Accelerator(gpu)
        result = self._client()._get_assignment(
            UUID(session_id), Variant.GPU, acc, resolve_assign_shape(acc, high_mem=high_memory)
        )
        return result.endpoint if isinstance(result, Assignment) else None

    def lookup(self, endpoint):
        assignment = next((a for a in self._client().list_assignments() if a.endpoint == endpoint), None)
        if not assignment:
            return None
        return assignment

    def release(self, endpoint):
        client = self._client()
        if not any(a.endpoint == endpoint for a in client.list_assignments()):
            return
        client.unassign(endpoint)
        for _ in range(8):
            if not any(a.endpoint == endpoint for a in client.list_assignments()):
                return
            time.sleep(2)
        raise Problem("colab_release_unconfirmed", "Colab has not confirmed release; will retry.", 502)

    @staticmethod
    def _url(assignment, filename):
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
        return f"{proxy.url.rstrip('/')}/api/contents/content/{quote(filename, safe='')}"

    def upload(self, assignment, filename, contents):
        url = self._url(assignment, filename)
        token = assignment.runtime_proxy_info.token
        res = requests.put(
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
        for attempt in range(5):
            try:
                self.upload(assignment, f"easycolab-{nonce}-worker.py", files["worker.py"])
                break
            except (Problem, requests.RequestException):
                if attempt == 4:
                    raise
                time.sleep(3 * (attempt + 1))
        for name, content in files.items():
            if name != "worker.py":
                self.upload(assignment, f"easycolab-{nonce}-{name}", content)
        names = tuple(files)
        launch = f"""import os, shutil, subprocess, sys
from pathlib import Path
root = Path('/content/easycolab-{nonce}')
root.mkdir(mode=0o700, exist_ok=False)
for name in {names!r}:
    target = root / name
    shutil.move('/content/easycolab-{nonce}-' + name, target)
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
                    "worker_bootstrap_failed", "Colab kernel could not start the ComfyUI worker.", 502
                )
        finally:
            runtime.stop()
