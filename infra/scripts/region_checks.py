#!/usr/bin/env python3
"""Data checks a region pack must pass before it is published. Standard library only.

packs_manifest.py checks that each file has the right format; these check that
the data is all there, so a pack missing an area or a layer stops the build
(in CI the region then keeps its published files) instead of reaching phones.

    region_checks.py pack --id ID --packs-dir DIR --bbox W,S,E,N [--poly REGION.poly]
                     [--published packs.json] [--allow-shrink]
                     [--min-search N] [--min-features N] [--min-map-tiles N] [--min-routing-tiles N]
                     [--max-gap F] [--max-shrink F] [--shrink-min-bytes N]
        The files package-region.sh wrote to DIR for region ID:
        1. Counts: at least --min-search search index entries, --min-features road
           features, --min-map-tiles map tiles (the PMTiles header) and
           --min-routing-tiles Valhalla graph tiles, one of them a local (level 2) tile.
        2. Coverage, on a grid over the region's box, of the entries inside the
           region's polygon when it has one (entries outside it are left out, so a
           region of separate pieces, such as Dadra and Nagar Haveli and Daman and
           Diu inside a box of Gujarat, Maharashtra and sea, is judged on its pieces
           alone, even a piece smaller than a cell): Overture places come
           from outside the OSM extract, so a cell where Overture has places but the
           index has no OSM entry is an area the extract is missing (the Delhi NCR
           extract without Uttar Pradesh: Noida had places but no streets). A cell
           counts when it has at least PLACES_MIN_ENTRIES Overture places: a lone
           listing is often misplaced or a natural feature (Kivalliq, 2026-12-15: 15
           of its 25 cells with Overture places had no OSM entry, each with one or
           two places, among them a church in Lagos, a cycle path in Quebec, capes
           and hills; every cell with three or more had OSM data), while a part the
           extract misses has a town's worth.
           Likewise a 0.25° cell (or a coverage cell, when bigger) with at least
           ROUTING_MIN_ENTRIES named roads or addresses in the index (ROUTING_KINDS:
           the streets the routing tiles are built from) but none of them in a local
           routing tile has no roads to route on. Other OSM entries do not count:
           in the Arctic, boundary stones, lakes, hills, huts and airstrips lie far
           from any road (Kivalliq, 2026-12-15: 19 of its 27 cells with three OSM
           entries had no routing tile, most of them boundary stones along 60° N;
           in Kitikmeot's published index 30 of 41). Each entry is tested against
           its own tile (a tile's centre may lie in the next cell). Cells with
           neither (sea, desert) never count. The check fails when more than
           --max-gap of the cells with places are such gaps.
        3. Size against the published entry (--published, the live packs.json): a map,
           search, features or routing file more than --max-shrink smaller than the
           published one fails, unless --allow-shrink (a deliberate change: lighter
           tiles, a smaller box). Files published smaller than --shrink-min-bytes are
           not compared (tiny islands vary by more than that from week to week); nor
           is a search index without Overture places this time (an Overture fetch that
           failed leaves the OSM part, by design).
    region_checks.py clip --bbox W,S,E,N [--min-cover F] [--own-extract] FILEINFO.json|-
        `osmium fileinfo -e -j` of a region's clip (clip-region.sh): it must hold
        nodes and ways, inside the region's box, and its data must span at least
        --min-cover of the box's width and of its height. --own-extract: the
        clip is the region's own extract used as it is (CLIP=0), which its
        provider cut along the very polygon the box was made from; it cannot
        miss part of the region, and its data need not span the box: an island
        country's box is its sea area (Nauru: land and territorial sea fill 9 %
        of it west to east, 7 % south to north). It must still hold nodes and
        ways inside the box. Gaps in it are the pack check's coverage step.
    region_checks.py published --manifest packs.json --id ID --kind KIND
        Exit status 0 when the published manifest lists a KIND file (e.g. transit)
        for region ID, 1 when not (or there is no such manifest).

Exit status 1 when a check fails; every failure is printed.
"""
import argparse
import importlib.util
import json
import math
import os
import struct
import sys
import tarfile

