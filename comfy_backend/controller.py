import hmac
import json
import mimetypes
import re
import secrets
import shutil
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4

import requests

from .broker import ColabBroker
from .drive import fingerprint
from .plugins import (
    MAX_CONFIG_BYTES,
    MAX_SAMPLE_INPUT_BYTES,
    MAX_WORKFLOW_BYTES,
    PluginManifest,
    PluginModel,
    collect_manifest_warnings,
    compile_runtime_plan,
    default_relative_for_category,
    detect_plugin_conflicts,
    detect_shared_root,
    fetch_manifest,
    fetch_remote_bytes,
    required_categories_for_manifest,
    resolve_repo_source,
)
from .schema import MODELS, Binding, Download, Problem, Start
from .store import stamp
from .transfer import TransferError, normalize_download, source_spec
from .worker import QUICK_TUNNEL_UA, QUICK_TUNNEL_URL, valid_quick_tunnel

ACTIVE = frozenset(("queued", "allocating", "booting", "running", "stopping", "release_pending"))
ACTIVE_PLUGIN_JOBS = frozenset(
    ("queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu")
)
COMFY_PROXY_MAX_BYTES = 8 * 1024 * 1024
WORKBENCH = re.compile(r"https://[a-z0-9-]+\.trycloudflare\.com")
MAX_PARALLEL_SESSIONS = 5
MAX_HISTORY_SESSIONS = 6
ALLOC_RETRY_DELAYS = (5.0, 10.0, 16.0)
RETRYABLE_ALLOC_CODES = frozenset(
    ("colab_allocation_503", "colab_allocation_timeout", "colab_allocation_connection")
)


