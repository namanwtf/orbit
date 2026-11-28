#!/usr/bin/env python3
"""Build a compact place-search index for the web app from an OSM GeoJSONSeq export.

Input:  GeoJSONSeq from `osmium export` of named places / POIs / roads.
Output: JSON {"v":1,"region":..,"items":[[name, kind, lon, lat, rank], ...]}
        Coordinates are rounded to 5 decimals (~1 m). Roads are collapsed to
        one entry per (name, ~1 km cell) so long roads don't flood results.
Data is © OpenStreetMap contributors, ODbL — the output is a derivative
database and is served, not committed (see docs/data-sources.md).
"""
import json
import sys

# kind, rank (higher = more important when names tie)
def classify(p):
    pl = p.get("place")
    if pl in ("city", "town"):
        return "city", 100
    if pl in ("suburb", "quarter", "neighbourhood", "village", "hamlet", "locality"):
        return "area", 70
    if p.get("railway") == "station" or p.get("station") in ("subway", "light_rail") or p.get("public_transport") == "station":
        return "metro" if (p.get("station") in ("subway", "light_rail") or "metro" in (p.get("network", "") + p.get("operator", "")).lower()) else "station", 85
    if p.get("aeroway") in ("aerodrome", "terminal"):
        return "airport", 95
    if p.get("amenity") in ("hospital", "clinic"):
        return "hospital", 60
    if p.get("amenity") in ("university", "college", "school"):
        return "education", 50
    if p.get("shop") == "mall" or p.get("building") == "retail" and p.get("name"):
        return "mall", 65
    if p.get("tourism") in ("attraction", "museum", "viewpoint", "zoo", "theme_park") or p.get("historic"):
        return "landmark", 75
    if p.get("tourism") in ("hotel", "guest_house"):
        return "hotel", 40
    if p.get("amenity") in ("restaurant", "cafe", "fast_food"):
        return "food", 30
    if p.get("amenity") in ("fuel", "charging_station"):
        return "fuel", 45
    if p.get("amenity") in ("place_of_worship",):
        return "worship", 45
    if p.get("leisure") in ("park", "garden", "stadium"):
        return "park", 55
    if p.get("office") or p.get("building") in ("office", "commercial"):
        return "office", 35
    if p.get("amenity"):
        return "amenity", 25
    if p.get("shop"):
        return "shop", 25
    if p.get("highway") in ("motorway", "trunk", "primary", "secondary", "tertiary", "residential", "unclassified", "living_street"):
        return "road", {"motorway": 60, "trunk": 58, "primary": 55, "secondary": 50, "tertiary": 45}.get(p.get("highway"), 30)
    return None, 0


def representative(geom):
    t, c = geom["type"], geom["coordinates"]
    if t == "Point":
        return c
    if t == "LineString":
        return c[len(c) // 2]
    if t == "Polygon":
        ring = c[0]
    elif t == "MultiPolygon":
        ring = c[0][0]
    elif t == "MultiLineString":
        ln = c[0]
        return ln[len(ln) // 2]
    else:
        return None
    xs = [p[0] for p in ring]
    ys = [p[1] for p in ring]
    return [(min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2]


def main(src, dst, region):
    items, seen = [], set()
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if not line:
                continue
            feat = json.loads(line)
            p = feat.get("properties") or {}
            name = p.get("name:en") or p.get("name")
            if not name or len(name) > 80:
                continue
            kind, rank = classify(p)
            if not kind:
                continue
            pt = representative(feat["geometry"])
            if not pt:
                continue
            lon, lat = round(pt[0], 5), round(pt[1], 5)
            # one entry per name+kind per ~1 km cell (roads are split into many ways)
            key = (name.lower(), kind, round(lon, 2), round(lat, 2))
            if key in seen:
                continue
            seen.add(key)
            items.append([name, kind, lon, lat, rank])
    items.sort(key=lambda x: -x[4])
    with open(dst, "w", encoding="utf-8") as f:
        json.dump({"v": 1, "region": region, "attribution": "© OpenStreetMap contributors (ODbL)", "items": items},
                  f, ensure_ascii=False, separators=(",", ":"))
    print(f"{len(items)} entries → {dst}", file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else "")
