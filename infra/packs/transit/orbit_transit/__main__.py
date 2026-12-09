"""Command line: build / inspect transit packs, list feeds from a region file.

    python -m orbit_transit build -o amsterdam-transit.bin --region amsterdam \\
        --region-env ../../regions/amsterdam.env --feed-list nl.json
    python -m orbit_transit build -o mini.bin fixtures/gtfs-mini
    python -m orbit_transit region amsterdam -o out/amsterdam-transit.bin \\
        --start yesterday --days 28 --max-bytes 16000000
    python -m orbit_transit region amsterdam -o out/test.bin --gtfs fixtures/gtfs-mini
    python -m orbit_transit info amsterdam-transit.bin
    python -m orbit_transit feeds nl.json

Exit status of build/region:
  0  pack written (some feeds may have failed; the summary line says so)
  2  usage or configuration error: no sources, region not in regions.json,
     missing infra/regions/<id>.env or its TIMEZONE, unknown time zone
  3  no pack written: every feed loaded, but none has scheduled service inside
     the region, or no feed has an open licence (see feeds.OPEN_LICENSES).
     Expected for a region the open data does not cover yet.
  4  no pack written because feeds or feed lists could not be loaded (with
     --require-all-feeds: because any one of them could not be loaded).
  5  no pack written: over --max-bytes even with a one-week window and no
     trip ids.

Licences: feeds from regions.json and Transitous feed lists go into a pack only
when their licence is on the open-licence list (feeds.OPEN_LICENSES); the others
are left out with a log line. Local sources (`build SOURCE`, `region --gtfs`)
take their licence from --license / --gtfs-license.

Time zones: every time in a pack is local to its "timezone" (the region
profile's TIMEZONE, or --timezone); feeds whose agencies use another zone are
converted into it.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tempfile
import urllib.request
from dataclasses import dataclass, replace
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

from . import feeds as feedlist
from .builder import BuildOptions, PackBuilder, default_build_time, load_zone
from .gtfs import USER_AGENT, GtfsError, download
from .reader import read_pack

EXIT_NO_SERVICE = 3  # see the module docstring
EXIT_SOURCES_FAILED = 4
EXIT_TOO_LARGE = 5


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


@dataclass
class Job:
    """One feed to load: its source (alternatives tried in order), id and credits."""

    sources: list[str]
    feed_id: str
    label: str = ""
    license: str = ""
    # A local source named on the command line (not from a feed catalogue): used even
    # without a licence (offline tests), but a pack without one fails the release check.
    local: bool = False


def _options(a: argparse.Namespace) -> BuildOptions:
    region, name, bbox, tz = a.region, a.name, a.bbox, a.timezone
    if a.region_env:
        env = read_region_env(Path(a.region_env))
        region = region or Path(a.region_env).stem
        name = name or env.get("REGION_NAME", "")
        if bbox is None and env.get("BBOX"):
            bbox = _bbox(env["BBOX"])
        tz = tz or env.get("TIMEZONE", "")
    built_at = None
    if a.built_at:
        built_at = datetime.fromisoformat(a.built_at.replace("Z", "+00:00")).astimezone(timezone.utc)
    return BuildOptions(
        region=region or "",
        name=name or "",
        bbox=bbox,
        start=_start(a.start, built_at) if a.start else None,
        max_days=a.days,
        transfer_radius_m=a.transfer_radius,
        built_at=built_at,
        include_trip_ids=not a.no_trip_ids,
        cache_dir=Path(a.cache) if a.cache else None,
        timezone=tz or "",
        log=(lambda m: print(m, file=sys.stderr)) if a.verbose else (lambda _m: None),
    )


def _start(text: str, built_at: datetime | None) -> date:
    """YYYY-MM-DD, or "yesterday" / "today" (UTC, relative to the build time)."""
    now = (built_at or default_build_time()).astimezone(timezone.utc).date()
    if text == "today":
        return now
    if text == "yesterday":
        return now - timedelta(days=1)
    return date.fromisoformat(text)


def _jobs_from_feed_lists(a: argparse.Namespace, jobs: list[Job]) -> None:
    for fl in a.feed_list or []:
        mdb = feedlist.load_mdb_catalog(Path(a.mdb_catalog)) if a.mdb_catalog else None
        atlas = feedlist.load_atlas(Path(a.atlas_dir)) if a.atlas_dir else None
        for src in feedlist.parse_region_file(Path(fl), mdb, atlas):
            if src.url and any(src.url in j.sources for j in jobs):
                continue
            if src.url:
                # Same tag Transitous/MOTIS uses ("nl-OpenOV"), so ids line up with live data.
                tag = _tag(f"{Path(fl).stem}-{src.name}")
                if any(j.feed_id == tag and not j.local for j in jobs):
                    # A regions.json feed with this tag replaces the list's entry (the
                    # publisher's own download, with its licence checked by hand).
                    print(f"feed list {fl}: {src.name}: replaced by the regions.json feed {tag}", file=sys.stderr)
                    continue
                jobs.append(Job([src.url], tag, src.name, src.license))
            else:
                print(f"feed list {fl}: {src.name}: {src.note}", file=sys.stderr)


def cmd_build(a: argparse.Namespace) -> int:
    jobs = [Job([s], _slug(Path(s.split("?", 1)[0]).stem), license=a.license, local=True) for s in a.sources]
    _jobs_from_feed_lists(a, jobs)
    return _build(a, jobs)


def _pick_source(job: Job, cache_dir: Path) -> str:
    """The first of the job's sources that can be fetched (alternatives are mirrors)."""
    if len(job.sources) == 1:
        return job.sources[0]
    errors = []
    for src in job.sources:
        if not src.startswith(("http://", "https://")):
            return src
        try:
            download(src, cache_dir)
            return src
        except OSError as e:
            errors.append(f"{src}: {e}")
    raise GtfsError("no source could be downloaded: " + "; ".join(errors))


