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

`OPEN_LICENSES` lists the licences a feed may have to go into a pack, and
`open_license` maps a feed's licence text (SPDX id or licence URL) to one of
them, or to "" for an empty, unknown or non-open licence.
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


# Licences under which a feed may go into a transit pack: open licences that allow
# redistribution (with attribution at most; share-alike ones keep their terms).
# SPDX id -> where the licence text is published. A feed whose catalogue entry
# names none of these (or nothing) is left out of the pack and logged; regions.json
# "feed_licenses" can record a licence the catalogue lacks, once its terms are
# checked at the publisher's own page.
OPEN_LICENSES = {
    "CC0-1.0": "https://creativecommons.org/publicdomain/zero/1.0/",
    "PDDL-1.0": "https://opendatacommons.org/licenses/pddl/1-0/",
    "CC-BY-2.0": "https://creativecommons.org/licenses/by/2.0/",
    "CC-BY-2.5": "https://creativecommons.org/licenses/by/2.5/",
    "CC-BY-3.0": "https://creativecommons.org/licenses/by/3.0/",
    "CC-BY-4.0": "https://creativecommons.org/licenses/by/4.0/",
    "CC-BY-SA-2.0": "https://creativecommons.org/licenses/by-sa/2.0/",
    "CC-BY-SA-2.5": "https://creativecommons.org/licenses/by-sa/2.5/",
    "CC-BY-SA-3.0": "https://creativecommons.org/licenses/by-sa/3.0/",
    "CC-BY-SA-4.0": "https://creativecommons.org/licenses/by-sa/4.0/",
    "ODC-By-1.0": "https://opendatacommons.org/licenses/by/1-0/",
    "ODbL-1.0": "https://opendatacommons.org/licenses/odbl/1-0/",
    # Permissive licences some feeds use; they allow copying and redistribution with their notice.
    "MIT": "https://opensource.org/license/mit",
    # Government open data licences.
    "OGL-UK-2.0": "https://www.nationalarchives.gov.uk/doc/open-government-licence/version/2/",
    "OGL-UK-3.0": "https://www.nationalarchives.gov.uk/doc/open-government-licence/version/3/",
    "OGL-Canada-2.0": "https://open.canada.ca/en/open-government-licence-canada",
    "DL-DE-BY-2.0": "https://www.govdata.de/dl-de/by-2-0",
    "DL-DE-ZERO-2.0": "https://www.govdata.de/dl-de/zero-2-0",
    "etalab-2.0": "https://www.etalab.gouv.fr/licence-ouverte-open-licence/",
    "NLOD-1.0": "https://data.norge.no/nlod/en/1.0",
    "NLOD-2.0": "https://data.norge.no/nlod/en/2.0",
}
_SPDX = {k.lower(): k for k in OPEN_LICENSES}
# Licence URLs (as some catalogues give them instead of an SPDX id) -> SPDX id.
_LICENSE_URLS = {
    "creativecommons.org/publicdomain/zero/1.0": "CC0-1.0",
    "opendatacommons.org/licenses/pddl/1-0": "PDDL-1.0",
    "opendatacommons.org/licenses/pddl/1.0": "PDDL-1.0",
    "opendatacommons.org/licenses/by/1-0": "ODC-By-1.0",
    "opendatacommons.org/licenses/by/1.0": "ODC-By-1.0",
    "opendatacommons.org/licenses/odbl/1-0": "ODbL-1.0",
    "opendatacommons.org/licenses/odbl/1.0": "ODbL-1.0",
    "opendatacommons.org/licenses/odbl": "ODbL-1.0",
    "nationalarchives.gov.uk/doc/open-government-licence/version/2": "OGL-UK-2.0",
    "nationalarchives.gov.uk/doc/open-government-licence/version/3": "OGL-UK-3.0",
    "open.canada.ca/en/open-government-licence-canada": "OGL-Canada-2.0",
    "govdata.de/dl-de/by-2-0": "DL-DE-BY-2.0",
    "govdata.de/dl-de/zero-2-0": "DL-DE-ZERO-2.0",
    "etalab.gouv.fr/licence-ouverte-open-licence": "etalab-2.0",
    "data.norge.no/nlod/en/1.0": "NLOD-1.0",
    "data.norge.no/nlod/en/2.0": "NLOD-2.0",
}
for _v in ("2.0", "2.5", "3.0", "4.0"):
    _LICENSE_URLS[f"creativecommons.org/licenses/by/{_v}"] = f"CC-BY-{_v}"
    _LICENSE_URLS[f"creativecommons.org/licenses/by-sa/{_v}"] = f"CC-BY-SA-{_v}"


def open_license(text: str) -> str:
    """The SPDX id of `text` (an SPDX id or a licence URL) when it is on the open-licence
    list, else "" (unknown, not open, or empty)."""
    t = (text or "").strip()
    if not t:
        return ""
    if t.lower() in _SPDX:
        return _SPDX[t.lower()]
    if "://" not in t:
        return ""
    url = t.lower().split("://", 1)[1].split("?", 1)[0].split("#", 1)[0].rstrip("/")
    url = url.removeprefix("www.")
    for suffix in ("/deed.en", "/legalcode", "/deed"):
        url = url.removesuffix(suffix)
    return _LICENSE_URLS.get(url, "")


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
