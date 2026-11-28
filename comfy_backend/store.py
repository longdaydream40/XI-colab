import json
import os
import tempfile
import threading
from datetime import datetime, timezone
from pathlib import Path

from . import schema


def stamp():
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


class Store:
    def __init__(self, directory: Path):
        self.path = directory.expanduser().resolve()
        self.path.mkdir(mode=0o700, parents=True, exist_ok=True)
        if os.name != "nt":
            if self.path.stat().st_uid != os.getuid() or self.path.stat().st_mode & 0o077:
                raise ValueError("state directory must be owned by this user and mode 0700")
        self.lock = threading.RLock()

    def get(self, name, default=None):
        with self.lock:
            p = self.path / name
            if p.exists():
                return json.loads(p.read_text(encoding="utf-8"))
            return default

    def put(self, name, value):
        with self.lock:
            with tempfile.NamedTemporaryFile(
                mode="w", encoding="utf-8", dir=self.path, delete=False
            ) as f:
                tmp = Path(f.name)
                try:
                    json.dump(value, f, ensure_ascii=False, separators=(",", ":"))
                    f.flush()
                    os.fsync(f.fileno())
                    os.replace(tmp, self.path / name)
                finally:
                    tmp.unlink(missing_ok=True)

    def remove(self, name):
        with self.lock:
            (self.path / name).unlink(missing_ok=True)

    def event(self, session_id, event, **details):
        row = {"at": stamp(), "session_id": session_id, "event": event, **details}
        with self.lock:
            file = self.path / "events.jsonl"
            with os.fdopen(
                os.open(file, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600), "a", encoding="utf-8"
            ) as f:
                f.write(json.dumps(row, ensure_ascii=False) + "\n")
        return row

    def events(self, limit):
        from collections import deque

        with self.lock:
            try:
                with (self.path / "events.jsonl").open(encoding="utf-8") as f:
                    return [json.loads(line) for line in deque(f, maxlen=limit)]
            except FileNotFoundError:
                return []

    def mappings(self):
        return schema.Mappings.model_validate(self.get("mappings.json", {"folders": {}}))
