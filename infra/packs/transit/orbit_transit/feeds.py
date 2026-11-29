"""Feed lists in the Transitous region-file format -> static GTFS download URLs.

Transitous (https://transitous.org) keeps one JSON file per region
(`feeds/<region>.json`) with a `sources` array. Each source has a `type`:

  "http"               direct URL in `url` (optionally `url-override`)
  "mobility-database"  `mdb-id` in the Mobility Database catalogue
  "transitland-atlas"  `transitland-atlas-id` in the Transitland Atlas (DMFR)
  "url"                used for realtime (`spec: gtfs-rt`) feeds; skipped here

Only static GTFS sources are returned; realtime and disabled sources are
skipped and reported. Mobility Database ids resolve to the catalogue's stable
"latest" URL (or a local copy of the catalogue CSV); Transitland ids resolve
through a local checkout of transitland-atlas, since the atlas has no stable
download URL of its own.
"""

from __future__ import annotations

import csv
import json
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Iterable

MDB_LATEST = "https://files.mobilitydatabase.org/{id}/latest.zip"
STATIC_SPECS = {"", "gtfs", "gtfs-static"}


@dataclass(frozen=True)
class FeedSource:
    name: str
    url: str | None
    kind: str
    license: str = ""
    note: str = ""  # why url is None, if it is

    @property
    def resolved(self) -> bool:
        return self.url is not None


def _license(src: dict[str, Any]) -> str:
    lic = src.get("license")
    if isinstance(lic, dict):
        return str(lic.get("spdx-identifier") or lic.get("url") or "")
    return str(lic or "")


def _mdb_id(value: Any) -> str:
    v = str(value).strip()
    if v.isdigit():
        return f"mdb-{v}"
    return v


def load_mdb_catalog(path: Path) -> dict[str, str]:
    """Mobility Database catalogue CSV (feeds_v2.csv) -> {id: url}."""
    out: dict[str, str] = {}
    with open(path, encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            fid = _mdb_id(row.get("id", ""))
            url = row.get("urls.latest") or row.get("urls.direct_download") or ""
            if fid and url:
                out[fid] = url
    return out


def load_atlas(atlas_dir: Path) -> dict[str, str]:
    """transitland-atlas checkout -> {onestop feed id: static GTFS URL}."""
    out: dict[str, str] = {}
    for p in sorted(atlas_dir.rglob("*.dmfr.json")):
        try:
            doc = json.loads(p.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
        for feed in doc.get("feeds", []):
            if feed.get("spec", "gtfs") != "gtfs":
                continue
            urls = feed.get("urls") or {}
            url = urls.get("static_current") if isinstance(urls, dict) else None
            if feed.get("id") and url:
                out[feed["id"]] = url
    return out


def parse_region_file(
    doc: dict[str, Any] | str | Path,
    mdb_catalog: dict[str, str] | None = None,
    atlas: dict[str, str] | None = None,
) -> list[FeedSource]:
    if isinstance(doc, (str, Path)):
        doc = json.loads(Path(doc).read_text(encoding="utf-8"))
    out: list[FeedSource] = []
    for src in doc.get("sources", []):
        if not isinstance(src, dict):
            continue
        name = str(src.get("name", ""))
        kind = str(src.get("type", ""))
        lic = _license(src)
        spec = str(src.get("spec", "")).lower()
        if spec not in STATIC_SPECS:
            out.append(FeedSource(name, None, kind, lic, f"skipped: {spec} feed"))
            continue
        if src.get("skip") or src.get("enabled") is False:
            out.append(FeedSource(name, None, kind, lic, "skipped: disabled in feed list"))
            continue
        override = src.get("url-override")
        if override:
            out.append(FeedSource(name, str(override), kind, lic))
        elif kind in ("http", "url"):
            url = src.get("url")
            out.append(FeedSource(name, str(url) if url else None, kind, lic, "" if url else "no url"))
        elif kind == "mobility-database":
            fid = _mdb_id(src.get("mdb-id", ""))
            url = (mdb_catalog or {}).get(fid) or MDB_LATEST.format(id=fid)
            out.append(FeedSource(name, url, kind, lic))
        elif kind == "transitland-atlas":
            fid = str(src.get("transitland-atlas-id", ""))
            url = (atlas or {}).get(fid)
            out.append(FeedSource(name, url, kind, lic, "" if url else f"needs --atlas-dir to resolve {fid}"))
        else:
            out.append(FeedSource(name, None, kind, lic, f"unknown source type {kind!r}"))
    return out


def static_urls(sources: Iterable[FeedSource]) -> list[str]:
    seen: set[str] = set()
    urls = []
    for s in sources:
        if s.url and s.url not in seen:
            seen.add(s.url)
            urls.append(s.url)
    return urls
