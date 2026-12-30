#!/usr/bin/env python3
"""Open building footprints (Overture Maps buildings theme) in a region's map tiles.

OpenStreetMap has few buildings mapped in many cities (the z14 tile of
Noida's Sector 62 holds 146, with Overture's footprints 5,000), so the 3D map
looks flat there. Overture Maps' buildings theme merges OSM's buildings with
footprints Microsoft and Google detected in imagery, which cover such
places. With MAP_OPEN_BUILDINGS=1 (config.sh; off by default)
build-pmtiles.sh adds the footprints OSM does not have to the "building"
layer of the region's z14 tiles, where the app's style already draws them.

  open_buildings.py fetch --bbox W,S,E,N [--poly FILE] [--release R] [--index FILE] OUT.jsonl.gz
  open_buildings.py convert --bbox W,S,E,N [--poly FILE] [--release R] IN.parquet… OUT.jsonl.gz
  open_buildings.py merge IN.pmtiles BUILDINGS.jsonl.gz OUT.pmtiles [--no-dedupe] [--no-group]
                    [--min-area M2] [--jobs N]
  open_buildings.py estimate IN.pmtiles OUT.pmtiles [--jobs N]
  open_buildings.py count FILE.pmtiles --at LON,LAT [--at …]

fetch reads the release's buildings GeoParquet files over HTTPS like
overture_places.py (footers, then only the row groups whose bbox statistics
overlap the region, and only the columns used; --index keeps the row groups'
boxes for the next fetch of the release, which then opens only the files it
needs) and keeps, for each footprint whose centre lies in the region's box
(or its .poly outline):

  * footprints no source of which is OpenStreetMap: those are in the OSM
    layer already (Overture prefers OSM's building where both have one);
  * above ground (is_underground is not true);
  * whose sources' licences are in LICENSES (open licences that may go into
    an ODbL database with attribution); the others are counted and dropped.

Heights: Overture's height, else num_floors × FLOOR_M (3 m), as render_height
(whole metres, like OpenMapTiles), and min_height as render_min_height. A
footprint with neither gets a plausible estimate (building_heights, from its
type/class and footprint area), unless --no-estimate-heights, when it gets no
attribute and the style's one-storey default applies.

estimate fills a render_height on a built archive's OWN building features (the
tiles' OpenStreetMap buildings) that carry none, so those vary too; a tile's
features keep no building type (the styles read none, so slimming drops it), so
that estimate is area-driven. See building_heights.py for the heuristic.

convert does the same on local Parquet files (tests, a copy made elsewhere).

merge writes the footprints into the "building" layer of the archive's
MAX_ZOOM (14) tiles: each footprint is projected to the tile's grid (extent
4096), clipped to the tile plus BUFFER (64, Planetiler's 4 px for the
layer), encoded after the tile's own buildings with the same attribute
names; footprints with the same attributes share one MultiPolygon feature,
as Planetiler does with OSM's (--no-group: one feature each; --min-area:
leave out small ones). With dedupe (the default) a footprint is left out when
an OSM building in the tile covers its centre, or it covers an OSM
building's centre: Overture's OSM snapshot is older than the pack's, so
buildings mapped since are not doubled. Nothing else in the archive changes
(other layers and zooms are copied byte for byte). The metadata gets
"orbit_open_buildings" (release, footprints added, sources and licences) and
the Overture credit in "attribution".

count prints the number of buildings (polygons, so a MultiPolygon counts
each of its footprints) in the max-zoom tile at each point (the measurements
in infra/README.md, "Open buildings").

Data: Overture Maps Foundation, overturemaps.org, buildings theme (ODbL 1.0;
OpenStreetMap contributors (ODbL), Microsoft ML Buildings (ODbL), Google
Open Buildings (CC BY 4.0 / ODbL) and others; see the NOTICE file at the
repository root). Needs pyarrow for fetch/convert only (Apache-2.0).
"""
import argparse
import array
import bisect
import gzip
import hashlib
import importlib.util
import json
import math
import os
import re
import struct
import sys
import time
import urllib.parse
from multiprocessing import Pool

HERE = os.path.dirname(os.path.abspath(__file__))


def _load(name):
    if name in sys.modules:
        return sys.modules[name]
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, name + ".py"))
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module  # worker processes look functions up by module name
    spec.loader.exec_module(module)
    return module


st = _load("slim_tiles")  # MVT and PMTiles reading/writing
op = _load("overture_places")  # Overture release, HTTP range reads, the region filter
bh = _load("building_heights")  # plausible heights where the data gives none

FLOOR_M = 3.0
MAX_HEIGHT_M = 900.0  # taller is a data error: no attribute, the style's default
# OpenMapTiles/Planetiler's render_height for a building with no height and no building:levels tag: a
# hard-coded 5 m default (ceil(height | levels*3.66 | 5)), not a measurement. The estimate pass treats it
# as "no mapped height" (estimate_layer) and the app style renders it at its one-storey default; mirrored
# in the exported style (apps/web/src/map/style.ts OMT_UNKNOWN_HEIGHT).
OMT_UNKNOWN_HEIGHT = 5
# Open licences (SPDX ids, as Overture's sources list them) whose data may be
# stored in the ODbL map tiles with attribution.
LICENSES = frozenset(("ODbL-1.0", "CC-BY-4.0", "CDLA-Permissive-2.0", "CC0-1.0", "PDDL-1.0"))
OSM_DATASET = "OpenStreetMap"
COLUMNS = ["sources", "height", "min_height", "num_floors", "is_underground", "geometry", "bbox",
           "subtype", "class"]  # subtype/class drive the height estimate where height/num_floors are absent
MAX_ZOOM = 14
EXTENT = 4096
BUFFER = 64
# Polygons smaller than this (tile units², ~0.27 m² each at 28° N) are left out:
# slivers of a footprint clipped at the tile's edge.
MIN_AREA = 4
ATTRIBUTION = '<a href="https://overturemaps.org/" target="_blank">&copy; Overture Maps Foundation</a>'
PARALLEL_FILES = 16


# --------------------------------------------------------------------------
# Overture rows → footprints
# --------------------------------------------------------------------------
def sources_of(r):
    """[(dataset, licence)] of a row's sources."""
    out = []
    for s in r.get("sources") or ():
        if isinstance(s, dict) and s.get("dataset"):
            out.append((s["dataset"], s.get("license") or ""))
    return out


def is_osm(r):
    """True when any of the footprint's sources is OpenStreetMap (the OSM layer has it)."""
    return any(d == OSM_DATASET for d, _ in sources_of(r))


def heights(r):
    """(render_height, render_min_height) in whole metres, each None when unknown."""
    h = r.get("height")
    floors = r.get("num_floors")
    top = None
    if isinstance(h, (int, float)) and not isinstance(h, bool) and 0 < h <= MAX_HEIGHT_M:
        top = float(h)
    elif isinstance(floors, int) and not isinstance(floors, bool) and 0 < floors * FLOOR_M <= MAX_HEIGHT_M:
        top = floors * FLOOR_M
    if top is None:
        return None, None
    rh = max(1, int(round(top)))
    mh = r.get("min_height")
    rmh = None
    if isinstance(mh, (int, float)) and not isinstance(mh, bool) and 0 < mh < top:
        rmh = int(round(mh))
        if rmh >= rh:
            rmh = None
    return rh, rmh