def licensed(jobs: list[Job]) -> tuple[list[Job], list[Job]]:
    """(jobs to load, jobs left out): a feed goes into a pack only under an open licence
    (feeds.OPEN_LICENSES), recorded by its SPDX id. Local sources without a licence are
    kept (offline tests); with one, it must be open too."""
    keep, skipped = [], []
    for job in jobs:
        spdx = feedlist.open_license(job.license)
        if spdx:
            keep.append(replace(job, license=spdx))
        elif job.local and not job.license.strip():
            print(f"feed {job.feed_id}: local source without a licence (--license / --gtfs-license); "
                  "the pack cannot be published", file=sys.stderr)
            keep.append(job)
        else:
            why = f"licence {job.license!r} is not" if job.license.strip() else "no licence is"
            print(f"feed {job.feed_id}: left out: {why} on the open-licence list (orbit_transit/feeds.py "
                  "OPEN_LICENSES; regions.json feed_licenses records a licence the catalogue lacks)", file=sys.stderr)
            skipped.append(job)
    return keep, skipped


def _build(a: argparse.Namespace, jobs: list[Job], list_failures: int = 0) -> int:
    if not jobs:
        print("no GTFS sources given", file=sys.stderr)
        return 2
    try:
        opt = _options(a)
        b = PackBuilder(opt)
    except GtfsError as e:
        print(f"time zone: {e}", file=sys.stderr)
        return 2
    jobs, skipped = licensed(jobs)
    if not jobs:
        print(f"no pack written: none of the {len(skipped)} feed(s) has an open licence", file=sys.stderr)
        return EXIT_NO_SERVICE
    cache_dir = opt.cache_dir or Path(tempfile.gettempdir()) / "orbit-gtfs-cache"
    used = set()
    failures = 0
    for job in jobs:
        fid, base, n = job.feed_id, job.feed_id, 2
        while fid in used:
            fid, n = f"{base}-{n}", n + 1
        used.add(fid)
        try:
            src = _pick_source(job, cache_dir)
            b.add_feed(src, fid, license=job.license, attribution=job.label)
        except Exception as e:  # one broken feed must not sink a region build
            failures += 1
            print(f"feed {' | '.join(job.sources)}: {e}", file=sys.stderr)
            if a.strict:
                raise
    failures += list_failures
    if failures and getattr(a, "require_all_feeds", False):
        print(f"no pack written: {failures} feed(s) or feed list(s) could not be loaded (--require-all-feeds)", file=sys.stderr)
        return EXIT_SOURCES_FAILED
    try:
        data = _fit(a, b, b.build())
    except GtfsError as e:
        if failures:
            print(f"no pack written: {e}; {failures} of {len(jobs)} feed(s) failed to load", file=sys.stderr)
            return EXIT_SOURCES_FAILED
        print(f"no pack written: {e}", file=sys.stderr)
        return EXIT_NO_SERVICE
    if data is None:
        return EXIT_TOO_LARGE
    out = Path(a.output)
    out.parent.mkdir(parents=True, exist_ok=True)
    tmp = out.with_name(out.name + ".part")
    tmp.write_bytes(data)
    os.replace(tmp, out)
    s = b.stats
    print(
        f"{out}: {len(data)} bytes, {s['days']} days from {b.first_day}, {s['stops']} stops, {s['routes']} routes, "
        f"{s['patterns']} patterns, {s['trips']} trips, {s['services']} service calendars, {s['transfers']} transfers"
        + f", times in {b.zone}"
        + (f" ({s['converted_trips']} trips converted from other zones)" if s["converted_trips"] else "")
        + (f", {failures} feed(s) failed" if failures else "")
        + (f", {len(skipped)} feed(s) left out for their licence" if skipped else "")
    )
    return 0


