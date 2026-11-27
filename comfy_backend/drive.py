import hashlib
import json
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from contextvars import ContextVar
from urllib.parse import quote

import requests
from requests.adapters import HTTPAdapter

from .schema import WRITES, Problem

DRIVE_FILES = "https://www.googleapis.com/drive/v3/files"
FOLDER = "application/vnd.google-apps.folder"
META = "id,name,mimeType,trashed,size,sha256Checksum,capabilities(canListChildren,canAddChildren,canDownload)"
BUNDLE = "ComfyUI-Colab.tar.gz"
REQUIREMENTS = "colab-requirements.txt"
MAX_LIST_PAGES = 50
_TRANSIENT_STATUS = frozenset((429, 500, 502, 503, 504))
_PREFLIGHT_HTTP = ContextVar("drive_preflight_http", default=None)


def literal(value):
    return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"


def fingerprint(mappings):
    return hashlib.sha256(json.dumps(mappings.model_dump(), sort_keys=True).encode()).hexdigest()


class Drive:
    def __init__(self, google):
        self.google = google

    def _call(self, method, url, **kw):
        token, _ = self.google.access("drive")
        headers = {"Authorization": f"Bearer {token}", **kw.pop("headers", {})}
        try:
            resp = self._request(method, url, headers=headers, **kw)
            if resp.status_code == 404:
                raise Problem("drive_missing", "Drive item does not exist or is not accessible.", 404)
            if resp.status_code in (401, 403):
                raise Problem(
                    "drive_denied",
                    "Drive denied access; check its authorization, project API, and folder permissions.",
                    403,
                )
            if not 200 <= resp.status_code < 300:
                raise ValueError("Drive response failed")
            return resp.json()
        except (requests.RequestException, ValueError):
            raise Problem(
                "drive_unavailable", "Google Drive did not return a usable response.", 502
            ) from None

    @staticmethod
    def _request(method, url, **kw):
        session = _PREFLIGHT_HTTP.get()
        request = session.request if session is not None else requests.request
        attempts = 3 if method == "GET" else 1
        for attempt in range(attempts):
            delay = 0.25 * 2**attempt
            try:
                response = request(
                    method, url, timeout=(5, 8 if method == "GET" else 20), allow_redirects=False, **kw
                )
            except (requests.Timeout, requests.ConnectionError) as error:
                if attempt + 1 == attempts or isinstance(error, requests.exceptions.SSLError):
                    raise
            else:
                if attempt + 1 == attempts or response.status_code not in _TRANSIENT_STATUS:
                    return response
                retry_after = response.headers.get("Retry-After")
                if retry_after:
                    # Never retry sooner than requested or keep a client waiting on a long backoff.
                    if not retry_after.isdecimal() or len(retry_after) > 1 or int(retry_after) > 2:
                        return response
                    delay = max(delay, int(retry_after))
                response.close()
            time.sleep(delay)

    def _get(self, folder_id):
        return self._call("GET", f"{DRIVE_FILES}/{quote(folder_id, safe='')}", params={"fields": META})

    def _list(self, parent, query, page=None, size=100):
        return self._call(
            "GET",
            DRIVE_FILES,
            params={
                "q": f"{literal(parent)} in parents and trashed = false and ({query})",
                "fields": f"nextPageToken,files({META})",
                "pageSize": size,
                **({"pageToken": page} if page else {}),
            },
        )

    def folders(self, parent, page=None):
        if parent != "root":
            self._folder(self._get(parent))
        response = self._list(parent, f"mimeType = {literal(FOLDER)}", page)
        return {
            "items": [
                {
                    "id": item["id"],
                    "name": item["name"],
                    "writable": item.get("capabilities", {}).get("canAddChildren", False),
                }
                for item in response.get("files", [])
            ],
            "next_page": response.get("nextPageToken"),
        }

    @staticmethod
    def _folder(item, write=False):
        caps = item.get("capabilities", {})
        if item.get("mimeType") != FOLDER or item.get("trashed") or not caps.get("canListChildren"):
            raise Problem("drive_not_folder", "The selected item is not a readable Drive folder.", 422)
        if write and not caps.get("canAddChildren"):
            raise Problem("drive_read_only", "The selected folder does not allow writes.", 422)
        return item

    def _match(self, parent, name, folder):
        query = f"name = {literal(name)} and mimeType {'=' if folder else '!='} {literal(FOLDER)}"
        result = []
        page = None
        for _ in range(MAX_LIST_PAGES):
            data = self._list(parent, query, page)
            result.extend(data.get("files", []))
            page = data.get("nextPageToken")
            if len(result) > 1 or not page:
                break
        if len(result) > 1 or page:
            raise Problem(
                "drive_ambiguous",
                f"Multiple or unresolved Drive items named {name!r}; select a folder ID.",
                422,
            )
        return result[0] if result else None

    def _child(self, parent, name, folder):
        item = self._match(parent, name, folder)
        if not item:
            raise Problem("drive_missing_child", f"Drive item {name!r} was not found.", 422)
        if not folder:
            if item.get("mimeType", "").startswith("application/vnd.google-apps."):
                raise Problem(
                    "drive_not_binary",
                    f"{name!r} must be a regular binary file, not a shortcut or native document.",
                    422,
                )
            if item.get("capabilities", {}).get("canDownload") is False:
                raise Problem("drive_download_denied", f"Download is disabled for {name!r}.", 422)
        return item

    def resolve(self, binding, write=False):
        item = self._folder(self._get(binding.folder_id))
        for name in binding.relative.split("/") if binding.relative else ():
            item = self._folder(self._child(item["id"], name, True))
        return self._folder(item, write)

    def check(self, config, verify_files=True):
        # Each preflight owns its connection pool; concurrent checks and writes do not share a Session.
        with requests.Session() as session:
            adapter = HTTPAdapter(pool_connections=16, pool_maxsize=16)
            session.mount("https://", adapter)
            context = _PREFLIGHT_HTTP.set(session)
            try:
                return self._check_mappings(config, session=session, verify_files=verify_files)
            finally:
                _PREFLIGHT_HTTP.reset(context)

    def _check_mappings(self, config, session=None, verify_files=True):
        errors, resolved = {}, {}
        if "logs" not in config.folders:
            errors["logs"] = "A writable archive folder is required."
        if "bundle" in config.folders and not (config.bundle_sha256 and config.requirements_sha256):
            errors["bundle"] = (
                "Set both independently verified digests: bundle_sha256 and requirements_sha256."
            )
        # Deduplicate shared root/intermediate Drive lookups across categories sharing one root.
        memo = {}
        inflight = {}
        memo_lock = threading.Lock()

        def cached_call(key, fn):
            with memo_lock:
                if key in memo:
                    ok, val = memo[key]
                    if ok:
                        return val
                    raise val
                event = inflight.get(key)
                if event is None:
                    event = threading.Event()
                    inflight[key] = event
                    owner = True
                else:
                    owner = False
            if not owner:
                event.wait()
                with memo_lock:
                    ok, val = memo[key]
                if ok:
                    return val
                raise val
            try:
                val = fn()
            except Exception as exc:
                with memo_lock:
                    memo[key] = (False, exc)
                    inflight.pop(key, None)
                    event.set()
                raise
            with memo_lock:
                memo[key] = (True, val)
                inflight.pop(key, None)
                event.set()
            return val

        def cached_get(folder_id):
            return cached_call(("get", folder_id), lambda: self._get(folder_id))

        def cached_child(parent_id, name, is_folder):
            return cached_call(
                ("child", parent_id, name, is_folder),
                lambda: self._child(parent_id, name, is_folder),
            )

        def check_one(kind, bind):
            token = _PREFLIGHT_HTTP.set(session) if session is not None else None
            try:
                item = self._folder(cached_get(bind.folder_id))
                for name in bind.relative.split("/") if bind.relative else ():
                    item = self._folder(cached_child(item["id"], name, True))
                item = self._folder(item, kind in WRITES or kind == "workflows")
                if verify_files:
                    if kind == "bundle":
                        archive = cached_child(item["id"], BUNDLE, False)
                        requirements = cached_child(item["id"], REQUIREMENTS, False)
                        for file, expected in (
                            (archive, config.bundle_sha256),
                            (requirements, config.requirements_sha256),
                        ):
                            if file.get("sha256Checksum") and file["sha256Checksum"] != expected:
                                raise Problem(
                                    "bundle_digest",
                                    f"Drive SHA-256 mismatch for {file['name']}.",
                                    422,
                                )
                    for filename in config.required_models.get(kind, []):
                        parent = item["id"]
                        names = filename.split("/")
                        for folder in names[:-1]:
                            parent = self._folder(cached_child(parent, folder, True))["id"]
                        cached_child(parent, names[-1], False)
                return kind, {
                    "id": item["id"],
                    "name": item["name"],
                    "writable": item.get("capabilities", {}).get("canAddChildren", False),
                }, None
            except Problem as e:
                if e.status in (401, 502):
                    raise
                return kind, None, str(e)
            finally:
                if token is not None:
                    _PREFLIGHT_HTTP.reset(token)

        pending = [(k, b) for k, b in config.folders.items() if k not in errors]
        if len(pending) <= 1:
            results = [check_one(k, b) for k, b in pending]
        else:
            with ThreadPoolExecutor(max_workers=min(6, len(pending))) as executor:
                futures = [executor.submit(check_one, k, b) for k, b in pending]
                results = [f.result() for f in futures]
        for kind, folder_info, err in results:
            if err is not None:
                errors[kind] = err
            elif folder_info is not None:
                resolved[kind] = folder_info
        if verify_files:
            for kind in config.required_models.keys() - config.folders.keys():
                errors[kind] = "Required model files have no folder mapping."
        return {"ok": not errors, "folders": resolved, "errors": errors}

    def archive(self, folder, row):
        # This reads/writes small metadata only; model bytes never go through the controller.
        date, hour = row["at"][:10], row["at"][11:13]
        for name in (date, hour, row["session_id"] or "general"):
            directory = self._match(folder, name, True)
            if not directory:
                directory = self._call(
                    "POST",
                    DRIVE_FILES,
                    params={"fields": "id"},
                    json={
                        "name": name,
                        "mimeType": FOLDER,
                        "parents": [folder],
                    },
                )
            folder = directory["id"]
        filename = f"{row['event']}-{row['archive_id']}.json"
        if self._match(folder, filename, False):
            return
        boundary = f"xicolab_{row['archive_id']}"
        body = b"".join(
            (
                f"--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".encode(),
                json.dumps({"name": filename, "parents": [folder]}).encode(),
                f"\r\n--{boundary}\r\nContent-Type: application/json\r\n\r\n".encode(),
                json.dumps(row, ensure_ascii=False).encode(),
                f"\r\n--{boundary}--\r\n".encode(),
            )
        )
        self._call(
            "POST",
            "https://www.googleapis.com/upload/drive/v3/files",
            params={"uploadType": "multipart"},
            headers={"Content-Type": f"multipart/related; boundary={boundary}"},
            data=body,
        )

    def ensure_folder_path(self, root_folder_id: str, relative: str) -> dict:
        """Resolve or create nested folders under root_folder_id."""
        item = self._folder(self._get(root_folder_id))
        for name in (relative.split("/") if relative else ()):
            existing = self._match(item["id"], name, True)
            if existing:
                item = self._folder(existing)
            else:
                self._folder(item, write=True)
                created = self._call(
                    "POST",
                    DRIVE_FILES,
                    params={"fields": META},
                    json={"name": name, "mimeType": FOLDER, "parents": [item["id"]]},
                )
                item = self._folder(created)
        return {
            "id": item["id"],
            "name": item["name"],
            "writable": item.get("capabilities", {}).get("canAddChildren", False),
        }

    def list_file_names(self, folder_id: str) -> set[str]:
        """List non-trashed binary file names inside a Drive folder."""
        names: set[str] = set()
        query = f"mimeType != {literal(FOLDER)}"
        page = None
        for _ in range(MAX_LIST_PAGES):
            data = self._list(folder_id, query, page)
            for item in data.get("files", []):
                if item.get("name"):
                    names.add(item["name"])
            page = data.get("nextPageToken")
            if not page:
                break
        return names

    def upload_file(
        self,
        folder_id: str,
        filename: str,
        content: bytes,
        content_type: str = "application/json",
        overwrite: bool = True,
    ) -> dict:
        """Upload or update a small binary/JSON asset directly into a Drive folder."""
        existing = self._match(folder_id, filename, False)
        if existing:
            if not overwrite:
                return {"id": existing["id"], "name": filename, "updated": False}
            updated = self._call(
                "PATCH",
                f"https://www.googleapis.com/upload/drive/v3/files/{quote(existing['id'], safe='')}",
                params={"uploadType": "media", "fields": "id,name"},
                headers={"Content-Type": content_type},
                data=content,
            )
            return {"id": updated["id"], "name": updated.get("name", filename), "updated": True}
        boundary = f"xicolab_upload_{hashlib.sha256(filename.encode()).hexdigest()[:16]}"
        body = b"".join(
            (
                f"--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".encode(),
                json.dumps({"name": filename, "parents": [folder_id]}, ensure_ascii=False).encode(),
                f"\r\n--{boundary}\r\nContent-Type: {content_type}\r\n\r\n".encode(),
                content,
                f"\r\n--{boundary}--\r\n".encode(),
            )
        )
        created = self._call(
            "POST",
            "https://www.googleapis.com/upload/drive/v3/files",
            params={"uploadType": "multipart", "fields": "id,name"},
            headers={"Content-Type": f"multipart/related; boundary={boundary}"},
            data=body,
        )
        return {"id": created["id"], "name": created.get("name", filename), "updated": True}

    def trash_child_folder(self, parent_folder_id: str, name: str) -> bool:
        """Move a direct child folder to trash if present."""
        existing = self._match(parent_folder_id, name, True)
        if not existing:
            return False
        self._call(
            "PATCH",
            f"{DRIVE_FILES}/{quote(existing['id'], safe='')}",
            params={"fields": "id"},
            json={"trashed": True},
        )
        return True
