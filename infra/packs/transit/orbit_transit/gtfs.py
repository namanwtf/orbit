"""Reading GTFS feeds from a directory, a .zip file or an http(s) URL."""

from __future__ import annotations

import csv
import io
import os
import shutil
import tempfile
import urllib.request
import zipfile
from dataclasses import dataclass, field
from datetime import date, timedelta
from pathlib import Path
from typing import Iterator

USER_AGENT = "orbit-transit-pack-builder/1"


class GtfsError(ValueError):
    pass


def download(url: str, cache_dir: Path) -> Path:
    """Fetch `url` into `cache_dir` (reused if present) and return the path."""
    cache_dir.mkdir(parents=True, exist_ok=True)
    safe = "".join(c if c.isalnum() or c in "-_." else "_" for c in url.split("://", 1)[-1])[-150:]
    target = cache_dir / (safe if safe.endswith(".zip") else safe + ".zip")
    if target.exists() and target.stat().st_size > 0:
        return target
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    fd, tmp = tempfile.mkstemp(dir=cache_dir, suffix=".part")
    try:
        with os.fdopen(fd, "wb") as out, urllib.request.urlopen(req, timeout=120) as resp:
            shutil.copyfileobj(resp, out, 1 << 20)
        os.replace(tmp, target)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)
    return target


class Feed:
    """A GTFS feed; tables are streamed as dicts with stripped keys/values."""

    def __init__(self, source: str | Path, cache_dir: Path | None = None) -> None:
        src = str(source)
        if src.startswith(("http://", "https://")):
            path = download(src, cache_dir or Path(tempfile.gettempdir()) / "orbit-gtfs-cache")
        else:
            path = Path(src)
        if not path.exists():
            raise GtfsError(f"{src}: not found")
        self.path = path
        self._zip = zipfile.ZipFile(path) if path.is_file() else None
        self._names = self._index_names()

    def _index_names(self) -> dict[str, str]:
        # Some feeds nest files in a folder inside the zip; index by basename.
        names: dict[str, str] = {}
        if self._zip is not None:
            for n in self._zip.namelist():
                base = n.rsplit("/", 1)[-1].lower()
                if base.endswith(".txt") and base not in names:
                    names[base] = n
        else:
            for p in self.path.iterdir():
                if p.suffix.lower() == ".txt":
                    names[p.name.lower()] = str(p)
        return names

    def has(self, name: str) -> bool:
        return name in self._names

    def rows(self, name: str) -> Iterator[dict[str, str]]:
        real = self._names.get(name)
        if real is None:
            return
        if self._zip is not None:
            raw = self._zip.open(real)
            text = io.TextIOWrapper(raw, encoding="utf-8-sig", errors="replace", newline="")
        else:
            text = open(real, encoding="utf-8-sig", errors="replace", newline="")
        with text:
            reader = csv.reader(text)
            try:
                header = [h.strip().lower() for h in next(reader)]
            except StopIteration:
                return
            width = len(header)
            for row in reader:
                if not row or (len(row) == 1 and not row[0].strip()):
                    continue
                if len(row) < width:
                    row = row + [""] * (width - len(row))
                yield {header[i]: row[i].strip() for i in range(width)}

    def close(self) -> None:
        if self._zip is not None:
            self._zip.close()


def parse_time(value: str) -> int | None:
    """GTFS time "H:MM:SS" (hours may exceed 24) -> seconds after service-day start."""
    value = value.strip()
    if not value:
        return None
    parts = value.split(":")
    if len(parts) != 3:
        raise GtfsError(f"bad time {value!r}")
    h, m, s = (int(p) for p in parts)
    return h * 3600 + m * 60 + s


def parse_date(value: str) -> date:
    value = value.strip()
    return date(int(value[0:4]), int(value[4:6]), int(value[6:8]))


def parse_color(value: str) -> int | None:
    v = value.strip().lstrip("#")
    if len(v) != 6:
        return None
    try:
        return int(v, 16)
    except ValueError:
        return None


@dataclass
class ServiceCalendar:
    """Active dates per service_id, from calendar.txt and calendar_dates.txt."""

    dates: dict[str, set[date]] = field(default_factory=dict)

    @classmethod
    def read(cls, feed: Feed) -> "ServiceCalendar":
        out: dict[str, set[date]] = {}
        days = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
        for r in feed.rows("calendar.txt"):
            sid = r.get("service_id", "")
            if not sid or not r.get("start_date") or not r.get("end_date"):
                continue
            mask = [r.get(d, "0") == "1" for d in days]
            start, end = parse_date(r["start_date"]), parse_date(r["end_date"])
            if (end - start).days > 3660:  # guard against "20991231" style placeholders
                end = start + timedelta(days=3660)
            active = out.setdefault(sid, set())
            d = start
            while d <= end:
                if mask[d.weekday()]:
                    active.add(d)
                d += timedelta(days=1)
        for r in feed.rows("calendar_dates.txt"):
            sid = r.get("service_id", "")
            if not sid or not r.get("date"):
                continue
            d = parse_date(r["date"])
            active = out.setdefault(sid, set())
            if r.get("exception_type") == "1":
                active.add(d)
            elif r.get("exception_type") == "2":
                active.discard(d)
        return cls(out)
