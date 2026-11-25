import hmac
import re
import secrets
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4

import requests

from .broker import ColabBroker
from .drive import fingerprint
from .schema import MODELS, Problem
from .store import stamp
from .transfer import TransferError, normalize_download, source_spec

ACTIVE = frozenset(("queued", "allocating", "booting", "running", "stopping", "release_pending"))
WORKBENCH = re.compile(r"https://[a-z0-9-]+\.trycloudflare\.com")
MAX_PARALLEL_SESSIONS = 5
MAX_HISTORY_SESSIONS = 6
ALLOC_RETRY_DELAYS = (5.0, 10.0, 16.0)
RETRYABLE_ALLOC_CODES = frozenset(
    ("colab_allocation_503", "colab_allocation_timeout", "colab_allocation_connection")
)


class Controller:
    def __init__(self, store, google, drive, colab, broker):
        self.store, self.google, self.drive, self.colab, self.broker = (
            store,
            google,
            drive,
            colab,
            broker,
        )
        self.lock = threading.RLock()
        self.preflight_cache = None
        self.usage_cache = None
        self.usage_checked = 0
        self.usage_lock = threading.Lock()
        self.quit = threading.Event()
        self.monitor = None
        self.in_progress: set[str] = set()
        self.worker_seen: dict[str, float] = {}
        self.archive_busy = threading.Lock()
        self.tick_busy = threading.Lock()
        self.alloc_retry_delays = ALLOC_RETRY_DELAYS

    # --- Multi-session persistence helpers ---

    def _load_sessions(self) -> dict[str, dict]:
        with self.lock:
            sessions = self.store.get("sessions.json")
            if isinstance(sessions, dict):
                return sessions
            legacy = self.store.get("current.json")
            if isinstance(legacy, dict) and legacy.get("id"):
                sessions = {legacy["id"]: legacy}
                self.store.put("sessions.json", sessions)
                return sessions
            return {}

    def _save_sessions(self, sessions: dict[str, dict]):
        with self.lock:
            active = {sid: s for sid, s in sessions.items() if s.get("phase") in ACTIVE}
            ended = sorted(
                ((sid, s) for sid, s in sessions.items() if s.get("phase") not in ACTIVE),
                key=lambda item: item[1].get("at", 0),
                reverse=True,
            )[:MAX_HISTORY_SESSIONS]
            pruned = {**dict(ended), **active}
            self.store.put("sessions.json", pruned)
            primary = self._select_primary(pruned)
            if primary:
                self.store.put("current.json", primary)

    @staticmethod
    def _select_primary(sessions: dict[str, dict]) -> dict | None:
        if not sessions:
            return None
        actives = [s for s in sessions.values() if s.get("phase") in ACTIVE]
        pool = actives if actives else list(sessions.values())
        return max(pool, key=lambda s: s.get("at", 0))

    def _get_session(self, session_id: str | None = None) -> dict | None:
        sessions = self._load_sessions()
        if session_id:
            return sessions.get(session_id)
        return self._select_primary(sessions)

    def _set_lease(self, session_id: str, token: str, until: float):
        with self.store.lock:
            leases = self.store.get("leases.json")
            if not isinstance(leases, dict):
                leases = {}
            leases[session_id] = {"token": token, "session_id": session_id, "until": until}
            self.store.put("leases.json", leases)

    def _remove_lease(self, session_id: str):
        with self.store.lock:
            leases = self.store.get("leases.json")
            if isinstance(leases, dict) and session_id in leases:
                leases.pop(session_id, None)
                self.store.put("leases.json", leases)
            self.store.remove("lease.json")

    def _clear_all_leases(self):
        with self.store.lock:
            self.store.put("leases.json", {})
            self.store.remove("lease.json")

    def _touch_keepalive(self, assignment, session_id):
        fn = getattr(self.colab, "keepalive_touch", None)
        if callable(fn):
            try:
                fn(assignment, session_id)
            except TypeError:
                fn(assignment)

    def _stop_keepalive(self, session_id=None):
        fn = getattr(self.colab, "keepalive_stop", None)
        if callable(fn):
            try:
                fn(session_id)
            except TypeError:
                fn()

    def _close_broker(self, session_id=None):
        try:
            self.broker.close(session_id)
        except TypeError:
            if session_id is None:
                self.broker.close()

    def _drive_check(self, config, verify_files=True):
        try:
            return self.drive.check(config, verify_files=verify_files)
        except TypeError:
            return self.drive.check(config)

    # --- Lifecycle ---

    def start_background(self):
        sessions = self._load_sessions()
        for sid, data in list(sessions.items()):
            if data.get("phase") in ACTIVE:
                self._update(
                    sid,
                    "release_pending",
                    detail="controller_restarted",
                    reason="controller_restarted",
                )
        self._clear_all_leases()
        self.monitor = threading.Thread(target=self._loop, daemon=True)
        self.monitor.start()

    def close(self):
        self._stop_keepalive(None)
        sessions = self._load_sessions()
        for sid, data in list(sessions.items()):
            if data.get("phase") in ACTIVE:
                self._update(
                    sid,
                    "release_pending",
                    detail="controller_shutdown",
                    reason="controller_shutdown",
                )
        self.quit.set()
        if self.monitor:
            self.monitor.join(timeout=3)
        if not self.in_progress and any(
            s.get("phase") in ACTIVE for s in self._load_sessions().values()
        ):
            cleanup = threading.Thread(target=self.tick, daemon=True)
            cleanup.start()
            cleanup.join(timeout=8)
        self._close_broker(None)

    def _loop(self):
        while not self.quit.is_set():
            try:
                self.tick()
            except Exception:
                self.store.event(None, "monitor_internal_error")
            threading.Thread(target=self.flush_archives, daemon=True).start()
            phases = {s.get("phase") for s in self._load_sessions().values()}
            interval = 2.5 if phases & {"queued", "allocating", "booting", "stopping"} else 7
            self.quit.wait(interval)

    def flush_archives(self):
        if not self.archive_busy.acquire(blocking=False):
            return
        try:
            pending = self.store.get("outbox.json", {})
            account = self.google.status().get("drive")
            eligible = [
                (key, item) for key, item in pending.items() if item.get("drive_email") == account
            ]
            for key, item in eligible[:4]:
                try:
                    self.drive.archive(item["folder"], item["row"])
                except Exception:
                    with self.store.lock:
                        entries = self.store.get("outbox.json", {})
                        if key in entries:
                            entries[key] = entries.pop(key)
                            self.store.put("outbox.json", entries)
                    continue
                with self.store.lock:
                    receipts = self.store.get("archived.json", {})
                    receipts[key] = stamp()
                    self.store.put("archived.json", dict(list(receipts.items())[-1500:]))
                    entries = self.store.get("outbox.json", {})
                    entries.pop(key, None)
                    self.store.put("outbox.json", entries)
        finally:
            self.archive_busy.release()

    def _event(self, current, name, **details):
        row = self.store.event(current.get("id"), name, **details)
        folder = current.get("folders", {}).get("logs", {}).get("id")
        if folder:
            self._archive(folder, row)
        return row

    def _archive(self, folder, row):
        key = uuid4().hex
        row["archive_id"] = key
        with self.store.lock:
            pending = self.store.get("outbox.json", {})
            pending[key] = {
                "folder": folder,
                "row": row,
                "drive_email": self.google.status().get("drive"),
            }
            self.store.put("outbox.json", pending)
        return key

    def _update(self, session_id, phase=None, **delta):
        with self.lock:
            sessions = self._load_sessions()
            current = sessions.get(session_id)
            if not current:
                return {}
            if phase:
                delta["phase"] = phase
            changes = any(
                current.get(k) != v
                for k, v in delta.items()
                if k in ("phase", "detail", "progress", "reason", "error", "flush")
            )
            current.update(delta, updated_at=stamp())
            sessions[session_id] = current
            self._save_sessions(sessions)
            if changes and (phase or "detail" in delta):
                self._event(
                    current,
                    "session_" + current["phase"],
                    detail=current.get("detail"),
                    gpu=current.get("gpu"),
                    progress=current.get("progress"),
                    reason=current.get("reason"),
                    error=current.get("error"),
                    flush=current.get("flush"),
                )
            return current

    def require_inactive(self):
        sessions = self._load_sessions()
        if any(s.get("phase") in ACTIVE for s in sessions.values()) or self.in_progress:
            raise Problem(
                "session_active", "Stop all active instances and wait for confirmed release first."
            )

    def mappings(self, config=None):
        if config is None:
            return self.store.mappings().model_dump()
        with self.lock:
            self.require_inactive()
            self.store.put("mappings.json", config.model_dump())
            self.preflight_cache = None
            return config.model_dump()

    def preflight(self):
        config = self.store.mappings()
        account = self.google.status()["drive"]
        result = self.drive.check(config)
        with self.lock:
            if (
                fingerprint(config) != fingerprint(self.store.mappings())
                or account != self.google.status()["drive"]
            ):
                raise Problem(
                    "mappings_changed", "Mappings or the Drive account changed during the check."
                )
            info = {
                "id": str(uuid4()) if result["ok"] else None,
                "fingerprint": fingerprint(config),
                "expires": time.time() + 600,
                "drive_email": account,
                **result,
            }
            self.preflight_cache = info
        return {k: info[k] for k in ("id", "ok", "folders", "errors", "expires")}

    def usage(self, refresh=False):
        with self.usage_lock:
            if self.usage_cache and not refresh and time.time() - self.usage_checked < 35:
                return self.usage_cache
            try:
                self.usage_cache = {**self.colab.usage(), "at": time.time(), "stale": False}
            except Exception:
                self.usage_cache = {
                    **(self.usage_cache or {}),
                    "stale": True,
                    "error": "colab_usage_unavailable",
                }
                if refresh:
                    raise Problem(
                        "colab_usage_unavailable",
                        "Could not verify the Colab balance; nothing was allocated.",
                        502,
                    ) from None
            finally:
                self.usage_checked = time.time()
            return self.usage_cache

    def start(self, request):
        with self.lock:
            sessions = self._load_sessions()
            active_count = sum(1 for s in sessions.values() if s.get("phase") in ACTIVE)
            if active_count >= MAX_PARALLEL_SESSIONS:
                raise Problem(
                    "too_many_sessions",
                    f"Up to {MAX_PARALLEL_SESSIONS} concurrent instances are supported.",
                )
            google_status = self.google.status()
            if not google_status.get("drive") or not google_status.get("colab"):
                raise Problem(
                    "google_auth_required",
                    "Complete Google Drive and Colab authorization before starting.",
                    401,
                )
            config = self.store.mappings()
            check = self.preflight_cache or {}
            cache_valid = bool(
                check.get("ok")
                and check.get("id")
                and check["expires"] > time.time()
                and check["drive_email"] == google_status["drive"]
                and check["fingerprint"] == fingerprint(config)
            )
            preflight_explicit = request.preflight_id is not None
            is_cpu = request.gpu == "CPU"
            if preflight_explicit:
                if not cache_valid or not hmac.compare_digest(
                    str(request.preflight_id), check["id"]
                ):
                    raise Problem(
                        "preflight_required",
                        "Run a successful, current Drive preflight before starting.",
                    )
                folders = check["folders"]
                detail = "preflight_recheck"
            else:
                if "logs" not in config.folders:
                    raise Problem(
                        "mappings_incomplete",
                        "Configure a writable Drive logs folder mapping before starting.",
                        422,
                    )
                if not is_cpu and "bundle" in config.folders and not (
                    config.bundle_sha256 and config.requirements_sha256
                ):
                    raise Problem(
                        "mappings_incomplete",
                        "Set both bundle_sha256 and requirements_sha256 when bundle is mapped.",
                        422,
                    )
                folders = check["folders"] if cache_valid else {}
                detail = "verifying_account_and_folders" if cache_valid else "resolving_drive_folders"
            sid = str(uuid4())
            current = {
                "id": sid,
                "alloc_id": sid,
                "phase": "queued",
                "detail": detail,
                "mode": "download_only" if is_cpu else "comfyui",
                "created_at": stamp(),
                "updated_at": stamp(),
                "progress": 0,
                "gpu": request.gpu,
                "high_memory": request.high_memory,
                "idle_minutes": request.idle_minutes,
                "max_runtime_minutes": request.max_runtime_minutes,
                "folders": folders,
                "preflight_explicit": preflight_explicit,
                "worker_key": secrets.token_urlsafe(48),
                "password": secrets.token_urlsafe(27),
                "retry_attempt": 0,
                "at": time.time(),
            }
            sessions[sid] = current
            self._save_sessions(sessions)
            self.worker_seen.pop(sid, None)
            self.in_progress.add(sid)
            if preflight_explicit:
                self.preflight_cache = None
            self._event(current, "session_queued", gpu=request.gpu, detail=current["detail"])
            threading.Thread(target=self._launch, args=(sid, config), daemon=True).start()
            return self.public(current)

    def _allocate_with_retry(self, sid, current):
        gpu = current["gpu"]
        high_memory = current["high_memory"]
        alloc_id = current["alloc_id"]
        max_attempts = 1 + len(self.alloc_retry_delays)
        for attempt in range(max_attempts):
            try:
                return self.colab.allocate(alloc_id, gpu, high_memory)
            except Problem as err:
                if err.code not in RETRYABLE_ALLOC_CODES or attempt + 1 >= max_attempts:
                    raise
                # Check if Colab actually created the assignment despite a transient 503/timeout.
                try:
                    existing_ep = self.colab.reconcile(alloc_id, gpu, high_memory)
                    if existing_ep:
                        found = self.colab.lookup(existing_ep)
                        if found:
                            return found
                except Exception:
                    pass
                with self.lock:
                    latest = self._get_session(sid) or {}
                    if latest.get("phase") != "allocating" or self.quit.is_set():
                        raise
                    self._update(
                        sid,
                        "allocating",
                        detail="retrying_allocation",
                        progress=4,
                        error=None,
                        retry_attempt=attempt + 1,
                    )
                delay = self.alloc_retry_delays[attempt]
                if self.quit.wait(delay):
                    raise
                with self.lock:
                    latest = self._get_session(sid) or {}
                    if latest.get("phase") != "allocating":
                        raise
                    alloc_id = str(uuid4())
                    self._update(sid, alloc_id=alloc_id)

    def _launch(self, sid, config):
        try:
            current = self._get_session(sid)
            if not current:
                return
            verify_files = bool(current.get("preflight_explicit"))
            is_cpu = current["gpu"] == "CPU"
            with ThreadPoolExecutor(max_workers=3) as executor:
                drive_fut = executor.submit(self._drive_check, config, verify_files)
                usage_fut = executor.submit(self.usage, True)
                broker_fut = executor.submit(self.broker.ensure)
                fresh = drive_fut.result()
                if not fresh["ok"] or (
                    verify_files and fresh["folders"] != current["folders"]
                ):
                    raise Problem(
                        "preflight_failed",
                        "Drive folders changed or lost permission before allocation.",
                    )
                current["folders"] = fresh["folders"]
                self._update(sid, folders=fresh["folders"])
                try:
                    usage = usage_fut.result()
                except Problem:
                    if not is_cpu:
                        raise
                    usage = {"balance": 0}
                if not is_cpu and usage["balance"] <= 0:
                    raise Problem(
                        "compute_units_required",
                        "GPU ComfyUI requires a paid Colab runtime with positive compute units.",
                    )
                broker_url = broker_fut.result()
            broker_token = secrets.token_urlsafe(45)
            with self.lock:
                latest = self._get_session(sid) or {}
                if latest.get("phase") != "queued" or self.quit.is_set():
                    return
                self._set_lease(
                    sid,
                    broker_token,
                    time.time() + (current["max_runtime_minutes"] + 25) * 60,
                )
                current = self._update(
                    sid,
                    "allocating",
                    detail="requesting_selected_gpu",
                    progress=4,
                    allocation_attempted=True,
                    allocation_at=time.time(),
                )
            assignment = self._allocate_with_retry(sid, current)
            with self.lock:
                latest = self._get_session(sid) or {}
                if latest.get("phase") != "allocating" or self.quit.is_set():
                    self._update(
                        sid,
                        "release_pending",
                        endpoint=assignment.endpoint,
                        detail="stop_requested_during_allocation",
                    )
                    return
                current = self._update(
                    sid,
                    "booting",
                    detail="uploading_worker",
                    endpoint=assignment.endpoint,
                    progress=8,
                    booted_at=time.time(),
                )
            startup = {
                key: current[key]
                for key in (
                    "gpu",
                    "idle_minutes",
                    "max_runtime_minutes",
                    "folders",
                    "worker_key",
                    "password",
                )
            }
            startup.update(
                session_id=sid,
                broker_url=broker_url,
                broker_token=broker_token,
                model_kinds=sorted(MODELS),
                required_nodes=config.required_nodes,
                required_models=config.required_models,
                bundle_sha256=config.bundle_sha256,
                requirements_sha256=config.requirements_sha256,
                download_limit=100 * 1024**3,
            )
            if not broker_url:
                try:
                    startup["drive_access"] = self.broker.token(sid)
                except TypeError:
                    startup["drive_access"] = self.broker.token()
            self.colab.bootstrap(assignment, startup)
            self._touch_keepalive(assignment, sid)
        except Exception as err:
            self._stop_keepalive(sid)
            code = err.code if isinstance(err, Problem) else "colab_bootstrap_or_allocate_failed"
            message = (
                str(err)
                if isinstance(err, Problem)
                else "Colab did not confirm startup; the owned allocation will be reconciled."
            )
            latest = self._get_session(sid) or {}
            phase = "release_pending" if latest.get("allocation_attempted") else "failed"
            if phase == "failed":
                self._update(
                    sid,
                    phase,
                    detail=code,
                    reason="startup_failed",
                    error=message,
                    password=None,
                    worker_key=None,
                )
                self._remove_lease(sid)
                self._close_broker(sid)
            else:
                self._update(sid, phase, detail=code, reason="startup_failed", error=message)
        finally:
            with self.lock:
                self.in_progress.discard(sid)

    def tick(self):
        if not self.tick_busy.acquire(blocking=False):
            return
        try:
            sessions = self._load_sessions()
            active_ids = [sid for sid, s in sessions.items() if s.get("phase") in ACTIVE]
            for sid in active_ids:
                self._tick_session(sid)
        finally:
            self.tick_busy.release()

    def _tick_session(self, sid):
        with self.lock:
            current = self._get_session(sid) or {}
            phase = current.get("phase")
            if sid in self.in_progress or phase not in ACTIVE:
                return
        if phase in ("stopping", "release_pending"):
            self._release(sid, current)
            return
        if phase not in ("booting", "running"):
            return
        now = time.time()
        if phase == "booting" and now - current["booted_at"] > 900:
            self._update(
                sid,
                "release_pending",
                detail="startup_timeout",
                reason="startup_failed",
                error=current.get("error")
                or "The runtime did not become ready before the startup deadline.",
            )
            return
        if now - current.get("allocation_at", now) > (current["max_runtime_minutes"] + 4) * 60:
            self.stop("runtime_limit", session_id=sid)
            return
        try:
            assignment = self.colab.lookup(current["endpoint"])
            if not assignment:
                self._stop_keepalive(sid)
                if phase == "booting":
                    current = self._update(
                        sid,
                        "release_pending",
                        detail="allocation_ended_during_boot",
                        reason="startup_failed",
                        error="Colab released the runtime before it became ready.",
                    )
                self._finish(sid, current, "colab_assignment_ended")
                return
            self._touch_keepalive(assignment, sid)
            if isinstance(self.broker, ColabBroker):
                self.broker.refresh(assignment, sid)
            filename = f"xicolab-{sid.replace('-', '')}-status.json"
            worker = self.colab.remote_json(assignment, filename)
            if not worker:
                raise ValueError("worker has not reported status")
            self._worker_status(sid, current, worker)
        except Exception:
            if phase == "running" and now - self.worker_seen.get(sid, now) > 120:
                self.stop("worker_unreachable", session_id=sid)

    def _worker_status(self, sid, current, worker):
        if abs(time.time() - worker["updated_at"]) > 100:
            raise ValueError("stale worker status")
        self.worker_seen[sid] = time.time()
        allowed = (
            "busy",
            "queue_running",
            "queue_pending",
            "idle_seconds",
            "health",
            "flush",
            "gpu_name",
            "mode",
            "mounts",
            "tasks",
            "events",
        )
        delta = {k: worker[k] for k in allowed if k in worker}
        delta.update(detail=worker["detail"], progress=worker["progress"])
        incoming = worker.get("url")
        publish = (
            worker["state"] == "running" and isinstance(incoming, str) and WORKBENCH.fullmatch(incoming)
        )
        verified = publish and (
            (current.get("phase") == "running" and current.get("url") == incoming)
            or self._workbench_reachable(incoming, current["password"])
        )
        with self.lock:
            latest = self._get_session(sid) or {}
            if latest.get("id") != sid or latest.get("phase") not in ("booting", "running"):
                return
            status = worker["state"]
            if status == "failed":
                self._stop_keepalive(sid)
                self._update(
                    sid,
                    "release_pending",
                    detail="worker_failed",
                    reason="startup_failed",
                    error=str(worker.get("error", "Worker failed."))[:340],
                )
                return
            if verified:
                self._update(sid, "running", **delta, url=incoming, error=None)
            elif publish:
                delta.update(detail="waiting_public_tunnel", progress=94)
                self._update(sid, "booting", **delta, error=None)
            elif status in ("draining", "drained"):
                self._stop_keepalive(sid)
                if worker.get("health") == "failed":
                    delta["error"] = str(worker.get("error", "Worker health failed."))[:340]
                self._update(
                    sid,
                    "stopping",
                    **delta,
                    reason=worker.get("stop_reason", "worker_draining"),
                    stop_deadline=time.time() + 75,
                    drain_sent=True,
                )
            else:
                self._update(sid, "booting", **delta)
            previous = current.get("tasks", {})
            for task_id, task in worker.get("tasks", {}).items():
                if (
                    task.get("state") in ("succeeded", "failed")
                    and previous.get(task_id, {}).get("state") != task["state"]
                ):
                    self._event(current, "download_" + task["state"], task=task)

    @staticmethod
    def _workbench_reachable(url, password):
        try:
            with requests.Session() as client:
                route = url + "/queue"
                options = {"timeout": (4, 5), "allow_redirects": False}
                denied = client.get(route, **options)
                if (
                    denied.status_code != 401
                    or denied.headers.get("WWW-Authenticate") != 'Basic realm="XIcolab ComfyUI"'
                ):
                    return False
                accepted = client.get(route, auth=("xicolab", password), **options)
                return (
                    accepted.status_code == 200
                    and {"queue_pending", "queue_running"} <= accepted.json().keys()
                )
        except (requests.RequestException, ValueError, AttributeError):
            return False

    def _finish(self, sid, current, detail):
        self._stop_keepalive(sid)
        with self.usage_lock:
            self.usage_checked = 0
        with self.lock:
            phase = (
                "failed"
                if current.get("reason") in ("startup_failed", "worker_health_lost")
                else "stopped"
            )
            extra = {"flush": "unconfirmed"} if current.get("url") and not current.get("flush") else {}
            self._update(
                sid,
                phase,
                detail=detail,
                release_confirmed=True,
                url=None,
                password=None,
                worker_key=None,
                **extra,
            )
            self._remove_lease(sid)
            self.worker_seen.pop(sid, None)
            self._close_broker(sid)
            if not any(s.get("phase") in ACTIVE for s in self._load_sessions().values()):
                self._close_broker(None)

    def _release(self, sid, current):
        self._stop_keepalive(sid)
        try:
            endpoint = current.get("endpoint")
            if not endpoint and current.get("allocation_attempted"):
                alloc_id = current.get("alloc_id") or sid
                endpoint = self.colab.reconcile(alloc_id, current["gpu"], current["high_memory"])
                if not endpoint and time.time() - current["allocation_at"] < 180:
                    return
            if (
                endpoint
                and current.get("phase") == "stopping"
                and time.time() < current.get("stop_deadline", 0)
            ):
                assignment = self.colab.lookup(endpoint)
                if not assignment:
                    self._finish(sid, current, "colab_assignment_ended")
                    return
                if not current.get("drain_sent") and current.get("url"):
                    self._worker_call(current, "drain", {})
                    self._update(sid, drain_sent=True)
                worker = self.colab.remote_json(
                    assignment, f"xicolab-{sid.replace('-', '')}-status.json"
                )
                if not worker or worker.get("state") != "drained":
                    return
                current = self._update(sid, flush=worker.get("flush"))
            elif current.get("url") and not current.get("flush"):
                current = self._update(sid, flush="unconfirmed")
            if endpoint:
                self.colab.release(endpoint)
            self._finish(sid, current, "release_confirmed")
        except Exception:
            if current.get("phase") != "stopping" or time.time() >= current.get("stop_deadline", 0):
                self._update(
                    sid,
                    "release_pending",
                    detail="release_unconfirmed",
                    error="Colab has not confirmed release. This controller will retry.",
                )

    def stop(self, reason="requested", session_id=None):
        with self.lock:
            target = self._get_session(session_id)
            if not target:
                return self.public({})
            sid = target["id"]
            self._stop_keepalive(sid)
            if target.get("phase") in ACTIVE - {"stopping", "release_pending"}:
                target = self._update(
                    sid,
                    "stopping",
                    detail="stop_requested",
                    reason=reason,
                    stop_deadline=time.time() + (80 if target.get("url") else 0),
                )
            return self.public(target)

    def dismiss(self, session_id: str):
        with self.lock:
            sessions = self._load_sessions()
            target = sessions.get(session_id)
            if not target:
                raise Problem("session_missing", "Session was not found.", 404)
            if target.get("phase") in ACTIVE or session_id in self.in_progress:
                raise Problem("session_active", "Stop an active instance before dismissing it.", 409)
            sessions.pop(session_id, None)
            self._save_sessions(sessions)
            return {"ok": True, "id": session_id}

    def public(self, data=None, session_id=None):
        if data is None:
            data = self._get_session(session_id) or {}
        fields = (
            "id",
            "phase",
            "detail",
            "mode",
            "gpu",
            "gpu_name",
            "progress",
            "retry_attempt",
            "busy",
            "queue_running",
            "queue_pending",
            "idle_seconds",
            "idle_minutes",
            "max_runtime_minutes",
            "health",
            "error",
            "reason",
            "flush",
            "release_confirmed",
            "created_at",
            "updated_at",
            "mounts",
            "tasks",
            "events",
        )
        is_cpu = data.get("gpu") == "CPU"
        is_running = data.get("phase") == "running"
        has_url = bool(data.get("url"))
        return {
            "phase": "idle",
            "mode": data.get("mode") or ("download_only" if is_cpu else "comfyui"),
            **{key: data[key] for key in fields if key in data},
            "workbench_available": bool(has_url and is_running and not is_cpu),
            "workbench_url": data.get("url") if (is_running and not is_cpu) else None,
        }

    def all_public(self):
        sessions = self._load_sessions()
        ordered = sorted(
            sessions.values(),
            key=lambda s: (1 if s.get("phase") in ACTIVE else 0, s.get("at", 0)),
            reverse=True,
        )
        return [self.public(s) for s in ordered]

    def workbench(self, session_id=None):
        current = self._running(session_id)
        if current.get("gpu") == "CPU":
            raise Problem(
                "cpu_mode_no_canvas",
                "CPU download mode does not run a ComfyUI canvas.",
                409,
            )
        return {"url": current["url"], "username": "xicolab", "password": current["password"]}

    def _running(self, session_id=None, prefer_download=False):
        sessions = self._load_sessions()
        if session_id:
            current = sessions.get(session_id)
        elif prefer_download:
            running = [
                s
                for s in sessions.values()
                if s.get("phase") == "running" and WORKBENCH.fullmatch(s.get("url") or "")
            ]
            cpu_running = [s for s in running if s.get("gpu") == "CPU"]
            pool = cpu_running if cpu_running else running
            current = max(pool, key=lambda s: s.get("at", 0)) if pool else None
        else:
            running = [
                s
                for s in sessions.values()
                if s.get("phase") == "running" and WORKBENCH.fullmatch(s.get("url") or "")
            ]
            current = max(running, key=lambda s: s.get("at", 0)) if running else None
        if not current or current.get("phase") != "running" or not WORKBENCH.fullmatch(current.get("url") or ""):
            raise Problem("worker_not_running", "No running runtime is available.")
        return current

    def _worker_call(self, current, cmd, data):
        url = current.get("url") or ""
        if not WORKBENCH.fullmatch(url):
            raise Problem("invalid_workbench", "Worker address was not verified.", 502)
        try:
            response = requests.post(
                url + "/_xicolab/" + cmd,
                json=data,
                headers={"Authorization": "Bearer " + current["worker_key"]},
                timeout=(6, 12),
                allow_redirects=False,
            )
            if response.status_code == 409:
                raise Problem("worker_busy", "The worker is busy or stopping.")
            if response.status_code not in (200, 202):
                raise ValueError
            return response.json()
        except (requests.RequestException, ValueError):
            raise Problem(
                "worker_unavailable", "The worker did not acknowledge the operation.", 502
            ) from None

    def idle(self, minutes, session_id=None):
        current = self._running(session_id)
        self._worker_call(current, "idle", {"minutes": minutes})
        return self.public(self._update(current["id"], idle_minutes=minutes))

    def download(self, request, session_id=None):
        req_sid = session_id or (str(request.session_id) if request.session_id else None)
        current = self._running(req_sid, prefer_download=(req_sid is None))
        if (
            request.target not in current.get("folders", {})
            or not current["folders"][request.target]["writable"]
        ):
            raise Problem(
                "download_mapping_required",
                "Select a writable Drive folder for this model category.",
                422,
            )
        data = request.model_dump(exclude={"session_id"})
        try:
            data = normalize_download(data)
            source_spec(data)
        except TransferError as err:
            raise Problem("invalid_source", str(err), 422) from None
        keys = self.store.get("download-secrets.json", {})
        key = {"civitai": "civitai_key", "huggingface": "huggingface_token"}.get(data["source"])
        data["credential"] = keys.get(key) if key else None
        data["id"] = uuid4().hex
        task = self._worker_call(current, "download", data)
        task["session_id"] = current["id"]
        self._event(
            current,
            "download_queued",
            task_id=task["id"],
            source=data["source"],
            target=request.target,
        )
        return task

    def feedback(self, request):
        sessions = self._load_sessions()
        current = self._select_primary(sessions) or {}
        config = self.store.mappings()
        if "logs" not in config.folders:
            raise Problem("archive_folder_missing", "Set a Drive logs mapping to archive feedback.", 422)
        folder = self.drive.resolve(config.folders["logs"], write=True)["id"]
        text = request.text
        sensitive = self.store.get("download-secrets.json", {})
        grants = self.store.get("grants.json", {})
        google_secrets = [grant.get(key) for grant in grants.values() for key in ("access", "refresh")]
        session_secrets = [
            s.get(key) for s in sessions.values() for key in ("password", "worker_key")
        ]
        leases = self.store.get("leases.json", {})
        lease_secrets = [
            item.get("token") for item in (leases.values() if isinstance(leases, dict) else [])
            if isinstance(item, dict)
        ]
        for secret in (
            *sensitive.values(),
            *google_secrets,
            *session_secrets,
            *lease_secrets,
            self.store.get("pairing-secret.json", {}).get("token"),
            self.store.get("lease.json", {}).get("token"),
        ):
            if secret:
                text = text.replace(secret, "[redacted]")
        public = self.public(current)
        public.pop("workbench_url", None)
        row = {
            "at": stamp(),
            "session_id": current.get("id"),
            "event": "feedback",
            "category": request.category,
            "text": text,
            "session": public,
        }
        return {"id": self._archive(folder, row), "state": "queued_for_drive"}