#: Defaults; package-region.sh passes the CHECK_* settings of config.sh.
MIN_SEARCH = 10
MIN_FEATURES = 0
MIN_MAP_TILES = 1
MIN_ROUTING_TILES = 1
MAX_GAP = 0.25
MAX_SHRINK = 0.25
SHRINK_MIN_BYTES = 1_000_000
CLIP_MIN_COVER = 0.2
#: Coverage grid: cells at least MIN_CELL degrees wide, at most about MAX_CELLS over the box.
MIN_CELL = 0.05
MAX_CELLS = 400
#: Valhalla's local (level 2) tiles are 0.25° squares, 1440 per row from -180°, -90°.
LEVEL2_DEG = 0.25
LEVEL2_COLUMNS = 1440
#: A routing cell expects roads when it holds at least this many OSM index entries of
#: ROUTING_KINDS: named roads (the very ways the routing tiles are built from) and addresses
#: (points on a street). Place names, sights, boundary stones, lakes, huts and airstrips
#: are left out: in roadless land (the Arctic) they lie far from any road.
ROUTING_MIN_ENTRIES = 3
ROUTING_KINDS = ("road", "address")
#: A coverage cell expects OSM data when it holds at least this many Overture places: one
#: or two may be misplaced listings or natural features; a missing part has many.
PLACES_MIN_ENTRIES = 3
#: Coverage needs at least this many cells with places to say anything.
MIN_EVIDENCE_CELLS = 3
#: An entry is inside the region's polygon when the middle of its sub-cell (1/INSIDE_STEPS
#: of a coverage cell each way) is: one polygon test per sub-cell, not per entry.
INSIDE_STEPS = 8
#: Kinds compared with the published entry.
SIZE_KINDS = ("map", "search", "features", "routing")
NAMES = {"map": "{id}.pmtiles", "search": "{id}-search.json", "features": "{id}-features.json",
         "routing": "{id}-valhalla.tar"}


