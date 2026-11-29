"""GTFS feed(s) -> Orbit transit pack (ORTP v1).

The pack holds what an on-device RAPTOR router needs and nothing else:
stops, lines, trips grouped into FIFO patterns with shared time profiles,
service days as bitsets, and footpaths (GTFS transfers plus computed walking
transfers between stops within a radius). The byte layout is specified in
packages/transit-core/README.md.
"""

from __future__ import annotations

import math
import os
from collections import Counter, defaultdict
from dataclasses import dataclass, field, replace
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from typing import Callable, Iterable

from . import packfile
from .geo import PointGrid, haversine_m
from .gtfs import Feed, GtfsError, ServiceCalendar, parse_color, parse_time

EPOCH = date(1970, 1, 1)
NO_PICKUP = 1
NO_DROPOFF = 2


@dataclass
class BuildOptions:
    region: str = ""
    name: str = ""
    bbox: tuple[float, float, float, float] | None = None  # w, s, e, n
    start: date | None = None
    max_days: int = 400
    transfer_radius_m: float = 300.0
    station_radius_m: float = 1000.0
    built_at: datetime | None = None
    include_trip_ids: bool = True
    cache_dir: Path | None = None
    log: Callable[[str], None] = lambda _msg: None


@dataclass
class FeedInfo:
    id: str
    source: str
    license: str = ""
    attribution: str = ""
    publisher: str = ""
    version: str = ""


@dataclass
class _Stop:
    key: tuple[int, str]
    lat: float
    lon: float
    name: str
    gtfs_id: str
    platform: str
    station_name: str
    station_id: str
    wheelchair: int  # 0 unknown, 1 accessible, 2 not accessible
    min_change: int = 0


@dataclass
class _Route:
    key: tuple[int, str]
    short_name: str
    long_name: str
    route_type: int
    color: int | None
    text_color: int | None
    agency: int
    gtfs_id: str


@dataclass
class _Trip:
    route: tuple[int, str]
    service: int
    headsign: str
    stops: tuple[tuple[int, str], ...]
    flags: tuple[int, ...]
    arr: list[int]
    dep: list[int]
    gtfs_id: str
    wheelchair: int = 0  # GTFS trips.txt wheelchair_accessible: 0 unknown, 1 accessible, 2 not accessible


@dataclass
class _Pattern:
    route: int
    headsign: str
    stops: list[int]
    flags: list[int]
    trips: list[_Trip] = field(default_factory=list)


def default_build_time() -> datetime:
    epoch = os.environ.get("SOURCE_DATE_EPOCH")
    if epoch:
        return datetime.fromtimestamp(int(epoch), tz=timezone.utc)
    return datetime.now(tz=timezone.utc).replace(microsecond=0)


