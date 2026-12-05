#!/usr/bin/env python3
"""Border gateways: the points where major roads cross a region's boundary.

Orbit routes on the phone with one region's Valhalla tiles at a time, and tiles
built separately for two regions cannot be merged (node and edge numbers
inside a tile differ). A trip between two downloaded regions is therefore
routed in two (or three) parts, each with its own region's tiles, and joined
at a gateway: a point on a road that both regions' tiles contain. The pack's
clip keeps every road that crosses the region's boundary whole (osmium
`--strategy smart` / complete ways), so a road leaving region A is also in the
tiles of a neighbour B that reaches the same road, and the point where it
crosses A's boundary routes in both.

Input:  GeoJSONSeq of highway ways (`osmium export` of
        `w/highway=motorway,trunk,primary,secondary,tertiary`).
Output: JSON {"v":1,"items":[["gateway", lon, lat, label, extra], ...]} that
        build_features_index.py adds to the region's features index as kind
        "gateway". label = the road's ref or name; extra is `;`-separated
        `key=value` fields:

            hw=primary    the road class (motorway, trunk, primary, secondary, tertiary)
            d=out|in|both which way the road may be driven across the boundary:
                          out = only out of the region, in = only into it, both = two-way
            b=123         bearing in degrees (0 north, clockwise) of the road at the
                          crossing, in the direction OUT of the region

Boundary: the region's polygon (--poly, an Osmosis .poly file), else its
bounding box (--bbox W,S,E,N). Only the outer rings of a polygon are used.
Two crossings of the same direction and class within CELL_DEG of one another
(the two lanes of one road, a road split into several ways) are one gateway.
Standard library only; © OpenStreetMap contributors, ODbL.

    python3 -I border_gateways.py ways.geojsonseq gateways.json --poly region.poly
    python3 -I border_gateways.py ways.geojsonseq gateways.json --bbox 76.8,28.3,77.6,28.9
"""
import argparse
import json
import math
import sys

#: Road classes that become gateways, most important first.
CLASSES = ("motorway", "trunk", "primary", "secondary", "tertiary")
RANK = {c: i for i, c in enumerate(CLASSES)}
#: Crossings of one direction and class closer together than this (degrees, ~500 m) are one.
CELL_DEG = 0.005
#: The most gateways one region lists (the most important roads win).
MAX_GATEWAYS = 3000
#: Latitude bands the boundary's edges are bucketed in, for the point-in-polygon test.
BAND_DEG = 0.02


class Boundary:
    """The outer rings of a region polygon, with a banded edge index for fast point tests."""

    def __init__(self, rings):
        self.rings = [r for r in rings if len(r) >= 3]
        if not self.rings:
            raise ValueError("the boundary has no ring with three points")
        self.bands = {}
        for ring in self.rings:
            for i in range(len(ring)):
                a, b = ring[i], ring[(i + 1) % len(ring)]
                if a[1] == b[1]:
                    continue
                lo, hi = sorted((a[1], b[1]))
                for band in range(math.floor(lo / BAND_DEG), math.floor(hi / BAND_DEG) + 1):
                    self.bands.setdefault(band, []).append((a, b))
        xs = [p[0] for r in self.rings for p in r]
        ys = [p[1] for r in self.rings for p in r]
        self.bbox = (min(xs), min(ys), max(xs), max(ys))

    def contains(self, x, y):
        x0, y0, x1, y1 = self.bbox
        if x < x0 or x > x1 or y < y0 or y > y1:
            return False
        inside = False
        for a, b in self.bands.get(math.floor(y / BAND_DEG), ()):
            if (a[1] > y) != (b[1] > y) and x < a[0] + (y - a[1]) * (b[0] - a[0]) / (b[1] - a[1]):
                inside = not inside
        return inside


def bbox_boundary(w, s, e, n):
    return Boundary([[(w, s), (e, s), (e, n), (w, n)]])


def read_poly(path):
    """The outer rings of an Osmosis .poly file ("!"-prefixed sections are holes and are left out)."""
    rings, ring, hole = [], None, False
    with open(path, encoding="utf-8") as f:
        lines = [ln.strip() for ln in f]
    for ln in lines[1:]:
        if not ln:
            continue
        if ln.upper() == "END":
            if ring is not None:
                if not hole:
                    rings.append(ring)
                ring = None
            continue
        parts = ln.split()
        if len(parts) == 2:
            try:
                p = (float(parts[0]), float(parts[1]))
            except ValueError:
                p = None
            if p is not None and ring is not None:
                ring.append(p)
                continue
        # A section header: a name, "!" marks a hole.
        ring = []
        hole = ln.startswith("!")
    return rings


