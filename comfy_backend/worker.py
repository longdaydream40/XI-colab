"""Colab entry point. All children bind locally; only authenticated ingress gets a tunnel."""

import base64
import contextlib
import hashlib
import hmac
import json
import os
import platform
import re
import shutil
import socket
import subprocess
import sys
import tarfile
import threading
import time
import urllib.error
import urllib.request
import zipfile
from collections import deque
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

if __package__:
    from . import transfer
else:
    import transfer

RCLONE = (
    "https://downloads.rclone.org/v1.75.0/rclone-v1.75.0-linux-amd64.zip",
    "aa2804e08f48250e71009c727124b6341cd0288465804a9a09d14663cabafbaa",
)
TUNNEL = (
    "https://github.com/cloudflare/cloudflared/releases/download/2026.11.2/cloudflared-linux-amd64",
    "56f13335143ec0e22772963290683a84a04114a35ec64cbc794a4d39ff9bb8cf",
)
QUICK_TUNNEL_URL = "https://api.trycloudflare.com/tunnel"
QUICK_TUNNEL_UA = "cloudflared/2026.11.2"
QUICK_HOST_RE = re.compile(r"^[a-z0-9-]+\.trycloudflare\.com$")
COMFY_COMMIT = "355cd6b14c92c19ac3188fe528e47a3f21ef5178"
CORE = frozenset("torch torchvision torchaudio triton".split())
COMFY_SETTINGS = "comfy.settings.json"
PIP_SPEC_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._\-,\[\]<>=!~+()* ]{0,159}$")
PIP_MARKER_RE = re.compile(r"^[A-Za-z0-9._\s<>=!()'\"\-]{1,120}$")
FORBIDDEN_PIP_TOKENS = ("--", " -", ";", "&", "|", "`", "$", "\n", "\r", "\\", "://", "@")


def _valid_pip_spec(raw: str, *, allow_markers: bool = False) -> str | None:
    spec = str(raw).strip()
    if not spec or spec.startswith("-"):
        return None
    if allow_markers and ";" in spec:
        if len(spec) > 220:
            return None
        req_part, marker_part = spec.split(";", 1)
        req_clean = _valid_pip_spec(req_part, allow_markers=False)
        marker_clean = marker_part.strip()
        if (
            req_clean is None
            or not marker_clean
            or not PIP_MARKER_RE.fullmatch(marker_clean)
            or any(tok in marker_clean for tok in FORBIDDEN_PIP_TOKENS)
        ):
            return None
        return f"{req_clean}; {marker_clean}"
    if (
        len(spec) > 160
        or not PIP_SPEC_RE.fullmatch(spec)
        or any(tok in spec for tok in FORBIDDEN_PIP_TOKENS)
    ):
        return None
    head = re.split(r"[<>=!~;\[\s(]", spec, maxsplit=1)[0].lower()
    if head in CORE:
        return None
    return spec


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


class WorkerError(RuntimeError):
    pass


def startup_error(log, returncode):
    with contextlib.suppress(OSError):
        with log.open("rb") as stream:
            stream.seek(max(0, log.stat().st_size - 24_000))
            tail = stream.read().decode(errors="replace")
        errors = []
        for line in tail.splitlines():
            match = re.fullmatch(r"([A-Za-z_][\w.]*(?:Error|Exception)):\s*(.*)", line.strip())
            if not match:
                continue
            kind, text = match.groups()
            module = re.search(r"(?:No module named|cannot import name) '([A-Za-z_][\w.]{0,100})'", text)
            if module:
                kind += " (" + module[1] + ")"
            elif "CUDA" in text:
                kind += " (CUDA)"
            elif "Read-only file system" in text:
                kind += " (read-only filesystem)"
            elif "Permission denied" in text:
                kind += " (permission denied)"
            errors.append(kind)
        if errors:
            return f"ComfyUI exited during startup (code {returncode}): {errors[-1]}."
    return f"ComfyUI exited during startup (code {returncode})."