def _border_gateways():
    # The region polygon reader lives in border_gateways.py (loaded by path: python3 -I).
    spec = importlib.util.spec_from_file_location(
        "border_gateways", os.path.join(os.path.dirname(os.path.abspath(__file__)), "border_gateways.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def parse_bbox(text):
    w, s, e, n = (float(v) for v in text.split(","))
    if not (w < e and s < n):
        raise ValueError(f"not a W,S,E,N box: {text}")
    return w, s, e, n


def is_num(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool) and math.isfinite(v)


def pmtiles_tiles(path):
    """Addressed tiles in a PMTiles v3 archive (header bytes 72-79), or None when the
    header does not say (0: unknown) and the archive has tile data."""
    with open(path, "rb") as f:
        head = f.read(127)
    if len(head) < 127 or head[:7] != b"PMTiles":
        return 0
    tile_data_length, addressed = struct.unpack_from("<QQ", head, 64)
    if addressed:
        return addressed
    return None if tile_data_length else 0


def routing_tiles(path):
    """[(level, tile id)] of the graph tiles in a Valhalla tile extract
    ("2/000/820/098.gph" is level 2, tile 820098)."""
    out = []
    with tarfile.open(path, "r:") as t:
        for name in t.getnames():
            parts = name.split("/")
            if len(parts) < 2 or not name.endswith(".gph") or not parts[0].isdigit():
                continue
            digits = "".join(parts[1:])[:-len(".gph")]
            if digits.isdigit():
                out.append((int(parts[0]), int(digits)))
    return out


def is_overture(row):
    return isinstance(row[-1], dict) and row[-1].get("s") == "o"


def level2_tile(lon, lat):
    """Id of the Valhalla local (level 2) tile that holds lon, lat."""
    row = min(int((lat + 90) // LEVEL2_DEG), 180 * 4 - 1)
    col = min(int((lon + 180) // LEVEL2_DEG), LEVEL2_COLUMNS - 1)
    return row * LEVEL2_COLUMNS + col


def coverage(items, tiles, bbox, region=None, max_gap=MAX_GAP):
    """(report lines, errors) of the coverage check (see the module docstring).
    items: search index rows; tiles: [(level, id)]; region: contains(lon, lat) or None."""
    w, s, e, n = bbox
    cell = max(MIN_CELL, math.sqrt((e - w) * (n - s) / MAX_CELLS))
    rcell = max(LEVEL2_DEG, cell)
    sub = cell / INSIDE_STEPS
    local = {tid for level, tid in tiles if level == 2}
    in_region = {}
    osm, places = set(), {}
    # Per routing cell: named roads and addresses, and whether one of them lies in a local tile.
    # Each entry is tested against its own tile: a tile's centre may lie in the next cell.
    streets, routed = {}, set()
    for it in items:
        if not (isinstance(it, list) and len(it) >= 5 and is_num(it[2]) and is_num(it[3])):
            continue
        lon, lat = it[2], it[3]
        if not (w <= lon <= e and s <= lat <= n):
            continue
        if region is not None:
            sk = (int((lon - w) // sub), int((lat - s) // sub))
            inside = in_region.get(sk)
            if inside is None:
                inside = in_region[sk] = bool(region(w + (sk[0] + 0.5) * sub, s + (sk[1] + 0.5) * sub))
            if not inside:
                continue
        key = (int((lon - w) // cell), int((lat - s) // cell))
        if is_overture(it):
            places[key] = places.get(key, 0) + 1
            continue
        osm.add(key)
        if it[1] in ROUTING_KINDS:
            rkey = (int((lon + 180) // rcell), int((lat + 90) // rcell))
            streets[rkey] = streets.get(rkey, 0) + 1
            if level2_tile(lon, lat) in local:
                routed.add(rkey)

    lines, errors = [], []
    placed = {k for k, c in places.items() if c >= PLACES_MIN_ENTRIES}
    if len(placed) >= MIN_EVIDENCE_CELLS:
        gaps = sorted(placed - osm)
        share = len(gaps) / len(placed)
        lines.append(f"coverage: {len(placed)} cells of {cell:.3g}° have {PLACES_MIN_ENTRIES} or more Overture places, "
                     f"{len(gaps)} of them no OSM entry ({share:.0%})")
        if share > max_gap:
            where = ", ".join(f"{w + (x + 0.5) * cell:.2f},{s + (y + 0.5) * cell:.2f}" for x, y in gaps[:8])
            errors.append(f"{share:.0%} of the region's cells with places have no OSM data (more than {max_gap:.0%}): "
                          f"the OSM extract is missing part of the region, e.g. around {where}")
    else:
        lines.append(f"coverage: too few Overture places to compare the OSM data with ({len(places)} cells of "
                     f"{cell:.3g}° have some, {len(placed)} have {PLACES_MIN_ENTRIES} or more; "
                     "no Overture rows this time?)")

    expected = {k for k, c in streets.items() if c >= ROUTING_MIN_ENTRIES}
    if len(expected) >= MIN_EVIDENCE_CELLS or (expected and not local):
        gaps = sorted(expected - routed)
        share = len(gaps) / len(expected)
        lines.append(f"coverage: {len(expected)} cells of {rcell:.3g}° have {ROUTING_MIN_ENTRIES} or more named roads "
                     f"or addresses, {len(gaps)} of them no local routing tile ({share:.0%})")
        if share > max_gap:
            where = ", ".join(f"{-180 + (x + 0.5) * rcell:.2f},{-90 + (y + 0.5) * rcell:.2f}" for x, y in gaps[:8])
            errors.append(f"{share:.0%} of the region's cells with OSM roads have no routing tiles (more than "
                          f"{max_gap:.0%}), e.g. around {where}")
    else:
        lines.append(f"coverage: {len(expected)} cells of {rcell:.3g}° have {ROUTING_MIN_ENTRIES} or more named roads "
                     "or addresses: too few to compare the routing tiles with")
    return lines, errors


def load_items(path):
    with open(path, encoding="utf-8") as f:
        d = json.load(f)
    items = d.get("items") if isinstance(d, dict) else None
    return items if isinstance(items, list) else []


def published_entry(manifest, rid):
    """The region's entry in a published packs.json, or None."""
    if not manifest or not os.path.isfile(manifest):
        return None
    try:
        with open(manifest, encoding="utf-8") as f:
            m = json.load(f)
    except (OSError, ValueError):
        print(f"warning: {manifest} is not readable; the pack is not compared with it", file=sys.stderr)
        return None
    for r in m.get("regions", []) if isinstance(m, dict) else []:
        if isinstance(r, dict) and r.get("id") == rid:
            return r
    return None


def shrink_errors(rid, packs_dir, published, max_shrink=MAX_SHRINK, min_bytes=SHRINK_MIN_BYTES, skip=None):
    """(report lines, errors) of the size comparison with the published entry; skip: {kind: why}."""
    skip = skip or {}
    lines, errors = [], []
    files = (published or {}).get("files") or {}
    for kind in SIZE_KINDS:
        f = files.get(kind)
        path = os.path.join(packs_dir, NAMES[kind].format(id=rid))
        if not isinstance(f, dict) or not is_num(f.get("bytes")) or not os.path.isfile(path):
            continue
        old, new = int(f["bytes"]), os.path.getsize(path)
        change = (new - old) / old if old else 0.0
        if kind in skip:
            lines.append(f"size: {kind} {new} bytes, published {old} ({change:+.0%}); not compared ({skip[kind]})")
            continue
        lines.append(f"size: {kind} {new} bytes, published {old} ({change:+.0%})")
        if old >= min_bytes and new < old * (1 - max_shrink):
            errors.append(f"{NAMES[kind].format(id=rid)} is {new} bytes, {-change:.0%} smaller than the published one "
                          f"({old} bytes, version {published.get('version', '?')}): is part of the region or a layer "
                          "missing? If the drop is expected (lighter tiles, a smaller box), build with "
                          "PACK_ALLOW_SHRINK (the packs workflow's allow_shrink input)")
    return lines, errors


def check_pack(a):
    rid, d = a.id, a.packs_dir
    bbox = parse_bbox(a.bbox)
    path = {k: os.path.join(d, v.format(id=rid)) for k, v in NAMES.items()}
    errors, lines = [], []

    items = load_items(path["search"])
    overture_rows = sum(1 for it in items if isinstance(it, list) and it and is_overture(it))
    features = load_items(path["features"])
    map_tiles = pmtiles_tiles(path["map"])
    tiles = routing_tiles(path["routing"])
    level2 = sum(1 for level, _ in tiles if level == 2)
    lines.append(f"counts: {len(items)} search entries ({overture_rows} from Overture), {len(features)} road features, "
                 f"{'unknown' if map_tiles is None else map_tiles} map tiles, {len(tiles)} routing tiles ({level2} local)")
    if len(items) < a.min_search:
        errors.append(f"the search index has {len(items)} entries, fewer than {a.min_search} (CHECK_MIN_SEARCH)")
    if len(features) < a.min_features:
        errors.append(f"the road features index has {len(features)} entries, fewer than {a.min_features} (CHECK_MIN_FEATURES)")
    if map_tiles is not None and map_tiles < a.min_map_tiles:
        errors.append(f"the map has {map_tiles} tiles, fewer than {a.min_map_tiles} (CHECK_MIN_MAP_TILES)")
    if len(tiles) < a.min_routing_tiles or (a.min_routing_tiles > 0 and not level2):
        errors.append(f"the routing extract has {len(tiles)} graph tiles ({level2} local), fewer than "
                      f"{a.min_routing_tiles} or no local roads (CHECK_MIN_ROUTING_TILES)")

    region = None
    if a.poly and os.path.isfile(a.poly):
        G = _border_gateways()
        region = G.Boundary(G.read_poly(a.poly)).contains
    cov_lines, cov_errors = coverage(items, tiles, bbox, region, a.max_gap)
    lines += cov_lines
    errors += cov_errors

    published = published_entry(a.published, rid)
    if published and not a.allow_shrink:
        skip = {}
        if not overture_rows:
            skip["search"] = "no Overture places in this build"
        size_lines, size_errors = shrink_errors(rid, d, published, a.max_shrink, a.shrink_min_bytes, skip)
        lines += size_lines
        errors += size_errors
    elif published:
        lines.append("size: not compared with the published files (allowed to shrink)")
    elif a.published:
        lines.append(f"size: {rid} is not in {a.published} yet; nothing to compare with")

    for line in lines:
        print(f"{rid}: {line}", file=sys.stderr)
    for e in errors:
        print(f"error: {rid}: {e}", file=sys.stderr)
    return 1 if errors else 0


def clip_spans(bb, bbox):
    """Shares of the box's width and height the data box `bb` spans (None: no overlap)."""
    w, s, e, n = bbox
    dx = min(e, bb[2]) - max(w, bb[0])
    dy = min(n, bb[3]) - max(s, bb[1])
    if dx <= 0 or dy <= 0:
        return None
    return dx / (e - w), dy / (n - s)


def clip_data_box(info):
    """The data box [w, s, e, n] in `osmium fileinfo -e -j` output, or None."""
    data = info.get("data") if isinstance(info, dict) else None
    bb = data.get("bbox") if isinstance(data, dict) else None
    if isinstance(bb, list) and len(bb) == 2 and all(isinstance(p, list) for p in bb):
        bb = bb[0] + bb[1]
    if isinstance(bb, list) and len(bb) == 4 and all(is_num(v) for v in bb):
        return bb
    return None


def clip_errors(info, bbox, min_cover=CLIP_MIN_COVER, own_extract=False):
    """Problems with a clip, from its `osmium fileinfo -e -j` (see the module docstring).
    own_extract: the clip is the region's own extract, used as it is (no span rule)."""
    data = info.get("data") if isinstance(info, dict) else None
    if not isinstance(data, dict):
        return ["osmium fileinfo has no data section"]
    count = data.get("count") or {}
    nodes, ways = count.get("nodes", 0), count.get("ways", 0)
    if not nodes or not ways:
        return [f"the clip has {nodes} nodes and {ways} ways: the source extract does not cover the region"]
    bb = clip_data_box(info)
    if bb is None:
        return ["the clip has no data bounding box"]
    spans = clip_spans(bb, bbox)
    if spans is None:
        return [f"the clip's data ({','.join(map(str, bb))}) lies outside the region's box"]
    cx, cy = spans
    if own_extract:
        # Cut by its provider along the region's own polygon, BBOX's source: what
        # it spans is the share of the box that is land, not what the source missed.
        return []
    if cx < min_cover or cy < min_cover:
        return [f"the clip's data ({','.join(f'{v:.3f}' for v in bb)}) spans only {cx:.0%} of the region's box "
                f"from west to east and {cy:.0%} from south to north (at least {min_cover:.0%} each): "
                "the source extract covers a small part of the region"]
    return []


def check_clip(a):
    try:
        info = json.load(sys.stdin if a.fileinfo == "-" else open(a.fileinfo, encoding="utf-8"))
    except (OSError, ValueError) as e:
        print(f"error: osmium fileinfo output is not readable: {e}", file=sys.stderr)
        return 1
    bbox = parse_bbox(a.bbox)
    errors = clip_errors(info, bbox, a.min_cover, a.own_extract)
    data = (info.get("data") if isinstance(info, dict) else None) or {}
    count = data.get("count") or {}
    print(f"clip: {count.get('nodes', 0)} nodes, {count.get('ways', 0)} ways, {count.get('relations', 0)} relations, "
          f"data box {data.get('bbox')}", file=sys.stderr)
    bb = clip_data_box(info)
    spans = clip_spans(bb, bbox) if bb else None
    if a.own_extract and not errors and spans and min(spans) < a.min_cover:
        print(f"clip: the region's own extract spans {spans[0]:.0%} of the box from west to east and {spans[1]:.0%} "
              f"from south to north; not held to {a.min_cover:.0%}: its provider cut it along the region's polygon",
              file=sys.stderr)
    for e in errors:
        print(f"error: {e}", file=sys.stderr)
    return 1 if errors else 0


def check_published(a):
    entry = published_entry(a.manifest, a.id)
    return 0 if entry and a.kind in (entry.get("files") or {}) else 1


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("pack")
    p.add_argument("--id", required=True)
    p.add_argument("--packs-dir", required=True)
    p.add_argument("--bbox", required=True)
    p.add_argument("--poly", default="")
    p.add_argument("--published", default="", help="the published packs.json")
    p.add_argument("--allow-shrink", action="store_true")
    p.add_argument("--min-search", type=int, default=MIN_SEARCH)
    p.add_argument("--min-features", type=int, default=MIN_FEATURES)
    p.add_argument("--min-map-tiles", type=int, default=MIN_MAP_TILES)
    p.add_argument("--min-routing-tiles", type=int, default=MIN_ROUTING_TILES)
    p.add_argument("--max-gap", type=float, default=MAX_GAP)
    p.add_argument("--max-shrink", type=float, default=MAX_SHRINK)
    p.add_argument("--shrink-min-bytes", type=int, default=SHRINK_MIN_BYTES)
    c = sub.add_parser("clip")
    c.add_argument("--bbox", required=True)
    c.add_argument("--min-cover", type=float, default=CLIP_MIN_COVER)
    c.add_argument("--own-extract", action="store_true",
                   help="the clip is the region's own extract, used as it is (CLIP=0): no --min-cover rule")
    c.add_argument("fileinfo")
    q = sub.add_parser("published")
    q.add_argument("--manifest", default="")
    q.add_argument("--id", required=True)
    q.add_argument("--kind", required=True)
    a = ap.parse_args(argv)
    return {"pack": check_pack, "clip": check_clip, "published": check_published}[a.cmd](a)


if __name__ == "__main__":
    sys.exit(main())