def oneway_of(p):
    """1 one-way forward, -1 one-way backward, 0 two-way (the rules of build_features_index.oneway_of)."""
    v = p.get("oneway")
    if v in ("yes", "true", "1"):
        return 1
    if v in ("-1", "reverse"):
        return -1
    if v == "no":
        return 0
    return 1 if p.get("highway") == "motorway" or p.get("junction") in ("roundabout", "circular") else 0


def bearing(a, b):
    """Initial bearing in whole degrees from a to b (lon, lat), 0 north, clockwise."""
    p1, p2 = math.radians(a[1]), math.radians(b[1])
    dl = math.radians(b[0] - a[0])
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return int(round((math.degrees(math.atan2(y, x)) + 360) % 360)) % 360


def crossing_point(boundary, inside, outside, steps=28):
    """Where the segment from a point inside to one outside leaves the boundary (bisection)."""
    lo, hi = inside, outside
    for _ in range(steps):
        mid = ((lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2)
        if boundary.contains(*mid):
            lo = mid
        else:
            hi = mid
    return lo


def clean(v, limit=40):
    v = (v or "").replace(";", ",").replace("=", " ").strip()
    return v[:limit]


def way_crossings(feature, boundary):
    """Rows (rank, lon, lat, label, hw, direction, bearing) for each time a way crosses the boundary."""
    p = feature.get("properties") or {}
    hw = p.get("highway")
    geom = feature.get("geometry") or {}
    if hw not in RANK or geom.get("type") != "LineString":
        return []
    coords = [(c[0], c[1]) for c in geom.get("coordinates") or [] if len(c) >= 2]
    if len(coords) < 2:
        return []
    one = oneway_of(p)
    label = clean(p.get("ref") or p.get("name:en") or p.get("name"))
    flags = [boundary.contains(x, y) for x, y in coords]
    out = []
    for i in range(len(coords) - 1):
        if flags[i] == flags[i + 1]:
            continue
        a, b = coords[i], coords[i + 1]
        leaving = flags[i]  # forward along the way leaves the region
        inside, outside = (a, b) if leaving else (b, a)
        pt = crossing_point(boundary, inside, outside)
        if one == 0:
            d = "both"
        elif (one == 1) == leaving:
            d = "out"
        else:
            d = "in"
        out.append((RANK[hw], round(pt[0], 5), round(pt[1], 5), label, hw, d, bearing(inside, outside)))
    return out


def gateway_rows(features, boundary):
    """The gateway rows of a region: every crossing, merged per direction and class, best roads first."""
    best = {}
    for feat in features:
        for rank, x, y, label, hw, d, b in way_crossings(feat, boundary):
            key = (d, hw, math.floor(x / CELL_DEG), math.floor(y / CELL_DEG))
            old = best.get(key)
            # Of two crossings in one cell the one with a name wins, then the first seen.
            if old is None or (not old[3] and label):
                best[key] = (rank, x, y, label, hw, d, b)
    rows = sorted(best.values(), key=lambda r: (r[0], r[1], r[2], r[5]))[:MAX_GATEWAYS]
    return [["gateway", x, y, label, f"hw={hw};d={d};b={b}"] for _rank, x, y, label, hw, d, b in rows]


def read(src):
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if line:
                yield json.loads(line)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("ways")
    ap.add_argument("out")
    ap.add_argument("--poly", help="the region's .poly file (used when it exists)")
    ap.add_argument("--bbox", help="W,S,E,N (used without a polygon)")
    args = ap.parse_args(argv)
    boundary = None
    if args.poly:
        try:
            rings = read_poly(args.poly)
            boundary = Boundary(rings) if rings else None
        except (OSError, ValueError) as e:
            print(f"border gateways: cannot use {args.poly} ({e}); using the bounding box", file=sys.stderr)
    if boundary is None:
        if not args.bbox:
            sys.exit("border gateways: give --poly or --bbox")
        w, s, e, n = (float(v) for v in args.bbox.split(","))
        boundary = bbox_boundary(w, s, e, n)
    rows = gateway_rows(read(args.ways), boundary)
    with open(args.out, "w", encoding="utf-8") as f:
        json.dump({"v": 1, "items": rows}, f, ensure_ascii=False, separators=(",", ":"))
    by = {}
    for r in rows:
        by[r[4].split(";")[0]] = by.get(r[4].split(";")[0], 0) + 1
    print(f"{len(rows)} border gateways → {args.out}: {by}", file=sys.stderr)


if __name__ == "__main__":
    main()