class Controller:
    def __init__(self, store, google, drive, colab, broker, dev_mode: bool = False):
        self.store, self.google, self.drive, self.colab, self.broker = (
            store,
            google,
            drive,
            colab,
            broker,
        )
        self.dev_mode = bool(dev_mode)
        self.lock = threading.RLock()
        self.preflight_cache = None
        self.usage_cache = None
        self.usage_checked = 0
        self.usage_lock = threading.Lock()
        self.quit = threading.Event()
        self.monitor = None
        self.in_progress: set[str] = set()
        self.worker_seen: dict[str, float] = {}
        self.tunnel_provisions: dict[str, int] = {}
        self.archive_busy = threading.Lock()
        self.tick_busy = threading.Lock()
        self.alloc_retry_delays = ALLOC_RETRY_DELAYS
        self.plugin_jobs: dict[str, dict] = {}
        self.plugin_job_cancels: dict[str, threading.Event] = {}
        self.plugin_fetcher = None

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
            if self.store.get("outbox.json") and not self.archive_busy.locked():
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
            runtime_plan = (
                compile_runtime_plan(list(self._load_plugins().values()), self.store.path, config)
                if not is_cpu
                else None
            )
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
            threading.Thread(
                target=self._launch, args=(sid, config, runtime_plan), daemon=True
            ).start()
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

    def _launch(self, sid, config, runtime_plan=None):
        try:
            current = self._get_session(sid)
            if not current:
                return
            verify_files = bool(current.get("preflight_explicit"))
            is_cpu = current["gpu"] == "CPU"
            if not is_cpu and runtime_plan is None:
                runtime_plan = compile_runtime_plan(
                    list(self._load_plugins().values()), self.store.path, config
                )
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
            plan = runtime_plan or {}
            startup.update(
                session_id=sid,
                broker_url=broker_url,
                broker_token=broker_token,
                model_kinds=sorted(MODELS),
                required_nodes=plan.get("required_nodes", config.required_nodes),
                required_models=config.required_models,
                plugin_nodes=plan.get("custom_nodes", []),
                plugin_extra_pip=plan.get("extra_pip", []),
                plugin_comfy_commit=plan.get("comfy_commit"),
                plugin_comfy_settings=plan.get("comfy_settings", {}),
                plugin_preload_models=plan.get("preload_models", {}),
                dev_mode=self.dev_mode,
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
            if len(active_ids) <= 1:
                for sid in active_ids:
                    self._tick_session(sid)
            else:
                with ThreadPoolExecutor(
                    max_workers=min(len(active_ids), MAX_PARALLEL_SESSIONS)
                ) as executor:
                    futures = [executor.submit(self._tick_session, sid) for sid in active_ids]
                    for fut in futures:
                        try:
                            fut.result()
                        except Exception:
                            self.store.event(None, "monitor_internal_error")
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
            req_seq = int(worker.get("need_quick_tunnel") or 0)
            if req_seq > 0 and worker.get("state") == "booting":
                self._maybe_provision_quick_tunnel(sid, assignment, req_seq)
        except Exception:
            if phase == "running" and now - self.worker_seen.get(sid, now) > 120:
                self.stop("worker_unreachable", session_id=sid)

    def _maybe_provision_quick_tunnel(self, sid, assignment, req_seq):
        with self.lock:
            if self.tunnel_provisions.get(sid) == req_seq or self.quit.is_set():
                return
            self.tunnel_provisions[sid] = req_seq
        threading.Thread(
            target=self._provision_quick_tunnel_for_worker,
            args=(sid, assignment, req_seq),
            daemon=True,
        ).start()

    def _provision_quick_tunnel_for_worker(self, sid, assignment, req_seq):
        delays = (2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 10.0, 10.0, 12.0, 15.0)
        uploaded = False
        try:
            with requests.Session() as client:
                for attempt in range(len(delays) + 1):
                    if self.quit.is_set():
                        return
                    with self.lock:
                        latest = self._get_session(sid) or {}
                        if latest.get("phase") != "booting" or self.tunnel_provisions.get(sid) != req_seq:
                            return
                    try:
                        resp = client.post(
                            QUICK_TUNNEL_URL,
                            headers={
                                "Content-Type": "application/json",
                                "User-Agent": QUICK_TUNNEL_UA,
                            },
                            data=b"",
                            timeout=(7, 15),
                            allow_redirects=False,
                        )
                        if resp.status_code == 200:
                            clean = valid_quick_tunnel(resp.content)
                            if clean:
                                nonce = sid.replace("-", "")
                                self.colab.upload(assignment, f"xicolab-{nonce}-tunnel.json", clean)
                                uploaded = True
                                return
                    except Exception:
                        pass
                    if attempt < len(delays) and self.quit.wait(delays[attempt]):
                        return
        finally:
            if not uploaded:
                with self.lock:
                    if self.tunnel_provisions.get(sid) == req_seq:
                        self.tunnel_provisions.pop(sid, None)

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
                failed_delta = {k: v for k, v in delta.items() if k != "detail"}
                self._update(
                    sid,
                    "release_pending",
                    **failed_delta,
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
            self.tunnel_provisions.pop(sid, None)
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

    def _worker_call(self, current, cmd, data, read_timeout=12):
        url = current.get("url") or ""
        if not WORKBENCH.fullmatch(url):
            raise Problem("invalid_workbench", "Worker address was not verified.", 502)
        try:
            response = requests.post(
                url + "/_xicolab/" + cmd,
                json=data,
                headers={"Authorization": "Bearer " + current["worker_key"]},
                timeout=(6, read_timeout),
                allow_redirects=False,
            )
            if response.status_code == 409:
                msg = "The worker is busy or stopping."
                try:
                    msg = response.json().get("error") or msg
                except ValueError:
                    pass
                raise Problem("worker_busy", msg, 409)
            if response.status_code in (403, 422):
                msg = "Operation rejected by worker."
                try:
                    msg = response.json().get("error") or msg
                except ValueError:
                    pass
                code = "dev_mode_disabled" if response.status_code == 403 else "invalid_worker_request"
                raise Problem(code, msg, response.status_code)
            if response.status_code not in (200, 202):
                msg = "The worker did not acknowledge the operation."
                try:
                    msg = response.json().get("error") or msg
                except ValueError:
                    pass
                raise Problem("worker_unavailable", msg, 502)
            return response.json()
        except Problem:
            raise
        except (requests.RequestException, ValueError):
            raise Problem(
                "worker_unavailable", "The worker did not acknowledge the operation.", 502
            ) from None

    def _running_gpu(self, session_id=None):
        current = self._running(session_id)
        if current.get("gpu") == "CPU":
            raise Problem(
                "cpu_mode_no_canvas",
                "CPU download mode does not run ComfyUI.",
                409,
            )
        return current

    def comfy_restart(self, req, session_id=None):
        current = self._running_gpu(session_id)
        res = self._worker_call(
            current,
            "restart_comfy",
            {"timeout_seconds": req.timeout_seconds},
            read_timeout=req.timeout_seconds + 20,
        )
        self._event(current, "comfy_restarted")
        return {**res, "session_id": current["id"]}

    def comfy_logs(self, source="comfyui", tail=200, session_id=None):
        current = self._running(session_id)
        res = self._worker_call(
            current,
            "comfy_logs",
            {"source": source, "tail": tail},
            read_timeout=20,
        )
        return {**res, "session_id": current["id"]}

    def comfy_sync_node(self, node_name: str, req, session_id=None):
        current = self._running_gpu(session_id)
        payload = {
            "node_name": node_name,
            "files": [f.model_dump() for f in req.files],
            "restart": req.restart,
        }
        res = self._worker_call(
            current,
            "sync_node",
            payload,
            read_timeout=120 if req.restart else 30,
        )
        self._event(current, "comfy_node_synced", node=node_name, restarted=bool(res.get("restarted")))
        return {**res, "session_id": current["id"]}

    def comfy_sync_core(self, req, session_id=None):
        if not self.dev_mode:
            raise Problem(
                "dev_mode_disabled",
                "Core ComfyUI source syncing is disabled. Start controller with --dev-mode to enable.",
                403,
            )
        current = self._running_gpu(session_id)
        payload = {"files": [f.model_dump() for f in req.files], "restart": req.restart}
        res = self._worker_call(
            current,
            "sync_core",
            payload,
            read_timeout=120 if req.restart else 30,
        )
        self._event(current, "comfy_core_synced", restarted=bool(res.get("restarted")))
        return {**res, "session_id": current["id"]}

    def comfy_pip(self, req, session_id=None):
        current = self._running_gpu(session_id)
        res = self._worker_call(
            current,
            "pip_install",
            {"packages": req.packages, "restart": req.restart},
            read_timeout=320,
        )
        self._event(current, "comfy_pip_installed", packages=req.packages)
        return {**res, "session_id": current["id"]}

    def comfy_proxy(self, req, session_id=None):
        current = self._running_gpu(session_id)
        url = current.get("url") or ""
        if not WORKBENCH.fullmatch(url):
            raise Problem("invalid_workbench", "Worker address was not verified.", 502)
        target = url + req.path
        resp = None
        try:
            kwargs = {
                "auth": ("xicolab", current["password"]),
                "timeout": (6, 45),
                "allow_redirects": False,
                "stream": True,
            }
            if req.body is not None:
                kwargs["json"] = req.body
            resp = requests.request(req.method, target, **kwargs)
            ctype = resp.headers.get("Content-Type", "")
            is_json = "application/json" in ctype.lower()
            truncated = False
            if hasattr(resp, "iter_content"):
                buf = bytearray()
                for chunk in resp.iter_content(chunk_size=16_384):
                    if not chunk:
                        continue
                    remaining = COMFY_PROXY_MAX_BYTES - len(buf)
                    if len(chunk) > remaining:
                        buf.extend(chunk[:remaining])
                        truncated = True
                        break
                    buf.extend(chunk)
                encoding = "utf-8" if is_json else (getattr(resp, "encoding", None) or "utf-8")
                try:
                    text = buf.decode(encoding, errors="replace")
                except LookupError:
                    text = buf.decode("utf-8", errors="replace")
                if is_json and not truncated:
                    try:
                        data = json.loads(text)
                    except ValueError:
                        data = text[:65536]
                else:
                    data = text[:65536]
            elif is_json:
                try:
                    data = resp.json()
                except ValueError:
                    data = resp.text[:65536]
            else:
                data = resp.text[:65536]
            return {
                "status": resp.status_code,
                "content_type": ctype,
                "data": data,
                "truncated": truncated,
                "session_id": current["id"],
            }
        except requests.RequestException:
            raise Problem("comfy_unreachable", "Could not reach ComfyUI on the running instance.", 502) from None
        finally:
            if resp is not None and hasattr(resp, "close"):
                resp.close()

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

    # --- Plugin protocol management & one-click deploy orchestration ---

    def _load_plugins(self) -> dict[str, dict]:
        with self.lock:
            raw = self.store.get("plugins.json")
            return raw if isinstance(raw, dict) else {}

    def _save_plugins(self, plugins: dict[str, dict]):
        with self.lock:
            self.store.put("plugins.json", plugins)

    @staticmethod
    def _plugin_public(record: dict) -> dict:
        manifest = record.get("manifest") or {}
        runtime = manifest.get("runtime") or {}
        nodes = manifest.get("custom_nodes") or []
        models = manifest.get("models") or []
        workflows = manifest.get("workflows") or []
        unpinned = [n["name"] for n in nodes if not n.get("commit")]
        return {
            "id": record["id"],
            "name": manifest.get("name", record["id"]),
            "version": manifest.get("version", "0.0.0"),
            "description": manifest.get("description", ""),
            "author": manifest.get("author", ""),
            "homepage": manifest.get("homepage"),
            "tags": manifest.get("tags") or [],
            "enabled": bool(record.get("enabled", True)),
            "source_url": record.get("source_url", ""),
            "manifest_url": record.get("manifest_url", ""),
            "provider": record.get("provider", "direct"),
            "installed_at": record.get("installed_at"),
            "updated_at": record.get("updated_at"),
            "recommended_gpu": runtime.get("recommended_gpu"),
            "high_memory": bool(runtime.get("high_memory", False)),
            "min_vram_gb": runtime.get("min_vram_gb"),
            "workflows_count": len(workflows),
            "models_count": len(models),
            "custom_nodes_count": len(nodes),
            "unpinned_nodes_count": len(unpinned),
            "warnings": record.get("warnings") or [],
            "runtime": runtime,
            "workflows": workflows,
            "custom_nodes": nodes,
            "models": models,
        }

    def latest_plugin_job(self) -> dict | None:
        with self.lock:
            if not self.plugin_jobs:
                return None
            active = [j for j in self.plugin_jobs.values() if j["state"] in ACTIVE_PLUGIN_JOBS]
            pool = active if active else list(self.plugin_jobs.values())
            latest = max(pool, key=lambda j: j.get("at", 0))
            return self._public_job(latest)

    @staticmethod
    def _public_job(job: dict) -> dict:
        return {k: v for k, v in job.items() if k != "at"}

    def plugins_list(self) -> dict:
        records = list(self._load_plugins().values())
        ordered = sorted(records, key=lambda r: (0 if r.get("enabled") else 1, r.get("id", "")))
        return {
            "items": [self._plugin_public(r) for r in ordered],
            "conflicts": detect_plugin_conflicts(records),
            "active_job": self.latest_plugin_job(),
        }

    def _check_existing_drive_models(self, manifest: PluginManifest, config) -> dict[str, bool]:
        result: dict[str, bool] = {}
        if not self.google.status().get("drive") or not hasattr(self.drive, "list_file_names"):
            return result
        folder_cache: dict[str, set[str]] = {}
        for model in manifest.models:
            fname = model.inferred_filename()
            if not fname or model.target not in config.folders:
                continue
            if model.target not in folder_cache:
                try:
                    resolved = self.drive.resolve(config.folders[model.target], write=False)
                    folder_cache[model.target] = self.drive.list_file_names(resolved["id"])
                except Exception:
                    folder_cache[model.target] = set()
            result[model.id] = fname in folder_cache[model.target]
        return result

    def plugin_inspect(self, req) -> dict:
        manifest, source, manifest_url, raw_base = fetch_manifest(req.url, fetcher=self.plugin_fetcher)
        config = self.store.mappings()
        req_cats = required_categories_for_manifest(manifest)
        missing_cats = [c for c in req_cats if c not in config.folders]
        shared_root = detect_shared_root(config)
        existing_models = self._check_existing_drive_models(manifest, config)
        warnings = collect_manifest_warnings(manifest)

        # Simulate conflicts if this plugin were enabled alongside existing enabled plugins.
        current_plugins = self._load_plugins()
        simulated = [p for pid, p in current_plugins.items() if pid != manifest.id]
        simulated.append(
            {"id": manifest.id, "enabled": True, "manifest": manifest.model_dump(mode="json", by_alias=True)}
        )
        conflicts = detect_plugin_conflicts(simulated)

        models_preview = []
        for model in manifest.models:
            models_preview.append(
                {
                    **model.model_dump(mode="json"),
                    "resolved_filename": model.inferred_filename(),
                    "exists_on_drive": existing_models.get(model.id),
                }
            )
        return {
            "manifest": manifest.model_dump(mode="json", by_alias=True),
            "source_url": source.input_url,
            "manifest_url": manifest_url,
            "raw_base": raw_base,
            "provider": source.provider,
            "already_installed": manifest.id in current_plugins,
            "required_categories": req_cats,
            "missing_categories": missing_cats,
            "shared_root_id": shared_root,
            "can_auto_create_folders": bool(missing_cats and shared_root),
            "warnings": warnings,
            "conflicts": conflicts,
            "models": models_preview,
        }

    def _cache_plugin_node_configs(self, manifest: PluginManifest, source, raw_base: str):
        base = self.store.path / "plugin-configs"
        base.mkdir(parents=True, exist_ok=True)
        cfg_root = base / manifest.id
        has_configs = any(node.config_files for node in manifest.custom_nodes)
        if not has_configs:
            with self.lock:
                if cfg_root.exists():
                    shutil.rmtree(cfg_root, ignore_errors=True)
            return
        staging = base / f".{manifest.id}.{uuid4().hex}.tmp"
        backup = base / f".{manifest.id}.{uuid4().hex}.bak"
        staging.mkdir(parents=True, exist_ok=False)
        staging_root = staging.resolve()
        try:
            for node in manifest.custom_nodes:
                for cf in node.config_files:
                    url = source.resolve_relative(raw_base, cf.source)
                    data = fetch_remote_bytes(url, MAX_CONFIG_BYTES, fetcher=self.plugin_fetcher)
                    try:
                        text = data.decode("utf-8")
                    except UnicodeDecodeError:
                        raise Problem(
                            "plugin_invalid_config",
                            f"Node config '{cf.source}' must be UTF-8 text.",
                            422,
                        ) from None
                    dest = (staging_root / node.name / cf.target).resolve()
                    if staging_root not in dest.parents:
                        raise Problem("plugin_invalid_config", "Unsafe node config target path.", 422)
                    dest.parent.mkdir(parents=True, exist_ok=True)
                    dest.write_text(text, encoding="utf-8")
            with self.lock:
                moved_old = False
                if cfg_root.exists():
                    cfg_root.rename(backup)
                    moved_old = True
                try:
                    staging.rename(cfg_root)
                except Exception:
                    if moved_old and backup.exists() and not cfg_root.exists():
                        backup.rename(cfg_root)
                    raise
                if moved_old:
                    shutil.rmtree(backup, ignore_errors=True)
        finally:
            if staging.exists():
                shutil.rmtree(staging, ignore_errors=True)

    def _ensure_plugin_folders(
        self,
        manifest: PluginManifest,
        *,
        auto_create: bool,
        root_folder_id: str | None = None,
    ) -> tuple[object, list[str]]:
        config = self.store.mappings()
        req_cats = required_categories_for_manifest(manifest)
        missing = [c for c in req_cats if c not in config.folders]
        if not missing:
            return config, []
        if not auto_create:
            raise Problem(
                "plugin_missing_folders",
                "Missing Drive folder mappings for: " + ", ".join(missing),
                422,
            )
        root_id = root_folder_id or detect_shared_root(config)
        if not root_id:
            raise Problem(
                "plugin_root_required",
                "No shared Drive root folder detected. Specify a root folder or map: " + ", ".join(missing),
                422,
            )
        if not self.google.status().get("drive"):
            raise Problem(
                "google_auth_required",
                "Authorize Google Drive before auto-creating plugin folders.",
                401,
            )
        with self.lock:
            self.require_inactive()
        ensured: list[tuple[str, str]] = []
        for cat in missing:
            rel = default_relative_for_category(cat)
            if hasattr(self.drive, "ensure_folder_path"):
                info = self.drive.ensure_folder_path(root_id, rel)
                if not info.get("writable"):
                    raise Problem(
                        "drive_read_only",
                        f"Drive folder for '{cat}' ({rel}) is not writable.",
                        422,
                    )
            ensured.append((cat, rel))
        with self.lock:
            self.require_inactive()
            latest_config = self.store.mappings()
            updated_folders = dict(latest_config.folders)
            created = []
            for cat, rel in ensured:
                if cat not in updated_folders:
                    updated_folders[cat] = Binding(folder_id=root_id, relative=rel)
                    created.append(cat)
            if created:
                new_config = latest_config.model_copy(update={"folders": updated_folders})
                self.store.put("mappings.json", new_config.model_dump())
                self.preflight_cache = None
                return new_config, created
            return latest_config, []

    def _sync_plugin_assets(self, manifest: PluginManifest, source, raw_base: str, config) -> dict:
        synced = {"workflows_synced": 0, "inputs_synced": 0}
        if not self.google.status().get("drive") or not hasattr(self.drive, "upload_file"):
            return synced
        if manifest.workflows and "workflows" in config.folders:
            wf_root = self.drive.resolve(config.folders["workflows"], write=True)
            plugin_wf_dir = self.drive.ensure_folder_path(wf_root["id"], manifest.id)
            for wf in manifest.workflows:
                url = source.resolve_relative(raw_base, wf.path)
                raw = fetch_remote_bytes(url, MAX_WORKFLOW_BYTES, fetcher=self.plugin_fetcher)
                try:
                    parsed = json.loads(raw.decode("utf-8"))
                    if not isinstance(parsed, dict):
                        raise ValueError("workflow must be a JSON object")
                except (UnicodeDecodeError, ValueError):
                    raise Problem(
                        "plugin_invalid_workflow",
                        f"Workflow '{wf.path}' is not a valid ComfyUI JSON object.",
                        422,
                    ) from None
                self.drive.upload_file(
                    plugin_wf_dir["id"], wf.resolved_filename(), raw, "application/json", overwrite=True
                )
                synced["workflows_synced"] += 1
        if manifest.sample_inputs and "input" in config.folders:
            in_root = self.drive.resolve(config.folders["input"], write=True)
            plugin_in_dir = self.drive.ensure_folder_path(in_root["id"], manifest.id)
            for sample in manifest.sample_inputs:
                url = source.resolve_relative(raw_base, sample.path)
                raw = fetch_remote_bytes(url, MAX_SAMPLE_INPUT_BYTES, fetcher=self.plugin_fetcher)
                fname = sample.resolved_filename()
                ctype = mimetypes.guess_type(fname)[0] or "application/octet-stream"
                self.drive.upload_file(plugin_in_dir["id"], fname, raw, ctype, overwrite=True)
                synced["inputs_synced"] += 1
        return synced

    def plugin_install(self, req) -> dict:
        manifest, source, manifest_url, raw_base = fetch_manifest(req.url, fetcher=self.plugin_fetcher)
        warnings = collect_manifest_warnings(manifest)
        self._cache_plugin_node_configs(manifest, source, raw_base)

        created_folders: list[str] = []
        config = self.store.mappings()
        if req.auto_create_folders and self.google.status().get("drive"):
            missing = [c for c in required_categories_for_manifest(manifest) if c not in config.folders]
            if missing and (req.root_folder_id or detect_shared_root(config)):
                config, created_folders = self._ensure_plugin_folders(
                    manifest, auto_create=True, root_folder_id=req.root_folder_id
                )

        synced = {"workflows_synced": 0, "inputs_synced": 0}
        if req.sync_workflows and self.google.status().get("drive"):
            synced = self._sync_plugin_assets(manifest, source, raw_base, config)

        now = stamp()
        with self.lock:
            plugins = self._load_plugins()
            existing = plugins.get(manifest.id)
            record = {
                "id": manifest.id,
                "enabled": req.enabled,
                "source_url": source.input_url,
                "manifest_url": manifest_url,
                "raw_base": raw_base,
                "provider": source.provider,
                "installed_at": existing["installed_at"] if existing else now,
                "updated_at": now,
                "warnings": warnings,
                "manifest": manifest.model_dump(mode="json", by_alias=True),
            }
            plugins[manifest.id] = record
            self._save_plugins(plugins)
            conflicts = detect_plugin_conflicts(list(plugins.values()))
        self.store.event(None, "plugin_installed", plugin_id=manifest.id, version=manifest.version)
        return {
            "plugin": self._plugin_public(record),
            "created_folders": created_folders,
            "synced": synced,
            "warnings": warnings,
            "conflicts": conflicts,
        }

    def plugin_toggle(self, plugin_id: str, enabled: bool) -> dict:
        with self.lock:
            plugins = self._load_plugins()
            record = plugins.get(plugin_id)
            if not record:
                raise Problem("plugin_missing", "Plugin was not found.", 404)
            record["enabled"] = bool(enabled)
            record["updated_at"] = stamp()
            plugins[plugin_id] = record
            self._save_plugins(plugins)
            conflicts = detect_plugin_conflicts(list(plugins.values()))
            return {"plugin": self._plugin_public(record), "conflicts": conflicts}

    def plugin_update(self, plugin_id: str) -> dict:
        with self.lock:
            plugins = self._load_plugins()
            existing = plugins.get(plugin_id)
            if not existing:
                raise Problem("plugin_missing", "Plugin was not found.", 404)
            source_url = existing["source_url"]
            previous_version = (existing.get("manifest") or {}).get("version")
            was_enabled = bool(existing.get("enabled", True))

        manifest, source, manifest_url, raw_base = fetch_manifest(source_url, fetcher=self.plugin_fetcher)
        if manifest.id != plugin_id:
            raise Problem(
                "plugin_id_mismatch",
                f"Upstream manifest id '{manifest.id}' does not match installed plugin '{plugin_id}'.",
                422,
            )
        warnings = collect_manifest_warnings(manifest)
        self._cache_plugin_node_configs(manifest, source, raw_base)
        config = self.store.mappings()
        synced = self._sync_plugin_assets(manifest, source, raw_base, config)

        now = stamp()
        with self.lock:
            plugins = self._load_plugins()
            record = {
                "id": manifest.id,
                "enabled": was_enabled,
                "source_url": source.input_url,
                "manifest_url": manifest_url,
                "raw_base": raw_base,
                "provider": source.provider,
                "installed_at": existing.get("installed_at", now),
                "updated_at": now,
                "warnings": warnings,
                "manifest": manifest.model_dump(mode="json", by_alias=True),
            }
            plugins[manifest.id] = record
            self._save_plugins(plugins)
            conflicts = detect_plugin_conflicts(list(plugins.values()))
        self.store.event(None, "plugin_updated", plugin_id=manifest.id, version=manifest.version)
        return {
            "plugin": self._plugin_public(record),
            "previous_version": previous_version,
            "synced": synced,
            "warnings": warnings,
            "conflicts": conflicts,
        }

    def plugin_uninstall(self, plugin_id: str, delete_workflows: bool = False) -> dict:
        with self.lock:
            plugins = self._load_plugins()
            if plugin_id not in plugins:
                raise Problem("plugin_missing", "Plugin was not found.", 404)
            plugins.pop(plugin_id, None)
            self._save_plugins(plugins)
        cfg_root = self.store.path / "plugin-configs" / plugin_id
        if cfg_root.exists():
            shutil.rmtree(cfg_root, ignore_errors=True)
        workflows_deleted = False
        if delete_workflows and self.google.status().get("drive") and hasattr(self.drive, "trash_child_folder"):
            config = self.store.mappings()
            if "workflows" in config.folders:
                try:
                    wf_root = self.drive.resolve(config.folders["workflows"], write=True)
                    workflows_deleted = self.drive.trash_child_folder(wf_root["id"], plugin_id)
                except Exception:
                    workflows_deleted = False
        self.store.event(None, "plugin_uninstalled", plugin_id=plugin_id)
        return {"ok": True, "id": plugin_id, "workflows_deleted": workflows_deleted}

    def plugin_deploy(self, plugin_id: str, req) -> dict:
        with self.lock:
            plugins = self._load_plugins()
            record = plugins.get(plugin_id)
            if not record:
                raise Problem("plugin_missing", "Install the plugin before deploying.", 404)
            for job in self.plugin_jobs.values():
                if job["state"] in ACTIVE_PLUGIN_JOBS:
                    raise Problem(
                        "plugin_deploy_busy",
                        "Another plugin deployment job is already in progress.",
                        409,
                    )
        google_status = self.google.status()
        if not google_status.get("drive") or not google_status.get("colab"):
            raise Problem(
                "google_auth_required",
                "Complete Google Drive and Colab authorization before deploying a plugin.",
                401,
            )
        manifest = PluginManifest.model_validate(record["manifest"])
        if req.model_ids is None:
            selected_models = [m for m in manifest.models if m.required]
        else:
            wanted = set(req.model_ids)
            selected_models = [m for m in manifest.models if m.id in wanted]
            unknown = wanted - {m.id for m in selected_models}
            if unknown:
                raise Problem("plugin_model_missing", "Unknown model ID(s): " + ", ".join(sorted(unknown)), 422)

        job_id = uuid4().hex
        cancel_ev = threading.Event()
        job = {
            "id": job_id,
            "plugin_id": plugin_id,
            "plugin_name": manifest.name,
            "state": "queued",
            "detail": "queued",
            "created_at": stamp(),
            "updated_at": stamp(),
            "session_id": str(req.session_id) if req.session_id else None,
            "auto_cpu_session_id": None,
            "created_folders": [],
            "workflows_synced": 0,
            "inputs_synced": 0,
            "total_models": len(selected_models),
            "completed_models": 0,
            "skipped_models": 0,
            "failed_models": 0,
            "current_model_id": None,
            "items": [
                {
                    "id": m.id,
                    "name": m.name or m.inferred_filename() or m.id,
                    "target": m.target,
                    "filename": m.inferred_filename(),
                    "state": "pending",
                    "bytes": 0,
                    "total_bytes": None,
                    "error": None,
                }
                for m in selected_models
            ],
            "error": None,
            "at": time.time(),
        }
        with self.lock:
            for existing_job in self.plugin_jobs.values():
                if existing_job["state"] in ACTIVE_PLUGIN_JOBS:
                    raise Problem(
                        "plugin_deploy_busy",
                        "Another plugin deployment job is already in progress.",
                        409,
                    )
            if len(self.plugin_jobs) >= 12:
                oldest = min(self.plugin_jobs, key=lambda k: self.plugin_jobs[k].get("at", 0))
                self.plugin_jobs.pop(oldest, None)
                self.plugin_job_cancels.pop(oldest, None)
            self.plugin_jobs[job_id] = job
            self.plugin_job_cancels[job_id] = cancel_ev
        threading.Thread(
            target=self._run_plugin_deploy,
            args=(job_id, record, manifest, selected_models, req),
            daemon=True,
        ).start()
        return self._public_job(job)

    def plugin_job(self, job_id: str) -> dict:
        with self.lock:
            job = self.plugin_jobs.get(job_id)
            if not job:
                raise Problem("plugin_job_missing", "Plugin deploy job was not found.", 404)
            return self._public_job(job)

    def plugin_job_cancel(self, job_id: str) -> dict:
        with self.lock:
            job = self.plugin_jobs.get(job_id)
            ev = self.plugin_job_cancels.get(job_id)
            if not job or not ev:
                raise Problem("plugin_job_missing", "Plugin deploy job was not found.", 404)
            ev.set()
            if job["state"] in ("queued", "syncing_assets", "launching_cpu", "downloading"):
                job["detail"] = "cancelling"
                job["updated_at"] = stamp()
            return self._public_job(job)

    def _update_plugin_job(self, job_id: str, **delta):
        with self.lock:
            job = self.plugin_jobs.get(job_id)
            if not job:
                return
            job.update(delta, updated_at=stamp())

    def _find_deploy_session(self, needed_targets: set[str], preferred_sid: str | None) -> str | None:
        sessions = self._load_sessions()
        candidates = []
        if preferred_sid:
            cand = sessions.get(preferred_sid)
            if cand:
                candidates.append(cand)
        else:
            running = [
                s
                for s in sessions.values()
                if s.get("phase") == "running" and WORKBENCH.fullmatch(s.get("url") or "")
            ]
            running.sort(key=lambda s: (1 if s.get("gpu") == "CPU" else 0, s.get("at", 0)), reverse=True)
            candidates = running
        for s in candidates:
            if s.get("phase") != "running" or not WORKBENCH.fullmatch(s.get("url") or ""):
                continue
            folders = s.get("folders") or {}
            if all(t in folders and folders[t].get("writable") for t in needed_targets):
                return s["id"]
        return None

    def _run_plugin_deploy(self, job_id: str, record: dict, manifest: PluginManifest, models, req):
        cancel_ev = self.plugin_job_cancels[job_id]
        auto_cpu_sid: str | None = None
        try:
            self._update_plugin_job(job_id, state="syncing_assets", detail="ensuring_folders_and_workflows")
            config, created = self._ensure_plugin_folders(
                manifest, auto_create=req.auto_create_folders, root_folder_id=req.root_folder_id
            )
            self._update_plugin_job(job_id, created_folders=created)

            if req.sync_workflows:
                source = resolve_repo_source(record["source_url"])
                raw_base = record.get("raw_base") or source.raw_bases[0]
                synced = self._sync_plugin_assets(manifest, source, raw_base, config)
                self._update_plugin_job(job_id, **synced)

            if cancel_ev.is_set() or self.quit.is_set():
                self._update_plugin_job(job_id, state="cancelled", detail="cancelled")
                return

            existing_map = self._check_existing_drive_models(manifest, config)
            pending_models: list[tuple[int, PluginModel]] = []
            with self.lock:
                job = self.plugin_jobs[job_id]
                for idx, model in enumerate(models):
                    if existing_map.get(model.id):
                        job["items"][idx]["state"] = "skipped_exists"
                        job["skipped_models"] += 1
                    else:
                        pending_models.append((idx, model))
                job["updated_at"] = stamp()

            if not pending_models:
                self._update_plugin_job(job_id, state="succeeded", detail="all_models_ready")
                return

            needed_targets = {m.target for _, m in pending_models}
            target_sid = self._find_deploy_session(
                needed_targets, str(req.session_id) if req.session_id else None
            )
            if not target_sid:
                if not req.auto_launch_cpu:
                    raise Problem(
                        "worker_not_running",
                        "No running instance with required writable model folders is available.",
                        409,
                    )
                self._update_plugin_job(job_id, state="launching_cpu", detail="starting_cpu_download_runtime")
                launched = self.start(Start(gpu="CPU", idle_minutes=15, max_runtime_minutes=240))
                auto_cpu_sid = launched["id"]
                target_sid = auto_cpu_sid
                self._update_plugin_job(job_id, session_id=target_sid, auto_cpu_session_id=auto_cpu_sid)
                deadline = time.time() + 360
                while time.time() < deadline:
                    if cancel_ev.is_set() or self.quit.is_set():
                        self._update_plugin_job(job_id, state="cancelled", detail="cancelled")
                        return
                    sess = self._get_session(auto_cpu_sid) or {}
                    phase = sess.get("phase")
                    if phase == "running" and WORKBENCH.fullmatch(sess.get("url") or ""):
                        break
                    if phase in ("failed", "stopped", "stopping", "release_pending"):
                        raise Problem(
                            "cpu_launch_failed",
                            sess.get("error") or "Temporary CPU download instance failed to start.",
                            502,
                        )
                    self.quit.wait(1.5)
                else:
                    raise Problem(
                        "cpu_launch_timeout",
                        "Timed out waiting for temporary CPU download instance.",
                        504,
                    )

            self._update_plugin_job(job_id, state="downloading", detail="downloading_models", session_id=target_sid)
            for idx, model in pending_models:
                if cancel_ev.is_set() or self.quit.is_set():
                    self._update_plugin_job(job_id, state="cancelled", detail="cancelled", current_model_id=None)
                    return
                with self.lock:
                    job = self.plugin_jobs[job_id]
                    job["current_model_id"] = model.id
                    job["items"][idx]["state"] = "downloading"
                    job["updated_at"] = stamp()
                try:
                    dl_req = Download.model_validate(model.download_payload())
                    task = self.download(dl_req, session_id=target_sid)
                    task_id = task["id"]
                except Exception as err:
                    with self.lock:
                        job = self.plugin_jobs[job_id]
                        job["items"][idx]["state"] = "failed"
                        job["items"][idx]["error"] = str(err)
                        job["failed_models"] += 1
                        job["updated_at"] = stamp()
                    continue

                while True:
                    if cancel_ev.is_set() or self.quit.is_set():
                        self._update_plugin_job(
                            job_id, state="cancelled", detail="cancelled", current_model_id=None
                        )
                        return
                    sess = self._get_session(target_sid) or {}
                    t_state = (sess.get("tasks") or {}).get(task_id)
                    if t_state:
                        with self.lock:
                            job = self.plugin_jobs[job_id]
                            item = job["items"][idx]
                            item["bytes"] = t_state.get("bytes", 0)
                            item["total_bytes"] = t_state.get("total_bytes")
                            if t_state.get("filename"):
                                item["filename"] = t_state["filename"]
                            if t_state.get("state") == "succeeded":
                                item["state"] = "succeeded"
                                job["completed_models"] += 1
                                job["updated_at"] = stamp()
                                break
                            if t_state.get("state") == "failed":
                                item["state"] = "failed"
                                item["error"] = t_state.get("error") or "Download failed."
                                job["failed_models"] += 1
                                job["updated_at"] = stamp()
                                break
                            job["updated_at"] = stamp()
                    if sess.get("phase") not in ("running",):
                        with self.lock:
                            job = self.plugin_jobs[job_id]
                            job["items"][idx]["state"] = "failed"
                            job["items"][idx]["error"] = "Download runtime stopped unexpectedly."
                            job["failed_models"] += 1
                            job["updated_at"] = stamp()
                        break
                    self.quit.wait(1.0)

            if auto_cpu_sid and req.auto_release_cpu:
                try:
                    self.stop("plugin_deploy_complete", session_id=auto_cpu_sid)
                except Exception:
                    pass
                auto_cpu_sid = None

            with self.lock:
                job = self.plugin_jobs[job_id]
                job["current_model_id"] = None
                if job["failed_models"] > 0:
                    job["state"] = "failed"
                    job["detail"] = "completed_with_errors"
                    job["error"] = f"{job['failed_models']} model(s) failed to download."
                else:
                    job["state"] = "succeeded"
                    job["detail"] = "completed"
                job["updated_at"] = stamp()
        except Exception as err:
            self._update_plugin_job(
                job_id,
                state="failed",
                detail="deploy_failed",
                current_model_id=None,
                error=str(err),
            )
        finally:
            if auto_cpu_sid and req.auto_release_cpu:
                try:
                    self.stop("plugin_deploy_complete", session_id=auto_cpu_sid)
                except Exception:
                    pass
