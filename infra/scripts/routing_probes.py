#!/usr/bin/env python3
"""The drives check-routing.sh tries on a region's routing tiles. Standard library only.

    routing_probes.py --bbox=W,S,E,N [--poly REGION.poly] [--search INDEX.json] [--places N] [--ends N]

Prints one drive per line, "<label>\\t<request JSON>" (a Valhalla route request:
auto costing, OSRM format), then "\\t<label>\\t<request JSON>" for each other end
of the same drive to try when that one gets "Impossible route between points"
(see below). check-routing.sh tries the drives in order and checks the driving
side of those that route.

  1. The centre of the region's box, to a point a tenth of the box further
     north-east: enough for a city region. When the centre lies outside the
     region's polygon (a region of separate pieces, such as Dadra and Nagar
     Haveli and Daman and Diu, whose box is mostly other states and sea), the
     middle of the polygon's largest piece instead, to a tenth of that piece's
     box further north-east.
  2. The region's main places from its search index (data/search/<id>.json,
     build_search_index.py): entries of kind "city" (places tagged city or
     town), at most N (MAX_PLACES), the main population centres first: the
     most OSM entries (streets, addresses, shops; not place names) within
     about DENSITY_KM, then the most names in the index (main name plus name
     variants), then index order. Without any city or town, its villages and
     suburbs (kind "area"); without those, its best-ranked entry of any kind.
     Only places inside the region count: inside its polygon (--poly, the
     profile's OSM_CLIP_POLY) or else its box. The region is cut out of a
     bigger extract along that polygon, and the cut completes every boundary
     relation that crosses the edge with all its members, so the capitals of
     the neighbours come along as admin_centre and label nodes. Quebec cut out
     of the Canada extract holds the place nodes of Toronto (Ontario's
     admin_centre) and Ottawa (Canada's), but no road within 35 km of Toronto.
     A drive stays on the start's own patch of mapped land: the OSM entries of
     the index on a grid of about PATCH_DEG (~550 m) cells, where cells that
     touch are one patch, so a strait or a stretch of sea without entries
     separates two patches. A small island without a road or ferry link (Wuqiu
     off Taiwan, 2026-12-11: its drive went to a village on the next islet,
     "Impossible route between points") is a patch of its own. The drive goes
     from the place to the nearest other populated place of its patch in the
     region (kind "city" or "area": a town, suburb or village) NEAR_MIN_KM to
     NEAR_MAX_KM away, else to the farthest OSM entry of its patch at most
     NEAR_MAX_KM away (at least PATCH_MIN_KM: an islet may be smaller than
     NEAR_MIN_KM), else, when its patch has no other entry (a place node
     without streets), to a point OFFSET degrees east and north.
     The patches cannot split a strait narrower than about two cells: Gulangyu,
     a car-free island 600 m off Xiamen, has entries on both shores close
     enough to touch, so Siming's drive (2026-12-15) went to a village on it and
     got "Impossible route between points". Only the routing graph knows which
     roads connect, so each drive carries up to MAX_ENDS ends: the nearest
     populated places of the patch, nearest first, each at least END_SPREAD_KM
     from the ends before it (ends close together tend to share one piece of
     road network: an island, a car-free old town), then the farthest mapped
     point of the patch. check-routing.sh tries the next end only when Valhalla
     answers "Impossible route between points": both ends lie on roads, but no
     road joins them. Any other error (no road within reach of an end) fails
     the drive at once, and so does a drive whose every end is impossible.

A region whose box centre and main places all fail to route has no usable
roads near any populated place: the check fails, as it should. Routing tiles
that miss part of the mainland still fail it: a main place there has its
streets in the index (the index comes from the OSM data, not from the tiles),
so it is still picked and its drive does not route.
"""
import argparse
import importlib.util
import json
import math
import os
import sys

