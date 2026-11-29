"""Synthetic city GTFS for router benchmarks (no real data needed).

    python -m orbit_transit.synth OUT_DIR [--size 40] [--lat 52.37 --lon 4.90 --tz Europe/Amsterdam]

An N x N grid of stops 280 m apart (so neighbours get walking transfers); a bus line along every row and column in
both directions (every 8 min, 05:00-24:30, slower at peak hours so trips get
distinct time profiles; a third of trips get per-hop jitter, like real
feeds) and a metro line on every fifth row/column (every
4 min, every third stop). Size 40 gives 1,600 stops and ~1.5 million stop
times (a ~750 KiB pack), roughly a large city.
"""

from __future__ import annotations

import argparse
import csv
import math
import random
from pathlib import Path


def fmt(t: int) -> str:
    return f"{t // 3600:02d}:{t // 60 % 60:02d}:{t % 60:02d}"


def write_city(out: Path, size: int = 40, lat0: float = 52.37, lon0: float = 4.90, tz: str = "Europe/Amsterdam", seed: int = 1) -> None:
    rng = random.Random(seed)
    out.mkdir(parents=True, exist_ok=True)
    spacing = 280
    dlat = spacing / 111_320
    dlon = dlat / math.cos(math.radians(lat0))

    def sid(r: int, c: int) -> str:
        return f"S{r}_{c}"

    def w(name: str, header: list[str], rows) -> None:
        with open(out / name, "w", encoding="utf-8", newline="") as f:
            cw = csv.writer(f)
            cw.writerow(header)
            cw.writerows(rows)

    w("agency.txt", ["agency_id", "agency_name", "agency_url", "agency_timezone"], [["SY", "Synthetic Transit", "https://example.org/synthetic", tz]])
    w(
        "stops.txt",
        ["stop_id", "stop_name", "stop_lat", "stop_lon"],
        [
            [sid(r, c), f"Street {r} / Avenue {c}", f"{lat0 + (r - size / 2) * dlat:.6f}", f"{lon0 + (c - size / 2) * dlon:.6f}"]
            for r in range(size)
            for c in range(size)
        ],
    )
    w(
        "calendar.txt",
        ["service_id", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "start_date", "end_date"],
        [["WK", 1, 1, 1, 1, 1, 0, 0, "20260101", "20261231"], ["WE", 0, 0, 0, 0, 0, 1, 1, "20260101", "20261231"]],
    )
    lines = []  # (route_id, short, type, color, stops)
    for i in range(size):
        lines.append((f"BR{i}", f"{100 + i}", 3, "0055A4", [sid(i, c) for c in range(size)]))
        lines.append((f"BC{i}", f"{200 + i}", 3, "16A34A", [sid(r, i) for r in range(size)]))
        if i % 5 == 2:
            lines.append((f"MR{i}", f"M{i}", 1, "E3001B", [sid(i, c) for c in range(0, size, 3)]))
            lines.append((f"MC{i}", f"N{i}", 1, "7C3AED", [sid(r, i) for r in range(0, size, 3)]))
    w(
        "routes.txt",
        ["route_id", "agency_id", "route_short_name", "route_long_name", "route_type", "route_color"],
        [[rid, "SY", short, f"Line {short}", rtype, color] for rid, short, rtype, color, _ in lines],
    )
    trips = []
    times = []
    for rid, _short, rtype, _color, stops in lines:
        metro = rtype == 1
        headway = 240 if metro else 480
        hop = 3 * spacing / (30 / 3.6) if metro else spacing / (18 / 3.6)
        dwell = 30 if metro else 15
        for direction, seq in ((0, stops), (1, stops[::-1])):
            for service, first, last, hw in (("WK", 5 * 3600, 24 * 3600 + 1800, headway), ("WE", 7 * 3600, 24 * 3600, headway * 2)):
                t0 = first + rng.randrange(0, hw)
                n = 0
                while t0 + n * hw <= last:
                    start = t0 + n * hw
                    tid = f"{rid}-{direction}-{service}-{n}"
                    trips.append([rid, service, tid, f"to {seq[-1]}", direction])
                    peak = (7 * 3600 <= start <= 9 * 3600 or 16 * 3600 <= start <= 18 * 3600) and not metro
                    factor = 1.35 if peak else 1.0
                    jitter = rng.random() < 0.33
                    t = start
                    for k, s in enumerate(seq):
                        if k:
                            t += int(hop * factor) + (rng.randrange(-15, 16) if jitter else 0)
                        times.append([tid, fmt(t), fmt(t + dwell if 0 < k < len(seq) - 1 else t), s, k + 1])
                        if 0 < k < len(seq) - 1:
                            t += dwell
                    n += 1
    w("trips.txt", ["route_id", "service_id", "trip_id", "trip_headsign", "direction_id"], trips)
    w("stop_times.txt", ["trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence"], times)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("out")
    ap.add_argument("--size", type=int, default=40)
    ap.add_argument("--lat", type=float, default=52.37)
    ap.add_argument("--lon", type=float, default=4.90)
    ap.add_argument("--tz", default="Europe/Amsterdam")
    a = ap.parse_args()
    write_city(Path(a.out), a.size, a.lat, a.lon, a.tz)


if __name__ == "__main__":
    main()
