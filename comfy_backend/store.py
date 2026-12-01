import json
import os
import tempfile
import threading
from collections import deque
from datetime import datetime, timezone
from pathlib import Path

from . import schema

EVENTS_MAX_BYTES = 5 * 1024 * 1024
EVENTS_RETAIN_LINES = 1000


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
            tmp = None
            try:
                with tempfile.NamedTemporaryFile(
                    mode="w", encoding="utf-8", dir=self.path, delete=False
                ) as f:
                    tmp = Path(f.name)
                    json.dump(value, f, ensure_ascii=False, separators=(",", ":"))
                    f.flush()
                    os.fsync(f.fileno())
                os.replace(tmp, self.path / name)
            finally:
                if tmp is not None:
                    tmp.unlink(missing_ok=True)

    def remove(self, name):
        with self.lock:
            (self.path / name).unlink(missing_ok=True)

    def _rotate_events(self, file: Path):
        with file.open("r", encoding="utf-8", errors="replace") as src:
            tail = list(deque(src, maxlen=EVENTS_RETAIN_LINES))
        max_bytes = max(1, EVENTS_MAX_BYTES // 2)
        kept = []
        total = 0
        for line in reversed(tail):
            raw_line = line if line.endswith("\n") else line + "\n"
            line_bytes = len(raw_line.encode("utf-8"))
            if kept and total + line_bytes > max_bytes:
                break
            kept.append(raw_line)
            total += line_bytes
        kept.reverse()
        tmp = None
        try:
            with tempfile.NamedTemporaryFile(
                mode="w", encoding="utf-8", dir=self.path, delete=False
            ) as dst:
                tmp = Path(dst.name)
                for line in kept:
                    dst.write(line)
                dst.flush()
                os.fsync(dst.fileno())
            os.replace(tmp, file)
        finally:
            if tmp is not None:
                tmp.unlink(missing_ok=True)

    def event(self, session_id, event, **details):
        row = {"at": stamp(), "session_id": session_id, "event": event, **details}
        with self.lock:
            file = self.path / "events.jsonl"
            with os.fdopen(
                os.open(file, os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600), "a", encoding="utf-8"
            ) as f:
                f.write(json.dumps(row, ensure_ascii=False) + "\n")
            if file.stat().st_size > EVENTS_MAX_BYTES:
                self._rotate_events(file)
        return row

    def events(self, limit):
        if limit <= 0:
            return []
        with self.lock:
            try:
                with (self.path / "events.jsonl").open(encoding="utf-8", errors="replace") as f:
                    lines = f.readlines()
            except FileNotFoundError:
                return []
            out = []
            for line in reversed(lines):
                text = line.strip()
                if not text:
                    continue
                try:
                    row = json.loads(text)
                except json.JSONDecodeError:
                    continue
                if isinstance(row, dict):
                    out.append(row)
                    if len(out) >= limit:
                        break
            out.reverse()
            return out

    def mappings(self):
        return schema.Mappings.model_validate(self.get("mappings.json", {"folders": {}}))
