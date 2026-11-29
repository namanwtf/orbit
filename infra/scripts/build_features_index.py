#!/usr/bin/env python3
"""Road features for navigation (cameras, tolls, services, exits, parking, fuel, EV charging).

Input:  GeoJSONSeq from `osmium export` of the filtered features.
Output: JSON {"v":1,"items":[[kind, lon, lat, label, extra], ...]}
        label = name/ref; extra = short tags string (e.g. "fee,underground" for parking,
        "maxspeed=60" for cameras). © OpenStreetMap contributors, ODbL.

Service areas (kinds "services" and "rest_area") carry what they offer in
"extra", as `;`-separated `key=value` fields (empty when nothing is known):

    a=pfctrsh       amenities, one letter each, always in this order:
                    p parking, f fuel, c EV charging, t toilets,
                    r food (restaurant, fast food, café, food court), s shop, h hotel
    fuel=Sinopec    fuel brand (else operator); two different ones joined by " / "
    ev=State Grid   charging operator (else brand), the same way

e.g. "a=pfctrs;fuel=Sinopec;ev=State Grid". Fields that are not known are left
out, unknown keys are to be ignored by readers, and values never contain ";"
or "=". The amenities come from the area's own tags (toilets=yes, fuel=yes, …)
and from the OSM objects inside the area (or within SERVICE_RADIUS_M of a
service area mapped as a node): amenity=fuel, charging_station, toilets,
restaurant, fast_food, cafe, food_court, parking; shop=*; tourism=hotel, motel.
Indexes built before this format have "" there, which readers treat as
"amenities unknown". Toll booths (barrier=toll_booth) are kind "toll" with
their name as the label.
"""
import json
import math
import sys
from collections import Counter

#: A service area mapped as a single node: amenities within this distance belong to it.
SERVICE_RADIUS_M = 150.0
#: Slack around a service area's outline (mapping is rarely exact at the edges).
AREA_SLACK_M = 30.0
#: Order of the amenity letters in "a=…".
AMENITY_ORDER = "pfctrsh"
FOOD = ("restaurant", "fast_food", "cafe", "food_court")
GRID_DEG = 0.01  # ~1 km cells for the service-area lookup


