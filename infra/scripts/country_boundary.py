#!/usr/bin/env python3
"""Writes a stand-in country boundary for Valhalla's admin database.

    country_boundary.py --iso NL --name Netherlands --bbox W,S,E,N OUT.osm

Valhalla takes the driving side, intersection-naming habit and default road
access rules (e.g. no bicycles on motorways) from the country polygon a road
lies in, matched by the country's English name. Without a country polygon it
marks every road as left-hand traffic. Regional extracts almost never contain
a complete country relation (the Netherlands, India, Japan and Brazil all
reach islands or disputed areas outside them), so Valhalla skips them as
degenerate.

This writes one admin_level=2 boundary relation: a rectangle around the
region (and its states, when given their extent), tagged with the country's
ISO 3166-1 code and the English name Valhalla's admin rules use. A region pack
must therefore lie within a single country.

Element ids sit in a reserved block above current OSM ids, offset per
country, so stand-ins of different regions can share one Valhalla build.
"""
import argparse
import re
import sys
from xml.sax.saxutils import quoteattr

# Reserved id blocks (OpenStreetMap is far below these in 2026: nodes ~1.4e10,
# ways ~1.6e9, relations ~2.2e7). 676 two-letter codes x 8 ids each.
NODE_BASE = 19_000_000_000
WAY_BASE = 3_900_000_000
REL_BASE = 190_000_000


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--iso", required=True, help="ISO 3166-1 alpha-2 code, e.g. NL")
    ap.add_argument("--name", required=True, help="English country name as Valhalla knows it, e.g. Netherlands")
    ap.add_argument("--bbox", required=True, action="append",
                    help="w,s,e,n to cover; repeatable (the result covers all of them)")
    ap.add_argument("--margin", type=float, default=0.05, help="degrees added on every side")
    ap.add_argument("out")
    a = ap.parse_args()

    iso = a.iso.upper()
    if not re.fullmatch(r"[A-Z]{2}", iso):
        sys.exit(f"--iso must be two letters, got {a.iso!r}")
    boxes = []
    for text in a.bbox:
        w, s, e, n = (float(x) for x in text.split(","))
        if not (-180 <= w < e <= 180 and -90 <= s < n <= 90):
            sys.exit(f"bad bbox {text}")
        boxes.append((w, s, e, n))
    w = max(-180.0, min(b[0] for b in boxes) - a.margin)
    s = max(-89.9, min(b[1] for b in boxes) - a.margin)
    e = min(180.0, max(b[2] for b in boxes) + a.margin)
    n = min(89.9, max(b[3] for b in boxes) + a.margin)

    slot = (ord(iso[0]) - 65) * 26 + (ord(iso[1]) - 65)
    nid = NODE_BASE + slot * 8
    wid = WAY_BASE + slot * 8
    rid = REL_BASE + slot * 8
    corners = [(w, s), (e, s), (e, n), (w, n)]
    tags = {
        "type": "boundary",
        "boundary": "administrative",
        "admin_level": "2",
        "name": a.name,
        "name:en": a.name,
        "ISO3166-1": iso,
        "ISO3166-1:alpha2": iso,
        "note": "Orbit stand-in country boundary for Valhalla (region packs only)",
    }
    lines = ['<?xml version="1.0" encoding="UTF-8"?>', '<osm version="0.6">']
    for i, (lon, lat) in enumerate(corners):
        lines.append(f'  <node id="{nid + i}" version="1" lat="{lat:.7f}" lon="{lon:.7f}"/>')
    lines.append(f'  <way id="{wid}" version="1">')
    lines += [f'    <nd ref="{nid + i}"/>' for i in (0, 1, 2, 3, 0)]
    lines.append("  </way>")
    lines.append(f'  <relation id="{rid}" version="1">')
    lines.append(f'    <member type="way" ref="{wid}" role="outer"/>')
    lines += [f"    <tag k={quoteattr(k)} v={quoteattr(v)}/>" for k, v in tags.items()]
    lines.append("  </relation>")
    lines.append("</osm>")
    with open(a.out, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print(f"{iso} {a.name}: [{w:.3f}, {s:.3f}, {e:.3f}, {n:.3f}] → {a.out}", file=sys.stderr)


if __name__ == "__main__":
    main()