#: At most this many places from the search index are tried.
MAX_PLACES = 3
#: The drive from a place ends at the nearest other place this far away (km).
NEAR_MIN_KM = 1.0
NEAR_MAX_KM = 20.0
#: Otherwise it ends this far east and north of the place (degrees, ~2-3 km).
OFFSET = (0.03, 0.02)
#: A drive has at most this many ends, tried in turn while Valhalla finds no road between
#: the start and the end ("Impossible route between points"), each this far from the others (km).
MAX_ENDS = 3
END_SPREAD_KM = 1.0
#: Kinds of the search index that are populated places.
CITY, AREA = "city", "area"
#: The patch grid: cells PATCH_DEG high (~550 m), as wide on the ground (see DataGrid).
PATCH_DEG = 0.005
#: A place's size: the OSM entries that are not place names within about this distance (km).
DENSITY_KM = 2.0
#: A drive to a mapped point of the start's patch is at least this long (km).
PATCH_MIN_KM = 0.1
#: Ground distance of a degree of latitude (km).
KM_PER_DEG = 111.2


def _border_gateways():
    # The region boundary (polygon or box) and its .poly reader live in border_gateways.py.
    # Loaded by path: scripts run with python3 -I, which leaves the script's folder off sys.path.
    spec = importlib.util.spec_from_file_location(
        "border_gateways", os.path.join(os.path.dirname(os.path.abspath(__file__)), "border_gateways.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


G = _border_gateways()


def parse_bbox(text):
    w, s, e, n = (float(v) for v in text.split(","))
    if not (w < e and s < n):
        raise ValueError(f"not a W,S,E,N box: {text}")
    return w, s, e, n


def boundary(bbox, poly=None):
    """The region's outline: its polygon when there is a usable one, else its box."""
    if poly and os.path.isfile(poly):
        try:
            return G.Boundary(G.read_poly(poly))
        except (OSError, ValueError) as e:
            print(f"warning: {poly}: {e}; the box is used instead", file=sys.stderr)
    return G.bbox_boundary(*bbox)


def km(a, b):
    """Distance between two (lon, lat) points, km (equirectangular; fine at these distances)."""
    x = math.radians(b[0] - a[0]) * math.cos(math.radians((a[1] + b[1]) / 2))
    y = math.radians(b[1] - a[1])
    return 6371.0 * math.hypot(x, y)


def read_items(path):
    """The search index's rows, or [] when there is no readable index."""
    if not path or not os.path.isfile(path):
        return []
    try:
        with open(path, encoding="utf-8") as f:
            items = json.load(f).get("items", [])
    except (OSError, ValueError, AttributeError) as e:
        print(f"warning: {path}: {e}; no places to try", file=sys.stderr)
        return []
    return items if isinstance(items, list) else []


def _num(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v)


def is_overture(row):
    return isinstance(row[-1], dict) and row[-1].get("s") == "o"


class DataGrid:
    """The search index's OSM entries on a grid of cells PATCH_DEG high and as wide on the
    ground at latitude lat0. Overture rows are left out: they come from outside the OSM
    extract, so they say nothing about the roads in it. Per cell: how many entries are not
    place names (streets, addresses, shops), and one entry's position (a mapped point)."""

    def __init__(self, items, lat0, cell=PATCH_DEG):
        self.dy = cell
        self.dx = cell / max(math.cos(math.radians(lat0)), 0.2)
        self.cell_km = cell * KM_PER_DEG
        self.cells = {}
        for it in items:
            if not (isinstance(it, list) and len(it) >= 5 and _num(it[2]) and _num(it[3])) or is_overture(it):
                continue
            k = self.key(it[2], it[3])
            c = self.cells.get(k)
            if c is None:
                c = self.cells[k] = [0, (it[2], it[3])]
            if it[1] not in (CITY, AREA):
                c[0] += 1

    def key(self, lon, lat):
        return math.floor(lon / self.dx), math.floor(lat / self.dy)

    def _reach(self, km):
        return max(1, math.ceil(km / self.cell_km))

    def density(self, lon, lat, km=DENSITY_KM):
        """OSM entries that are not place names in the cells within about km of the point."""
        (x, y), r = self.key(lon, lat), self._reach(km)
        cells = self.cells
        return sum(cells[(i, j)][0] for i in range(x - r, x + r + 1) for j in range(y - r, y + r + 1)
                   if (i, j) in cells)

    def patch(self, lon, lat, km=NEAR_MAX_KM):
        """The cells of the point's patch (cells with OSM entries that touch, the 8 around
        each) within about km of it; always holds the point's own cell."""
        start, r = self.key(lon, lat), self._reach(km)
        seen, todo = {start}, [start]
        while todo:
            x, y = todo.pop()
            for i in (x - 1, x, x + 1):
                for j in (y - 1, y, y + 1):
                    k = (i, j)
                    if k not in seen and k in self.cells and abs(i - start[0]) <= r and abs(j - start[1]) <= r:
                        seen.add(k)
                        todo.append(k)
        return seen


def places(items, region):
    """Distinct places of the index inside the region, as dicts with name, kind, lon, lat,
    rank, names (rows at the same point with the same kind: the main name and its
    variants) and order (the main row's position)."""
    found = {}
    for i, it in enumerate(items):
        if not (isinstance(it, list) and len(it) >= 5 and isinstance(it[0], str) and isinstance(it[1], str)
                and _num(it[2]) and _num(it[3]) and _num(it[4])):
            continue
        key = (it[1], it[2], it[3])
        p = found.get(key)
        if p:
            p["names"] += 1
            continue
        found[key] = {"name": it[0], "kind": it[1], "lon": it[2], "lat": it[3], "rank": it[4],
                      "names": 1, "order": i}
    return [p for p in found.values() if region.contains(p["lon"], p["lat"])]


def main_places(inside, limit=MAX_PLACES, grid=None):
    """The places to start a drive from, best first (see the module docstring); with a
    DataGrid, the most OSM entries around a place first (the main population centres)."""
    def size(p):
        return grid.density(p["lon"], p["lat"]) if grid else 0

    for kind in (CITY, AREA):
        tier = [p for p in inside if p["kind"] == kind]
        if tier:
            return sorted(tier, key=lambda p: (-size(p), -p["names"], p["order"]))[:limit]
    return sorted(inside, key=lambda p: (-size(p), -p["rank"], p["order"]))[:limit]


def drive_ends(start, inside, grid=None, limit=MAX_ENDS):
    """The ends of a drive from `start`, in the order to try them: the nearest other
    populated places NEAR_MIN_KM to NEAR_MAX_KM away (with a DataGrid: on the start's
    patch), each at least END_SPREAD_KM from the ends before it, then the farthest mapped
    point of its patch PATCH_MIN_KM to NEAR_MAX_KM away; at most `limit`. When there is
    neither, OFFSET from the start. Returns [((lon, lat), that place, a {"name": …} for a
    mapped point, or None)]."""
    here = (start["lon"], start["lat"])
    patch = grid.patch(*here) if grid else None
    near = []
    for p in inside:
        if p["kind"] not in (CITY, AREA):
            continue
        if patch is not None and grid.key(p["lon"], p["lat"]) not in patch:
            continue
        d = km(here, (p["lon"], p["lat"]))
        if NEAR_MIN_KM <= d <= NEAR_MAX_KM:
            near.append((d, p["order"], p))
    ends = []

    def add(point, to):
        if len(ends) < limit and all(km(point, e) >= END_SPREAD_KM for e, _ in ends):
            ends.append((point, to))

    for _, _, p in sorted(near, key=lambda t: t[:2]):
        add((p["lon"], p["lat"]), p)
    if patch is not None:
        far, far_d = None, None
        for k in patch:
            c = grid.cells.get(k)
            if not c:
                continue
            d = km(here, c[1])
            if PATCH_MIN_KM <= d <= NEAR_MAX_KM and (far_d is None or d > far_d):
                far, far_d = c[1], d
        if far:
            add(far, {"name": f"a mapped point ({far[0]:.5f}, {far[1]:.5f})"})
    return ends or [((here[0] + OFFSET[0], here[1] + OFFSET[1]), None)]


def drive_end(start, inside, grid=None):
    """The first end of a drive from `start` (see drive_ends): ((lon, lat), place or None)."""
    return drive_ends(start, inside, grid, 1)[0]


def ring_area(ring):
    """Shoelace area of a ring (square degrees; only compared with other rings)."""
    return abs(sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(ring, ring[1:] + ring[:1]))) / 2


def ring_middle(ring, samples=16):
    """A point inside the ring near its centroid: the centroid when it is inside, else the
    inside point of a samples x samples grid over the ring's box nearest to it (None if none)."""
    inner = G.Boundary([ring])
    n = len(ring)
    a = sum(ring[i][0] * ring[(i + 1) % n][1] - ring[(i + 1) % n][0] * ring[i][1] for i in range(n)) / 2
    if a:
        cx = sum((ring[i][0] + ring[(i + 1) % n][0]) * (ring[i][0] * ring[(i + 1) % n][1]
                 - ring[(i + 1) % n][0] * ring[i][1]) for i in range(n)) / (6 * a)
        cy = sum((ring[i][1] + ring[(i + 1) % n][1]) * (ring[i][0] * ring[(i + 1) % n][1]
                 - ring[(i + 1) % n][0] * ring[i][1]) for i in range(n)) / (6 * a)
    else:
        cx, cy = sum(p[0] for p in ring) / n, sum(p[1] for p in ring) / n
    if inner.contains(cx, cy):
        return cx, cy
    w, s, e, nn = inner.bbox
    pts = [(w + (e - w) * (i + 0.5) / samples, s + (nn - s) * (j + 0.5) / samples)
           for i in range(samples) for j in range(samples)]
    pts = [p for p in pts if inner.contains(*p)]
    return min(pts, key=lambda p: (p[0] - cx) ** 2 + (p[1] - cy) ** 2) if pts else None


def centre_drive(bbox, region):
    """(label, start, end) of the first drive: from the centre of the box, or, when that lies
    outside the region's polygon, from the middle of the polygon's largest piece."""
    w, s, e, n = bbox
    centre = ((w + e) / 2, (s + n) / 2)
    box_drive = (f"the centre of the box ({centre[0]:.5f}, {centre[1]:.5f})", centre,
                 (centre[0] + (e - w) / 10, centre[1] + (n - s) / 10))
    if region is None or region.contains(*centre):
        return box_drive
    rings = getattr(region, "rings", None) or []
    for ring in sorted(rings, key=ring_area, reverse=True):
        mid = ring_middle(ring)
        if mid:
            xs, ys = [p[0] for p in ring], [p[1] for p in ring]
            return (f"the middle of the region's largest piece ({mid[0]:.5f}, {mid[1]:.5f})", mid,
                    (mid[0] + (max(xs) - min(xs)) / 10, mid[1] + (max(ys) - min(ys)) / 10))
    return box_drive


def request(a, b):
    return {"locations": [{"lon": round(a[0], 6), "lat": round(a[1], 6)},
                          {"lon": round(b[0], 6), "lat": round(b[1], 6)}],
            "costing": "auto", "format": "osrm"}


def label_text(name):
    # One line, no tabs: the label shares a line with the request.
    return " ".join(str(name).split()) or "?"


def probes(bbox, items=(), region=None, limit=MAX_PLACES, ends=MAX_ENDS):
    """[(label, request, [(label, request) of the drive's other ends])] in the order to try them."""
    w, s, e, n = bbox
    label, start, end = centre_drive(bbox, region)
    out = [(label, request(start, end), [])]
    region = region or G.bbox_boundary(*bbox)
    inside = places(items, region)
    grid = DataGrid(items, (s + n) / 2) if inside else None
    for p in main_places(inside, limit, grid):
        where = f"{label_text(p['name'])} ({p['lon']:.5f}, {p['lat']:.5f})"
        drives = [(f"{where} to {label_text(to['name'])}" if to else where, request((p["lon"], p["lat"]), end))
                  for end, to in drive_ends(p, inside, grid, ends)]
        out.append((*drives[0], drives[1:]))
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--bbox", required=True, type=parse_bbox, help="the region's box, W,S,E,N")
    ap.add_argument("--poly", default="", help="the region's .poly outline (OSM_CLIP_POLY); else the box")
    ap.add_argument("--search", default="", help="the region's search index (data/search/<id>.json)")
    ap.add_argument("--places", type=int, default=MAX_PLACES, help="how many main places to try")
    ap.add_argument("--ends", type=int, default=MAX_ENDS, help="how many ends a drive may try")
    a = ap.parse_args(argv)
    for label, req, more in probes(a.bbox, read_items(a.search), boundary(a.bbox, a.poly), a.places, max(1, a.ends)):
        print("\t".join(f"{lab}\t{json.dumps(r, ensure_ascii=False)}" for lab, r in [(label, req)] + more))


if __name__ == "__main__":
    main()