def centre(geom):
    t, c = geom["type"], geom["coordinates"]
    if t == "Point":
        return c
    ring = c[0] if t == "Polygon" else c[0][0] if t == "MultiPolygon" else c if t == "LineString" else None
    if not ring:
        return None
    xs = [p[0] for p in ring]
    ys = [p[1] for p in ring]
    return [(min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2]


def outer_rings(geom):
    """The outlines of an area: polygon outer rings, or a closed line (a way exported as a line)."""
    t, c = geom["type"], geom["coordinates"]
    if t == "Polygon":
        return [c[0]] if c else []
    if t == "MultiPolygon":
        return [p[0] for p in c if p]
    if t == "LineString" and len(c) >= 4 and c[0] == c[-1]:
        return [c]
    return []


def classify(p):
    if p.get("highway") == "speed_camera" or p.get("enforcement") == "maxspeed":
        return "camera", (f"maxspeed={p['maxspeed']}" if p.get("maxspeed") else "")
    if p.get("barrier") == "toll_booth":
        return "toll", ""
    if p.get("highway") in ("services", "rest_area"):
        return p["highway"], ""
    if p.get("highway") == "motorway_junction":
        return "exit", p.get("ref", "")
    if p.get("amenity") == "parking" and p.get("access") not in ("private", "no"):
        bits = []
        if p.get("fee") == "yes":
            bits.append("fee")
        if p.get("fee") == "no":
            bits.append("free")
        if p.get("parking") in ("underground", "multi-storey"):
            bits.append(p["parking"])
        if p.get("capacity"):
            bits.append(f"capacity={p['capacity']}")
        return "parking", ",".join(bits)
    if p.get("amenity") == "fuel":
        return "fuel", p.get("brand", "")
    if p.get("amenity") == "charging_station":
        return "charging", p.get("capacity", "")
    return None, ""


def yes(v):
    return v not in (None, "", "no", "none")


def own_amenities(p):
    """Amenity letters that a service area's own tags state (toilets=yes, fuel=yes…)."""
    out = set()
    if yes(p.get("parking")) or p.get("amenity") == "parking":
        out.add("p")
    if yes(p.get("fuel")) or p.get("amenity") == "fuel":
        out.add("f")
    if yes(p.get("charging_station")) or yes(p.get("charging")) or p.get("amenity") == "charging_station":
        out.add("c")
    if yes(p.get("toilets")) or p.get("amenity") == "toilets":
        out.add("t")
    if yes(p.get("restaurant")) or yes(p.get("food")) or p.get("amenity") in FOOD:
        out.add("r")
    if yes(p.get("shop")):
        out.add("s")
    if yes(p.get("hotel")) or yes(p.get("motel")):
        out.add("h")
    return out


def amenity_of(p):
    """What one OSM object offers a service area it stands in: (letters, fuel brand, charging operator)."""
    if p.get("highway") in ("services", "rest_area"):
        return set(), "", ""
    letters = set()
    fuel = ev = ""
    a = p.get("amenity")
    if a == "fuel":
        letters.add("f")
        fuel = p.get("brand") or p.get("operator") or ""
    elif a == "charging_station":
        letters.add("c")
        ev = p.get("operator") or p.get("brand") or ""
    elif a == "toilets":
        letters.add("t")
    elif a in FOOD:
        letters.add("r")
    elif a == "parking" and p.get("access") not in ("private", "no"):
        letters.add("p")
    if yes(p.get("shop")):
        letters.add("s")
    if p.get("tourism") in ("hotel", "motel"):
        letters.add("h")
    if yes(p.get("toilets")):
        letters.add("t")
    return letters, fuel, ev


def clean(v, limit=40):
    """A value for extra: one line, no field separators."""
    return " ".join(str(v).replace(";", " ").replace("=", " ").replace("|", " ").split())[:limit]


def encode_extra(letters, fuel, ev):
    """The service-area extra string (see the module doc)."""
    fields = []
    a = "".join(ch for ch in AMENITY_ORDER if ch in letters)
    if a:
        fields.append("a=" + a)
    for key, names in (("fuel", fuel), ("ev", ev)):
        # the most common names first; ties keep the order they were found in
        top = [n for n, _ in Counter(c for c in (clean(n) for n in names) if c).most_common(2)]
        if top:
            fields.append(key + "=" + " / ".join(top))
    return ";".join(fields)


def metres_to_deg(m, lat):
    dlat = m / 111_320.0
    dlon = m / (111_320.0 * max(0.1, math.cos(math.radians(lat))))
    return dlon, dlat


def inside(pt, ring):
    """Ray casting: is pt inside the ring (lon/lat, small areas)."""
    x, y = pt
    n = len(ring)
    hit = False
    j = n - 1
    for i in range(n):
        xi, yi = ring[i][0], ring[i][1]
        xj, yj = ring[j][0], ring[j][1]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / ((yj - yi) or 1e-12) + xi:
            hit = not hit
        j = i
    return hit


def near_ring(pt, ring, m):
    """Is pt within m metres of the ring's edge (equirectangular, fine at this scale)?"""
    k = math.cos(math.radians(pt[1]))
    px, py = pt[0] * k * 111_320.0, pt[1] * 111_320.0
    best = float("inf")
    for i in range(len(ring) - 1):
        ax, ay = ring[i][0] * k * 111_320.0, ring[i][1] * 111_320.0
        bx, by = ring[i + 1][0] * k * 111_320.0, ring[i + 1][1] * 111_320.0
        dx, dy = bx - ax, by - ay
        L = dx * dx + dy * dy
        t = 0.0 if L == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / L))
        best = min(best, math.hypot(px - (ax + t * dx), py - (ay + t * dy)))
    return best <= m


def metres(a, b):
    k = math.cos(math.radians((a[1] + b[1]) / 2))
    return math.hypot((a[0] - b[0]) * k, a[1] - b[1]) * 111_320.0


