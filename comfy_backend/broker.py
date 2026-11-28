import hmac
import json
import os
import re
import shutil
import subprocess
import time
import urllib.error
import urllib.request
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from .schema import Problem


def _active_leases(store):
    leases = store.get("leases.json")
    if isinstance(leases, dict):
        return leases
    legacy = store.get("lease.json")
    if isinstance(legacy, dict) and legacy.get("token"):
        return {legacy.get("session_id", "default"): legacy}
    return {}


def broker_app(store, google):
    api = FastAPI(openapi_url=None, docs_url=None, redoc_url=None)

    def response(status, body):
        return JSONResponse(
            status_code=status, content=body, headers={"Cache-Control": "no-store", "Pragma": "no-cache"}
        )

    @api.post("/token")
    async def refresh(request: Request):
        if request.headers.get("content-type", "").split(";")[0] != "application/x-www-form-urlencoded":
            return response(400, {"error": "invalid_request"})
        body = bytearray()
        async for chunk in request.stream():
            if len(body) + len(chunk) > 4096:
                return response(400, {"error": "invalid_request"})
            body.extend(chunk)
        try:
            data = parse_qs(body.decode("ascii"), strict_parsing=True, max_num_fields=10)
            if data.get("grant_type") != ["refresh_token"] or len(data.get("refresh_token", [])) != 1:
                raise ValueError
        except (UnicodeError, ValueError):
            return response(400, {"error": "invalid_request"})
        from starlette.concurrency import run_in_threadpool

        def issue():
            supplied = data["refresh_token"][0].encode()
            matched_sid = None
            matched_token = None
            now = time.time()
            with store.lock:
                for sid, lease in _active_leases(store).items():
                    tok = lease.get("token") if isinstance(lease, dict) else None
                    if (
                        tok
                        and lease.get("until", 0) >= now
                        and hmac.compare_digest(tok.encode(), supplied)
                    ):
                        matched_sid = sid
                        matched_token = tok
                if not matched_token:
                    return response(400, {"error": "invalid_grant"})
            try:
                access, lifetime = google.access("drive")
            except Problem:
                return response(503, {"error": "temporarily_unavailable"})
            # Recheck after refreshing: a stopped worker must not renew a lease.
            with store.lock:
                current_lease = _active_leases(store).get(matched_sid, {})
                if current_lease.get("token") != matched_token:
                    return response(400, {"error": "invalid_grant"})
            return response(
                200, {"access_token": access, "token_type": "Bearer", "expires_in": lifetime}
            )

        return await run_in_threadpool(issue)

    return api


class ColabBroker:
    """Deliver short-lived Drive access through each owned runtime's authenticated file channel."""

    def __init__(self, google, colab):
        self.google, self.colab = google, colab
        self.next_refresh: dict[str, float] = {}

    def ensure(self):
        self.google.access("drive")
        return None

    def token(self, session_id=None):
        access, lifetime = self.google.access("drive")
        if session_id:
            self.next_refresh[session_id] = time.monotonic() + max(5, lifetime - 120)
        return {"access_token": access, "expires_at": int(time.time()) + lifetime}

    def refresh(self, assignment, session_id):
        if time.monotonic() < self.next_refresh.get(session_id, 0):
            return
        data = json.dumps(self.token(session_id)).encode()
        try:
            self.colab.upload(assignment, f"xicolab-{session_id.replace('-', '')}-drive.json", data)
        except Exception:
            self.next_refresh[session_id] = time.monotonic() + 10
            raise

    def close(self, session_id=None):
        if session_id is None:
            self.next_refresh.clear()
        else:
            self.next_refresh.pop(session_id, None)


class BrokerLink:
    def __init__(self, state: Path, port: int, public_url: str = "", cloudflared: str = ""):
        self.state, self.port = state, port
        self.fixed = public_url.rstrip("/")
        if self.fixed:
            p = urlsplit(self.fixed)
            if (
                p.scheme != "https"
                or not p.hostname
                or (p.path and not re.fullmatch(r"(?:/[a-zA-Z0-9_-]+)+", p.path))
                or p.username
                or p.password
                or p.query
                or p.fragment
            ):
                raise ValueError("broker public URL must be HTTPS with an optional simple path prefix")
        self.binary = cloudflared
        self.process = None
        self.url = None

    @staticmethod
    def _probe(origin):
        request = urllib.request.Request(
            origin + "/token",
            data=b"grant_type=refresh_token&refresh_token=probe",
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        try:
            with urllib.request.urlopen(request, timeout=7):
                return False
        except urllib.error.HTTPError as e:
            return e.code == 400 and b'"invalid_grant"' in e.read(500)
        except OSError:
            return False

    def ensure(self):
        if not self._probe(f"http://127.0.0.1:{self.port}"):
            raise Problem(
                "broker_not_listening", "The isolated local Token Broker is not answering.", 503
            )
        if self.fixed:
            if self._probe(self.fixed):
                return self.fixed
            raise Problem(
                "broker_not_reachable", "The configured public broker URL does not reach /token.", 503
            )
        if self.process and self.process.poll() is None and self.url and self._probe(self.url):
            return self.url
        self.close()
        binary = self.binary or shutil.which("cloudflared")
        if not binary:
            raise Problem(
                "cloudflared_missing",
                "Install cloudflared locally or configure a named HTTPS broker tunnel.",
                503,
            )
        config = self.state / "empty-cloudflared.yml"
        config.write_text("{}\n", encoding="ascii")
        log = self.state / "broker-tunnel.log"
        with os.fdopen(os.open(log, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "wb") as output:
            self.process = subprocess.Popen(
                [
                    binary,
                    "tunnel",
                    "--config",
                    str(config),
                    "--no-autoupdate",
                    "--protocol",
                    "http2",
                    "--url",
                    f"http://127.0.0.1:{self.port}",
                ],
                stdout=output,
                stderr=subprocess.STDOUT,
                stdin=subprocess.DEVNULL,
            )
        for _ in range(60):
            if self.process.poll() is not None:
                break
            data = log.read_text(errors="replace")[-24000:]
            result = re.search(r"https://[a-z0-9-]+\.trycloudflare\.com\b", data)
            if result and "Registered tunnel connection" in data and self._probe(result[0]):
                self.url = result[0]
                return self.url
            time.sleep(1)
        self.close()
        raise Problem(
            "broker_not_reachable",
            "Could not verify a public HTTPS token endpoint; no runtime was allocated.",
            503,
        )

    def close(self, session_id=None):
        if session_id is not None:
            return
        if self.process and self.process.poll() is None:
            self.process.terminate()
            try:
                self.process.wait(timeout=6)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()
        self.process, self.url = None, None