def valid_quick_tunnel(raw):
    if not raw or len(raw) > 32_768:
        return None
    try:
        data = json.loads(raw.decode("utf-8") if isinstance(raw, (bytes, bytearray)) else raw)
    except (UnicodeDecodeError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("success") is not True:
        return None
    result = data.get("result")
    if not isinstance(result, dict):
        return None
    hostname = str(result.get("hostname") or "").strip().lower()
    tunnel_id = str(result.get("id") or "").strip()
    account_tag = str(result.get("account_tag") or "").strip()
    secret = str(result.get("secret") or "").strip()
    if (
        not QUICK_HOST_RE.fullmatch(hostname)
        or not tunnel_id
        or not account_tag
        or not secret
        or len(secret) > 512
    ):
        return None
    clean = {
        "success": True,
        "result": {
            "id": tunnel_id,
            "name": str(result.get("name") or "qt")[:120],
            "hostname": hostname,
            "account_tag": account_tag,
            "secret": secret,
        },
        "errors": [],
    }
    return json.dumps(clean).encode("utf-8")


def tunnel_error(log, returncode=None):
    reason = ""
    with contextlib.suppress(OSError):
        with log.open("rb") as stream:
            stream.seek(max(0, log.stat().st_size - 24_000))
            tail = stream.read().decode(errors="replace")
        lower = tail.lower()
        status = re.search(r"status(?:_code)?[=\s]+(\d{3})", tail, re.IGNORECASE)
        if (status and status.group(1) == "429") or "too many requests" in lower:
            reason = "rate limited (HTTP 429)"
        elif status:
            reason = f"HTTP {status.group(1)}"
        elif "tls handshake" in lower:
            reason = "TLS handshake failed"
        elif "context deadline exceeded" in lower or "i/o timeout" in lower:
            reason = "connection timed out"
        elif "no such host" in lower or ("lookup " in lower and "failed" in lower):
            reason = "DNS resolution failed"
        elif "failed to request quick tunnel" in lower:
            reason = "quick tunnel request failed"
        elif "failed to unmarshal quick tunnel" in lower:
            reason = "quick tunnel response error"
        elif "connection refused" in lower:
            reason = "edge connection refused"
        elif "unable to establish connection" in lower:
            reason = "edge connection failed"
    if reason and returncode is not None:
        return f"Cloudflare did not establish the public tunnel (code {returncode}: {reason})."
    if reason:
        return f"Cloudflare did not establish the public tunnel ({reason})."
    if returncode is not None:
        return f"Cloudflare did not establish the public tunnel (code {returncode})."
    return "Cloudflare did not establish the public tunnel."


def local_json(port, path, data=None, timeout=12):
    req = urllib.request.Request(
        f"http://127.0.0.1:{port}{path}",
        data=json.dumps(data).encode() if data is not None else None,
        headers={"Content-Type": "application/json"},
    )
    with OPENER.open(req, timeout=timeout) as resp:
        return json.load(resp)


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def file_digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def unpack(path, target):
    with tarfile.open(path, "r:gz") as archive:
        total = 0
        for member in archive:
            total += member.size
            if (
                total > 4 * 1024**3
                or not (member.isfile() or member.isdir())
                or member.name.removeprefix("./").split("/")[0] != "ComfyUI"
                or ".." in Path(member.name).parts
            ):
                raise WorkerError("Unsafe or oversized ComfyUI package.")
        archive.extractall(path=target, filter="data")


def nginx_config(directory, ingress, upstream, control):
    return f'''
daemon off;
master_process off;
pid "{directory}/nginx.pid";
error_log stderr warn;
events {{ worker_connections 256; }}
http {{
    access_log off;
    map $http_upgrade $connection_upgrade {{ default upgrade; '' ''; }}
    client_max_body_size 512m;
    client_body_temp_path "{directory}/nginx-body";
    proxy_temp_path "{directory}/nginx-proxy";
    fastcgi_temp_path "{directory}/nginx-fastcgi";
    uwsgi_temp_path "{directory}/nginx-uwsgi";
    scgi_temp_path "{directory}/nginx-scgi";
    proxy_http_version 1.1;
    proxy_buffering off;
    proxy_request_buffering off;
    proxy_read_timeout 3600s;
    server {{
        listen 127.0.0.1:{ingress};
        location ^~ /_xicolab/ {{
            proxy_pass http://127.0.0.1:{control};
        }}
        location / {{
            auth_basic "XIcolab ComfyUI";
            auth_basic_user_file "{directory}/users";
            if ($http_sec_fetch_site = cross-site) {{ return 403; }}
            set $origin_check $http_origin;
            if ($http_origin = https://$http_host) {{ set $origin_check ''; }}
            if ($origin_check != '') {{ return 403; }}
            proxy_hide_header Access-Control-Allow-Origin;
            proxy_set_header Authorization "";
            proxy_set_header Host $http_host;
            proxy_set_header X-Forwarded-Proto https;
            proxy_set_header Upgrade $http_upgrade;
            proxy_set_header Connection $connection_upgrade;
            proxy_pass http://127.0.0.1:{upstream};
        }}
    }}
}}
'''


class Worker:
    def __init__(self, root, config):
        self.root, self.config = root, config
        self.cpu_only = config.get("gpu") == "CPU"
        self.processes = []
        self.mounts = {}
        self.lock = threading.RLock()
        self.events = deque(maxlen=40)
        self.state = {
            "state": "booting",
            "detail": "worker_started",
            "progress": 1,
            "mode": "download_only" if self.cpu_only else "comfyui",
            "events": [],
            "tasks": {},
            "busy": False,
            "idle_seconds": 0,
            "health": None,
            "flush": None,
        }
        self.last_active = time.monotonic()
        self.hard_deadline = self.last_active + config["max_runtime_minutes"] * 60
        self.release_at = self.hard_deadline + 85
        self.comfy_port = free_port()
        self.comfy = None
        self.comfy_dir = None
        self.comfy_python = None
        self.comfy_constraints = None
        self.comfy_cmd = None
        self.restarting_comfy = False
        self.comfy_restart_failed = False
        self.comfy_op_lock = threading.Lock()
        self.comfy_settings_digest = None
        self.done = False
        self.activity_blocked = False
        self.queue_marker = None
        self.control_server = None
        self.download_thread = None
        self.relay_server = None
        self.drive_token_file = (
            root.parent / f"xicolab-{config['session_id'].replace('-', '')}-drive.json"
        )
        self.quick_tunnel_file = (
            root.parent / f"xicolab-{config['session_id'].replace('-', '')}-tunnel.json"
        )
        self.status_file = root.parent / f"xicolab-{config['session_id'].replace('-', '')}-status.json"
        self.rc = []
        self.cloudflared = None

    def record(self, event, percent=None, **changes):
        with self.lock:
            if percent is not None:
                self.state.update(detail=event, progress=percent)
            self.state.update(changes)
            self.events.append({"event": event, "at": int(time.time())})
            self.snapshot()

    def snapshot(self):
        with self.lock:
            self.state["events"] = list(self.events)
            self.state["updated_at"] = time.time()
            temporary = self.status_file.with_suffix(".tmp")
            temporary.write_text(json.dumps(self.state), encoding="utf-8")
            temporary.replace(self.status_file)

    def run(self, args, seconds, message, capture=False, cwd=None, log_name=None):
        try:
            result = subprocess.run(
                [str(a) for a in args],
                cwd=cwd,
                timeout=max(1, min(seconds, self.hard_deadline - time.monotonic())),
                stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE if capture else subprocess.DEVNULL,
                stderr=subprocess.PIPE if log_name else subprocess.DEVNULL,
                check=False,
            )
        except (OSError, subprocess.TimeoutExpired):
            raise WorkerError(message) from None
        if log_name:
            (self.root / log_name).write_bytes(result.stderr)
        if result.returncode:
            if log_name:
                lines = result.stderr.decode(errors="replace").splitlines()
                summary = next(
                    (
                        line.strip()
                        for line in reversed(lines)
                        if "https://" not in line and line.strip()
                    ),
                    "",
                )
                if summary:
                    message += f" {summary[:170]}"
            raise WorkerError(message)
        return result.stdout

    def spawn(self, name, command, cwd=None):
        with (self.root / f"{name}.log").open("wb") as out:
            process = subprocess.Popen(
                [str(a) for a in command],
                cwd=cwd,
                stdout=out,
                stderr=subprocess.STDOUT,
                stdin=subprocess.DEVNULL,
            )
        with self.lock:
            self.processes.append(process)
        return process

    def binary(self, name, spec, member=None):
        package = self.root / (name + ".download")
        try:
            pool, response = transfer.request(spec[0])
            try:
                with package.open("wb") as f:
                    size = 0
                    for chunk in response.stream(1024 * 1024):
                        size += len(chunk)
                        if size > 150 * 1024**2:
                            raise WorkerError(f"{name} package exceeds its size limit.")
                        f.write(chunk)
            finally:
                response.close()
                pool.close()
            if file_digest(package) != spec[1]:
                raise WorkerError(f"{name} distribution hash mismatch.")
            path = self.root / name
            if member:
                with zipfile.ZipFile(package) as file, file.open(member) as stream, path.open("wb") as f:
                    shutil.copyfileobj(stream, f)
            else:
                package.replace(path)
            path.chmod(0o700)
            return str(path)
        finally:
            package.unlink(missing_ok=True)

    def tools(self):
        if platform.machine() != "x86_64":
            raise WorkerError("Only the Colab x86-64 runtime is supported.")
        self.record("checking_gpu_and_tools", 12)
        if self.cpu_only:
            self.state["gpu_name"] = "CPU"
            required_bins = ("nginx", "fusermount3")
        else:
            gpu = (
                self.run(
                    ["nvidia-smi", "--query-gpu=name", "--format=csv,noheader"],
                    20,
                    "The assigned runtime does not report an NVIDIA GPU.",
                    capture=True,
                )
                .decode()
                .strip()
            )
            expected = "RTX PRO 6000" if self.config["gpu"] == "G4" else self.config["gpu"]
            if expected.lower() not in gpu.lower():
                raise WorkerError(f"Colab assigned unexpected hardware for {self.config['gpu']}.")
            self.state["gpu_name"] = gpu[:120]
            required_bins = ("nginx", "fusermount3", "uv")
        missing = [p for p in required_bins if not shutil.which(p)]

        def prepare_apt():
            if "nginx" not in missing and "fusermount3" not in missing:
                return shutil.which("nginx")

            def run_apt(base_options):
                self.run(
                    [*base_options, "update"],
                    120,
                    "Could not update the runtime package index.",
                )
                if "fusermount3" in missing:
                    self.run(
                        [*base_options, "install", "-y", "--no-install-recommends", "fuse3"],
                        120,
                        "Could not install FUSE on Colab.",
                    )
                if "nginx" in missing:
                    package = self.root / "nginx-package"
                    package.mkdir(exist_ok=True)
                    self.run(
                        [*base_options, "download", "nginx"],
                        90,
                        "Could not download nginx.",
                        cwd=package,
                    )
                    deb = next(package.glob("nginx_*.deb"), None)
                    if not deb:
                        raise WorkerError("Could not locate the nginx package.")
                    self.run(["dpkg-deb", "-x", deb, package], 30, "Could not unpack nginx.")
                    return str(package / "usr" / "sbin" / "nginx")
                return shutil.which("nginx")

            options = ["apt-get", "-o", "Acquire::Retries=1", "-qq"]
            fast_sources = self.root / "apt-sources"
            fast_sources.mkdir(exist_ok=True)
            ubuntu_sources = Path("/etc/apt/sources.list.d/ubuntu.sources")
            if ubuntu_sources.is_file():
                link = fast_sources / "ubuntu.sources"
                if not link.exists():
                    link.symlink_to(ubuntu_sources)
            fast_options = [
                *options,
                "-o",
                f"Dir::Etc::sourceparts={fast_sources}",
                "-o",
                "APT::Get::List-Cleanup=0",
            ]
            try:
                return run_apt(fast_options)
            except WorkerError:
                return run_apt(options)

        def prepare_uv():
            if self.cpu_only:
                return None
            if "uv" not in missing:
                return shutil.which("uv")
            tools_dir = self.root / "tools"
            try:
                self.run(
                    [
                        sys.executable,
                        "-m",
                        "pip",
                        "install",
                        "--quiet",
                        "--disable-pip-version-check",
                        "--no-deps",
                        "--only-binary=:all:",
                        "--target",
                        tools_dir,
                        "uv",
                    ],
                    120,
                    "Could not install the isolated uv tool.",
                )
            except WorkerError:
                self.run(
                    [
                        sys.executable,
                        "-m",
                        "pip",
                        "install",
                        "--quiet",
                        "--disable-pip-version-check",
                        "--target",
                        tools_dir,
                        "uv",
                    ],
                    160,
                    "Could not install the isolated uv tool.",
                )
            return str(tools_dir / "bin" / "uv")

        with ThreadPoolExecutor(max_workers=4) as executor:
            apt_fut = executor.submit(prepare_apt)
            uv_fut = executor.submit(prepare_uv)
            rclone_fut = executor.submit(
                self.binary, "rclone", RCLONE, "rclone-v1.75.0-linux-amd64/rclone"
            )
            tunnel_fut = executor.submit(self.binary, "cloudflared", TUNNEL)
            self.nginx = apt_fut.result() or shutil.which("nginx")
            self.uv = uv_fut.result()
            self.rclone = rclone_fut.result()
            self.cloudflared = tunnel_fut.result()
        if not self.cpu_only and not Path("/dev/fuse").exists():
            raise WorkerError(
                "This Colab runtime does not expose /dev/fuse; no local-directory fallback was used."
            )
        if not self.nginx:
            raise WorkerError("nginx is unavailable.")

    def configure_drive(self):
        rc_file = self.root / "rclone.conf"
        token = json.dumps(
            {
                "access_token": "expired-xicolab-placeholder",
                "token_type": "Bearer",
                "refresh_token": self.config.pop("broker_token"),
                "expiry": "2000-01-01T00:00:00Z",
            }
        )
        broker_url = self.config["broker_url"]
        token_url = (broker_url if broker_url else self.start_token_relay()) + "/token"
        sections = [
            f"""[drive]
type = drive
client_id = xicolab-worker
client_secret = broker
scope = drive
token_url = {token_url}
token = {token}
"""
        ]
        for kind, item in self.config["folders"].items():
            sections.append(f"[{kind}]\ntype = alias\nremote = drive,root_folder_id={item['id']}:\n")
        rc_file.write_text("\n".join(sections), encoding="utf-8")
        rc_file.chmod(0o600)
        self.rc = [
            self.rclone,
            "--config",
            str(rc_file),
            "--contimeout",
            "10s",
            "--timeout",
            "70s",
            "--retries",
            "2",
        ]

    def start_token_relay(self):
        from urllib.parse import parse_qs

        lease = self.relay_lease
        token_file = self.drive_token_file

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_POST(self):
                value = {"error": "invalid_grant"}
                code = 400
                try:
                    length = int(self.headers.get("Content-Length", "0"))
                    if self.path == "/token" and 0 < length <= 4096:
                        form = parse_qs(self.rfile.read(length).decode("ascii"), max_num_fields=10)
                        supplied = form.get("refresh_token", [""])[0]
                        if form.get("grant_type") == ["refresh_token"] and hmac.compare_digest(
                            supplied.encode(), lease.encode()
                        ):
                            token = json.loads(token_file.read_bytes())
                            expires = int(token["expires_at"] - time.time())
                            if expires >= 30:
                                value = {
                                    "access_token": token["access_token"],
                                    "expires_in": expires,
                                    "token_type": "Bearer",
                                }
                                code = 200
                            else:
                                value, code = {"error": "temporarily_unavailable"}, 503
                except (OSError, KeyError, TypeError, ValueError):
                    value, code = {"error": "temporarily_unavailable"}, 503
                data = json.dumps(value).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Cache-Control", "no-store")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

        self.relay_server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.relay_server.block_on_close = False
        threading.Thread(target=self.relay_server.serve_forever, daemon=True).start()
        return f"http://127.0.0.1:{self.relay_server.server_port}"

    def check_broker(self):
        if not self.config["broker_url"]:
            token = self.config.pop("drive_access", {})
            if not token.get("access_token") or token["expires_at"] < time.time() + 30:
                raise WorkerError("No current Drive token was delivered to the Colab runtime.")
            self.relay_lease = self.config["broker_token"]
            self.drive_token_file.write_text(json.dumps(token))
            self.drive_token_file.chmod(0o600)
            return
        request = urllib.request.Request(
            self.config["broker_url"] + "/token",
            data=b"grant_type=refresh_token&refresh_token=probe",
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        for attempt in range(3):
            try:
                with OPENER.open(request, timeout=8):
                    raise WorkerError("Broker accepted a synthetic invalid lease.")
            except urllib.error.HTTPError as error:
                if error.code == 400 and b'"invalid_grant"' in error.read(512):
                    return
                reason = f"HTTP {error.code}"
            except OSError as error:
                reason = (
                    type(error.reason).__name__
                    if isinstance(error, urllib.error.URLError)
                    else type(error).__name__
                )
            if attempt < 2:
                time.sleep(1)
        raise WorkerError(f"Colab could not reach the Google Drive token broker: {reason}.")

    def drive_mounts(self):
        self.record("mounting_drive", 25 if not self.cpu_only else 55)
        if not self.config["folders"]:
            raise WorkerError("No Drive mappings were configured.")
        if self.cpu_only:
            # CPU download mode streams directly via rclone rcat/moveto; verify remote readability only.
            kinds = [k for k in self.config["folders"] if k != "bundle"]

            def probe_remote(kind):
                self.run(
                    [*self.rc, "lsjson", f"{kind}:", "--max-depth", "1"],
                    35,
                    f"Drive folder {kind} is not readable.",
                )

            with ThreadPoolExecutor(max_workers=min(6, max(1, len(kinds)))) as executor:
                for fut in [executor.submit(probe_remote, k) for k in kinds]:
                    fut.result()
            self.state["mounts"] = sorted(kinds)
            return

        mounts = self.root / "mnt"
        mounts.mkdir()
        kinds = list(self.config["folders"])
        for kind in kinds:
            dest = mounts / kind
            dest.mkdir()
            writable = kind in ("input", "output", "workflows")
            port = free_port() if writable else None
            flags = (
                [
                    "--read-only",
                    "--dir-cache-time",
                    "30s",
                    "--buffer-size",
                    "32M",
                    "--vfs-read-chunk-size",
                    "32M",
                    "--vfs-read-chunk-size-limit",
                    "256M",
                ]
                if not writable
                else [
                    "--dir-cache-time",
                    "8s",
                    "--vfs-cache-mode",
                    "writes",
                    "--vfs-write-back",
                    "1s",
                    "--cache-dir",
                    str(self.root / "cache" / kind),
                    "--rc",
                    "--rc-no-auth",
                    "--rc-addr",
                    f"127.0.0.1:{port}",
                ]
            )
            process = self.spawn(
                f"mount-{kind}",
                [
                    *self.rc,
                    "mount",
                    f"{kind}:",
                    dest,
                    "--poll-interval",
                    "0",
                    *flags,
                ],
            )
            self.mounts[kind] = (dest, process, port)

        def mount_error(kind, process):
            messages = (
                (self.root / f"mount-{kind}.log").read_text(errors="replace").lower()[-12000:]
            )
            if any(
                word in messages
                for word in ("operation not permitted", "permission denied", "device not found")
            ):
                cause = "FUSE permissions or device unavailable"
            elif "invalid_grant" in messages or "refresh token" in messages:
                cause = "Drive token refresh rejected"
            elif "timeout" in messages or "deadline exceeded" in messages:
                cause = "Drive or token request timed out"
            elif "status code 403" in messages or "googleapi: error 403" in messages:
                cause = "Google Drive refused permission"
            else:
                cause = (
                    "rclone exited"
                    if process.poll() is not None
                    else "rclone did not finish mounting"
                )
            return WorkerError(f"Drive mount failed for {kind}: {cause}.")

        pending = set(kinds)
        deadline = time.monotonic() + 35.0
        while pending and time.monotonic() < deadline:
            for kind in list(pending):
                dest, process, _ = self.mounts[kind]
                if process.poll() is not None:
                    raise mount_error(kind, process)
                if dest.is_mount():
                    pending.discard(kind)
            if pending:
                time.sleep(0.15)
        for kind in kinds:
            dest, process, _ = self.mounts[kind]
            if process.poll() is not None or not dest.is_mount():
                raise mount_error(kind, process)

        def probe_mount(kind):
            dest = self.mounts[kind][0]
            self.run(["ls", "-A", "--", dest], 35, f"Drive folder {kind} is mounted but unreadable.")

        with ThreadPoolExecutor(max_workers=min(8, max(1, len(kinds)))) as executor:
            futures = [executor.submit(probe_mount, k) for k in kinds]
            for fut in futures:
                fut.result()

        for kind, files in self.config["required_models"].items():
            for name in files:
                if not (self.mounts[kind][0] / name).is_file():
                    raise WorkerError(f"Required model is not visible after mounting: {kind}/{name}.")
        self.state["mounts"] = sorted(self.mounts)

    def install_comfy(self):
        self.record("restoring_comfyui", 45)
        comfy = self.root / "ComfyUI"
        if "bundle" in self.mounts:
            src = self.mounts["bundle"][0]
            archive, requirements = (
                self.root / "ComfyUI-Colab.tar.gz",
                self.root / "colab-requirements.txt",
            )

            def fetch_bundle_file(target, hash_key):
                if self.rc:
                    self.run(
                        [
                            *self.rc,
                            "copyto",
                            f"bundle:{target.name}",
                            target,
                            "--multi-thread-streams",
                            "6",
                            "--multi-thread-cutoff",
                            "16Mi",
                            "--multi-thread-chunk-size",
                            "32Mi",
                        ],
                        420,
                        f"Could not copy {target.name} from Drive.",
                    )
                else:
                    self.run(
                        ["cp", "--", src / target.name, target],
                        420,
                        f"Could not copy {target.name} from Drive.",
                    )
                if file_digest(target) != self.config[hash_key]:
                    raise WorkerError(f"SHA-256 mismatch for {target.name}.")

            with ThreadPoolExecutor(max_workers=2) as executor:
                f1 = executor.submit(fetch_bundle_file, archive, "bundle_sha256")
                f2 = executor.submit(fetch_bundle_file, requirements, "requirements_sha256")
                f1.result()
                f2.result()
            unpack(archive, self.root)
            archive.unlink()
        else:
            comfy.mkdir()
            target_commit = self.config.get("plugin_comfy_commit") or COMFY_COMMIT
            self.run(["git", "init", "-q", comfy], 20, "Could not initialize ComfyUI source checkout.")
            self.run(
                [
                    "git",
                    "-C",
                    comfy,
                    "fetch",
                    "--depth=1",
                    "https://github.com/Comfy-Org/ComfyUI.git",
                    target_commit,
                ],
                240,
                "Could not download pinned ComfyUI source.",
            )
            self.run(
                ["git", "-C", comfy, "checkout", "--detach", "FETCH_HEAD"],
                30,
                "Could not check out ComfyUI.",
            )
            requirements = comfy / "requirements.txt"
        if not (comfy / "main.py").is_file():
            raise WorkerError("ComfyUI source package has no main.py.")
        venv = self.root / "venv"
        self.run(
            [self.uv, "venv", "--seed", "--system-site-packages", "--python", sys.executable, venv],
            80,
            "Could not create the ComfyUI virtual environment.",
        )
        python = venv / "bin" / "python"
        freeze = self.run(
            [sys.executable, "-m", "pip", "list", "--format=freeze"],
            30,
            "Could not inventory core Colab dependencies.",
            capture=True,
        ).decode()
        constraints = self.root / "constraints.txt"
        constraints.write_text(
            "\n".join(line for line in freeze.splitlines() if line.partition("==")[0].lower() in CORE)
            + "\n",
            encoding="utf-8",
        )
        try:
            self.run(
                [
                    self.uv,
                    "pip",
                    "install",
                    "--python",
                    python,
                    "--constraint",
                    constraints,
                    "--requirement",
                    requirements,
                ],
                360,
                "ComfyUI dependencies could not be installed with uv.",
                cwd=comfy,
                log_name="dependencies.log",
            )
        except WorkerError:
            self.run(
                [
                    python,
                    "-m",
                    "pip",
                    "install",
                    "--disable-pip-version-check",
                    "--constraint",
                    constraints,
                    "--requirement",
                    requirements,
                ],
                650,
                "ComfyUI dependencies could not be installed with the Colab GPU packages pinned.",
                cwd=comfy,
                log_name="dependencies.log",
            )
        self.run(
            [python, "-c", "import torch, torchvision; assert torch.cuda.is_available()"],
            60,
            "PyTorch could not use the assigned GPU.",
        )
        self.comfy_dir = comfy
        self.comfy_python = python
        self.comfy_constraints = constraints
        self.install_plugin_nodes(comfy, python, constraints)
        return comfy, python

    def install_plugin_nodes(self, comfy, python, constraints):
        nodes = self.config.get("plugin_nodes") or []
        extra_pip = self.config.get("plugin_extra_pip") or []
        if not nodes and not extra_pip:
            return
        self.record("installing_plugin_nodes", 56)
        custom_nodes_dir = comfy / "custom_nodes"
        custom_nodes_dir.mkdir(parents=True, exist_ok=True)

        def setup_node(node):
            name = node["name"]
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", name):
                raise WorkerError(f"Unsafe plugin node directory name: {name}.")
            dest = custom_nodes_dir / name
            if dest.exists():
                shutil.rmtree(dest)
            repo = node["repo"]
            commit = node.get("commit")
            ref = node.get("ref")
            if commit:
                dest.mkdir(parents=True, exist_ok=True)
                self.run(["git", "init", "-q", dest], 20, f"Could not init git for node {name}.")
                self.run(
                    [
                        "git",
                        "-c",
                        "core.hooksPath=/dev/null",
                        "-C",
                        dest,
                        "fetch",
                        "--depth=1",
                        repo,
                        commit,
                    ],
                    180,
                    f"Could not fetch pinned commit for custom node {name}.",
                )
                self.run(
                    ["git", "-c", "core.hooksPath=/dev/null", "-C", dest, "checkout", "--detach", "FETCH_HEAD"],
                    30,
                    f"Could not check out custom node {name}.",
                )
            elif ref:
                try:
                    self.run(
                        [
                            "git",
                            "-c",
                            "core.hooksPath=/dev/null",
                            "clone",
                            "--depth=1",
                            "--branch",
                            ref,
                            "--single-branch",
                            repo,
                            dest,
                        ],
                        180,
                        f"Could not clone custom node {name} ({ref}).",
                    )
                except WorkerError:
                    if dest.exists():
                        shutil.rmtree(dest)
                    dest.mkdir(parents=True, exist_ok=True)
                    self.run(["git", "init", "-q", dest], 20, f"Could not init git for node {name}.")
                    self.run(
                        [
                            "git",
                            "-c",
                            "core.hooksPath=/dev/null",
                            "-C",
                            dest,
                            "fetch",
                            "--depth=1",
                            repo,
                            ref,
                        ],
                        180,
                        f"Could not fetch custom node {name} ({ref}).",
                    )
                    self.run(
                        [
                            "git",
                            "-c",
                            "core.hooksPath=/dev/null",
                            "-C",
                            dest,
                            "checkout",
                            "--detach",
                            "FETCH_HEAD",
                        ],
                        30,
                        f"Could not check out custom node {name}.",
                    )
            else:
                self.run(
                    ["git", "-c", "core.hooksPath=/dev/null", "clone", "--depth=1", repo, dest],
                    180,
                    f"Could not clone custom node {name}.",
                )

            dest_root = dest.resolve()
            for cf in node.get("config_files") or []:
                rel = str(cf.get("target", "")).strip()
                while rel.startswith("./"):
                    rel = rel[2:]
                if not rel or rel.startswith("/") or any(p in ("", ".", "..", ".git") for p in rel.split("/")):
                    raise WorkerError(f"Unsafe config file target in custom node {name}.")
                target_file = (dest_root / rel).resolve()
                if dest_root not in target_file.parents:
                    raise WorkerError(f"Unsafe config file target in custom node {name}.")
                target_file.parent.mkdir(parents=True, exist_ok=True)
                target_file.write_text(str(cf.get("content", "")), encoding="utf-8")

            reqs = []
            if node.get("install_requirements", True):
                req_rel = str(node.get("requirements_file") or "requirements.txt").strip()
                while req_rel.startswith("./"):
                    req_rel = req_rel[2:]
                if req_rel and not req_rel.startswith("/") and not any(p in ("", ".", "..") for p in req_rel.split("/")):
                    req_file = (dest_root / req_rel).resolve()
                else:
                    req_file = dest_root
                if dest_root in req_file.parents and req_file.is_file():
                    skipped = []
                    for line in req_file.read_text(encoding="utf-8", errors="ignore").splitlines():
                        cleaned = line.split("#", 1)[0].strip()
                        if not cleaned:
                            continue
                        spec = _valid_pip_spec(cleaned, allow_markers=True)
                        if spec is not None:
                            reqs.append(spec)
                        else:
                            skipped.append(cleaned[:160])
                    if skipped:
                        with contextlib.suppress(OSError):
                            with (self.root / "plugin-dependencies.log").open("a", encoding="utf-8") as lf:
                                for item in skipped:
                                    lf.write(f"[skipped requirement in {name}] {item}\n")
            for pkg in node.get("pip") or []:
                spec = _valid_pip_spec(pkg)
                if spec is not None:
                    reqs.append(spec)
            return reqs

        collected = [spec for p in extra_pip if (spec := _valid_pip_spec(p)) is not None]
        if nodes:
            with ThreadPoolExecutor(max_workers=min(4, len(nodes))) as executor:
                for node_reqs in executor.map(setup_node, nodes):
                    for r in node_reqs:
                        if r not in collected:
                            collected.append(r)

        if collected:
            plugin_reqs = self.root / "plugin-requirements.txt"
            plugin_reqs.write_text("\n".join(collected) + "\n", encoding="utf-8")
            try:
                self.run(
                    [
                        self.uv,
                        "pip",
                        "install",
                        "--python",
                        python,
                        "--constraint",
                        constraints,
                        "--requirement",
                        plugin_reqs,
                    ],
                    360,
                    "Plugin custom node dependencies could not be installed with uv.",
                    cwd=comfy,
                    log_name="plugin-dependencies.log",
                )
            except WorkerError:
                self.run(
                    [
                        python,
                        "-m",
                        "pip",
                        "install",
                        "--disable-pip-version-check",
                        "--constraint",
                        constraints,
                        "--requirement",
                        plugin_reqs,
                    ],
                    480,
                    "Plugin custom node dependencies could not be installed.",
                    cwd=comfy,
                    log_name="plugin-dependencies.log",
                )

    def stage_required_models(self, record_progress=True):
        jobs = []
        optional_jobs = []
        seen = set()
        stage_kinds = (
            "diffusion_models",
            "text_encoders",
            "vae",
            "checkpoints",
            "loras",
            "upscale_models",
            "ultralytics",
            "ultralytics_bbox",
        )
        for kind in stage_kinds:
            if kind not in self.mounts:
                continue
            for name in self.config.get("required_models", {}).get(kind, []):
                source = self.mounts[kind][0] / name
                if source.is_file():
                    jobs.append((kind, name, source.stat().st_size, True))
                    seen.add((kind, name))
        for kind, names in (self.config.get("plugin_preload_models") or {}).items():
            if kind not in self.mounts:
                continue
            for name in names:
                if (kind, name) in seen:
                    continue
                source = self.mounts[kind][0] / name
                if source.is_file():
                    optional_jobs.append((kind, name, source.stat().st_size, False))
                    seen.add((kind, name))

        required_bytes = sum(size for _, _, size, _ in jobs)
        free_bytes = shutil.disk_usage(self.root).free
        if jobs and free_bytes < required_bytes + 5 * 1024**3:
            raise WorkerError("Not enough instance disk space to cache the required model weights.")

        remaining_budget = max(0, free_bytes - required_bytes - 5 * 1024**3)
        for kind, name, size, mandatory in optional_jobs:
            if size <= remaining_budget:
                jobs.append((kind, name, size, mandatory))
                required_bytes += size
                remaining_budget -= size

        if "loras" in self.mounts and free_bytes > required_bytes + 25 * 1024**3:
            lora_budget = 8 * 1024**3
            lora_root = self.mounts["loras"][0]
            with contextlib.suppress(OSError):
                lora_files = sorted(
                    (
                        p
                        for p in lora_root.rglob("*")
                        if p.is_file() and p.suffix.lower() in (".safetensors", ".pt", ".pth", ".bin")
                    ),
                    key=lambda p: p.stat().st_size,
                )
                for p in lora_files:
                    rel = p.relative_to(lora_root).as_posix()
                    if ("loras", rel) in seen:
                        continue
                    sz = p.stat().st_size
                    if sz <= lora_budget:
                        jobs.append(("loras", rel, sz, False))
                        seen.add(("loras", rel))
                        lora_budget -= sz

        if not jobs:
            return
        if record_progress:
            self.record("caching_required_models", 62)

        def fetch(job):
            kind, name, size, mandatory = job
            local = self.root / "fast-models" / kind / name
            if local.is_file() and local.stat().st_size == size:
                return
            local.parent.mkdir(parents=True, exist_ok=True)
            temp = local.with_suffix(".partial")
            try:
                self.run(
                    [
                        *self.rc,
                        "copyto",
                        f"{kind}:{name}",
                        temp,
                        "--multi-thread-streams",
                        "6",
                        "--multi-thread-cutoff",
                        "32Mi",
                        "--multi-thread-chunk-size",
                        "64Mi",
                    ],
                    480,
                    f"Could not cache required {kind} weight on the instance disk.",
                )
                if temp.stat().st_size != size:
                    raise WorkerError(f"Cached {kind} weight does not match its Drive size.")
                temp.replace(local)
            except WorkerError:
                if mandatory:
                    raise
            finally:
                temp.unlink(missing_ok=True)

        with ThreadPoolExecutor(max_workers=4) as executor:
            for _ in executor.map(fetch, jobs):
                self.snapshot()

    def sync_comfy_settings(self, *, restore):
        if self.cpu_only or "logs" not in self.config.get("folders", {}):
            return
        local = self.root / "user" / "default" / COMFY_SETTINGS
        remote = f"logs:.xicolab/{COMFY_SETTINGS}"
        src, dst = (remote, str(local)) if restore else (str(local), remote)
        action = "restore" if restore else "save"
        try:
            if not restore:
                try:
                    contents = local.read_bytes()
                except FileNotFoundError:
                    return
                if hashlib.sha256(contents).hexdigest() == self.comfy_settings_digest:
                    return
                if not isinstance(json.loads(contents), dict):
                    raise ValueError("Expected a settings object")
            # The shutdown deadline still allows this transfer after the runtime limit fires.
            result = subprocess.run(
                [*self.rc, "copyto", src, dst, "--ignore-times"],
                timeout=25,
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                check=False,
            )
            # rclone exit 3/4 means the saved directory or file does not yet exist.
            if restore and result.returncode in (3, 4):
                return
            if result.returncode:
                raise WorkerError(f"Could not {action} ComfyUI settings in Google Drive.")
            if restore:
                self.comfy_settings_digest = file_digest(local)
        except (OSError, ValueError, subprocess.TimeoutExpired):
            raise WorkerError(f"Could not {action} ComfyUI settings in Google Drive.") from None

    def apply_plugin_comfy_settings(self, user):
        defaults = self.config.get("plugin_comfy_settings")
        if not isinstance(defaults, dict) or not defaults:
            return
        local = user / "default" / COMFY_SETTINGS
        current = {}
        if local.is_file():
            with contextlib.suppress(OSError, ValueError):
                loaded = json.loads(local.read_text(encoding="utf-8"))
                if isinstance(loaded, dict):
                    current = loaded
        changed = False
        for key, value in defaults.items():
            if key not in current:
                current[key] = value
                changed = True
        if changed:
            local.parent.mkdir(parents=True, exist_ok=True)
            local.write_text(json.dumps(current, ensure_ascii=False, indent=2), encoding="utf-8")

    def start_comfy(self, comfy, python):
        self.record("starting_and_verifying_comfyui", 70)
        user = self.root / "user"
        (user / "default").mkdir(parents=True, exist_ok=True)
        self.sync_comfy_settings(restore=True)
        self.apply_plugin_comfy_settings(user)
        workflows = user / "default" / "workflows"
        if "workflows" in self.mounts and not workflows.is_symlink():
            workflows.symlink_to(self.mounts["workflows"][0], target_is_directory=True)
        paths = self.root / "extra_model_paths.yaml"
        model_paths = {
            kind: str(value[0])
            for kind, value in self.mounts.items()
            if kind in self.config["model_kinds"]
        }
        local_models = {}
        drive_only_models = {}
        for kind, drive_path_str in model_paths.items():
            fast_dir = self.root / "fast-models" / kind
            if fast_dir.is_dir():
                drive_root = Path(drive_path_str)
                with contextlib.suppress(OSError):
                    for src in drive_root.rglob("*"):
                        if not src.is_file():
                            continue
                        rel = src.relative_to(drive_root)
                        dst = fast_dir / rel
                        if not dst.exists() and not dst.is_symlink():
                            dst.parent.mkdir(parents=True, exist_ok=True)
                            dst.symlink_to(src)
                local_models[kind] = str(fast_dir)
            else:
                drive_only_models[kind] = drive_path_str
        paths.write_text(
            json.dumps(
                {
                    "xicolab_drive": {"is_default": True, **drive_only_models},
                    "xicolab_fast_disk": {"is_default": True, **local_models},
                }
            ),
            encoding="utf-8",
        )
        opts = []
        for kind in ("input", "output"):
            if kind in self.mounts:
                opts += [f"--{kind}-directory", self.mounts[kind][0]]
        self.comfy_dir = comfy
        self.comfy_python = python
        self.comfy_cmd = [
            python,
            comfy / "main.py",
            "--listen",
            "127.0.0.1",
            "--port",
            self.comfy_port,
            "--offline",
            "--user-directory",
            user,
            "--extra-model-paths-config",
            paths,
            *opts,
        ]
        self.comfy = self.spawn("comfyui", self.comfy_cmd, cwd=comfy)
        for _ in range(260):
            code = self.comfy.poll()
            if code is not None:
                raise WorkerError(startup_error(self.root / "comfyui.log", code))
            try:
                local_json(self.comfy_port, "/queue", timeout=2)
                break
            except (OSError, ValueError):
                time.sleep(0.4)
        else:
            raise WorkerError("ComfyUI did not become ready in time.")
        log = self.root / "comfyui.log"
        if "bundle" in self.mounts and "IMPORT FAILED" in log.read_text(errors="replace"):
            raise WorkerError("At least one bundled ComfyUI custom node failed to import.")
        if self.config["required_nodes"]:
            nodes = local_json(self.comfy_port, "/object_info", timeout=30)
            missing = sorted(set(self.config["required_nodes"]) - nodes.keys())
            if missing:
                raise WorkerError("Expected ComfyUI nodes not loaded: " + ", ".join(missing)[:280])
        available = local_json(self.comfy_port, "/models")
        for kind, files in self.config["required_models"].items():
            if kind in available:
                listed = local_json(self.comfy_port, f"/models/{kind}", timeout=15)
                if set(files) - set(listed):
                    raise WorkerError(f"ComfyUI did not enumerate required model files for {kind}.")

    def admin(self):
        worker = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_GET(self):
                if worker.cpu_only and self.path in ("/queue", "/"):
                    body = (
                        {"queue_running": [], "queue_pending": [], "mode": "cpu_download"}
                        if self.path == "/queue"
                        else {"ok": True, "mode": "cpu_download"}
                    )
                    data = json.dumps(body).encode()
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Cache-Control", "no-store")
                    self.send_header("Content-Length", str(len(data)))
                    self.end_headers()
                    self.wfile.write(data)
                    return
                self.send_error(404)

            def do_POST(self):
                token = self.headers.get("Authorization", "")
                if not hmac.compare_digest(
                    token.encode(), f"Bearer {worker.config['worker_key']}".encode()
                ):
                    self.send_error(401)
                    return
                try:
                    size = int(self.headers.get("Content-Length", "0"))
                    max_size = (
                        2_200_000
                        if self.path in ("/_xicolab/sync_node", "/_xicolab/sync_core")
                        else 64_000
                    )
                    if not 0 < size <= max_size:
                        raise ValueError
                    payload = json.loads(self.rfile.read(size))
                    code, body = worker.command(self.path, payload)
                except (KeyError, ValueError, TypeError, AttributeError):
                    code, body = 400, {"error": "Invalid request."}
                data = json.dumps(body).encode()
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Cache-Control", "no-store")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

        self.control_server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.control_server.block_on_close = False
        threading.Thread(target=self.control_server.serve_forever, daemon=True).start()
        return self.control_server.server_port

    def _consume_quick_tunnel_file(self):
        if not self.quick_tunnel_file.is_file():
            return None
        raw = None
        with contextlib.suppress(OSError):
            raw = self.quick_tunnel_file.read_bytes()
        with contextlib.suppress(OSError):
            self.quick_tunnel_file.unlink(missing_ok=True)
        return valid_quick_tunnel(raw)

    @staticmethod
    def _provision_quick_tunnel_direct():
        req = urllib.request.Request(
            QUICK_TUNNEL_URL,
            data=b"",
            headers={"Content-Type": "application/json", "User-Agent": QUICK_TUNNEL_UA},
            method="POST",
        )
        try:
            with OPENER.open(req, timeout=15) as reply:
                raw = reply.read(32_769)
            clean = valid_quick_tunnel(raw)
            return (clean, None) if clean else (None, "quick tunnel response error")
        except urllib.error.HTTPError as error:
            if error.code == 429:
                return None, "rate limited (HTTP 429)"
            return None, f"HTTP {error.code}"
        except OSError:
            return None, "quick tunnel request failed"

    def _acquire_quick_tunnel(self, seq):
        delays = (3.0, 5.0, 7.0, 10.0, 12.0, 15.0, 15.0, 20.0, 20.0)
        last_reason = "quick tunnel request failed"
        with self.lock:
            self.state["need_quick_tunnel"] = seq
            self.snapshot()
        try:
            for attempt in range(len(delays) + 1):
                supplied = self._consume_quick_tunnel_file()
                if supplied:
                    return supplied, None
                direct, reason = self._provision_quick_tunnel_direct()
                if direct:
                    return direct, None
                if reason:
                    last_reason = reason
                if attempt >= len(delays):
                    break
                wait_until = time.monotonic() + delays[attempt]
                while time.monotonic() < wait_until:
                    supplied = self._consume_quick_tunnel_file()
                    if supplied:
                        return supplied, None
                    time.sleep(min(0.5, max(0.05, wait_until - time.monotonic())))
            supplied = self._consume_quick_tunnel_file()
            if supplied:
                return supplied, None
            return None, last_reason
        finally:
            with self.lock:
                self.state["need_quick_tunnel"] = 0
                self.snapshot()

    @staticmethod
    def _start_quick_service(payload_bytes):
        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_POST(self):
                if self.path != "/tunnel":
                    self.send_error(404)
                    return
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(payload_bytes)))
                self.end_headers()
                self.wfile.write(payload_bytes)

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        server.block_on_close = False
        threading.Thread(target=server.serve_forever, daemon=True).start()
        return server

    def publish(self):
        self.record("checking_authenticated_tunnel", 88)
        control, ingress = self.admin(), free_port()
        password = self.config.pop("password")
        result = subprocess.run(
            ["openssl", "passwd", "-6", "-stdin"],
            input=password + "\n",
            text=True,
            capture_output=True,
            timeout=10,
            check=True,
        )
        (self.root / "users").write_text(f"xicolab:{result.stdout.strip()}\n", encoding="ascii")
        upstream = control if self.cpu_only else self.comfy_port
        config = self.root / "nginx.conf"
        config.write_text(nginx_config(self.root, ingress, upstream, control), encoding="utf-8")
        self.proxy = self.spawn("proxy", [self.nginx, "-p", self.root, "-c", config])
        digest = base64.b64encode(f"xicolab:{password}".encode()).decode()
        url = f"http://127.0.0.1:{ingress}"
        self.check_ingress(url, digest)
        tool = self.cloudflared or self.binary("cloudflared", TUNNEL)
        cf = self.root / "cloudflared.yml"
        cf.write_text("{}\n")
        public_url = None
        last_code = None
        ran_cloudflared = False
        provision_reason = ""
        rounds = ((1, ("http2", "quic")), (2, ("http2",)))
        for seq, protocols in rounds:
            payload, reason = self._acquire_quick_tunnel(seq)
            if not payload:
                provision_reason = reason or provision_reason
                break
            for protocol in protocols:
                qs = self._start_quick_service(payload)
                try:
                    ran_cloudflared = True
                    self.tunnel = self.spawn(
                        "tunnel",
                        [
                            tool,
                            "tunnel",
                            "--config",
                            cf,
                            "--no-autoupdate",
                            "--protocol",
                            protocol,
                            "--quick-service",
                            f"http://127.0.0.1:{qs.server_port}",
                            "--url",
                            url,
                        ],
                    )
                    candidate = None
                    last_code = None
                    for _ in range(90):
                        code = self.tunnel.poll()
                        if code is not None:
                            last_code = code
                            break
                        log = ""
                        with contextlib.suppress(OSError):
                            log = (self.root / "tunnel.log").read_text(errors="replace")[-30000:]
                        match = re.search(r"https://[a-z0-9-]+\.trycloudflare\.com\b", log)
                        if match and "Registered tunnel connection" in log:
                            candidate = match.group(0)
                            break
                        time.sleep(0.5)
                    if candidate:
                        time.sleep(2.5)
                        if self.tunnel.poll() is None:
                            public_url = candidate
                            break
                        last_code = self.tunnel.poll()
                finally:
                    qs.shutdown()
                    qs.server_close()
                proc = self.tunnel
                if proc.poll() is None:
                    proc.terminate()
                    try:
                        proc.wait(timeout=3)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        with contextlib.suppress(subprocess.TimeoutExpired):
                            proc.wait(timeout=2)
                with self.lock:
                    self.processes = [p for p in self.processes if p is not proc]
            if public_url:
                break
        if not public_url:
            if ran_cloudflared:
                raise WorkerError(tunnel_error(self.root / "tunnel.log", last_code))
            if provision_reason:
                raise WorkerError(f"Cloudflare did not establish the public tunnel ({provision_reason}).")
            raise WorkerError("Cloudflare did not establish the public tunnel.")
        self.last_active = time.monotonic()
        self.record("ready", 100, state="running", url=public_url, health="ok")

    @staticmethod
    def check_ingress(url, digest):
        for _ in range(20):
            try:
                with OPENER.open(url + "/queue", timeout=4):
                    raise WorkerError("Ingress accepted an anonymous request.")
            except urllib.error.HTTPError as error:
                if error.code == 401:
                    try:
                        req = urllib.request.Request(
                            url + "/queue", headers={"Authorization": f"Basic {digest}"}
                        )
                        with OPENER.open(req, timeout=5) as reply:
                            queue = json.load(reply)
                        if "queue_running" in queue and "queue_pending" in queue:
                            return
                    except (OSError, ValueError):
                        pass
            except OSError:
                pass
            time.sleep(0.6)
        raise WorkerError("Ingress did not pass anonymous and authorized health checks.")

    def command(self, path, data):
        if path == "/_xicolab/comfy_logs":
            return self.read_comfy_logs(
                source=str(data.get("source") or "comfyui"),
                tail=int(data.get("tail") or 200),
            )
        if path == "/_xicolab/restart_comfy":
            timeout_s = int(data.get("timeout_seconds") or 90)
            return self.restart_comfy(timeout_seconds=max(15, min(240, timeout_s)))
        if path == "/_xicolab/sync_node":
            return self.sync_node_files(
                node_name=str(data.get("node_name") or ""),
                files=data.get("files") or [],
                restart=bool(data.get("restart", False)),
            )
        if path == "/_xicolab/sync_core":
            return self.sync_core_files(
                files=data.get("files") or [],
                restart=bool(data.get("restart", False)),
            )
        if path == "/_xicolab/pip_install":
            return self.install_runtime_pip(
                packages=data.get("packages") or [],
                restart=bool(data.get("restart", False)),
            )
        with self.lock:
            if path == "/_xicolab/idle":
                minutes = data["minutes"]
                if type(minutes) is not int or not 5 <= minutes <= 120:
                    return 422, {"error": "Invalid idle timeout."}
                self.config["idle_minutes"] = minutes
                return 200, {"ok": True}
            if path == "/_xicolab/drain":
                if not self.activity_blocked:
                    self.activity_blocked = True
                    threading.Thread(target=self.drain, daemon=True).start()
                return 200, {"ok": True}
            if path != "/_xicolab/download":
                return 404, {"error": "Not found."}
            if self.activity_blocked or self.state["state"] != "running":
                return 409, {"error": "Worker is not accepting transfers."}
            task = data["id"]
            available_targets = set(self.mounts) | (
                set(self.config.get("folders", {})) if self.cpu_only else set()
            )
            if (
                not re.fullmatch(r"[0-9a-f]{32}", task)
                or data["target"] not in self.config["model_kinds"]
                or data["target"] not in available_targets
            ):
                return 422, {"error": "Missing target mapping or invalid task."}
            if task in self.state["tasks"]:
                return 202, {"id": task}
            if any(t["state"] == "running" for t in self.state["tasks"].values()):
                return 409, {"error": "Another transfer is running."}
            while len(self.state["tasks"]) >= 25:
                del self.state["tasks"][next(iter(self.state["tasks"]))]
            self.state["tasks"][task] = {"id": task, "state": "running", "bytes": 0}
            self.last_active = time.monotonic()
            self.record("download_started", busy=True)
            self.download_thread = threading.Thread(target=self.download, args=(data,), daemon=True)
            self.download_thread.start()
            return 202, {"id": task}

    def read_comfy_logs(self, source="comfyui", tail=200):
        allowed = {
            "comfyui": "comfyui.log",
            "plugin_deps": "plugin-dependencies.log",
            "dependencies": "dependencies.log",
            "startup": "startup.log",
        }
        filename = allowed.get(source)
        if not filename:
            return 422, {"error": "Unknown log source."}
        limit = max(1, min(1000, int(tail)))
        path = self.root / filename
        if not path.is_file():
            return 200, {"source": source, "lines": 0, "text": "", "truncated": False}
        all_lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
        selected = all_lines[-limit:]
        return 200, {
            "source": source,
            "lines": len(selected),
            "text": "\n".join(selected),
            "truncated": len(all_lines) > len(selected),
        }

    def restart_comfy(self, timeout_seconds=90):
        if self.cpu_only or not self.comfy_cmd or not self.comfy_dir:
            return 409, {"error": "ComfyUI is not running on this instance."}
        with self.lock:
            if self.activity_blocked:
                return 409, {"error": "Worker is stopping."}
        with self.comfy_op_lock:
            with self.lock:
                if self.activity_blocked:
                    return 409, {"error": "Worker is stopping."}
                self.restarting_comfy = True
                old_comfy = self.comfy
            try:
                self.record("restarting_comfyui")
                if old_comfy is not None and old_comfy.poll() is None:
                    old_comfy.terminate()
                    try:
                        old_comfy.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        old_comfy.kill()
                        old_comfy.wait(timeout=4)
                with self.lock:
                    if old_comfy is not None:
                        self.processes = [
                            p for p in self.processes if p is not old_comfy and p.poll() is None
                        ]
                    if self.activity_blocked:
                        return 409, {"error": "Worker is stopping."}
                new_comfy = self.spawn("comfyui", self.comfy_cmd, cwd=self.comfy_dir)
                with self.lock:
                    if self.activity_blocked:
                        self.comfy = new_comfy
                        stopping = True
                    else:
                        self.comfy = new_comfy
                        stopping = False
                if stopping:
                    if new_comfy.poll() is None:
                        new_comfy.terminate()
                        with contextlib.suppress(subprocess.TimeoutExpired):
                            new_comfy.wait(timeout=4)
                    return 409, {"error": "Worker is stopping."}
                deadline = time.monotonic() + max(15, min(240, int(timeout_seconds)))
                while time.monotonic() < deadline:
                    if self.activity_blocked:
                        if new_comfy.poll() is None:
                            new_comfy.terminate()
                            with contextlib.suppress(subprocess.TimeoutExpired):
                                new_comfy.wait(timeout=4)
                        return 409, {"error": "Worker is stopping."}
                    code = new_comfy.poll()
                    if code is not None:
                        err = startup_error(self.root / "comfyui.log", code)
                        with self.lock:
                            self.last_active = time.monotonic()
                            self.comfy_restart_failed = True
                            self.record("comfyui_restart_failed", health="degraded")
                        return 500, {"error": err}
                    try:
                        local_json(self.comfy_port, "/queue", timeout=2)
                        with self.lock:
                            if self.activity_blocked:
                                return 409, {"error": "Worker is stopping."}
                            self.last_active = time.monotonic()
                            self.comfy_restart_failed = False
                            self.record("comfyui_restarted", health="ok")
                        return 200, {"ok": True, "restarted": True, "port": self.comfy_port}
                    except (OSError, ValueError):
                        time.sleep(0.4)
                with self.lock:
                    self.last_active = time.monotonic()
                    self.comfy_restart_failed = True
                    self.record("comfyui_restart_failed", health="degraded")
                return 504, {"error": "ComfyUI did not become ready before restart timeout."}
            except Exception:
                with self.lock:
                    self.comfy_restart_failed = True
                    self.record("comfyui_restart_failed", health="degraded")
                raise
            finally:
                with self.lock:
                    self.restarting_comfy = False

    @staticmethod
    def _apply_synced_files(base_dir: Path, files: list):
        base_root = base_dir.resolve()
        written, deleted = [], []
        for entry in files:
            rel = str(entry.get("path", "")).strip()
            while rel.startswith("./"):
                rel = rel[2:]
            if (
                not rel
                or rel.startswith("/")
                or any(c in rel for c in "\\:\r\n\x00")
                or any(p in ("", ".", "..", ".git") for p in rel.split("/"))
            ):
                raise WorkerError(f"Unsafe relative path: {rel!r}")
            target = (base_root / rel).resolve()
            if base_root not in target.parents:
                raise WorkerError(f"Path escapes target directory: {rel!r}")
            if entry.get("delete"):
                if target.is_file():
                    target.unlink()
                    deleted.append(rel)
            else:
                content = entry.get("content")
                if not isinstance(content, str):
                    raise WorkerError(f"Missing text content for {rel!r}")
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(content, encoding="utf-8")
                written.append(rel)
        return written, deleted

    def sync_node_files(self, node_name: str, files: list, restart: bool = False):
        if self.cpu_only or not self.comfy_dir:
            return 409, {"error": "ComfyUI is not running on this instance."}
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", node_name):
            return 422, {"error": "Invalid custom node directory name."}
        if not isinstance(files, list) or not 1 <= len(files) <= 50:
            return 422, {"error": "Provide 1 to 50 file entries."}
        dest = self.comfy_dir / "custom_nodes" / node_name
        dest.mkdir(parents=True, exist_ok=True)
        try:
            written, deleted = self._apply_synced_files(dest, files)
        except WorkerError as err:
            return 422, {"error": str(err)}
        self.last_active = time.monotonic()
        restarted = False
        if restart:
            code, res = self.restart_comfy()
            if code != 200:
                return code, {**res, "written": written, "deleted": deleted}
            restarted = True
        return 200, {
            "ok": True,
            "node": node_name,
            "written": written,
            "deleted": deleted,
            "restarted": restarted,
        }

    def sync_core_files(self, files: list, restart: bool = False):
        if not self.config.get("dev_mode"):
            return 403, {"error": "Core source syncing requires dev_mode to be enabled."}
        if self.cpu_only or not self.comfy_dir:
            return 409, {"error": "ComfyUI is not running on this instance."}
        if not isinstance(files, list) or not 1 <= len(files) <= 30:
            return 422, {"error": "Provide 1 to 30 file entries."}
        try:
            written, deleted = self._apply_synced_files(self.comfy_dir, files)
        except WorkerError as err:
            return 422, {"error": str(err)}
        self.last_active = time.monotonic()
        restarted = False
        if restart:
            code, res = self.restart_comfy()
            if code != 200:
                return code, {**res, "written": written, "deleted": deleted}
            restarted = True
        return 200, {"ok": True, "written": written, "deleted": deleted, "restarted": restarted}

    def install_runtime_pip(self, packages: list, restart: bool = False):
        if self.cpu_only or not self.comfy_dir or not self.comfy_python or not self.comfy_constraints:
            return 409, {"error": "ComfyUI environment is not ready."}
        if not isinstance(packages, list) or not 1 <= len(packages) <= 20:
            return 422, {"error": "Provide 1 to 20 package specs."}
        cleaned = []
        for raw in packages:
            spec = str(raw).strip()
            if (
                not spec
                or spec.startswith("-")
                or len(spec) > 160
                or not PIP_SPEC_RE.fullmatch(spec)
                or any(tok in spec for tok in FORBIDDEN_PIP_TOKENS)
            ):
                return 422, {"error": f"Unsupported pip requirement: {spec!r}"}
            head = re.split(r"[<>=!~;\[\s(]", spec, maxsplit=1)[0].lower()
            if head in CORE:
                return 422, {"error": f"Core GPU package {head!r} cannot be overridden."}
            cleaned.append(spec)
        with self.comfy_op_lock:
            try:
                if self.uv:
                    self.run(
                        [
                            self.uv,
                            "pip",
                            "install",
                            "--python",
                            self.comfy_python,
                            "--constraint",
                            self.comfy_constraints,
                            *cleaned,
                        ],
                        240,
                        "Could not install requested packages with uv.",
                        cwd=self.comfy_dir,
                        log_name="plugin-dependencies.log",
                    )
                else:
                    self.run(
                        [
                            self.comfy_python,
                            "-m",
                            "pip",
                            "install",
                            "--disable-pip-version-check",
                            "--constraint",
                            self.comfy_constraints,
                            *cleaned,
                        ],
                        300,
                        "Could not install requested packages.",
                        cwd=self.comfy_dir,
                        log_name="plugin-dependencies.log",
                    )
            except WorkerError as err:
                return 500, {"error": str(err)}
        self.last_active = time.monotonic()
        restarted = False
        if restart:
            code, res = self.restart_comfy()
            if code != 200:
                return code, {**res, "installed": cleaned}
            restarted = True
        return 200, {"ok": True, "installed": cleaned, "restarted": restarted}

    def download(self, data):
        task = data["id"]
        item = self.state["tasks"][task]
        last_progress = 0

        def progress(size, expected):
            nonlocal last_progress
            if self.activity_blocked:
                raise transfer.TransferError("Shutdown interrupted the download.")
            if time.monotonic() - last_progress > 3:
                with self.lock:
                    item.update(bytes=size, total_bytes=expected)
                    self.snapshot()
                last_progress = time.monotonic()

        try:
            result = transfer.transfer(
                data,
                data.pop("credential", None),
                self.rc,
                f"{data['target']}:",
                self.config["download_limit"],
                progress,
                task,
            )
            fast_dir = self.root / "fast-models" / data["target"]
            saved_name = result.get("filename")
            if fast_dir.is_dir() and saved_name and data["target"] in self.mounts:
                dst = fast_dir / saved_name
                src = self.mounts[data["target"]][0] / saved_name
                with contextlib.suppress(OSError):
                    if not dst.exists() and not dst.is_symlink():
                        dst.parent.mkdir(parents=True, exist_ok=True)
                        dst.symlink_to(src)
            with self.lock:
                item.update(result, state="succeeded")
                self.record("download_completed")
        except Exception as err:
            with self.lock:
                item.update(
                    state="failed",
                    error=str(err)
                    if isinstance(err, transfer.TransferError)
                    else "Transfer did not complete.",
                )
                self.record("download_failed")
        finally:
            with self.lock:
                self.last_active = time.monotonic()

    def drain(self):
        deadline = time.monotonic() + 58
        with self.lock:
            self.activity_blocked = True
            self.record("draining_drive_writes", state="draining")
        if self.comfy is not None and self.comfy.poll() is None:
            self.comfy.terminate()
            try:
                self.comfy.wait(timeout=8)
            except subprocess.TimeoutExpired:
                self.comfy.kill()
                self.comfy.wait(timeout=4)
        settings_saved = True
        if self.comfy is not None:
            try:
                self.sync_comfy_settings(restore=False)
            except WorkerError:
                settings_saved = False
                self.record("comfy_settings_save_failed")
        all_clear = False
        ports = [port for _, _, port in self.mounts.values() if port]
        while time.monotonic() < deadline:
            try:
                stats = [local_json(port, "/vfs/stats", {}, timeout=2)["diskCache"] for port in ports]
                if (not self.download_thread or not self.download_thread.is_alive()) and all(
                    not any(s[k] for k in ("uploadsQueued", "uploadsInProgress", "erroredFiles"))
                    for s in stats
                ):
                    all_clear = True
                    break
            except (OSError, ValueError, KeyError):
                pass
            time.sleep(2)
        all_clear = all_clear and settings_saved
        self.record(
            "drive_flush_confirmed" if all_clear else "drive_flush_unconfirmed",
            flush="confirmed" if all_clear else "unconfirmed",
            state="drained",
        )

    def monitor(self):
        failed = 0
        process_dead = 0
        while not self.done:
            time.sleep(5)
            if self.activity_blocked:
                if time.monotonic() >= self.release_at:
                    self.unassign()
                continue
            try:
                with self.lock:
                    comfy = self.comfy
                    restarting = self.restarting_comfy
                    restart_failed = self.comfy_restart_failed
                infra = [self.proxy, self.tunnel, *(p for _, p, _ in self.mounts.values())]
                if any(p.poll() is not None for p in infra):
                    process_dead += 1
                    raise WorkerError("A required runtime process exited.")
                if comfy is not None and not restarting and not restart_failed and comfy.poll() is not None:
                    with self.lock:
                        still_expected = (
                            self.comfy is comfy
                            and not self.restarting_comfy
                            and not self.comfy_restart_failed
                        )
                    if still_expected:
                        process_dead += 1
                        raise WorkerError("A required runtime process exited.")
                process_dead = 0
                if comfy is not None and not restarting and not restart_failed:
                    try:
                        queue = local_json(self.comfy_port, "/queue")
                        history = local_json(self.comfy_port, "/history?max_items=1")
                        marker = next(iter(history), None)
                        running, pending = len(queue["queue_running"]), len(queue["queue_pending"])
                    except (OSError, KeyError, ValueError):
                        with self.lock:
                            if not self.restarting_comfy and not self.comfy_restart_failed:
                                raise
                        running, pending, marker = 0, 0, None
                elif comfy is not None and not restarting and restart_failed and comfy.poll() is None:
                    try:
                        queue = local_json(self.comfy_port, "/queue", timeout=2)
                        history = local_json(self.comfy_port, "/history?max_items=1", timeout=2)
                        marker = next(iter(history), None)
                        running, pending = len(queue["queue_running"]), len(queue["queue_pending"])
                        with self.lock:
                            if self.comfy is comfy and not self.restarting_comfy:
                                self.comfy_restart_failed = False
                    except (OSError, KeyError, ValueError):
                        running, pending, marker = 0, 0, None
                else:
                    running, pending, marker = 0, 0, None
                now = time.monotonic()
                with self.lock:
                    transfers = any(t["state"] == "running" for t in self.state["tasks"].values())
                    busy = bool(running or pending or transfers)
                    if busy or self.state["busy"] or marker != self.queue_marker:
                        self.last_active = now
                    self.queue_marker = marker
                    idle = int(now - self.last_active)
                    self.state.update(
                        busy=busy,
                        queue_running=running,
                        queue_pending=pending,
                        idle_seconds=idle,
                        health="degraded" if self.comfy_restart_failed else "ok",
                        idle_minutes=self.config["idle_minutes"],
                    )
                    self.snapshot()
                failed = 0
                if now >= self.hard_deadline or (not busy and idle >= self.config["idle_minutes"] * 60):
                    with self.lock:
                        if self.activity_blocked or (now < self.hard_deadline and self.state["busy"]):
                            continue
                        self.activity_blocked = True
                        self.state["stop_reason"] = (
                            "runtime_limit" if now >= self.hard_deadline else "idle"
                        )
                        self.snapshot()
                    self.drain()
                    self.release_at = time.monotonic() + 18
            except (OSError, KeyError, ValueError, WorkerError):
                failed += 1
                if process_dead == 0:
                    with self.lock:
                        if self.state.get("busy"):
                            self.last_active = time.monotonic()
                        self.snapshot()
                if process_dead >= 2 or failed >= 10:
                    with self.lock:
                        if self.activity_blocked:
                            continue
                        self.activity_blocked = True
                        self.record(
                            "worker_health_lost",
                            health="failed",
                            stop_reason="worker_health_lost",
                            error="Runtime or Drive health checks stopped responding.",
                        )
                    self.drain()
                    self.release_at = time.monotonic() + 18

    def unassign(self):
        try:
            from google.colab import runtime

            runtime.unassign()
            self.done = True
        except Exception:
            self.record("worker_release_unconfirmed")
            time.sleep(15)

    def cleanup(self):
        if self.control_server:
            self.control_server.block_on_close = False
            self.control_server.shutdown()
            self.control_server.server_close()
            self.control_server = None
        if self.relay_server:
            self.relay_server.block_on_close = False
            self.relay_server.shutdown()
            self.relay_server.server_close()
            self.relay_server = None
        self.drive_token_file.unlink(missing_ok=True)
        self.quick_tunnel_file.unlink(missing_ok=True)
        for dest, _, _ in self.mounts.values():
            if dest.is_mount():
                try:
                    subprocess.run(
                        ["fusermount3", "-u", str(dest)], timeout=8, capture_output=True, check=False
                    )
                except (OSError, subprocess.TimeoutExpired):
                    pass
        for child in reversed(self.processes):
            if child.poll() is None:
                child.terminate()
                with contextlib.suppress(subprocess.TimeoutExpired):
                    child.wait(timeout=2)


def main():
    os.umask(0o077)
    root = Path(__file__).resolve().parent
    settings = root / "startup.json"
    config = json.loads(settings.read_text(encoding="utf-8"))
    settings.unlink()
    worker = Worker(root, config)
    try:
        worker.record("checking_drive_broker", 10)
        worker.check_broker()
        worker.record("drive_broker_reachable", 11)
        worker.tools()
        worker.configure_drive()
        worker.drive_mounts()
        if not worker.cpu_only:
            with ThreadPoolExecutor(max_workers=1) as stage_pool:
                stage_future = stage_pool.submit(worker.stage_required_models, False)
                comfy, python = worker.install_comfy()
                if not stage_future.done():
                    worker.record("caching_required_models", 62)
                stage_future.result()
            worker.start_comfy(comfy, python)
        worker.publish()
        worker.monitor()
    except Exception as err:
        worker.record(
            "startup_failed",
            state="failed",
            error=str(err) if isinstance(err, WorkerError) else "Worker startup did not complete.",
        )
        worker.cleanup()
        time.sleep(28)
        while not worker.done:
            worker.unassign()
    finally:
        worker.cleanup()


if __name__ == "__main__":
    main()
