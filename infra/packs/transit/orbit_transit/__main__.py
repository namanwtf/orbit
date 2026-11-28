"""Command line: build / inspect transit packs, list feeds from a region file.

    python -m orbit_transit build -o amsterdam-transit.bin --region amsterdam \\
        --region-env ../../regions/amsterdam.env --feed-list nl.json
    python -m orbit_transit build -o mini.bin fixtures/gtfs-mini
    python -m orbit_transit region amsterdam -o out/amsterdam-transit.bin
    python -m orbit_transit info amsterdam-transit.bin
    python -m orbit_transit feeds nl.json

Exit status of build/region:
  0  pack written (some feeds may have failed; the summary line says so)
  2  usage or configuration error: no sources, region not in regions.json,
     missing infra/regions/<id>.env
  3  no pack written: every feed loaded, but none has scheduled service inside
     the region. Expected for a region the open data does not cover yet.
  4  no pack written because feeds or feed lists could not be loaded.
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import urllib.request
from datetime import date, datetime, timezone
from pathlib import Path

from . import feeds as feedlist
from .builder import BuildOptions, PackBuilder
from .gtfs import USER_AGENT, GtfsError
from .reader import read_pack

EXIT_NO_SERVICE = 3  # see the module docstring
EXIT_SOURCES_FAILED = 4


def _bbox(text: str) -> tuple[float, float, float, float]:
    parts = [float(x) for x in text.split(",")]
    if len(parts) != 4 or parts[0] >= parts[2] or parts[1] >= parts[3]:
        raise argparse.ArgumentTypeError("bbox must be w,s,e,n")
    return parts[0], parts[1], parts[2], parts[3]


def read_region_env(path: Path) -> dict[str, str]:
    """KEY="value" lines of infra/regions/<id>.env (no shell evaluation)."""
    out = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        m = re.match(r'^\s*([A-Z_][A-Z0-9_]*)=(?:"([^"]*)"|(\S*))', line)
        if m:
            out[m.group(1)] = m.group(2) if m.group(2) is not None else m.group(3)
    return out


def _slug(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-") or "feed"


def _tag(text: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]+", "-", text).strip("-") or "feed"


def cmd_build(a: argparse.Namespace) -> int:
    region, name, bbox = a.region, a.name, a.bbox
    if a.region_env:
        env = read_region_env(Path(a.region_env))
        region = region or Path(a.region_env).stem
        name = name or env.get("REGION_NAME", "")
        if bbox is None and env.get("BBOX"):
            bbox = _bbox(env["BBOX"])
    built_at = None
    if a.built_at:
        built_at = datetime.fromisoformat(a.built_at.replace("Z", "+00:00")).astimezone(timezone.utc)
    opt = BuildOptions(
        region=region or "",
        name=name or "",
        bbox=bbox,
        start=date.fromisoformat(a.start) if a.start else None,
        max_days=a.days,
        transfer_radius_m=a.transfer_radius,
        built_at=built_at,
        include_trip_ids=not a.no_trip_ids,
        cache_dir=Path(a.cache) if a.cache else None,
        log=(lambda m: print(m, file=sys.stderr)) if a.verbose else (lambda _m: None),
    )
    b = PackBuilder(opt)
    used = set()
    # (url or path, feed id, attribution label, licence)
    jobs: list[tuple[str, str, str, str]] = [(s, _slug(Path(s.split("?", 1)[0]).stem), "", "") for s in a.sources]
    for fl in a.feed_list or []:
        mdb = feedlist.load_mdb_catalog(Path(a.mdb_catalog)) if a.mdb_catalog else None
        atlas = feedlist.load_atlas(Path(a.atlas_dir)) if a.atlas_dir else None
        for src in feedlist.parse_region_file(Path(fl), mdb, atlas):
            if src.url and any(j[0] == src.url for j in jobs):
                continue
            if src.url:
                # Same tag Transitous/MOTIS uses ("nl-OpenOV"), so ids line up with live data.
                jobs.append((src.url, _tag(f"{Path(fl).stem}-{src.name}"), src.name, src.license))
            else:
                print(f"feed list {fl}: {src.name}: {src.note}", file=sys.stderr)
    if not jobs:
        print("no GTFS sources given", file=sys.stderr)
        return 2
    failures = 0
    for src, fid, label, lic in jobs:
        base, n = fid, 2
        while fid in used:
            fid, n = f"{base}-{n}", n + 1
        used.add(fid)
        try:
            b.add_feed(src, fid, license=lic, attribution=label)
        except Exception as e:  # one broken feed must not sink a region build
            failures += 1
            print(f"feed {src}: {e}", file=sys.stderr)
            if a.strict:
                raise
    try:
        data = b.build()
    except GtfsError as e:
        if failures:
            print(f"no pack written: {e}; {failures} of {len(jobs)} feed(s) failed to load", file=sys.stderr)
            return EXIT_SOURCES_FAILED
        print(f"no pack written: {e}", file=sys.stderr)
        return EXIT_NO_SERVICE
    out = Path(a.output)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(data)
    s = b.stats
    print(
        f"{out}: {len(data)} bytes, {s['stops']} stops, {s['routes']} routes, {s['patterns']} patterns, "
        f"{s['trips']} trips, {s['services']} service calendars, {s['transfers']} transfers"
        + (f", {failures} feed(s) failed" if failures else "")
    )
    return 0


TRANSITOUS_FEEDS = "https://raw.githubusercontent.com/public-transport/transitous/main/feeds/"
HERE = Path(__file__).resolve().parent.parent


def cmd_region(a: argparse.Namespace) -> int:
    """Build the pack of a region listed in regions.json from its Transitous feed files."""
    regions = json.loads(Path(a.regions_json).read_text(encoding="utf-8"))
    if a.region not in regions:
        print(f"{a.region}: not in {a.regions_json}", file=sys.stderr)
        return 2
    env = Path(a.regions_dir) / f"{a.region}.env"
    if not env.exists():
        print(f"{env}: missing region profile (add infra/regions/{a.region}.env with REGION_NAME and BBOX)", file=sys.stderr)
        return 2
    cache = Path(a.cache)
    cache.mkdir(parents=True, exist_ok=True)
    lists = []
    wanted = regions[a.region].get("transitous", [])
    if not wanted:
        print(f"{a.region}: no feed lists configured in {a.regions_json}", file=sys.stderr)
        return EXIT_NO_SERVICE
    for name in wanted:
        local = cache / f"{name}.json"
        if a.feeds_dir:
            local = Path(a.feeds_dir) / f"{name}.json"
        elif not local.exists():
            req = urllib.request.Request(a.feeds_url + f"{name}.json", headers={"User-Agent": USER_AGENT})
            try:
                with urllib.request.urlopen(req, timeout=60) as resp:
                    local.write_bytes(resp.read())
            except OSError as e:
                print(f"feed list {name}: {e}", file=sys.stderr)
                continue
        if local.exists():
            lists.append(str(local))
    if not lists:
        print(f"{a.region}: no feed lists available", file=sys.stderr)
        return EXIT_SOURCES_FAILED
    argv = ["build", "-o", a.output, "--region-env", str(env), "--cache", str(cache / "gtfs"), "--days", str(a.days)]
    for fl in lists:
        argv += ["--feed-list", fl]
    if a.verbose:
        argv.append("-v")
    return main(argv)


def cmd_info(a: argparse.Namespace) -> int:
    p = read_pack(Path(a.pack).read_bytes())
    for k, v in p.meta.items():
        print(f"{k}: {v}")
    n_trips = sum(len(x.trips) for x in p.patterns)
    n_profiles = sum(len(x.profiles) for x in p.patterns)
    n_st = sum(len(x.trips) * len(x.stops) for x in p.patterns)
    print(
        f"stops: {len(p.stops)}\nroutes: {len(p.routes)}\npatterns: {len(p.patterns)}\ntrips: {n_trips}\n"
        f"time profiles: {n_profiles}\nstop times: {n_st}\nservices: {len(p.services)} over {p.num_days} days\n"
        f"transfers: {sum(len(t) for t in p.transfers)}\nstrings: {len(p.strings)}"
    )
    return 0


def cmd_feeds(a: argparse.Namespace) -> int:
    mdb = feedlist.load_mdb_catalog(Path(a.mdb_catalog)) if a.mdb_catalog else None
    atlas = feedlist.load_atlas(Path(a.atlas_dir)) if a.atlas_dir else None
    seen: set[str] = set()
    for fl in a.files:
        for s in feedlist.parse_region_file(Path(fl), mdb, atlas):
            if s.url in seen:
                continue
            if s.url:
                seen.add(s.url)
                print(s.url if a.urls_only else f"{s.url}\t{s.name}\t{s.license}")
            elif not a.urls_only:
                print(f"-\t{s.name}\t{s.note}", file=sys.stderr)
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="orbit_transit", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    b = sub.add_parser("build", help="build a transit pack from GTFS feeds")
    b.add_argument("sources", nargs="*", help="GTFS .zip files, directories or http(s) URLs")
    b.add_argument("-o", "--output", required=True)
    b.add_argument("--region", default="", help="region id, e.g. amsterdam")
    b.add_argument("--name", default="", help="display name")
    b.add_argument("--region-env", help="infra/regions/<id>.env: takes region id, name and BBOX from it")
    b.add_argument("--bbox", type=_bbox, help="keep stops inside w,s,e,n")
    b.add_argument("--feed-list", action="append", help="Transitous region file (feeds/<region>.json)")
    b.add_argument("--mdb-catalog", help="Mobility Database catalogue CSV for mdb-id lookups")
    b.add_argument("--atlas-dir", help="transitland-atlas checkout for transitland-atlas-id lookups")
    b.add_argument("--start", help="first service day YYYY-MM-DD (default: earliest, not before yesterday)")
    b.add_argument("--days", type=int, default=400, help="service days to keep (default 400)")
    b.add_argument("--transfer-radius", type=float, default=300.0, help="walking transfers between stops within this many metres")
    b.add_argument("--built-at", help="build timestamp to record (default: SOURCE_DATE_EPOCH or now)")
    b.add_argument("--no-trip-ids", action="store_true", help="omit GTFS trip ids (smaller pack, no realtime matching)")
    b.add_argument("--cache", help="download cache directory")
    b.add_argument("--strict", action="store_true", help="fail on the first broken feed")
    b.add_argument("-v", "--verbose", action="store_true")
    b.set_defaults(func=cmd_build)

    g = sub.add_parser("region", help="build a region's pack from regions.json and Transitous feed lists")
    g.add_argument("region", help="region id, e.g. amsterdam")
    g.add_argument("-o", "--output", required=True)
    g.add_argument("--regions-json", default=str(HERE / "regions.json"))
    g.add_argument("--regions-dir", default=str(HERE.parent.parent / "regions"), help="directory of <id>.env profiles")
    g.add_argument("--feeds-dir", help="local transitous/feeds checkout instead of downloading")
    g.add_argument("--feeds-url", default=TRANSITOUS_FEEDS)
    g.add_argument("--cache", default=".cache")
    g.add_argument("--days", type=int, default=400)
    g.add_argument("-v", "--verbose", action="store_true")
    g.set_defaults(func=cmd_region)

    i = sub.add_parser("info", help="print a pack's metadata and counts")
    i.add_argument("pack")
    i.set_defaults(func=cmd_info)

    f = sub.add_parser("feeds", help="list static GTFS URLs from Transitous region files")
    f.add_argument("files", nargs="+")
    f.add_argument("--mdb-catalog")
    f.add_argument("--atlas-dir")
    f.add_argument("--urls-only", action="store_true")
    f.set_defaults(func=cmd_feeds)

    a = ap.parse_args(argv)
    return a.func(a)


if __name__ == "__main__":
    sys.exit(main())
