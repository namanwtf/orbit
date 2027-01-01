"""Decode an ORTP v1 pack into plain Python objects (tests, `info`, tooling)."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, timedelta

from .packfile import PackError, Reader, read_container

EPOCH = date(1970, 1, 1)


@dataclass
class Stop:
    lat: float
    lon: float
    name: str
    gtfs_id: str
    platform: str
    station_name: str
    station_id: str
    wheelchair: int
    min_change: int


@dataclass
class Route:
    short_name: str
    long_name: str
    route_type: int
    color: int | None
    text_color: int | None
    agency: int
    gtfs_id: str


@dataclass
class Trip:
    start: int
    profile: int
    service: int
    gtfs_id: str
    wheelchair: int = 0  # 0 unknown, 1 accessible, 2 not accessible


@dataclass
class Pattern:
    route: int
    headsign: str
    stops: list[int]
    flags: list[int]
    profiles: list[list[int]]  # [arr0, dep0, arr1, dep1, ...] relative to trip start
    trips: list[Trip]

    def arrival(self, trip: int, pos: int) -> int:
        t = self.trips[trip]
        return t.start + self.profiles[t.profile][2 * pos]

    def departure(self, trip: int, pos: int) -> int:
        t = self.trips[trip]
        return t.start + self.profiles[t.profile][2 * pos + 1]


@dataclass
class Transfer:
    target: int
    meters: int
    min_seconds: int


@dataclass
class Entrance:
    lat: float
    lon: float
    name: str
    station_id: str
    wheelchair: int = 0  # 0 unknown, 1 accessible, 2 not accessible


@dataclass
class Pack:
    meta: dict[str, str]
    strings: list[str]
    base_day: int
    num_days: int
    services: list[bytes]
    agencies: list[tuple[str, str, str, str]]
    stops: list[Stop]
    routes: list[Route]
    patterns: list[Pattern]
    transfers: list[list[Transfer]]
    extra_sections: list[bytes] = field(default_factory=list)
    entrances: list[Entrance] = field(default_factory=list)

    @property
    def first_day(self) -> date:
        return EPOCH + timedelta(days=self.base_day)

    def service_active(self, service: int, day: date) -> bool:
        k = (day - self.first_day).days
        if not 0 <= k < self.num_days:
            return False
        return bool(self.services[service][k >> 3] & (1 << (k & 7)))


def read_pack(data: bytes) -> Pack:
    sec = read_container(data)
    for tag in (b"META", b"STRS", b"CAL ", b"AGCY", b"STOP", b"ROUT", b"PATT", b"XFER"):
        if tag not in sec:
            raise PackError(f"missing section {tag!r}")

    r = Reader(sec[b"META"])
    meta = {}
    for _ in range(r.u()):
        k = r.string()
        meta[k] = r.string()

    r = Reader(sec[b"STRS"])
    strings = [r.string() for _ in range(r.u())]
    S = strings.__getitem__

    r = Reader(sec[b"CAL "])
    base_day, num_days, n = r.u(), r.u(), r.u()
    nbytes = (num_days + 7) // 8
    services = [r.raw(nbytes) for _ in range(n)]

    r = Reader(sec[b"AGCY"])
    agencies = [(S(r.u()), S(r.u()), S(r.u()), S(r.u())) for _ in range(r.u())]

    r = Reader(sec[b"STOP"])
    stops = []
    lat = lon = 0
    for _ in range(r.u()):
        lat += r.z()
        lon += r.z()
        stops.append(Stop(lat / 1e6, lon / 1e6, S(r.u()), S(r.u()), S(r.u()), S(r.u()), S(r.u()), r.u(), r.u()))

    r = Reader(sec[b"ROUT"])
    routes = []
    for _ in range(r.u()):
        short, long_, rtype, color, text = S(r.u()), S(r.u()), r.u(), r.u(), r.u()
        routes.append(Route(short, long_, rtype, color - 1 if color else None, text - 1 if text else None, r.u(), S(r.u())))

    r = Reader(sec[b"PATT"])
    patterns = []
    for _ in range(r.u()):
        route, headsign, k = r.u(), S(r.u()), r.u()
        pstops = [r.u()]
        for _ in range(k - 1):
            pstops.append(pstops[-1] + r.z())
        flags = [r.byte() for _ in range(k)] if r.byte() else [0] * k
        profiles = []
        for _ in range(r.u()):
            prof = [0, r.u()]
            for _ in range(1, k):
                a = prof[-1] + r.u()
                prof += [a, a + r.u()]
            profiles.append(prof)
        trips = []
        start = 0
        for _ in range(r.u()):
            start += r.u()
            trips.append(Trip(start, r.u(), r.u(), S(r.u())))
        patterns.append(Pattern(route, headsign, pstops, flags, profiles, trips))

    if b"TACC" in sec:
        r = Reader(sec[b"TACC"])
        all_trips = [t for p in patterns for t in p.trips]
        if r.u() != len(all_trips):
            raise PackError("TACC trip count does not match PATT")
        for t in all_trips:
            t.wheelchair = r.byte()

    r = Reader(sec[b"XFER"])
    transfers = []
    for i in range(len(stops)):
        lst = []
        prev = i
        for j in range(r.u()):
            prev = prev + (r.z() if j == 0 else r.u())
            lst.append(Transfer(prev, r.u(), r.u()))
        transfers.append(lst)

    entrances = []
    if b"ENTR" in sec:
        r = Reader(sec[b"ENTR"])
        lat = lon = 0
        for _ in range(r.u()):
            lat += r.z()
            lon += r.z()
            entrances.append(Entrance(lat / 1e6, lon / 1e6, S(r.u()), S(r.u())))
        if b"ENTA" in sec:
            r = Reader(sec[b"ENTA"])
            if r.u() != len(entrances):
                raise PackError("ENTA entrance count does not match ENTR")
            for e in entrances:
                e.wheelchair = r.byte()

    known = {b"META", b"STRS", b"CAL ", b"AGCY", b"STOP", b"ROUT", b"PATT", b"XFER", b"TACC", b"ENTR", b"ENTA"}
    return Pack(
        meta, strings, base_day, num_days, services, agencies, stops, routes, patterns, transfers,
        [t for t in sec if t not in known], entrances,
    )