class ServiceArea:
    """A service area or rest area and what was found in it."""

    def __init__(self, pt, rings, props):
        self.pt = pt
        self.rings = rings
        self.letters = own_amenities(props)
        self.fuel = []
        self.ev = []
        if props.get("amenity") == "fuel":
            self.fuel.append(props.get("brand") or props.get("operator") or "")
        if rings:
            xs = [p[0] for r in rings for p in r]
            ys = [p[1] for r in rings for p in r]
            dlon, dlat = metres_to_deg(AREA_SLACK_M, pt[1])
            self.bbox = (min(xs) - dlon, min(ys) - dlat, max(xs) + dlon, max(ys) + dlat)
        else:
            dlon, dlat = metres_to_deg(SERVICE_RADIUS_M, pt[1])
            self.bbox = (pt[0] - dlon, pt[1] - dlat, pt[0] + dlon, pt[1] + dlat)

    def contains(self, q):
        x0, y0, x1, y1 = self.bbox
        if not (x0 <= q[0] <= x1 and y0 <= q[1] <= y1):
            return False
        if not self.rings:
            return metres(self.pt, q) <= SERVICE_RADIUS_M
        return any(inside(q, r) or near_ring(q, r, AREA_SLACK_M) for r in self.rings)

    def add(self, letters, fuel, ev):
        self.letters |= letters
        if fuel:
            self.fuel.append(fuel)
        if ev:
            self.ev.append(ev)

    def extra(self):
        return encode_extra(self.letters, self.fuel, self.ev)


def cells(bbox):
    x0, y0, x1, y1 = bbox
    for cx in range(math.floor(x0 / GRID_DEG), math.floor(x1 / GRID_DEG) + 1):
        for cy in range(math.floor(y0 / GRID_DEG), math.floor(y1 / GRID_DEG) + 1):
            yield cx, cy


def read(src):
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if line:
                yield json.loads(line)


def main(src, dst):
    # Pass 1: the service areas, in a grid, so pass 2 keeps only the amenities that are in one.
    areas, grid = {}, {}
    for feat in read(src):
        p = feat.get("properties") or {}
        if p.get("highway") not in ("services", "rest_area"):
            continue
        pt = centre(feat["geometry"])
        if not pt:
            continue
        key = (p["highway"], round(round(pt[0], 5), 4), round(round(pt[1], 5), 4))
        area = areas.get(key)
        if area is None:
            area = areas[key] = ServiceArea(pt, outer_rings(feat["geometry"]), p)
            for c in cells(area.bbox):
                grid.setdefault(c, []).append(area)
        else:
            # the same area twice (node and way): merge what they say
            area.letters |= own_amenities(p)

    items, seen, rows = [], set(), {}
    for feat in read(src):
        p = feat.get("properties") or {}
        geom = feat["geometry"]
        if grid:
            letters, fuel, ev = amenity_of(p)
            if letters:
                q = centre(geom)
                if q:
                    for area in grid.get((math.floor(q[0] / GRID_DEG), math.floor(q[1] / GRID_DEG)), ()):
                        if area.contains(q):
                            area.add(letters, fuel, ev)
        kind, extra = classify(p)
        if not kind:
            continue
        pt = centre(geom)
        if not pt:
            continue
        lon, lat = round(pt[0], 5), round(pt[1], 5)
        key = (kind, round(lon, 4), round(lat, 4))
        if key in seen:
            continue
        seen.add(key)
        label = p.get("name:en") or p.get("name") or p.get("ref") or ""
        row = [kind, lon, lat, label[:60], extra]
        if kind in ("services", "rest_area") and key in areas:
            rows[key] = row
        items.append(row)
    for key, row in rows.items():
        row[4] = areas[key].extra()
    with open(dst, "w", encoding="utf-8") as f:
        json.dump({"v": 1, "attribution": "© OpenStreetMap contributors (ODbL)", "items": items},
                  f, ensure_ascii=False, separators=(",", ":"))
    described = sum(1 for r in rows.values() if r[4])
    print(f"{len(items)} features → {dst}: {dict(Counter(i[0] for i in items))}; "
          f"{described}/{len(rows)} service areas with amenities", file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
