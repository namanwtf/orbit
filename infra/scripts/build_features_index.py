#!/usr/bin/env python3
"""Road features for navigation (cameras, tolls, services, exits, parking, fuel, EV charging).

Input:  GeoJSONSeq from `osmium export` of the filtered features.
Output: JSON {"v":1,"items":[[kind, lon, lat, label, extra], ...]}
        label = name/ref; extra = short tags string (e.g. "fee,underground" for parking,
        "maxspeed=60" for cameras). © OpenStreetMap contributors, ODbL.
"""
import json
import sys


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


def main(src, dst):
    items, seen = [], set()
    with open(src, encoding="utf-8") as f:
        for line in f:
            line = line.strip().lstrip("\x1e")
            if not line:
                continue
            feat = json.loads(line)
            p = feat.get("properties") or {}
            kind, extra = classify(p)
            if not kind:
                continue
            pt = centre(feat["geometry"])
            if not pt:
                continue
            lon, lat = round(pt[0], 5), round(pt[1], 5)
            key = (kind, round(lon, 4), round(lat, 4))
            if key in seen:
                continue
            seen.add(key)
            label = p.get("name:en") or p.get("name") or p.get("ref") or ""
            items.append([kind, lon, lat, label[:60], extra])
    with open(dst, "w", encoding="utf-8") as f:
        json.dump({"v": 1, "attribution": "© OpenStreetMap contributors (ODbL)", "items": items},
                  f, ensure_ascii=False, separators=(",", ":"))
    from collections import Counter
    print(f"{len(items)} features → {dst}: {dict(Counter(i[0] for i in items))}", file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