def parse_wkb(buf):
    """Polygons [[ring [(lon, lat)…]…]…] of a WKB (Multi)Polygon; [] for anything else."""
    buf = bytes(buf)
    out = []

    def geom(pos):
        order = "<" if buf[pos] == 1 else ">"
        gtype = struct.unpack_from(order + "I", buf, pos + 1)[0]
        pos += 5
        if gtype & 0xC0000000:  # EWKB Z/M flags
            base = gtype & 0xFFFF
            dims = 2 + bool(gtype & 0x80000000) + bool(gtype & 0x40000000)
        else:  # ISO: 1003 (Z), 2003 (M), 3003 (ZM)
            base = gtype % 1000
            dims = (2, 3, 3, 4)[min(gtype // 1000, 3)]
        if base == 3:
            n = struct.unpack_from(order + "I", buf, pos)[0]
            pos += 4
            rings = []
            for _ in range(n):
                m = struct.unpack_from(order + "I", buf, pos)[0]
                pos += 4
                vals = struct.unpack_from(order + "%dd" % (m * dims), buf, pos)
                pos += 8 * m * dims
                rings.append([(vals[i], vals[i + 1]) for i in range(0, m * dims, dims)])
            out.append(rings)
            return pos
        if base == 6:
            n = struct.unpack_from(order + "I", buf, pos)[0]
            pos += 4
            for _ in range(n):
                pos = geom(pos)
            return pos
        raise ValueError(f"not a polygon (WKB type {gtype})")

    try:
        geom(0)
    except (ValueError, struct.error, IndexError):
        return []
    return out


def estimate_height(r, polys):
    """A plurality estimated render_height (whole metres) for a footprint whose
    height and num_floors are both absent, from its Overture type/class and the
    area of its exterior ring, varied by position (building_heights). None when
    there is no ring to measure."""
    ring = polys[0][0] if polys and polys[0] else None
    if not ring:
        return None
    kind = bh.normalize_kind(r.get("subtype"), r.get("class"))
    area = bh.polygon_area_m2(ring)
    cx = sum(p[0] for p in ring) / len(ring)
    cy = sum(p[1] for p in ring) / len(ring)
    key = bh.variation_key(cx * 1e5, cy * 1e5)
    return bh.estimate_height_m(kind, area, key)


def to_footprint(r, contains=None, estimate=False):
    """A building row (pyarrow to_pylist) → (record, reason): the record, or None and why it is left out.
    With estimate, a footprint that carries neither height nor num_floors gets a plausible render_height
    from its type/class and footprint area (building_heights) instead of none."""
    if r.get("is_underground") is True:
        return None, "underground"
    if is_osm(r):
        return None, "osm"
    src = sources_of(r)
    if not src or any(lic not in LICENSES for _, lic in src):
        return None, "license"
    bb = r.get("bbox") or {}
    if contains is not None:
        try:
            cx, cy = (bb["xmin"] + bb["xmax"]) / 2, (bb["ymin"] + bb["ymax"]) / 2
        except (KeyError, TypeError):
            return None, "geometry"
        if not contains(cx, cy):
            return None, "outside"
    polys = parse_wkb(r.get("geometry") or b"")
    polys = [[[(round(x, 7), round(y, 7)) for x, y in ring] for ring in p] for p in polys if p and len(p[0]) >= 4]
    if not polys:
        return None, "geometry"
    rec = {"g": polys}
    rh, rmh = heights(r)
    if rh is None and estimate:
        rh = estimate_height(r, polys)  # type/area guess; the style no longer falls back to one storey
    if rh is not None:
        rec["h"] = rh
    if rmh is not None:
        rec["mh"] = rmh
    rec["s"] = sorted({d for d, _ in src})
    return rec, None


def convert_stream(rows, contains=None, datasets=None, dropped=None, estimate=False):
    """The footprints of rows (to_footprint), one at a time; fills datasets ({dataset: licence} of the
    kept ones) and dropped ({reason: count}). estimate: fill a missing height from type/area."""
    datasets = {} if datasets is None else datasets
    dropped = {} if dropped is None else dropped
    for r in rows:
        rec, why = to_footprint(r, contains, estimate)
        if rec is None:
            dropped[why] = dropped.get(why, 0) + 1
            continue
        datasets.update(sources_of(r))
        yield rec


def convert(rows, contains=None, estimate=False):
    """(records, {dataset: licence} of the kept ones, {reason: count} of the dropped ones)."""
    datasets, dropped = {}, {}
    out = list(convert_stream(rows, contains, datasets, dropped, estimate))
    return out, datasets, dropped


def write(path, release, bbox, records, datasets, dropped):
    """JSON Lines (gzip): a header ({"release", "bbox", "buildings", "datasets", "dropped"}),
    then one footprint per line: {"g": polygons, "h": render_height, "mh": render_min_height, "s": datasets}.
    records may be a generator that fills datasets and dropped (convert_stream): the footprints are
    streamed to a second gzip member, and the header written in front of it at the end."""
    body_path = path + ".body.part"
    n = 0
    with gzip.open(body_path, "wt", encoding="utf-8", compresslevel=3) as f:
        for rec in records:
            f.write(json.dumps(rec, separators=(",", ":")) + "\n")
            n += 1
    head = {"release": release, "bbox": list(bbox), "buildings": n,
            "datasets": dict(sorted(datasets.items())), "dropped": dict(sorted(dropped.items()))}
    tmp = path + ".part"
    try:
        with open(tmp, "wb") as out, open(body_path, "rb") as body:
            out.write(gzip.compress((json.dumps(head, ensure_ascii=False) + "\n").encode(), mtime=0))
            while True:
                chunk = body.read(1 << 22)
                if not chunk:
                    break
                out.write(chunk)
        os.replace(tmp, path)
    finally:
        for p in (tmp, body_path):
            if os.path.exists(p):
                os.unlink(p)
    return n


def read(path):
    """(header, iterator of footprints) of a file written by write()."""
    f = gzip.open(path, "rt", encoding="utf-8")
    head = json.loads(f.readline() or "{}")

    def rows():
        with f:
            for line in f:
                if line.strip():
                    yield json.loads(line)
    return head, rows()


# --------------------------------------------------------------------------
# Reading the release (pyarrow; HTTP range requests through overture_places)
# --------------------------------------------------------------------------
def list_files(base, prefix):
    """[(key, size)] of the Parquet files under prefix (S3 ListObjectsV2, all pages)."""
    out, token = [], None
    while True:
        q = {"list-type": "2", "prefix": prefix}
        if token:
            q["continuation-token"] = token
        body, _ = op._request(base + "?" + urllib.parse.urlencode(q))
        text = body.decode("utf-8", "replace")
        for block in re.findall(r"<Contents>(.*?)</Contents>", text, re.S):
            k = re.search(r"<Key>([^<]+)</Key>", block)
            s = re.search(r"<Size>(\d+)</Size>", block)
            if k and k.group(1).endswith(".parquet"):
                out.append((k.group(1), int(s.group(1)) if s else None))
        m = re.search(r"<NextContinuationToken>([^<]+)</NextContinuationToken>", text)
        if "<IsTruncated>true</IsTruncated>" not in text or not m:
            return out
        token = m.group(1)


def _minmax(md, g, i):
    s = md.row_group(g).column(i).statistics
    if s is None or not s.has_min_max:
        return None, None
    return s.min, s.max


def group_boxes(md, idx):
    """[x0, x1, y0, y1] per row group from its bbox statistics (lowest xmin, highest xmax, ...);
    None where a value is unknown."""
    out = []
    for g in range(md.num_row_groups):
        x0 = _minmax(md, g, idx["bbox.xmin"])[0]
        x1 = _minmax(md, g, idx["bbox.xmax"])[1]
        y0 = _minmax(md, g, idx["bbox.ymin"])[0]
        y1 = _minmax(md, g, idx["bbox.ymax"])[1]
        # rounded outwards to 1e-4° (~11 m): the index stays small
        down = lambda v: None if v is None else math.floor(v * 1e4) / 1e4  # noqa: E731
        up = lambda v: None if v is None else math.ceil(v * 1e4) / 1e4  # noqa: E731
        out.append([down(x0), up(x1), down(y0), up(y1)])
    return out


def overlaps(gbox, box):
    """True unless a row group's [x0, x1, y0, y1] puts every footprint outside box (None: unknown)."""
    w, s, e, n = box
    x0, x1, y0, y1 = gbox
    if x0 is not None and x0 > e or x1 is not None and x1 < w:
        return False
    if y0 is not None and y0 > n or y1 is not None and y1 < s:
        return False
    return True


def column_spans(md, g, wanted):
    """Byte ranges [(start, end)] of the row group's column chunks under the wanted top-level columns, merged."""
    rg = md.row_group(g)
    spans = []
    for c in range(rg.num_columns):
        col = rg.column(c)
        if col.path_in_schema.split(".")[0] not in wanted:
            continue
        start = col.data_page_offset
        if col.has_dictionary_page and col.dictionary_page_offset is not None:
            start = min(start, col.dictionary_page_offset)
        spans.append((start, start + col.total_compressed_size))
    spans.sort()
    merged = []
    for a, b in spans:
        if merged and a <= merged[-1][1] + 65536:
            merged[-1] = (merged[-1][0], max(merged[-1][1], b))
        else:
            merged.append((a, b))
    return merged


def open_footer(src):
    """(ParquetFile, [row groups that may overlap], {column path: index}) — src a path or a file object."""
    import pyarrow.parquet as pq
    f = pq.ParquetFile(src)
    md = f.metadata
    paths = [md.schema.column(i).path for i in range(md.num_columns)]
    idx = {p: i for i, p in enumerate(paths)}
    for c in ("bbox.xmin", "bbox.xmax", "bbox.ymin", "bbox.ymax", "geometry"):
        if c not in idx:
            raise RuntimeError(f"the buildings file has no {c} column")
    return f, md, idx


def read_buildings(sources, box, log=None, index=None, opened=None):
    """Rows (dicts) of the footprints whose row groups overlap box. sources: [(name, path or file object,
    or a function that opens one)].
    index: {name: group_boxes()} of files read before (a file none of whose row groups overlaps is not
    opened at all); the files read now are added to it. opened: a list the file objects opened here are
    added to (to count the bytes read)."""
    from concurrent.futures import ThreadPoolExecutor
    index = {} if index is None else index
    opened_files = [] if opened is None else opened

    def footer(item):
        name, src = item
        known = index.get(name)
        if known is not None and not any(overlaps(g, box) for g in known):
            return None
        if callable(src):
            src = src()
            opened_files.append(src)
        f, md, idx = open_footer(src)
        boxes = group_boxes(md, idx)
        index[name] = boxes
        groups = [g for g, gb in enumerate(boxes) if overlaps(gb, box)]
        return (src, f, md, groups) if groups else None

    with ThreadPoolExecutor(max_workers=PARALLEL_FILES) as pool:
        hits = [x for x in pool.map(footer, sources) if x]
    if log:
        log(f"{len(hits)} of {len(sources)} files, {sum(len(x[3]) for x in hits)} row groups overlap the region")
    for src, f, md, groups in hits:
        cols = [c for c in COLUMNS if c in set(f.schema_arrow.names)]
        for i in range(0, len(groups), op.PARALLEL_REQUESTS):
            batch = groups[i:i + op.PARALLEL_REQUESTS]
            if hasattr(src, "prefetch"):
                src.prefetch([sp for g in batch for sp in column_spans(md, g, set(cols))])
            for g in batch:
                yield from f.read_row_group(g, columns=cols).to_pylist()
            if hasattr(src, "drop_prefetched"):
                src.drop_prefetched()


def load_index(path, release):
    """{file name: row-group boxes} saved by save_index for this release, or {}."""
    try:
        with open(path, encoding="utf-8") as f:
            d = json.load(f)
        if d.get("release") == release and isinstance(d.get("files"), dict):
            return d["files"]
    except (OSError, ValueError):
        pass
    return {}


def save_index(path, release, files):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump({"release": release, "files": files}, f, separators=(",", ":"))
    os.replace(tmp, path)


# --------------------------------------------------------------------------
# Tiles: projection, clipping, MVT polygons
# --------------------------------------------------------------------------
def tile_id(z, x, y):
    """PMTiles v3 tile id: tiles of lower zooms first, then Hilbert order."""
    acc = ((1 << (2 * z)) - 1) // 3
    n = 1 << z
    d = 0
    s = n >> 1
    while s > 0:
        rx = 1 if x & s else 0
        ry = 1 if y & s else 0
        d += s * s * ((3 * rx) ^ ry)
        if ry == 0:
            if rx == 1:
                x, y = n - 1 - x, n - 1 - y
            x, y = y, x
        s >>= 1
    return acc + d


def tile_zxy(tid):
    z = st.zoom_of(tid)
    d = tid - ((1 << (2 * z)) - 1) // 3
    x = y = 0
    s = 1
    n = 1 << z
    while s < n:
        rx = 1 & (d >> 1)
        ry = 1 & (d ^ rx)
        if ry == 0:
            if rx == 1:
                x, y = s - 1 - x, s - 1 - y
            x, y = y, x
        x += s * rx
        y += s * ry
        d >>= 2
        s <<= 1
    return z, x, y


def world_xy(lon, lat, z=MAX_ZOOM):
    """Web Mercator position in tile units of zoom z (EXTENT per tile), rounded."""
    size = EXTENT << z
    lat = max(-85.05112878, min(85.05112878, lat))
    x = (lon + 180.0) / 360.0 * size
    y = (1.0 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2.0 * size
    return int(round(x)), int(round(y))


def ring_area2(ring):
    """Twice the signed area (surveyor's formula in tile coordinates, y down: > 0 is clockwise on screen)."""
    a = 0
    n = len(ring)
    for i in range(n):
        x0, y0 = ring[i]
        x1, y1 = ring[(i + 1) % n]
        a += x0 * y1 - x1 * y0
    return a


def clip_ring(ring, lo, hi):
    """Sutherland-Hodgman clip of a closed ring (no repeated last point) to the square [lo, hi]²."""
    def clip(pts, inside, cross):
        out = []
        if not pts:
            return out
        prev = pts[-1]
        for cur in pts:
            if inside(cur):
                if not inside(prev):
                    out.append(cross(prev, cur))
                out.append(cur)
            elif inside(prev):
                out.append(cross(prev, cur))
            prev = cur
        return out

    def at_x(xv):
        return lambda p, q: (xv, round(p[1] + (q[1] - p[1]) * (xv - p[0]) / (q[0] - p[0])))

    def at_y(yv):
        return lambda p, q: (round(p[0] + (q[0] - p[0]) * (yv - p[1]) / (q[1] - p[1])), yv)

    pts = list(ring)
    pts = clip(pts, lambda p: p[0] >= lo, at_x(lo))
    pts = clip(pts, lambda p: p[0] <= hi, at_x(hi))
    pts = clip(pts, lambda p: p[1] >= lo, at_y(lo))
    pts = clip(pts, lambda p: p[1] <= hi, at_y(hi))
    return pts


def clean_ring(ring):
    """Integer ring without repeated points and without the closing point."""
    out = []
    for p in ring:
        if not out or p != out[-1]:
            out.append(p)
    while len(out) > 1 and out[0] == out[-1]:
        out.pop()
    return out


def zz(v):
    return (v << 1) ^ (v >> 63)


def encode_polygon(polys):
    """MVT geometry commands for [[exterior, hole…]…] rings in tile coordinates (already oriented)."""
    out = bytearray()
    cx = cy = 0
    for poly in polys:
        for ring in poly:
            x, y = ring[0]
            st.put_varint(out, 1 | (1 << 3))
            st.put_varint(out, zz(x - cx))
            st.put_varint(out, zz(y - cy))
            cx, cy = x, y
            st.put_varint(out, 2 | ((len(ring) - 1) << 3))
            for x, y in ring[1:]:
                st.put_varint(out, zz(x - cx))
                st.put_varint(out, zz(y - cy))
                cx, cy = x, y
            st.put_varint(out, 7 | (1 << 3))
    return bytes(out)


def decode_rings(geom):
    """Rings [(x, y)…] of an MVT polygon geometry."""
    cmds = st.packed(geom)
    rings, cur = [], []
    x = y = 0
    i = 0
    while i < len(cmds):
        cmd, count = cmds[i] & 7, cmds[i] >> 3
        i += 1
        if cmd == 7:
            if len(cur) >= 3:
                rings.append(cur)
            cur = []
            continue
        for _ in range(count):
            if i + 1 >= len(cmds):
                break
            x += st.zigzag(cmds[i])
            y += st.zigzag(cmds[i + 1])
            i += 2
            if cmd == 1:
                if len(cur) >= 3:
                    rings.append(cur)
                cur = [(x, y)]
            else:
                cur.append((x, y))
    return rings


def tile_polygons(rings_world, ox, oy):
    """[[exterior, hole…]…] of one footprint in the tile whose origin is (ox, oy) (world units):
    clipped to the tile plus BUFFER, cleaned and oriented; [] when nothing of it is left."""
    lo, hi = -BUFFER, EXTENT + BUFFER
    out = []
    for poly in rings_world:
        rings = []
        for k, ring in enumerate(poly):
            r = [(x - ox, y - oy) for x, y in ring]
            if any(not (lo <= x <= hi and lo <= y <= hi) for x, y in r):
                r = clip_ring(r, lo, hi)
            r = clean_ring(r)
            if len(r) < 3:
                if k == 0:
                    break
                continue
            a = ring_area2(r)
            if k == 0:
                if abs(a) < 2 * MIN_AREA:
                    break
                if a < 0:
                    r.reverse()
            else:
                if a == 0:
                    continue
                if a > 0:
                    r.reverse()
            rings.append(r)
        if rings:
            out.append(rings)
    return out


def centroid(ring):
    a = cx = cy = 0
    n = len(ring)
    for i in range(n):
        x0, y0 = ring[i]
        x1, y1 = ring[(i + 1) % n]
        c = x0 * y1 - x1 * y0
        a += c
        cx += (x0 + x1) * c
        cy += (y0 + y1) * c
    if a == 0:
        xs, ys = [p[0] for p in ring], [p[1] for p in ring]
        return sum(xs) / n, sum(ys) / n
    return cx / (3 * a), cy / (3 * a)


def inside(pt, ring):
    """Point in polygon ring (even-odd)."""
    x, y = pt
    hit = False
    n = len(ring)
    j = n - 1
    for i in range(n):
        xi, yi = ring[i]
        xj, yj = ring[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            hit = not hit
        j = i
    return hit


class Shapes:
    """Exterior rings of a tile's buildings, in a grid, for the overlap test."""
    CELL = 256

    def __init__(self, rings=()):
        self.rings, self.grid = [], {}
        for r in rings:
            self.add(r)

    def add(self, ring):
        xs, ys = [p[0] for p in ring], [p[1] for p in ring]
        bb = (min(xs), min(ys), max(xs), max(ys))
        i = len(self.rings)
        self.rings.append((ring, bb, centroid(ring)))
        c = self.CELL
        for gx in range(bb[0] // c, bb[2] // c + 1):
            for gy in range(bb[1] // c, bb[3] // c + 1):
                self.grid.setdefault((gx, gy), []).append(i)

    def near(self, bb):
        c = self.CELL
        seen = set()
        for gx in range(bb[0] // c, bb[2] // c + 1):
            for gy in range(bb[1] // c, bb[3] // c + 1):
                for i in self.grid.get((gx, gy), ()):
                    if i not in seen:
                        seen.add(i)
                        yield self.rings[i]

    def overlaps(self, ring):
        """True when one of the shapes covers the ring's centre or the ring covers a shape's centre."""
        if not self.rings:
            return False
        xs, ys = [p[0] for p in ring], [p[1] for p in ring]
        bb = (min(xs), min(ys), max(xs), max(ys))
        c = centroid(ring)
        for other, obb, oc in self.near(bb):
            if obb[0] <= c[0] <= obb[2] and obb[1] <= c[1] <= obb[3] and inside(c, other):
                return True
            if bb[0] <= oc[0] <= bb[2] and bb[1] <= oc[1] <= bb[3] and inside(oc, ring):
                return True
        return False


def uint_value(v):
    out = bytearray()
    st.put_varint(out, 5 << 3)
    st.put_varint(out, v)
    return bytes(out)


def add_to_layer(layer, name, adds, dedupe, group=True):
    """The layer (bytes, or None: a new one) with the footprints added, and how many were added / left out.
    adds: [(polygons in tile coordinates, render_height, render_min_height)]. With group, the footprints
    with the same attributes become one MultiPolygon feature (drawn alike, a third smaller)."""
    feats, keys, vals = [], [], []
    extent, version = EXTENT, 2
    if layer is not None:
        for fn, _wt, v in st.fields(layer):
            if fn == 2:
                feats.append(bytes(v))
            elif fn == 3:
                keys.append(bytes(v).decode("utf-8", "replace"))
            elif fn == 4:
                vals.append(bytes(v))
            elif fn == 5:
                extent = v
            elif fn == 15:
                version = v
    if extent != EXTENT:
        raise ValueError(f"layer {name}: extent {extent}, expected {EXTENT}")
    shapes = None
    if dedupe:
        rings = []
        for f in feats:
            gtype, geom = 0, None
            for fn, _wt, v in st.fields(f):
                if fn == 3:
                    gtype = v
                elif fn == 4:
                    geom = v
            if gtype == 3 and geom is not None:
                rings += [r for r in decode_rings(geom) if ring_area2(r) > 0]
        shapes = Shapes(rings)
    key_ix = {k: i for i, k in enumerate(keys)}
    val_ix = {v: i for i, v in enumerate(vals)}

    def tag(k, v):
        if k not in key_ix:
            key_ix[k] = len(keys)
            keys.append(k)
        vb = uint_value(v)
        if vb not in val_ix:
            val_ix[vb] = len(vals)
            vals.append(vb)
        return [key_ix[k], val_ix[vb]]

    added = dropped = 0
    kept = []
    for polys, h, mh in adds:
        if shapes is not None and shapes.overlaps(polys[0][0]):
            dropped += 1
            continue
        kept.append((polys, h, mh))
        added += 1
    if group:
        groups = {}
        for polys, h, mh in kept:
            groups.setdefault((h, mh), []).extend(polys)
        # row by row, so the cursor moves little from one footprint to the next
        kept = [(sorted(polys, key=lambda p: (p[0][0][1] // 256, p[0][0][0])), h, mh)
                for (h, mh), polys in groups.items()]
    for polys, h, mh in kept:
        f = bytearray()
        tags = []
        if h is not None:
            tags += tag("render_height", h)
            if mh is not None:
                tags += tag("render_min_height", mh)
        if tags:
            t = bytearray()
            for x in tags:
                st.put_varint(t, x)
            st.put_bytes(f, 2, t)
        st.put_varint(f, 3 << 3)
        st.put_varint(f, 3)
        st.put_bytes(f, 4, encode_polygon(polys))
        feats.append(bytes(f))
    if not added:
        return layer, 0, dropped
    out = bytearray()
    st.put_varint(out, 15 << 3)
    st.put_varint(out, version)
    st.put_bytes(out, 1, name.encode())
    for f in feats:
        st.put_bytes(out, 2, f)
    for k in keys:
        st.put_bytes(out, 3, k.encode())
    for v in vals:
        st.put_bytes(out, 4, v)
    st.put_varint(out, 5 << 3)
    st.put_varint(out, extent)
    return bytes(out), added, dropped


def unpack(buf):
    """Footprints of a tile's packed int32 records: [(rings in world units, h, mh)]."""
    out = []
    i = 0
    n = len(buf)
    while i < n:
        h, mh, npoly = buf[i], buf[i + 1], buf[i + 2]
        i += 3
        polys = []
        for _ in range(npoly):
            nrings = buf[i]
            i += 1
            rings = []
            for _ in range(nrings):
                m = buf[i]
                i += 1
                rings.append([(buf[i + 2 * k], buf[i + 2 * k + 1]) for k in range(m)])
                i += 2 * m
            polys.append(rings)
        out.append((polys, None if h < 0 else h, None if mh < 0 else mh))
    return out


def unit_m2(y, z=MAX_ZOOM):
    """Square metres per tile unit² at the middle of tile row y."""
    lat = math.atan(math.sinh(math.pi * (1 - 2 * (y + 0.5) / (1 << z))))
    m = 40075016.686 * math.cos(lat) / (EXTENT << z)
    return m * m


def merge_tile(raw, x, y, packed, dedupe=True, group=True, min_area=0.0, z=MAX_ZOOM, layer_name="building"):
    """(tile bytes, added, left out): the footprints of packed (int32 records) added to tile (x, y).
    min_area: footprints smaller than this many m² are skipped (not counted)."""
    ox, oy = x * EXTENT, y * EXTENT
    min_units = 2 * min_area / unit_m2(y, z) if min_area else 0
    adds = []
    for polys, h, mh in unpack(packed):
        if min_units and abs(ring_area2(polys[0][0])) < min_units:
            continue
        tp = tile_polygons(polys, ox, oy)
        if tp:
            adds.append((tp, h, mh))
    if not adds:
        return raw, 0, 0
    parts = []
    target = None
    if raw:
        for fn, _wt, v in st.fields(raw):
            if fn != 3:
                parts.append((fn, None, None))
                continue
            name = None
            for lfn, _lwt, lv in st.fields(v):
                if lfn == 1:
                    name = bytes(lv).decode()
                    break
            if name == layer_name and target is None:
                target = len(parts)
            parts.append((fn, name, bytes(v)))
    layer, added, dropped = add_to_layer(parts[target][2] if target is not None else None, layer_name, adds, dedupe,
                                         group)
    if not added:
        return raw, 0, dropped
    out = bytearray()
    for i, (fn, name, v) in enumerate(parts):
        if fn != 3:
            continue
        st.put_bytes(out, 3, layer if i == target else v)
    if target is None:
        st.put_bytes(out, 3, layer)
    return bytes(out), added, dropped


# --------------------------------------------------------------------------
# merge: the footprints into a PMTiles archive
# --------------------------------------------------------------------------
def bucket(rows, z=MAX_ZOOM):
    """{(x, y): array('i') of packed footprints} of the tiles each footprint touches (with BUFFER)."""
    tiles = {}
    n = 0
    for rec in rows:
        polys = []
        for poly in rec.get("g") or ():
            polys.append([[world_xy(lon, lat, z) for lon, lat in ring] for ring in poly])
        if not polys:
            continue
        xs = [p[0] for poly in polys for p in poly[0]]
        ys = [p[1] for poly in polys for p in poly[0]]
        rec_buf = array.array("i", (rec.get("h", -1) if rec.get("h") is not None else -1,
                                    rec.get("mh", -1) if rec.get("mh") is not None else -1, len(polys)))
        for poly in polys:
            rec_buf.append(len(poly))
            for ring in poly:
                rec_buf.append(len(ring))
                for p in ring:
                    rec_buf.extend(p)
        for tx in range((min(xs) - BUFFER) // EXTENT, (max(xs) + BUFFER) // EXTENT + 1):
            for ty in range((min(ys) - BUFFER) // EXTENT, (max(ys) + BUFFER) // EXTENT + 1):
                tiles.setdefault((tx, ty), array.array("i")).extend(rec_buf)
        n += 1
    return tiles, n


def find(entries, tid):
    """(length, offset) of tile tid in sorted archive entries [(tile_id, run length, length, offset)], or None."""
    i = bisect.bisect_right(entries, (tid, float("inf"))) - 1
    if i >= 0:
        t, rl, ln, off = entries[i]
        if t <= tid < t + rl:
            return ln, off
    return None


_W = {}


def _init(path, opts, level):
    _W.update(fh=open(path, "rb"), opts=opts, level=level)


def _work(job):
    tid, x, y, off, ln, packed = job
    raw = b""
    if off is not None:
        _W["fh"].seek(off)
        raw = gzip.decompress(_W["fh"].read(ln))
    tile, added, dropped = merge_tile(raw, x, y, array.array("i", packed), **_W["opts"])
    comp = gzip.compress(tile, compresslevel=_W["level"], mtime=0) if added else None
    return tid, comp, added, dropped


def rewrite(src, dst, h, meta, entries, replaced):
    """Write dst: the tiles of archive src (header h, sorted directory entries) with the gzipped tiles in
    replaced ({tile id: bytes}: changed ones, and new ones src did not have) and metadata meta. Unchanged
    tiles are copied byte for byte; identical tiles are stored once and runs of them merged."""
    replaced = dict(replaced)
    items = []  # (tid, run length, ("src", off, len) | ("new", bytes))
    changed = sorted(replaced)
    for tid, rl, ln, off in entries:
        i = bisect.bisect_left(changed, tid)
        hits = []
        while i < len(changed) and changed[i] < tid + rl:
            hits.append(changed[i])
            i += 1
        if not hits:
            items.append((tid, rl, ("src", off, ln)))
            continue
        start = tid
        for t in hits:
            if t > start:
                items.append((start, t - start, ("src", off, ln)))
            items.append((t, 1, ("new", replaced.pop(t))))
            start = t + 1
        if start < tid + rl:
            items.append((start, tid + rl - start, ("src", off, ln)))
    for t, comp in replaced.items():  # tiles the archive did not have
        items.append((t, 1, ("new", comp)))
    items.sort(key=lambda it: it[0])
    import tempfile
    fd, data_path = tempfile.mkstemp(prefix=".tiles-", dir=os.path.dirname(os.path.abspath(dst)) or ".")
    new_entries, by_hash = [], {}
    data_len = 0
    try:
        with os.fdopen(fd, "wb") as data, open(src, "rb") as fin:
            for tid, rl, (kind, *rest) in items:
                if kind == "src":
                    fin.seek(rest[0])
                    comp = fin.read(rest[1])
                else:
                    comp = rest[0]
                key = hashlib.sha256(comp).digest()
                if key in by_hash:
                    doff = by_hash[key]
                else:
                    doff = data_len
                    by_hash[key] = doff
                    data.write(comp)
                    data_len += len(comp)
                last = new_entries[-1] if new_entries else None
                if last and last[3] == doff and last[0] + last[1] == tid:
                    new_entries[-1] = (last[0], last[1] + rl, last[2], last[3])
                else:
                    new_entries.append((tid, rl, len(comp), doff))
        tmp = dst + ".part"
        st.write_archive(tmp, h, meta, new_entries, data_path, data_len, len(by_hash))
        os.replace(tmp, dst)
    finally:
        if os.path.exists(data_path):
            os.unlink(data_path)


def merge(src, buildings, dst, dedupe=True, group=True, min_area=0.0, jobs=None, level=9, log=print):
    """Write src with the footprints of buildings (a file from write()) to dst; returns a summary dict.
    dedupe, group: add_to_layer; min_area: merge_tile."""
    h, meta, entries = st.read_archive(src)
    if h["tile_type"] != 1 or h["tile_comp"] != 2:
        raise ValueError("not an MVT archive with gzip tiles")
    z = h["max_zoom"]
    head, rows = read(buildings)
    tiles, n_in = bucket(rows, z)
    lo = tile_id(z, 0, 0)
    hi = tile_id(z + 1, 0, 0) if z < 31 else 1 << 62
    jobs_in = []
    for (x, y), packed in tiles.items():
        if not (0 <= x < (1 << z) and 0 <= y < (1 << z)):
            continue
        tid = tile_id(z, x, y)
        assert lo <= tid < hi
        ln, off = find(entries, tid) or (0, None)
        jobs_in.append((tid, x, y, off, ln, packed.tobytes()))
    jobs_in.sort()
    replaced = {}
    added = dropped = 0
    opts = {"dedupe": dedupe, "group": group, "min_area": min_area, "z": z}
    with Pool(jobs or os.cpu_count(), initializer=_init, initargs=(src, opts, level)) as pool:
        for tid, comp, a, d in pool.imap_unordered(_work, jobs_in, chunksize=4):
            added += a
            dropped += d
            if comp is not None:
                replaced[tid] = comp
    meta = dict(meta)
    att = meta.get("attribution") or ""
    if "overturemaps.org" not in att:
        meta["attribution"] = (att + " " if att else "") + ATTRIBUTION
    for layer in meta.get("vector_layers") or []:
        if layer.get("id") == "building" and isinstance(layer.get("fields"), dict):
            for k in ("render_height", "render_min_height"):
                layer["fields"].setdefault(k, "Number")
    meta["orbit_open_buildings"] = {
        "source": "Overture Maps Foundation, buildings theme", "release": head.get("release") or "",
        "license": "ODbL-1.0", "datasets": head.get("datasets") or {},
        "added": added, "left_out_overlapping_osm": dropped, "min_area_m2": min_area}
    rewrite(src, dst, h, meta, entries, replaced)
    before, after = os.path.getsize(src), os.path.getsize(dst)
    summary = {"footprints": n_in, "tiles": len(jobs_in), "added": added, "left_out_overlapping_osm": dropped,
               "bytes_before": before, "bytes_after": after}
    log(f"{n_in:,} footprints in {len(jobs_in):,} z{z} tiles; {added:,} added (in each tile they reach)"
        + (f", {dropped:,} left out (an OSM building is there)" if dedupe else "")
        + f"; {before:,} -> {after:,} bytes (+{(after - before) / 1e6:.2f} MB, "
        f"+{100 * (after - before) / max(before, 1):.1f} %)")
    return summary


# --------------------------------------------------------------------------
# estimate: fill a render_height on the tiles' own buildings that lack one
# --------------------------------------------------------------------------
def estimate_layer(layer, x, y, z=MAX_ZOOM):
    """(layer bytes, filled, candidates): the building layer with an estimated
    render_height added to each polygon feature that has neither render_height
    nor render_min_height (and is not hidden from 3D). Every existing feature,
    tag, id and geometry is kept; only the new tag is added. candidates counts
    the features considered (polygons without a height)."""
    name = None
    extent, version = EXTENT, 2
    feats, keys, vals = [], [], []
    for fn, _wt, v in st.fields(layer):
        if fn == 1:
            name = bytes(v).decode()
        elif fn == 2:
            feats.append(bytes(v))
        elif fn == 3:
            keys.append(bytes(v).decode("utf-8", "replace"))
        elif fn == 4:
            vals.append(bytes(v))
        elif fn == 5:
            extent = v
        elif fn == 15:
            version = v
    if extent != EXTENT:
        raise ValueError(f"layer building: extent {extent}, expected {EXTENT}")
    rh_key = keys.index("render_height") if "render_height" in keys else None
    rmh_key = keys.index("render_min_height") if "render_min_height" in keys else None
    hide_key = keys.index("hide_3d") if "hide_3d" in keys else None
    # a value index whose decoded value is boolean true (for hide_3d)
    true_vals = {i for i, vb in enumerate(vals) if _value_is_true(vb)}
    # OpenMapTiles/Planetiler writes render_height = OMT_UNKNOWN_HEIGHT (5 m) for every building with no
    # height tag and no building:levels tag — the overwhelming majority of a city's buildings. Those carry
    # a render_height, but it is a default, not a measurement, so the estimate must fill them too: otherwise
    # they keep the 5 m sentinel and the style draws them all at its flat one-storey default, a whole city
    # of identical slabs. A value index that decodes to the sentinel marks such a building (see candidates).
    unknown_vals = {i for i, vb in enumerate(vals) if st.mvt_value(bytes(vb)) == OMT_UNKNOWN_HEIGHT}
    key_ix = {k: i for i, k in enumerate(keys)}
    val_ix = {v: i for i, v in enumerate(vals)}

    def add_value(v):
        vb = uint_value(v)
        if vb not in val_ix:
            val_ix[vb] = len(vals)
            vals.append(vb)
        return val_ix[vb]

    if "render_height" not in key_ix:
        key_ix["render_height"] = len(keys)
        keys.append("render_height")

    out_feats = []
    filled = candidates = 0
    for feat in feats:
        fid, tags, gtype, geom = None, (), 0, None
        for fn, _wt, v in st.fields(feat):
            if fn == 1:
                fid = v
            elif fn == 2:
                tags = st.packed(v)
            elif fn == 3:
                gtype = v
            elif fn == 4:
                geom = v
        tags = list(tags)
        tag_keys = set(tags[0::2])
        # The position of render_height's value in this feature's tags (so a sentinel can be replaced), and
        # whether that value is the OMT unknown sentinel. A real render_min_height (a mapped base) always
        # keeps the feature as it is.
        rh_pos = None
        if rh_key is not None:
            for i in range(0, len(tags) - 1, 2):
                if tags[i] == rh_key:
                    rh_pos = i + 1
                    break
        has_min = rmh_key is not None and rmh_key in tag_keys
        unknown_height = rh_pos is not None and tags[rh_pos] in unknown_vals
        hidden = False
        if hide_key is not None:
            for i in range(0, len(tags) - 1, 2):
                if tags[i] == hide_key and tags[i + 1] in true_vals:
                    hidden = True
                    break
        # A candidate carries no mapped height: either no render_height at all, or only the OMT sentinel,
        # and never a render_min_height. A real height or levels (render_height != 5) is left untouched.
        if gtype == 3 and geom is not None and not has_min and (rh_pos is None or unknown_height) and not hidden:
            candidates += 1
            h = _estimate_from_geom(geom, x, y, z)
            if h is not None:
                if rh_pos is not None:
                    tags[rh_pos] = add_value(h)  # replace the sentinel with the estimate
                else:
                    tags = tags + [key_ix["render_height"], add_value(h)]
                filled += 1
        out_feats.append(_encode_feature(fid, tags, gtype, geom))

    out = bytearray()
    st.put_varint(out, 15 << 3)
    st.put_varint(out, version)
    st.put_bytes(out, 1, (name or "building").encode())
    for f in out_feats:
        st.put_bytes(out, 2, f)
    for k in keys:
        st.put_bytes(out, 3, k.encode())
    for v in vals:
        st.put_bytes(out, 4, v)
    st.put_varint(out, 5 << 3)
    st.put_varint(out, extent)
    return bytes(out), filled, candidates


def _value_is_true(vb):
    """True when an MVT value (field 7, bool) decodes to true."""
    for fn, _wt, v in st.fields(vb):
        if fn == 7:
            return bool(v)
    return False


def _encode_feature(fid, tags, gtype, geom):
    f = bytearray()
    if fid is not None:
        st.put_varint(f, 1 << 3)
        st.put_varint(f, fid)
    if tags:
        t = bytearray()
        for v in tags:
            st.put_varint(t, v)
        st.put_bytes(f, 2, t)
    if gtype:
        st.put_varint(f, 3 << 3)
        st.put_varint(f, gtype)
    if geom is not None:
        st.put_bytes(f, 4, geom)
    return bytes(f)


def _estimate_from_geom(geom, x, y, z):
    """Estimated render_height (metres) for a tile polygon feature with no
    mapped height: the m² of its exterior rings and the centroid of its first
    exterior ring, through building_heights. No building type is available on a
    tile's own features (the style reads none, so slimming drops it), so this is
    an area-driven estimate. None when there is no exterior ring to measure."""
    exteriors = [r for r in decode_rings(geom) if ring_area2(r) > 0]
    if not exteriors:
        return None
    units_per_m2 = unit_m2(y, z)
    area_m2 = sum(ring_area2(r) for r in exteriors) / 2.0 * units_per_m2
    cx, cy = centroid(exteriors[0])
    key = bh.variation_key(x, y, cx, cy)
    return bh.estimate_height_m(None, area_m2, key)


def estimate_tile(raw, x, y, z=MAX_ZOOM, layer_name="building"):
    """(tile bytes, filled, candidates): tile (x, y) with the building layer's
    own un-heighted polygons given an estimated render_height. Other layers are
    copied byte for byte; raw is returned unchanged when nothing is filled."""
    target = None
    parts = []
    for fn, _wt, v in st.fields(raw):
        if fn != 3:
            parts.append((fn, None))
            continue
        name = None
        for lfn, _lwt, lv in st.fields(v):
            if lfn == 1:
                name = bytes(lv).decode()
                break
        if name == layer_name and target is None:
            target = len(parts)
        parts.append((fn, bytes(v)))
    if target is None:
        return raw, 0, 0
    layer, filled, candidates = estimate_layer(parts[target][1], x, y, z)
    if not filled:
        return raw, 0, candidates
    out = bytearray()
    for i, (fn, v) in enumerate(parts):
        if fn != 3:
            continue
        st.put_bytes(out, 3, layer if i == target else v)
    return bytes(out), filled, candidates


_WE = {}


def _init_est(path, level, z):
    _WE.update(fh=open(path, "rb"), level=level, z=z)


def _work_est(job):
    tid, x, y, off, ln = job
    _WE["fh"].seek(off)
    raw = gzip.decompress(_WE["fh"].read(ln))
    tile, filled, candidates = estimate_tile(raw, x, y, _WE["z"])
    comp = gzip.compress(tile, compresslevel=_WE["level"], mtime=0) if filled else None
    return tid, comp, filled, candidates


def estimate_heights(src, dst, jobs=None, level=9, log=print):
    """Write src to dst with an estimated render_height added to the max-zoom
    tiles' own building polygons that carry none. Returns a summary dict."""
    h, meta, entries = st.read_archive(src)
    if h["tile_type"] != 1 or h["tile_comp"] != 2:
        raise ValueError("not an MVT archive with gzip tiles")
    z = h["max_zoom"]
    jobs_in = []
    for tid, rl, ln, off in entries:
        if st.zoom_of(tid) != z:
            continue
        for t in range(tid, tid + rl):
            _z, x, y = tile_zxy(t)
            jobs_in.append((t, x, y, off, ln))
    jobs_in.sort()
    replaced = {}
    filled = candidates = tiles = 0
    with Pool(jobs or os.cpu_count(), initializer=_init_est, initargs=(src, level, z)) as pool:
        for tid, comp, f, c in pool.imap_unordered(_work_est, jobs_in, chunksize=8):
            candidates += c
            if comp is not None:
                replaced[tid] = comp
                filled += f
                tiles += 1
    meta = dict(meta)
    meta["orbit_estimated_heights"] = {"filled": filled, "candidates": candidates, "floor_m": bh.FLOOR_M}
    rewrite(src, dst, h, meta, entries, replaced)
    before, after = os.path.getsize(src), os.path.getsize(dst)
    summary = {"candidates": candidates, "filled": filled, "tiles": tiles,
               "bytes_before": before, "bytes_after": after}
    log(f"{filled:,} of {candidates:,} un-heighted buildings in {tiles:,} z{z} tiles given an estimated height; "
        f"{before:,} -> {after:,} bytes (+{(after - before) / 1e6:.2f} MB, "
        f"+{100 * (after - before) / max(before, 1):.1f} %)")
    return summary


def count(path, points, layer_name="building"):
    """[(lon, lat, z, x, y, buildings, with render_height)] for the max-zoom tile at each point
    (buildings: polygons, so the footprints of a MultiPolygon feature count one by one)."""
    h, _meta, entries = st.read_archive(path)
    z = h["max_zoom"]
    out = []
    with open(path, "rb") as f:
        for lon, lat in points:
            wx, wy = world_xy(lon, lat, z)
            x, y = wx // EXTENT, wy // EXTENT
            n = tall = 0
            hit = find(entries, tile_id(z, x, y))
            if hit:
                f.seek(hit[1])
                raw = gzip.decompress(f.read(hit[0]))
                for fn, _wt, v in st.fields(raw):
                    if fn != 3:
                        continue
                    name, keys, feats = None, [], []
                    for lfn, _lwt, lv in st.fields(v):
                        if lfn == 1:
                            name = bytes(lv).decode()
                        elif lfn == 2:
                            feats.append(lv)
                        elif lfn == 3:
                            keys.append(bytes(lv).decode())
                    if name != layer_name:
                        continue
                    ki = keys.index("render_height") if "render_height" in keys else None
                    for ft in feats:
                        tags, gtype, geom = (), 0, None
                        for ffn, _fwt, fv in st.fields(ft):
                            if ffn == 2:
                                tags = st.packed(fv)
                            elif ffn == 3:
                                gtype = fv
                            elif ffn == 4:
                                geom = fv
                        # a MultiPolygon holds several buildings: count its exterior rings
                        k = sum(1 for r in decode_rings(geom) if ring_area2(r) > 0) if gtype == 3 and geom else 1
                        n += k
                        if ki is not None and ki in tags[0::2]:
                            tall += k
            out.append((lon, lat, z, x, y, n, tall))
    return out


# --------------------------------------------------------------------------
def log(msg):
    print(f"open buildings: {msg}", file=sys.stderr)


def cmd_fetch(a):
    bbox = op.parse_bbox(a.bbox)
    poly = a.poly if a.poly and os.path.isfile(a.poly) else None
    box, contains = op.region_filter(bbox, poly)
    t0 = time.time()
    if a.cmd == "convert":
        release = a.release or os.environ.get("OVERTURE_RELEASE") or ""
        sources = [(p, p) for p in a.parquet]
    else:
        try:
            import pyarrow  # noqa: F401
        except ImportError:
            log("pyarrow is not installed (pip install -r infra/scripts/requirements-overture.txt)")
            return 3
        release = op.pick_release(override=a.release or None)
        prefix = f"release/{release}/theme=buildings/type=building/"
        files = list_files(op.BASE_URL, prefix)
        if not files:
            raise RuntimeError(f"no buildings files under {op.BASE_URL}{prefix}")
        log(f"release {release}: {len(files)} buildings files; region box {','.join(str(v) for v in box)}"
            + (f", polygon {poly}" if poly else ""))
        # opened only when needed (HttpRangeFile asks for the size when the listing has none)
        sources = [(k, (lambda k=k, size=size: op.HttpRangeFile(op.BASE_URL + urllib.parse.quote(k), size)))
                   for k, size in files]
    index = load_index(a.index, release) if a.index else {}
    if index:
        log(f"row-group index {a.index}: {len(index)} files known")
    seen = [0]

    def counted(rows):
        for r in rows:
            seen[0] += 1
            yield r
    datasets, dropped = {}, {}
    opened = []
    records = convert_stream(counted(read_buildings(sources, box, log, index, opened)), contains, datasets, dropped,
                             estimate=a.estimate)
    n = write(a.out, release, bbox, records, datasets, dropped)
    if a.index and a.cmd == "fetch":
        save_index(a.index, release, index)
    fetched = sum(getattr(s, "bytes_read", 0) for s in opened)
    log(f"{seen[0]:,} footprints read, {n:,} kept (dropped: {dropped}); "
        + (f"{fetched / 1e6:.1f} MB read, " if fetched else "") + f"{time.time() - t0:.0f} s → {a.out}")
    return 0


def cmd_merge(a):
    merge(a.input, a.buildings, a.output, dedupe=not a.no_dedupe, group=not a.no_group, min_area=a.min_area,
          jobs=a.jobs, level=a.gzip_level, log=log)
    return 0


def cmd_estimate(a):
    estimate_heights(a.input, a.output, jobs=a.jobs, level=a.gzip_level, log=log)
    return 0


def cmd_version(a):
    """The estimate heuristic's version, for config.sh's map-options stamp."""
    print(f"estimate-v{bh.HEURISTIC_VERSION} floor_m={bh.FLOOR_M}")
    return 0


def cmd_count(a):
    pts = [tuple(float(v) for v in p.split(",")) for p in a.at]
    for lon, lat, z, x, y, n, tall in count(a.file, pts):
        print(f"{lon:.4f},{lat:.4f}  z{z}/{x}/{y}  {n} buildings ({tall} with a height)")
    return 0


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("fetch", "convert"):
        p = sub.add_parser(name)
        p.add_argument("--bbox", required=True, help="W,S,E,N")
        p.add_argument("--poly", default="", help="the region's .poly outline (optional)")
        p.add_argument("--release", default="", help="release id (default: OVERTURE_RELEASE, else the newest)")
        p.add_argument("--index", default="", help="row-group index file kept between fetches (optional)")
        p.add_argument("--estimate-heights", dest="estimate", action="store_true", default=True,
                       help="fill a missing height from type/area (default)")
        p.add_argument("--no-estimate-heights", dest="estimate", action="store_false",
                       help="leave footprints without a height (the style's default applies)")
        if name == "convert":
            p.add_argument("parquet", nargs="+")
        p.add_argument("out")
    m = sub.add_parser("merge")
    m.add_argument("input")
    m.add_argument("buildings")
    m.add_argument("output")
    m.add_argument("--no-dedupe", action="store_true", help="keep footprints that overlap an OSM building")
    m.add_argument("--no-group", action="store_true", help="one feature per footprint")
    m.add_argument("--min-area", type=float, default=0.0, help="leave out footprints smaller than this (m²)")
    m.add_argument("--jobs", type=int, default=None)
    m.add_argument("--gzip-level", type=int, default=9, choices=range(1, 10))
    e = sub.add_parser("estimate")
    e.add_argument("input")
    e.add_argument("output")
    e.add_argument("--jobs", type=int, default=None)
    e.add_argument("--gzip-level", type=int, default=9, choices=range(1, 10))
    c = sub.add_parser("count")
    c.add_argument("file")
    c.add_argument("--at", action="append", required=True, help="LON,LAT (repeatable)")
    sub.add_parser("version")
    a = ap.parse_args(argv)
    return {"fetch": cmd_fetch, "convert": cmd_fetch, "merge": cmd_merge, "estimate": cmd_estimate,
            "count": cmd_count, "version": cmd_version}[a.cmd](a)


if __name__ == "__main__":
    try:
        rc = main()
    except SystemExit as e:
        rc = e.code if isinstance(e.code, int) or e.code is None else 1
        if rc == 1 and not isinstance(e.code, int):
            print(e.code, file=sys.stderr)
    except Exception as e:  # noqa: BLE001 — build-pmtiles.sh goes on without the footprints, and says why
        log(f"failed: {type(e).__name__}: {e}")
        rc = 1
    # pyarrow's thread pools can abort the interpreter's teardown (overture_places._exit).
    sys.stdout.flush()
    sys.stderr.flush()
    os._exit(rc or 0)