MIN_DAYS = 7


def _fit(a: argparse.Namespace, b: PackBuilder, data: bytes) -> bytes | None:
    """Shrink a pack over --max-bytes: halve the service window (down to a week),
    then drop GTFS trip ids. None when it still does not fit."""
    limit = a.max_bytes
    while limit and len(data) > limit:
        days = b.stats["days"]
        if days > MIN_DAYS:
            b.opt.max_days = max(MIN_DAYS, days // 2)
            step = f"{b.opt.max_days} days"
        elif b.opt.include_trip_ids:
            b.opt.include_trip_ids = False
            step = "no trip ids"
        else:
            print(f"no pack written: {len(data)} bytes, over the {limit}-byte budget even for {days} days without trip ids", file=sys.stderr)
            return None
        print(f"pack is {len(data)} bytes, over the {limit}-byte budget: rebuilding with {step}", file=sys.stderr)
        data = b.build()
    return data


TRANSITOUS_FEEDS = "https://raw.githubusercontent.com/public-transport/transitous/main/feeds/"
HERE = Path(__file__).resolve().parent.parent


def _region_feeds(region: str, conf: dict) -> list[Job]:
    """Feeds named directly in regions.json ("feeds"); mirrors in "urls" are tried in order."""
    jobs = []
    for f in conf.get("feeds", []):
        urls = f.get("urls") or ([f["url"]] if f.get("url") else [])
        if not urls:
            print(f"{region}: feed {f.get('name', '?')} has no url", file=sys.stderr)
            continue
        name = str(f.get("name", "")) or _slug(Path(urls[0]).stem)
        tag = _tag(f.get("tag") or f"{region}-{name}")
        jobs.append(Job([str(u) for u in urls], tag, str(f.get("attribution") or name), str(f.get("license", ""))))
    return jobs


def _approved_licenses(region: str, conf: dict, jobs: list[Job]) -> None:
    """regions.json "feed_licenses": {"<feed tag>": {"license": SPDX, "license_url": URL}} records
    the licence of a feed whose catalogue entry has none, after checking the publisher's own
    terms at license_url. Only for feeds without a licence of their own."""
    approved = conf.get("feed_licenses") or {}
    for job in jobs:
        a = approved.get(job.feed_id)
        if not a or job.license.strip():
            continue
        if not (isinstance(a, dict) and a.get("license") and str(a.get("license_url", "")).startswith(("http://", "https://"))):
            print(f"{region}: feed_licenses {job.feed_id}: needs a license and the license_url it was read from", file=sys.stderr)
            continue
        job.license = str(a["license"])


def _excluded_feeds(region: str, conf: dict, jobs: list[Job]) -> list[Job]:
    """regions.json "exclude_feeds": {"<feed tag>": "<why>"} leaves feeds out whatever licence
    their list gives them (e.g. a licence label that covers the converter software, not the
    data). Every entry must say why."""
    excluded = conf.get("exclude_feeds") or {}
    keep = []
    for job in jobs:
        if job.feed_id not in excluded:
            keep.append(job)
            continue
        why = str(excluded[job.feed_id] or "").strip()
        if not why:
            print(f"{region}: exclude_feeds {job.feed_id}: give the reason it is left out", file=sys.stderr)
        print(f"feed {job.feed_id}: left out: excluded in regions.json ({why or 'no reason given'})", file=sys.stderr)
    return keep


def region_jobs(region: str, conf: dict, feed_lists: list[str]) -> list[Job]:
    """The feeds of a regions.json entry: its own "feeds", then those of the Transitous feed
    lists (local files), less "exclude_feeds", with "feed_licenses" applied. Licences are not
    checked yet (see `licensed`)."""
    jobs = _region_feeds(region, conf)
    _jobs_from_feed_lists(argparse.Namespace(feed_list=feed_lists, mdb_catalog=None, atlas_dir=None), jobs)
    jobs = _excluded_feeds(region, conf, jobs)
    _approved_licenses(region, conf, jobs)
    return jobs


def cmd_region(a: argparse.Namespace) -> int:
    """Build the pack of a region listed in regions.json, from its own feeds and/or Transitous feed lists."""
    regions = json.loads(Path(a.regions_json).read_text(encoding="utf-8"))
    if a.region not in regions and not a.gtfs:
        print(f"{a.region}: not in {a.regions_json}", file=sys.stderr)
        return 2
    env = Path(a.regions_dir) / f"{a.region}.env"
    if not env.exists():
        print(f"{env}: missing region profile (add infra/regions/{a.region}.env with REGION_NAME, BBOX and TIMEZONE)", file=sys.stderr)
        return 2
    tz = read_region_env(env).get("TIMEZONE", "")
    try:
        load_zone(tz)
    except GtfsError:
        print(f"{env}: TIMEZONE={tz!r}: the region needs its IANA time zone (e.g. TIMEZONE=\"Asia/Kolkata\"); "
              "every time in its transit pack is local to it", file=sys.stderr)
        return 2
    cache = Path(a.cache)
    cache.mkdir(parents=True, exist_ok=True)
    build = argparse.Namespace(
        output=a.output, region="", name="", region_env=str(env), bbox=None, feed_list=[],
        mdb_catalog=None, atlas_dir=None, start=a.start, days=a.days, max_bytes=a.max_bytes,
        transfer_radius=a.transfer_radius, built_at=a.built_at, no_trip_ids=a.no_trip_ids,
        cache=str(cache / "gtfs"), strict=False, verbose=a.verbose, timezone="",
        require_all_feeds=a.require_all_feeds,
    )
    if a.gtfs:
        # Local GTFS instead of the configured feeds: offline tests, private mirrors.
        print(f"{a.region}: using local GTFS {' '.join(a.gtfs)} instead of the configured feeds", file=sys.stderr)
        return _build(build, [Job([g], _slug(Path(g).stem), license=a.gtfs_license, local=True) for g in a.gtfs])
    conf = regions[a.region]
    own = conf.get("feeds") or []
    wanted = conf.get("transitous", [])
    if not own and not wanted:
        print(f"{a.region}: no feeds configured in {a.regions_json}", file=sys.stderr)
        return EXIT_NO_SERVICE
    list_failures = 0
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
                list_failures += 1
                continue
        if local.exists():
            build.feed_list.append(str(local))
        else:
            print(f"feed list {name}: {local} not found", file=sys.stderr)
            list_failures += 1
    if not own and not build.feed_list:
        print(f"{a.region}: no feed lists available", file=sys.stderr)
        return EXIT_SOURCES_FAILED
    return _build(build, region_jobs(a.region, conf, build.feed_list), list_failures)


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
        f"transfers: {sum(len(t) for t in p.transfers)}\nentrances: {len(p.entrances)}\nstrings: {len(p.strings)}"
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


def _window_args(p: argparse.ArgumentParser) -> None:
    p.add_argument("--start", help="first service day: YYYY-MM-DD, today or yesterday (UTC); default: earliest, not before yesterday")
    p.add_argument("--days", type=int, default=400, help="service days to keep (default 400)")
    p.add_argument("--max-bytes", type=int, default=0, help="size budget: halve the window (down to 7 days), then drop trip ids, until the pack fits")
    p.add_argument("--transfer-radius", type=float, default=300.0, help="walking transfers between stops within this many metres")
    p.add_argument("--built-at", help="build timestamp to record (default: SOURCE_DATE_EPOCH or now)")
    p.add_argument("--no-trip-ids", action="store_true", help="omit GTFS trip ids (smaller pack, no realtime matching)")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(prog="orbit_transit", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    b = sub.add_parser("build", help="build a transit pack from GTFS feeds")
    b.add_argument("sources", nargs="*", help="GTFS .zip files, directories or http(s) URLs")
    b.add_argument("-o", "--output", required=True)
    b.add_argument("--region", default="", help="region id, e.g. amsterdam")
    b.add_argument("--name", default="", help="display name")
    b.add_argument("--region-env", help="infra/regions/<id>.env: takes region id, name, BBOX and TIMEZONE from it")
    b.add_argument("--bbox", type=_bbox, help="keep stops inside w,s,e,n")
    b.add_argument("--timezone", default="", help="IANA time zone of the pack's times (default: the profile's TIMEZONE, else the first agency's)")
    b.add_argument("--license", default="", help="licence (SPDX id or URL) of the GTFS sources given as arguments")
    b.add_argument("--require-all-feeds", action="store_true", help="write no pack (exit 4) when any feed cannot be loaded")
    b.add_argument("--feed-list", action="append", help="Transitous region file (feeds/<region>.json)")
    b.add_argument("--mdb-catalog", help="Mobility Database catalogue CSV for mdb-id lookups")
    b.add_argument("--atlas-dir", help="transitland-atlas checkout for transitland-atlas-id lookups")
    _window_args(b)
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
    g.add_argument("--gtfs", action="append", help="local GTFS .zip or directory to use instead of the region's feeds (repeatable)")
    g.add_argument("--gtfs-license", default="", help="licence (SPDX id or URL) of the --gtfs sources")
    g.add_argument("--require-all-feeds", action="store_true",
                   help="write no pack (exit 4) when any feed or feed list cannot be loaded (CI, for a region already published with transit)")
    _window_args(g)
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