class PackBuilder:
    def __init__(self, options: BuildOptions | None = None) -> None:
        self.opt = options or BuildOptions()
        self.built_at = self.opt.built_at or default_build_time()
        self.feeds: list[FeedInfo] = []
        self.agencies: list[tuple[str, str, str, str]] = []  # name, url, tz, gtfs id
        self.stops: dict[tuple[int, str], _Stop] = {}
        self.station_children: dict[tuple[int, str], list[tuple[int, str]]] = defaultdict(list)
        self.routes: dict[tuple[int, str], _Route] = {}
        self.trips: list[_Trip] = []
        self.service_dates: list[frozenset[date]] = []
        self._service_index: dict[frozenset[date], int] = {}
        self.gtfs_transfers: list[tuple[int, list[tuple[int, str]], list[tuple[int, str]], int, int]] = []
        self.stats: Counter[str] = Counter()
        self.first_day: date | None = None  # of the last build()

    # ------------------------------------------------------------------ input

    def add_feed(self, source: str | Path, feed_id: str | None = None, license: str = "", attribution: str = "") -> None:
        fi = len(self.feeds)
        info = FeedInfo(id=feed_id or f"f{fi}", source=str(source), license=license, attribution=attribution)
        feed = Feed(source, self.opt.cache_dir)
        try:
            self._read_feed(fi, info, feed)
        finally:
            feed.close()
        self.feeds.append(info)

    def _in_bbox(self, lat: float, lon: float) -> bool:
        b = self.opt.bbox
        return b is None or (b[0] <= lon <= b[2] and b[1] <= lat <= b[3])

    def _read_feed(self, fi: int, info: FeedInfo, feed: Feed) -> None:
        log = self.opt.log
        for r in feed.rows("feed_info.txt"):
            info.publisher = r.get("feed_publisher_name", "")
            info.version = r.get("feed_version", "")
            break

        # agencies
        agency_index: dict[str, int] = {}
        for r in feed.rows("agency.txt"):
            aid = r.get("agency_id", "")
            agency_index[aid] = len(self.agencies)
            self.agencies.append((r.get("agency_name", ""), r.get("agency_url", ""), r.get("agency_timezone", ""), f"{info.id}:{aid}"))
        if not agency_index:
            raise GtfsError(f"{info.source}: agency.txt is missing or empty")
        default_agency = next(iter(agency_index.values()))
        if not info.publisher:
            info.publisher = ", ".join(a[0] for a in self.agencies[default_agency:] if a[0])

        # stops: stations first so platforms can inherit names / wheelchair data
        stations: dict[str, dict[str, str]] = {}
        all_coords: dict[str, tuple[float, float]] = {}
        all_names: dict[str, str] = {}
        raw_stops: list[dict[str, str]] = []
        for r in feed.rows("stops.txt"):
            lt = r.get("location_type", "") or "0"
            if lt == "1":
                stations[r.get("stop_id", "")] = r
            elif lt == "0":
                raw_stops.append(r)
            all_names[r.get("stop_id", "")] = r.get("stop_name", "")
            try:
                all_coords[r.get("stop_id", "")] = (float(r["stop_lat"]), float(r["stop_lon"]))
            except (KeyError, ValueError):
                pass
        for r in raw_stops:
            sid = r.get("stop_id", "")
            if sid not in all_coords:
                continue
            lat, lon = all_coords[sid]
            if not self._in_bbox(lat, lon):
                continue
            parent = stations.get(r.get("parent_station", ""), {})
            wc = r.get("wheelchair_boarding", "") or "0"
            if wc == "0":
                wc = parent.get("wheelchair_boarding", "") or "0"
            key = (fi, sid)
            self.stops[key] = _Stop(
                key=key,
                lat=lat,
                lon=lon,
                name=r.get("stop_name", "") or parent.get("stop_name", ""),
                gtfs_id=f"{info.id}:{sid}",
                platform=r.get("platform_code", ""),
                station_name=parent.get("stop_name", ""),
                station_id=f"{info.id}:{r['parent_station']}" if parent else "",
                wheelchair=int(wc) if wc in ("1", "2") else 0,
            )
            if parent:
                self.station_children[(fi, r["parent_station"])].append(key)

        # routes
        for r in feed.rows("routes.txt"):
            rid = r.get("route_id", "")
            try:
                rtype = int(r.get("route_type", "3") or "3")
            except ValueError:
                rtype = 3
            self.routes[(fi, rid)] = _Route(
                key=(fi, rid),
                short_name=r.get("route_short_name", ""),
                long_name=r.get("route_long_name", ""),
                route_type=rtype,
                color=parse_color(r.get("route_color", "")),
                text_color=parse_color(r.get("route_text_color", "")),
                agency=agency_index.get(r.get("agency_id", ""), default_agency),
                gtfs_id=f"{info.id}:{rid}",
            )

        calendar = ServiceCalendar.read(feed)
        trips: dict[str, tuple[str, str, str, int]] = {}
        for r in feed.rows("trips.txt"):
            wa = r.get("wheelchair_accessible", "")
            trips[r.get("trip_id", "")] = (
                r.get("route_id", ""),
                r.get("service_id", ""),
                r.get("trip_headsign", ""),
                int(wa) if wa in ("1", "2") else 0,
            )

        kept = {sid for (f, sid) in self.stops if f == fi}
        # Trips without a service day in the load window can never reach the pack:
        # skip their stop_times up front (national feeds are mostly such rows).
        lo, hi = self._load_window()
        active_services = {
            sid for sid, days in calendar.dates.items() if any(lo <= d and (hi is None or d <= hi) for d in days)
        }
        active = {tid for tid, meta in trips.items() if meta[1] in active_services}
        self.stats["trips_outside_window"] += len(trips) - len(active)
        wanted: set[str] | None = None
        if self.opt.bbox is not None:
            # First pass: only keep stop_times of active trips that touch the region.
            wanted = set()
            for r in feed.rows("stop_times.txt"):
                if r.get("stop_id") in kept:
                    tid = r.get("trip_id", "")
                    if tid in active:
                        wanted.add(tid)
        elif len(active) < len(trips):
            wanted = active
        rows_by_trip: dict[str, list[tuple[int, int | None, int | None, str, int, float | None]]] = defaultdict(list)
        for r in feed.rows("stop_times.txt"):
            tid = r.get("trip_id", "")
            if wanted is not None and tid not in wanted:
                continue
            flags = (NO_PICKUP if r.get("pickup_type") == "1" else 0) | (NO_DROPOFF if r.get("drop_off_type") == "1" else 0)
            try:
                seq = int(r.get("stop_sequence", "0") or 0)
                dist = float(r["shape_dist_traveled"]) if r.get("shape_dist_traveled") else None
            except ValueError:
                seq, dist = 0, None
            rows_by_trip[tid].append(
                (seq, parse_time(r.get("arrival_time", "")), parse_time(r.get("departure_time", "")), r.get("stop_id", ""), flags, dist)
            )

        freqs: dict[str, list[tuple[int, int, int]]] = defaultdict(list)
        for r in feed.rows("frequencies.txt"):
            start, end = parse_time(r.get("start_time", "")), parse_time(r.get("end_time", ""))
            try:
                headway = int(r.get("headway_secs", "0") or 0)
            except ValueError:
                headway = 0
            if start is None or end is None or headway <= 0:
                continue
            freqs[r.get("trip_id", "")].append((start, end, headway))

        window = self._window()
        svc_cache: dict[str, int | None] = {}
        for tid, rows in rows_by_trip.items():
            meta = trips.get(tid)
            if meta is None or (fi, meta[0]) not in self.routes:
                self.stats["trips_without_route"] += 1
                continue
            route_id, service_id, headsign, wheelchair = meta
            if service_id not in svc_cache:
                dates = frozenset(d for d in calendar.dates.get(service_id, ()) if window is None or window[0] <= d <= window[1])
                svc_cache[service_id] = self._service(dates) if dates else None
            svc = svc_cache[service_id]
            if svc is None:
                self.stats["trips_without_service"] += 1
                continue
            rows.sort(key=lambda x: x[0])
            try:
                arr, dep = _interpolate(rows, all_coords)
            except GtfsError:
                self.stats["trips_without_times"] += 1
                continue
            if not headsign:
                headsign = all_names.get(rows[-1][3], "")
            idx = [i for i, row in enumerate(rows) if row[3] in kept]
            if len(idx) < 2:
                continue
            stops = tuple((fi, rows[i][3]) for i in idx)
            flags = tuple(rows[i][4] for i in idx)
            a = [arr[i] for i in idx]
            d = [dep[i] for i in idx]
            base_id = f"{info.id}:{tid}"
            if tid in freqs:
                for start, end, headway in freqs[tid]:
                    shift0 = start - arr[0]  # frequencies are relative to the trip's first stop
                    n = 0
                    t = start
                    while t < end:
                        shift = shift0 + n * headway
                        self.trips.append(
                            _Trip(
                                (fi, route_id), svc, headsign, stops, flags,
                                [x + shift for x in a], [x + shift for x in d], f"{base_id}@{t}", wheelchair,
                            )
                        )
                        n += 1
                        t = start + n * headway
                        self.stats["frequency_trips"] += 1
            else:
                self.trips.append(_Trip((fi, route_id), svc, headsign, stops, flags, a, d, base_id, wheelchair))

        for r in feed.rows("transfers.txt"):
            if r.get("from_trip_id") or r.get("to_trip_id") or r.get("from_route_id") or r.get("to_route_id"):
                continue  # trip/route specific rules are not modelled in v1
            try:
                ttype = int(r.get("transfer_type", "0") or 0)
                mtt = int(r.get("min_transfer_time", "0") or 0)
            except ValueError:
                continue
            frm = self._expand(fi, r.get("from_stop_id", ""))
            to = self._expand(fi, r.get("to_stop_id", ""))
            if frm and to:
                self.gtfs_transfers.append((ttype, frm, to, mtt, fi))
        log(f"feed {info.id}: {len(kept)} stops in region, {len(self.trips)} trips so far")

    def _expand(self, fi: int, stop_id: str) -> list[tuple[int, str]]:
        if (fi, stop_id) in self.stops:
            return [(fi, stop_id)]
        return list(self.station_children.get((fi, stop_id), ()))

    def _window(self) -> tuple[date, date] | None:
        if self.opt.start is None:
            return None
        return self.opt.start, self.opt.start + timedelta(days=self.opt.max_days - 1)

    def _load_window(self) -> tuple[date, date | None]:
        """Days a trip must run on to be loaded at all. With an explicit start this is
        the pack window; otherwise build() starts no earlier than the day before the
        build, and its end depends on the feeds, so only the start bounds it."""
        w = self._window()
        if w is not None:
            return w
        return self.built_at.date() - timedelta(days=1), None

    def _service(self, dates: frozenset[date]) -> int:
        idx = self._service_index.get(dates)
        if idx is None:
            idx = len(self.service_dates)
            self._service_index[dates] = idx
            self.service_dates.append(dates)
        return idx

    # ----------------------------------------------------------------- output

    def build(self) -> bytes:
        """Encode the loaded feeds. May be called again after changing
        opt.max_days or opt.include_trip_ids, e.g. to fit a size budget."""
        if not self.trips:
            raise GtfsError("no trips with service in the region")
        self.stats["overtaking_splits"] = 0
        # Service window: explicit start, else from the earliest service day
        # (but not before the day before the build), capped at max_days.
        all_days = sorted(set().union(*self.service_dates))
        if self.opt.start is not None:
            first = self.opt.start
        else:
            first = max(all_days[0], self.built_at.date() - timedelta(days=1))
        last = min(all_days[-1], first + timedelta(days=self.opt.max_days - 1))
        if last < first:
            raise GtfsError("no service days left in the pack window")
        num_days = (last - first).days + 1
        self.first_day = first
        base_day = (first - EPOCH).days

        # Re-index services by their bitset over the window; drop empty ones.
        bitsets: list[bytes] = []
        bit_index: dict[bytes, int] = {}
        svc_map: dict[int, int | None] = {}
        nbytes = (num_days + 7) // 8
        for i, dates in enumerate(self.service_dates):
            b = bytearray(nbytes)
            any_day = False
            for d in dates:
                k = (d - first).days
                if 0 <= k < num_days:
                    b[k >> 3] |= 1 << (k & 7)
                    any_day = True
            if not any_day:
                svc_map[i] = None
                continue
            key = bytes(b)
            if key not in bit_index:
                bit_index[key] = len(bitsets)
                bitsets.append(key)
            svc_map[i] = bit_index[key]

        trips = [t for t in self.trips if svc_map[t.service] is not None]
        used_stops = {s for t in trips for s in t.stops}
        used_routes = {t.route for t in trips}

        # Stops in Z-order: neighbours get small deltas and nearby indices.
        stops = [self.stops[k] for k in used_stops]
        min_lat = min(s.lat for s in stops)
        max_lat = max(s.lat for s in stops)
        min_lon = min(s.lon for s in stops)
        max_lon = max(s.lon for s in stops)
        span_lat = max(max_lat - min_lat, 1e-9)
        span_lon = max(max_lon - min_lon, 1e-9)

        def morton(s: _Stop) -> int:
            x = int((s.lon - min_lon) / span_lon * 65535)
            y = int((s.lat - min_lat) / span_lat * 65535)
            m = 0
            for bit in range(16):
                m |= ((x >> bit) & 1) << (2 * bit) | ((y >> bit) & 1) << (2 * bit + 1)
            return m

        stops.sort(key=lambda s: (morton(s), s.gtfs_id))
        stop_index = {s.key: i for i, s in enumerate(stops)}

        routes = sorted((self.routes[k] for k in used_routes), key=lambda r: r.gtfs_id)
        route_index = {r.key: i for i, r in enumerate(routes)}
        used_agencies = sorted({r.agency for r in routes})
        agency_index = {a: i for i, a in enumerate(used_agencies)}

        patterns = self._patterns(trips, stop_index, route_index, svc_map)
        transfers, min_change = self._transfers(stops, stop_index)

        tz = next((self.agencies[a][2] for a in used_agencies if self.agencies[a][2]), "UTC")
        meta: list[tuple[str, str]] = [
            ("format", "orbit-transit"),
            ("region", self.opt.region),
            ("name", self.opt.name or self.opt.region),
            ("built", self.built_at.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")),
            ("timezone", tz),
            ("start_date", first.isoformat()),
            ("end_date", last.isoformat()),
            ("bbox", ",".join(f"{v:.6f}" for v in (min_lon, min_lat, max_lon, max_lat))),
            ("feeds", str(len(self.feeds))),
        ]
        for i, f in enumerate(self.feeds):
            meta += [
                (f"feed.{i}.id", f.id),
                (f"feed.{i}.publisher", f.publisher),
                (f"feed.{i}.license", f.license),
                (f"feed.{i}.attribution", f.attribution or f.publisher),
                (f"feed.{i}.version", f.version),
            ]
            if f.source.startswith(("http://", "https://")):
                meta.append((f"feed.{i}.url", f.source))
        attribution = "; ".join(sorted({f.attribution or f.publisher for f in self.feeds if f.attribution or f.publisher}))
        meta.append(("attribution", attribution))

        def encode(st: Callable[[str], int]) -> list[packfile.Section]:
            out = []
            w = packfile.Writer()
            w.u(len(meta))
            for k, v in meta:
                w.string(k)
                w.string(v)
            out.append(packfile.Section(b"META", w.bytes()))

            w = packfile.Writer()
            w.u(base_day)
            w.u(num_days)
            w.u(len(bitsets))
            for b in bitsets:
                w.raw(b)
            out.append(packfile.Section(b"CAL ", w.bytes()))

            w = packfile.Writer()
            w.u(len(used_agencies))
            for a in used_agencies:
                name, url, atz, gid = self.agencies[a]
                w.u(st(name))
                w.u(st(url))
                w.u(st(atz))
                w.u(st(gid))
            out.append(packfile.Section(b"AGCY", w.bytes()))

            w = packfile.Writer()
            w.u(len(stops))
            plat = plon = 0
            for s in stops:
                lat_e6 = round(s.lat * 1e6)
                lon_e6 = round(s.lon * 1e6)
                w.z(lat_e6 - plat)
                w.z(lon_e6 - plon)
                plat, plon = lat_e6, lon_e6
                w.u(st(s.name))
                w.u(st(s.gtfs_id))
                w.u(st(s.platform))
                w.u(st(s.station_name))
                w.u(st(s.station_id))
                w.u(s.wheelchair)
                w.u(min_change[stop_index[s.key]])
            out.append(packfile.Section(b"STOP", w.bytes()))

            w = packfile.Writer()
            w.u(len(routes))
            for r in routes:
                w.u(st(r.short_name))
                w.u(st(r.long_name))
                w.u(r.route_type)
                w.u(0 if r.color is None else r.color + 1)
                w.u(0 if r.text_color is None else r.text_color + 1)
                w.u(agency_index[r.agency])
                w.u(st(r.gtfs_id))
            out.append(packfile.Section(b"ROUT", w.bytes()))

            w = packfile.Writer()
            w.u(len(patterns))
            for p in patterns:
                w.u(p.route)
                w.u(st(p.headsign))
                k = len(p.stops)
                w.u(k)
                w.u(p.stops[0])
                for i in range(1, k):
                    w.z(p.stops[i] - p.stops[i - 1])
                if any(p.flags):
                    w.byte(1)
                    for f in p.flags:
                        w.byte(f)
                else:
                    w.byte(0)
                profiles: dict[tuple[int, ...], int] = {}
                trip_profiles = []
                for t in p.trips:
                    t0 = t.arr[0]
                    prof = tuple(x for i in range(k) for x in (t.arr[i] - t0, t.dep[i] - t0))
                    trip_profiles.append(profiles.setdefault(prof, len(profiles)))
                w.u(len(profiles))
                for prof in profiles:  # insertion order == index order
                    w.u(prof[1] - prof[0])  # dwell at stop 0
                    for i in range(1, k):
                        w.u(prof[2 * i] - prof[2 * i - 1])  # travel from stop i-1
                        w.u(prof[2 * i + 1] - prof[2 * i])  # dwell at stop i
                w.u(len(p.trips))
                prev = 0
                for t, prof_idx in zip(p.trips, trip_profiles):
                    w.u(t.arr[0] - prev)
                    prev = t.arr[0]
                    w.u(prof_idx)
                    w.u(t.service)
                    w.u(st(t.gtfs_id) if self.opt.include_trip_ids else 0)
            out.append(packfile.Section(b"PATT", w.bytes()))

            w = packfile.Writer()
            for i in range(len(stops)):
                lst = transfers[i]
                w.u(len(lst))
                prev_t = i
                first_t = True
                for target, meters, secs in lst:
                    if first_t:
                        w.z(target - i)
                        first_t = False
                    else:
                        w.u(target - prev_t)
                    prev_t = target
                    w.u(meters)
                    w.u(secs)
            out.append(packfile.Section(b"XFER", w.bytes()))

            # Optional (minor version 1): per-trip wheelchair_accessible, in PATT trip
            # order. Left out when no trip has the field, so such packs cost nothing.
            if any(t.wheelchair for p in patterns for t in p.trips):
                w = packfile.Writer()
                w.u(sum(len(p.trips) for p in patterns))
                for p in patterns:
                    for t in p.trips:
                        w.byte(t.wheelchair)
                out.append(packfile.Section(b"TACC", w.bytes()))
            return out

        counts: Counter[str] = Counter()

        def count(s: str) -> int:
            counts[s] += 1
            return 0

        encode(count)
        counts.pop("", None)
        strings = [""] + sorted(counts, key=lambda s: (-counts[s], s))
        index = {s: i for i, s in enumerate(strings)}
        sections = encode(index.__getitem__)
        w = packfile.Writer()
        w.u(len(strings))
        for s in strings:
            w.string(s)
        sections.insert(1, packfile.Section(b"STRS", w.bytes()))

        # Assigned, not added: build() may run more than once.
        self.stats["stops"] = len(stops)
        self.stats["routes"] = len(routes)
        self.stats["patterns"] = len(patterns)
        self.stats["trips"] = len(trips)
        self.stats["services"] = len(bitsets)
        self.stats["transfers"] = sum(len(t) for t in transfers)
        self.stats["strings"] = len(strings)
        self.stats["days"] = num_days
        return packfile.write_container(sections)

    def _patterns(self, trips, stop_index, route_index, svc_map) -> list[_Pattern]:
        groups: dict[tuple, list[_Trip]] = defaultdict(list)
        for t in trips:
            for i in range(len(t.arr)):
                # Repair impossible times (data errors): never go backwards.
                if t.arr[i] < (t.dep[i - 1] if i else 0):
                    t.arr[i] = t.dep[i - 1]
                if t.dep[i] < t.arr[i]:
                    t.dep[i] = t.arr[i]
            # A copy with the window's service index: the loaded trip keeps its own,
            # so build() can run again with another window.
            t = replace(t, service=svc_map[t.service])
            key = (route_index[t.route], t.headsign, tuple(stop_index[s] for s in t.stops), t.flags)
            groups[key].append(t)
        out: list[_Pattern] = []
        for (route, headsign, stops, flags), group in sorted(groups.items(), key=lambda kv: (kv[0][0], kv[0][2], kv[0][1], kv[0][3])):
            group.sort(key=lambda t: (t.arr[0], t.dep[0], t.arr[-1], t.gtfs_id))
            subs: list[_Pattern] = []
            for t in group:
                for p in subs:
                    last = p.trips[-1]
                    if all(a >= b for a, b in zip(t.arr, last.arr)) and all(a >= b for a, b in zip(t.dep, last.dep)):
                        p.trips.append(t)
                        break
                else:
                    subs.append(_Pattern(route, headsign, list(stops), list(flags), [t]))
            if len(subs) > 1:
                self.stats["overtaking_splits"] += len(subs) - 1
            out.extend(subs)
        return out

    def _transfers(self, stops: list[_Stop], stop_index) -> tuple[list[list[tuple[int, int, int]]], list[int]]:
        n = len(stops)
        pairs: dict[tuple[int, int], list[int]] = {}  # (from, to) -> [meters, min_secs]
        grid = PointGrid([(s.lat, s.lon) for s in stops], self.opt.transfer_radius_m)
        for i, s in enumerate(stops):
            for j, d in grid.within(s.lat, s.lon, self.opt.transfer_radius_m):
                if j != i:
                    pairs[(i, j)] = [round(d), 0]
        # Platforms of one station are always connected (big stations exceed the radius).
        for children in self.station_children.values():
            idx = [stop_index[c] for c in children if c in stop_index]
            for i in idx:
                for j in idx:
                    if i != j and (i, j) not in pairs:
                        d = haversine_m(stops[i].lat, stops[i].lon, stops[j].lat, stops[j].lon)
                        if d <= self.opt.station_radius_m:
                            pairs[(i, j)] = [round(d), 0]
        min_change = [0] * n
        forbidden: set[tuple[int, int]] = set()
        for ttype, frm, to, mtt, _fi in self.gtfs_transfers:
            for a in frm:
                for b in to:
                    if a not in stop_index or b not in stop_index:
                        continue
                    i, j = stop_index[a], stop_index[b]
                    if ttype == 3:
                        forbidden.add((i, j))
                        continue
                    secs = mtt if ttype == 2 else 0
                    if i == j:
                        min_change[i] = max(min_change[i], secs)
                    else:
                        d = haversine_m(stops[i].lat, stops[i].lon, stops[j].lat, stops[j].lon)
                        entry = pairs.setdefault((i, j), [round(d), 0])
                        entry[1] = max(entry[1], secs)
        out: list[list[tuple[int, int, int]]] = [[] for _ in range(n)]
        for (i, j), (meters, secs) in pairs.items():
            if (i, j) not in forbidden:
                out[i].append((j, meters, secs))
        for lst in out:
            lst.sort()
        return out, min_change


def _interpolate(rows, coords) -> tuple[list[int], list[int]]:
    """Fill missing arrival/departure times (non-timepoints) along the trip.

    Uses shape_dist_traveled when every row has it, else straight-line
    distance between consecutive stops.
    """
    n = len(rows)
    arr: list[int | None] = []
    dep: list[int | None] = []
    for _seq, a, d, _sid, _f, _dist in rows:
        if a is None and d is not None:
            a = d
        if d is None and a is not None:
            d = a
        arr.append(a)
        dep.append(d)
    if arr[0] is None or dep[-1] is None:
        raise GtfsError("trip without first/last time")
    if all(a is not None for a in arr):
        return arr, dep  # type: ignore[return-value]
    if all(r[5] is not None for r in rows):
        pos = [float(r[5]) for r in rows]
    else:
        pos = [0.0]
        for i in range(1, n):
            p, q = coords.get(rows[i - 1][3]), coords.get(rows[i][3])
            pos.append(pos[-1] + (haversine_m(p[0], p[1], q[0], q[1]) if p and q else 1.0))
    i = 0
    while i < n:
        if arr[i] is not None:
            i += 1
            continue
        lo = i - 1
        hi = i
        while arr[hi] is None:
            hi += 1
        t0, t1 = dep[lo], arr[hi]
        span = pos[hi] - pos[lo]
        for k in range(i, hi):
            frac = (pos[k] - pos[lo]) / span if span > 0 else (k - lo) / (hi - lo)
            t = int(math.floor(t0 + (t1 - t0) * frac))  # type: ignore[operator]
            arr[k] = dep[k] = t
        i = hi
    return arr, dep  # type: ignore[return-value]


def build_pack(sources: Iterable[str | Path], output: Path, options: BuildOptions | None = None) -> Counter[str]:
    b = PackBuilder(options)
    for src in sources:
        b.add_feed(src)
    data = b.build()
    output.parent.mkdir(parents=True, exist_ok=True)
    tmp = output.with_suffix(output.suffix + ".part")
    tmp.write_bytes(data)
    os.replace(tmp, output)
    b.stats["bytes"] = len(data)
    return b.stats
