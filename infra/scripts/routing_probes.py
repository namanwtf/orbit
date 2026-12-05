#!/usr/bin/env python3
"""The drives check-routing.sh tries on a region's routing tiles. Standard library only.

    routing_probes.py --bbox=W,S,E,N [--poly REGION.poly] [--search INDEX.json] [--places N]

Prints one probe per line, "<label>\\t<request JSON>" (a Valhalla route request:
auto costing, OSRM format). check-routing.sh tries them in order and stops at
the first that routes, then checks its driving side.

  1. The centre of the region's box, to a point a tenth of the box further
     north-east: enough for a city region.
  2. The region's main places from its search index (data/search/<id>.json,
     build_search_index.py): entries of kind "city" (places tagged city or
     town), at most N (MAX_PLACES), best known first: the most names in the
     index (main name plus name variants; a big city has dozens of
     translations, a small town one or two), then index order. Without any
     city or town, its villages and suburbs (kind "area"); without those, its
     best-ranked entry of any kind.
     Only places inside the region count: inside its polygon (--poly, the
     profile's OSM_CLIP_POLY) or else its box. The region is cut out of a
     bigger extract along that polygon, and the cut completes every boundary
     relation that crosses the edge with all its members, so the capitals of
     the neighbours come along as admin_centre and label nodes. Quebec cut out
     of the Canada extract holds the place nodes of Toronto (Ontario's
     admin_centre) and Ottawa (Canada's), but no road within 35 km of Toronto.
     A drive goes from the place to the nearest other populated place in the
     region (kind "city" or "area": a town, suburb or village) NEAR_MIN_KM to
     NEAR_MAX_KM away, or else to a point OFFSET degrees east and north.

A region whose box centre and main places all fail to route has no usable
roads near any populated place: the check fails, as it should.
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
#: Kinds of the search index that are populated places.
CITY, AREA = "city", "area"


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


def main_places(inside, limit=MAX_PLACES):
    """The places to start a drive from, best first (see the module docstring)."""
    for kind in (CITY, AREA):
        tier = [p for p in inside if p["kind"] == kind]
        if tier:
            return sorted(tier, key=lambda p: (-p["names"], p["order"]))[:limit]
    return sorted(inside, key=lambda p: (-p["rank"], p["order"]))[:limit]


def drive_end(start, inside):
    """Where a drive from `start` ends: the nearest other populated place NEAR_MIN_KM to
    NEAR_MAX_KM away, else OFFSET from it. Returns ((lon, lat), that place or None)."""
    here = (start["lon"], start["lat"])
    best, best_d = None, None
    for p in inside:
        if p["kind"] not in (CITY, AREA):
            continue
        d = km(here, (p["lon"], p["lat"]))
        if NEAR_MIN_KM <= d <= NEAR_MAX_KM and (best_d is None or d < best_d):
            best, best_d = p, d
    if best:
        return (best["lon"], best["lat"]), best
    return (here[0] + OFFSET[0], here[1] + OFFSET[1]), None


def request(a, b):
    return {"locations": [{"lon": round(a[0], 6), "lat": round(a[1], 6)},
                          {"lon": round(b[0], 6), "lat": round(b[1], 6)}],
            "costing": "auto", "format": "osrm"}


def label_text(name):
    # One line, no tabs: the label shares a line with the request.
    return " ".join(str(name).split()) or "?"


def probes(bbox, items=(), region=None, limit=MAX_PLACES):
    """[(label, request)] in the order to try them."""
    w, s, e, n = bbox
    centre = ((w + e) / 2, (s + n) / 2)
    out = [(f"the centre of the box ({centre[0]:.5f}, {centre[1]:.5f})",
            request(centre, (centre[0] + (e - w) / 10, centre[1] + (n - s) / 10)))]
    region = region or G.bbox_boundary(*bbox)
    inside = places(items, region)
    for p in main_places(inside, limit):
        end, to = drive_end(p, inside)
        where = f"{label_text(p['name'])} ({p['lon']:.5f}, {p['lat']:.5f})"
        out.append((f"{where} to {label_text(to['name'])}" if to else where,
                    request((p["lon"], p["lat"]), end)))
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--bbox", required=True, type=parse_bbox, help="the region's box, W,S,E,N")
    ap.add_argument("--poly", default="", help="the region's .poly outline (OSM_CLIP_POLY); else the box")
    ap.add_argument("--search", default="", help="the region's search index (data/search/<id>.json)")
    ap.add_argument("--places", type=int, default=MAX_PLACES, help="how many main places to try")
    a = ap.parse_args(argv)
    for label, req in probes(a.bbox, read_items(a.search), boundary(a.bbox, a.poly), a.places):
        print(f"{label}\t{json.dumps(req, ensure_ascii=False)}")


if __name__ == "__main__":
    main()
