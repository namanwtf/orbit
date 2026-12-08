#!/usr/bin/env python3
"""World base: the small world map, place index and region borders bundled
with the Orbit apps, from Natural Earth (public domain). Standard library only.

    extract  --natural-earth NE --out DIR
             Copy the shapefiles the map schema reads (world-base.yml) out of
             Natural Earth (a zip, nested or flat, or a directory) into DIR.
    prepare  --natural-earth NE --out political.geojson [--maxzoom 7]
             Country and state borders and place labels for the map, with the
             border rules of docs/data-sources.md ("World base") applied, and
             the country lines of each point of view in VIEWS that the
             undisputed lines leave out (layer boundary_view; docs/data-sources.md,
             "India's borders").
    index    --natural-earth NE --out world-search.json
             The world search index (search-core's format): countries, states
             and provinces, cities and towns, with coordinates.
    borders  --out world-borders.json [--catalog catalog.json --geofabrik-index
             index-v1.json [--polys DIR]] [--natural-earth NE] [--tolerance DEG]
             Simplified polygons of the world catalogue's regions (from
             Geofabrik's boundaries), or, when the catalogue is not given or
             lacks polygons, of Natural Earth's countries (and the states of
             the countries the catalogue splits).
    manifest --files-dir DIR --out world-base.json [--url-base URL] [--maxzoom N]
             world-base.json: name, bytes, sha256 (and gzip copy) of each file.
    lock     --manifest world-base.json --out world-base.lock
             The file the Android build reads (url, bytes, sha256 per file).
    budget   --manifest world-base.json [--max-mb 15] [--markdown]
             Print the sizes; exit 3 when the download is over the budget.

File formats (consumers: apps/android packs/WorldBase*.kt, search/WorldIndex*.kt):

  world-search.json
    {"v":2,"region":"world","attribution":..,"items":[[name, kind, lon, lat,
     rank, latin|null, detail, cc], ...]}
    The pack index format (search-core reads the first six fields) plus two:
    detail ("Guangdong, China") and cc (ISO 3166-1 alpha-2, "" when unknown).
    kind: country | region (state, province…) | city. A place's other names
    (local script, English, alternates) follow its main entry with the same
    kind and coordinates, so search-core folds them into one place.

  world-borders.json
    {"v":1,"source":"catalog"|"natural-earth","precision":4,"tolerance":..,
     "regions":[{"id","name","country"?,"parent"?,"path"?,"continent"?,
                 "level"?,"approx"?,"bbox":[w,s,e,n],"rings":["<encoded>",…]}]}
    rings: Google encoded polylines (precision 1e-4 degrees), outer rings and
    holes together; a point is inside a region when it is inside an odd
    number of its rings. approx: true when the region had no boundary polygon
    and its bounding box stands in. A boundary that crosses the antimeridian
    keeps Geofabrik's coordinates (longitudes beyond 180).
"""
import argparse
import datetime as dt
import gzip
import hashlib
import json
import math
import os
import re
import shutil
import struct
import sys
import zipfile

INDEX_VERSION = 2
BORDERS_VERSION = 1
MANIFEST_VERSION = 1
LOCK_VERSION = 1
ATTRIBUTION = "Natural Earth (public domain), naturalearthdata.com"
DEFAULT_MAXZOOM = 7
DEFAULT_BUDGET_MB = 15.0

# Shapefiles the map schema reads (infra/world-base/world-base.yml sources).
PHYSICAL_LAYERS = (
    "ne_110m_ocean", "ne_50m_ocean", "ne_10m_ocean",
    "ne_110m_lakes", "ne_50m_lakes", "ne_10m_lakes",
    "ne_10m_geography_marine_polys",
    "ne_50m_rivers_lake_centerlines", "ne_10m_rivers_lake_centerlines",
    "ne_110m_glaciated_areas", "ne_50m_glaciated_areas", "ne_10m_glaciated_areas",
    "ne_50m_urban_areas", "ne_10m_urban_areas",
    "ne_10m_roads",
)
SHAPE_PARTS = (".shp", ".shx", ".dbf", ".prj", ".cpg")

COUNTRY_BORDERS = "ne_10m_admin_0_boundary_lines_land"
# Claim lines, lines of control and the like round disputed areas: the lines
# a country's own map may show where the land lines above do not run.
DISPUTED_AREA_BORDERS = "ne_10m_admin_0_boundary_lines_disputed_areas"
STATE_BORDERS = "ne_10m_admin_1_states_provinces_lines"
COUNTRIES = "ne_10m_admin_0_countries"
STATES = "ne_10m_admin_1_states_provinces"
PLACES = "ne_10m_populated_places"

# Natural Earth's feature classes for an undisputed line. Natural Earth
# records how ~30 countries' official maps show each line (FCLASS_IN for
# India, FCLASS_CN for China, …; empty = as FEATURECLA). A line is drawn only
# when every one of them agrees it is a plain border.
COUNTRY_LINE = "International boundary (verify)"
STATE_LINE = "Admin-1 boundary"
# Points of view written to the boundary_view layer: the code the style
# filters on ("view") and the Natural Earth field with that country's
# classes. India: maps shown in India draw its boundary as the Survey of
# India does (docs/data-sources.md, "India's borders").
VIEWS = {"IN": "FCLASS_IN"}
# Country units whose own label would take a side.
UNLABELLED_COUNTRY_TYPES = {"Disputed", "Indeterminate"}
PLACE_CLASSES = {
    "Populated place", "Populated Place", "Admin-0 capital", "Admin-0 capital alt",
    "Admin-0 region capital", "Admin-1 capital", "Admin-1 region capital",
}
CITY_POPULATION = 100_000
# Natural Earth borders (no catalogue): states and provinces only of the
# countries the world catalogue splits into states (world_catalog.py SPLIT and
# OSMFR_SPLITS), every other country as one region, like the catalogue.
STATE_COUNTRIES = frozenset("DE FR IT GB ES PL RU US CA BR JP IN ID AU CN".split())

# Natural Earth's name field in the local language, by ISO country code. Its
# names are English or romanised; the local one is added so a place can be
# found as it is written there (深圳, दिल्ली, Москва).
LOCAL_NAME = {}
for _codes, _field in (
    ("CN HK MO SG", "zh"), ("TW", "zht"), ("JP", "ja"), ("KR KP", "ko"), ("IN", "hi"), ("BD", "bn"),
    ("RU BY KZ KG", "ru"), ("UA", "uk"), ("IR AF", "fa"), ("IL", "he"), ("PK", "ur"), ("GR CY", "el"),
    ("VN", "vi"), ("TR", "tr"), ("DE AT CH LI", "de"), ("FR BE LU MC", "fr"), ("IT SM", "it"),
    ("NL", "nl"), ("PL", "pl"), ("SE", "sv"), ("HU", "hu"), ("ID", "id"), ("PT BR AO MZ", "pt"),
    ("ES MX AR CO PE VE CL EC GT CU BO DO HN PY SV NI CR PA UY", "es"),
    ("SA AE EG IQ JO KW LB LY MA OM QA SY TN YE DZ BH SD PS", "ar"),
):
    for _c in _codes.split():
        LOCAL_NAME[_c] = _field


def log(msg):
    print(msg, file=sys.stderr)


# --------------------------------------------------------------------------
# Natural Earth: shapefiles (.shp + .dbf), from a zip or a directory
# --------------------------------------------------------------------------
class NaturalEarth:
    """Reads Natural Earth shapefiles by layer name (ne_10m_roads) from the
    full Natural Earth zip (nested folders), the repacked flat zip
    (build-pmtiles.sh), or a directory."""

    def __init__(self, path):
        self.path = path
        self.files = {}
        if os.path.isdir(path):
            self.zip = None
            for root, _, names in os.walk(path):
                for n in names:
                    self.files.setdefault(n.lower(), os.path.join(root, n))
        else:
            self.zip = zipfile.ZipFile(path)
            for info in self.zip.infolist():
                base = info.filename.rsplit("/", 1)[-1]
                if base:
                    self.files.setdefault(base.lower(), info.filename)

    def has(self, layer):
        return layer.lower() + ".shp" in self.files and layer.lower() + ".dbf" in self.files

    def read_bytes(self, name):
        p = self.files.get(name.lower())
        if p is None:
            return None
        if self.zip is None:
            with open(p, "rb") as f:
                return f.read()
        return self.zip.read(p)

    def require(self, layer):
        if not self.has(layer):
            sys.exit(f"{self.path}: no {layer}.shp/.dbf (is this Natural Earth?)")

    def records(self, layer, geometry=True):
        """(attributes, geometry) per record; geometry is None for a null
        shape or when geometry=False. Geometry: ("Point", (x, y)),
        ("LineString", [parts]) or ("Polygon", [rings]); parts and rings are
        lists of (x, y)."""
        self.require(layer)
        cpg = self.read_bytes(layer + ".cpg")
        encoding = (cpg.decode("ascii", "replace").strip() if cpg else "") or "utf-8"
        if encoding.upper() in ("UTF8", "UTF-8"):
            encoding = "utf-8"
        rows = list(read_dbf(self.read_bytes(layer + ".dbf"), encoding))
        shapes = read_shp(self.read_bytes(layer + ".shp")) if geometry else None
        for i, row in enumerate(rows):
            if row is None:
                continue
            yield row, (shapes[i] if shapes is not None and i < len(shapes) else None)

    def extract(self, layer, out_dir):
        self.require(layer)
        for ext in SHAPE_PARTS:
            data = self.read_bytes(layer + ext)
            if data is not None:
                with open(os.path.join(out_dir, layer + ext), "wb") as f:
                    f.write(data)


def read_dbf(data, encoding="utf-8"):
    """dBASE rows as dicts (None for deleted rows). Text is stripped of the
    spaces and NUL bytes writers pad it with; numbers become int or float,
    empty numbers None."""
    nrec, hlen, rlen = struct.unpack("<IHH", data[4:12])
    fields = []
    off = 32
    while off < hlen - 1 and data[off] != 0x0D:
        name = data[off:off + 11].split(b"\0", 1)[0].decode("ascii", "replace")
        fields.append((name, chr(data[off + 11]), data[off + 16]))
        off += 32
    for i in range(nrec):
        rec = data[hlen + i * rlen: hlen + (i + 1) * rlen]
        if not rec or rec[0:1] == b"*":
            yield None
            continue
        pos = 1
        row = {}
        for name, ftype, flen in fields:
            raw = rec[pos:pos + flen]
            pos += flen
            text = raw.decode(encoding, "replace").strip(" \x00\t\r\n")
            if ftype in "NF":
                row[name] = parse_number(text)
            elif ftype == "L":
                row[name] = text[:1] in ("Y", "y", "T", "t") if text else None
            else:
                row[name] = text
        yield row


def parse_number(text):
    if not text:
        return None
    try:
        if re.fullmatch(r"[-+]?\d+", text):
            return int(text)
        v = float(text)
        return v if math.isfinite(v) else None
    except ValueError:
        return None


def read_shp(data):
    """Shapes of a .shp file in record order (None for null shapes). Z and M
    values are ignored."""
    out = []
    pos = 100
    n = len(data)
    while pos + 8 <= n:
        _, words = struct.unpack(">ii", data[pos:pos + 8])
        content = data[pos + 8: pos + 8 + words * 2]
        pos += 8 + words * 2
        if len(content) < 4:
            out.append(None)
            continue
        stype = struct.unpack("<i", content[:4])[0]
        base = stype % 10 if stype not in (31,) else None
        if stype == 0 or base is None:
            out.append(None)
        elif base == 1:
            x, y = struct.unpack("<dd", content[4:20])
            out.append(("Point", (x, y)))
        elif base in (3, 5):
            nparts, npoints = struct.unpack("<ii", content[36:44])
            parts = list(struct.unpack(f"<{nparts}i", content[44:44 + 4 * nparts]))
            p0 = 44 + 4 * nparts
            coords = struct.unpack(f"<{2 * npoints}d", content[p0:p0 + 16 * npoints])
            pts = [(coords[2 * k], coords[2 * k + 1]) for k in range(npoints)]
            bounds = parts + [npoints]
            rings = [pts[bounds[k]:bounds[k + 1]] for k in range(nparts)]
            out.append(("LineString" if base == 3 else "Polygon", [r for r in rings if r]))
        else:
            out.append(None)  # multipoint: not used by the world base
    return out


# --------------------------------------------------------------------------
# Geometry helpers
# --------------------------------------------------------------------------
def simplify(points, tolerance):
    """Douglas-Peucker on (x, y) points, iterative; keeps both ends."""
    if tolerance <= 0 or len(points) < 3:
        return list(points)
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    t2 = tolerance * tolerance
    while stack:
        a, b = stack.pop()
        ax, ay = points[a]
        bx, by = points[b]
        dx, dy = bx - ax, by - ay
        dd = dx * dx + dy * dy
        best, at = -1.0, -1
        for i in range(a + 1, b):
            px, py = points[i]
            if dd == 0:
                d = (px - ax) ** 2 + (py - ay) ** 2
            else:
                t = ((px - ax) * dx + (py - ay) * dy) / dd
                t = 0.0 if t < 0 else 1.0 if t > 1 else t
                d = (px - ax - t * dx) ** 2 + (py - ay - t * dy) ** 2
            if d > best:
                best, at = d, i
        if at >= 0 and best > t2:
            keep[at] = True
            stack.append((a, at))
            stack.append((at, b))
    return [p for p, k in zip(points, keep) if k]


def simplify_ring(ring, tolerance):
    """A simplified closed ring, or None when it collapses (fewer than 3
    distinct points, or smaller than the tolerance)."""
    pts = list(ring)
    if len(pts) >= 2 and pts[0] == pts[-1]:
        pts = pts[:-1]
    if len(pts) < 3:
        return None
    # Split at the point farthest from the first so both halves keep their shape.
    far = max(range(len(pts)), key=lambda i: (pts[i][0] - pts[0][0]) ** 2 + (pts[i][1] - pts[0][1]) ** 2)
    if far == 0:
        return None
    a = simplify(pts[:far + 1], tolerance)
    b = simplify(pts[far:] + [pts[0]], tolerance)
    out = a[:-1] + b[:-1]
    if len(out) < 3:
        return None
    xs = [p[0] for p in out]
    ys = [p[1] for p in out]
    if max(xs) - min(xs) < tolerance and max(ys) - min(ys) < tolerance:
        return None
    return out + [out[0]]


def encode_polyline(points, precision=4):
    """Google's encoded polyline algorithm (lat, lon order) at 10^-precision."""
    factor = 10 ** precision
    out = []
    plat = plon = 0
    for lon, lat in points:
        ilat, ilon = int(round(lat * factor)), int(round(lon * factor))
        for v in (ilat - plat, ilon - plon):
            v = ~(v << 1) if v < 0 else v << 1
            while v >= 0x20:
                out.append(chr((0x20 | (v & 0x1F)) + 63))
                v >>= 5
            out.append(chr(v + 63))
        plat, plon = ilat, ilon
    return "".join(out)


def decode_polyline(text, precision=4):
    factor = 10 ** precision
    pts = []
    i = lat = lon = 0
    while i < len(text):
        vals = []
        for _ in range(2):
            shift = result = 0
            while True:
                b = ord(text[i]) - 63
                i += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            vals.append(~(result >> 1) if result & 1 else result >> 1)
        lat += vals[0]
        lon += vals[1]
        pts.append((lon / factor, lat / factor))
    return pts


def bbox_of(rings):
    xs = [p[0] for r in rings for p in r]
    ys = [p[1] for r in rings for p in r]
    return [round(min(xs), 4), round(min(ys), 4), round(max(xs), 4), round(max(ys), 4)]


def point_in_rings(lon, lat, rings):
    """Even-odd rule over all rings (outer rings and holes alike)."""
    inside = False
    for ring in rings:
        n = len(ring)
        j = n - 1
        for i in range(n):
            xi, yi = ring[i]
            xj, yj = ring[j]
            if (yi > lat) != (yj > lat) and lon < (xj - xi) * (lat - yi) / (yj - yi) + xi:
                inside = not inside
            j = i
    return inside


def r6(v):
    return round(v, 6)


def clamp(v, lo, hi):
    return max(lo, min(hi, v))


# --------------------------------------------------------------------------
# Map: borders and place labels (prepare)
# --------------------------------------------------------------------------
def undisputed(attrs, plain):
    """True when the line is a plain border (FEATURECLA == plain) on every
    country's map Natural Earth records (FCLASS_* empty or the same)."""
    fc = attrs.get("FEATURECLA") or attrs.get("featurecla")
    if fc != plain:
        return False
    for k, v in attrs.items():
        if k.upper().startswith("FCLASS_") and v not in (None, "", plain):
            return False
    return True


def boundary_features(ne, maxzoom):
    feats = []
    dropped = {2: 0, 4: 0}
    for level, layer, plain in ((2, COUNTRY_BORDERS, COUNTRY_LINE), (4, STATE_BORDERS, STATE_LINE)):
        for attrs, geom in ne.records(layer):
            if not geom or geom[0] != "LineString":
                continue
            if not undisputed(attrs, plain):
                dropped[level] += 1
                continue
            if level == 2:
                minzoom = 0
            else:
                mz = attrs.get("MIN_ZOOM")
                minzoom = clamp(int(math.floor(mz)) if isinstance(mz, (int, float)) else maxzoom, 3, maxzoom)
            lines = [[[r6(x), r6(y)] for x, y in part] for part in geom[1] if len(part) >= 2]
            if not lines:
                continue
            feats.append(feature(
                {"type": "MultiLineString", "coordinates": lines} if len(lines) > 1 else
                {"type": "LineString", "coordinates": lines[0]},
                {"layer": "boundary", "admin_level": level, "disputed": 0, "maritime": 0, "minzoom": minzoom}))
    log(f"borders: {len(feats)} lines kept; left out as disputed or not a plain border: "
        f"{dropped[2]} country, {dropped[4]} state lines")
    return feats


def view_class(attrs, field):
    """How the map of the country whose classes are in [field] shows the
    line: its own class, or the default class (FEATURECLA) when empty."""
    v = attrs.get(field)
    if v not in (None, ""):
        return v
    return attrs.get("FEATURECLA") or attrs.get("featurecla")


def view_features(ne):
    """For each point of view in VIEWS, the country lines its map draws that
    are not undisputed (those are in the boundary layer already): together
    with the undisputed lines they are that country's map of the borders,
    claim lines included. Read from the land lines and the disputed-area
    lines; a line its map does not show ("Unrecognized"), or shows as
    anything but an international boundary, is left out."""
    feats = []
    for view, field in VIEWS.items():
        n = 0
        for layer in (COUNTRY_BORDERS, DISPUTED_AREA_BORDERS):
            for attrs, geom in ne.records(layer):
                if not geom or geom[0] != "LineString":
                    continue
                if view_class(attrs, field) != COUNTRY_LINE or undisputed(attrs, COUNTRY_LINE):
                    continue
                lines = [[[r6(x), r6(y)] for x, y in part] for part in geom[1] if len(part) >= 2]
                if not lines:
                    continue
                feats.append(feature(
                    {"type": "MultiLineString", "coordinates": lines} if len(lines) > 1 else
                    {"type": "LineString", "coordinates": lines[0]},
                    {"layer": "boundary_view", "view": view, "admin_level": 2, "minzoom": 0}))
                n += 1
        log(f"borders as the {view} map shows them: {n} more country lines")
    return feats


def iso2(attrs, *keys):
    for k in keys:
        v = attrs.get(k)
        if isinstance(v, str) and re.fullmatch(r"[A-Z]{2}", v):
            return v
    return ""


def first(*values):
    for v in values:
        if isinstance(v, str) and v.strip():
            return v.strip()
    return ""


def feature(geometry, props):
    return {"type": "Feature", "geometry": geometry, "properties": props}


def point(lon, lat):
    return {"type": "Point", "coordinates": [r6(lon), r6(lat)]}


def valid_point(lon, lat):
    return isinstance(lon, (int, float)) and isinstance(lat, (int, float)) and -180 <= lon <= 180 and -90 <= lat <= 90


def country_rows(ne):
    for a, _ in ne.records(COUNTRIES, geometry=False):
        name = first(a.get("NAME"), a.get("ADMIN"))
        if not name or not valid_point(a.get("LABEL_X"), a.get("LABEL_Y")):
            continue
        yield a, name


def state_rows(ne):
    for a, _ in ne.records(STATES, geometry=False):
        name = first(a.get("name"), a.get("name_en"))
        if not name or not valid_point(a.get("longitude"), a.get("latitude")):
            continue
        yield a, name


def city_rows(ne):
    for a, _ in ne.records(PLACES, geometry=False):
        if a.get("FEATURECLA") not in PLACE_CLASSES:
            continue
        name = first(a.get("NAME"), a.get("NAMEASCII"))
        if not name or not valid_point(a.get("LONGITUDE"), a.get("LATITUDE")):
            continue
        yield a, name


def city_capital(a):
    fc = a.get("FEATURECLA") or ""
    if a.get("ADM0CAP") == 1 or fc.startswith("Admin-0 capital"):
        return 2
    if fc.startswith("Admin-1"):
        return 4
    return None


def place_features(ne, maxzoom):
    feats = []
    for a, name in country_rows(ne):
        if (a.get("TYPE") or "") in UNLABELLED_COUNTRY_TYPES:
            continue
        mz = a.get("MIN_LABEL")
        props = {"layer": "place", "class": "country", "name": name, "name_en": name,
                 "name_latin": name, "rank": int(a.get("LABELRANK") or 6),
                 "minzoom": clamp(int(math.floor(mz)) if isinstance(mz, (int, float)) else 3, 0, maxzoom)}
        cc = iso2(a, "ISO_A2", "ISO_A2_EH")
        if cc:
            props["iso_a2"] = cc
        feats.append(feature(point(a["LABEL_X"], a["LABEL_Y"]), props))
    for a, name in state_rows(ne):
        mz = a.get("min_label")
        mz = mz if isinstance(mz, (int, float)) else 8
        if mz > maxzoom + 1:
            continue  # small units: their label would only crowd the last zoom
        feats.append(feature(point(a["longitude"], a["latitude"]), {
            "layer": "place", "class": "state", "name": name, "name_en": first(a.get("name_en"), name),
            "name_latin": name, "rank": int(a.get("labelrank") or 9), "minzoom": clamp(int(math.floor(mz)), 2, maxzoom)}))
    for a, name in city_rows(ne):
        pop = a.get("POP_MAX") or 0
        capital = city_capital(a)
        mz = a.get("MIN_ZOOM")
        props = {"layer": "place", "class": "city" if pop >= CITY_POPULATION or capital == 2 else "town",
                 "name": name, "name_en": first(a.get("NAME_EN"), name), "name_latin": first(a.get("NAMEASCII"), name),
                 "rank": int(a.get("SCALERANK") or 0) + 1,
                 "minzoom": clamp(int(math.floor(mz)) if isinstance(mz, (int, float)) else maxzoom, 1, maxzoom)}
        if capital:
            props["capital"] = capital
        feats.append(feature(point(a["LONGITUDE"], a["LATITUDE"]), props))
    log(f"places: {sum(1 for f in feats if f['properties']['class'] == 'country')} countries, "
        f"{sum(1 for f in feats if f['properties']['class'] == 'state')} states, "
        f"{sum(1 for f in feats if f['properties']['class'] in ('city', 'town'))} cities and towns")
    return feats


def write_geojson(path, feats):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write('{"type":"FeatureCollection","features":[\n')
        for i, ft in enumerate(feats):
            if i:
                f.write(",\n")
            f.write(json.dumps(ft, ensure_ascii=False, separators=(",", ":")))
        f.write("\n]}\n")
    os.replace(tmp, path)


def cmd_extract(a):
    ne = NaturalEarth(a.natural_earth)
    os.makedirs(a.out, exist_ok=True)
    for layer in PHYSICAL_LAYERS:
        ne.extract(layer, a.out)
    log(f"extracted {len(PHYSICAL_LAYERS)} shapefiles to {a.out}")


def cmd_prepare(a):
    ne = NaturalEarth(a.natural_earth)
    feats = boundary_features(ne, a.maxzoom) + view_features(ne) + place_features(ne, a.maxzoom)
    write_geojson(a.out, feats)


# --------------------------------------------------------------------------
# Search index
# --------------------------------------------------------------------------
def is_ascii(s):
    return all(ord(c) < 128 for c in s)


def split_alternates(v):
    if not isinstance(v, str):
        return []
    return [p.strip() for p in re.split(r"[|,;]", v) if p.strip()]


def city_rank(pop, capital):
    r = 60 + 6 * math.log10(max(pop or 0, 1000))
    if capital == 2:
        r += 4
    elif capital == 4:
        r += 1
    return int(round(min(r, 108)))


def place_entries(primary, others, kind, lon, lat, rank, latin, detail, cc):
    """The main entry, then one per other name (deduplicated, case-insensitive)."""
    seen = {primary.casefold()}
    rows = [[primary, kind, r6(lon), r6(lat), rank, latin if latin and latin != primary else None, detail, cc]]
    for n in others:
        if not n or n.casefold() in seen or len(n) > 80:
            continue
        seen.add(n.casefold())
        rows.append([n, kind, r6(lon), r6(lat), rank, primary if not is_ascii(n) and is_ascii(primary) else None,
                     detail, cc])
    return rows


def build_index(ne):
    places = []  # (rank, rows)
    countries = {}
    for a, name in country_rows(ne):
        cc = iso2(a, "ISO_A2", "ISO_A2_EH")
        # NAME is the short English name ("China"); NAME_EN can be the formal one.
        en = name
        if cc:
            countries.setdefault(cc, en)
        local = a.get("NAME_" + LOCAL_NAME[cc].upper()) if cc in LOCAL_NAME else None
        others = [a.get("NAME_EN"), a.get("NAME_LONG"), a.get("FORMAL_EN"), a.get("ADMIN"), a.get("NAME_ALT"), local]
        pop = a.get("POP_EST") or 0
        rank = int(round(104 + min(6.0, max(0.0, math.log10(max(pop, 1)) - 3))))
        kind = "region" if (a.get("TYPE") or "") in UNLABELLED_COUNTRY_TYPES else "country"
        places.append((rank, place_entries(en, [o for o in others if isinstance(o, str)], kind,
                                           a["LABEL_X"], a["LABEL_Y"], rank, None, "", cc)))
    for a, name in state_rows(ne):
        cc = iso2(a, "iso_a2")
        en = first(a.get("name_en"), name)
        local = a.get("name_" + LOCAL_NAME[cc]) if cc in LOCAL_NAME else None
        others = [name, a.get("gn_name"), a.get("woe_name"), local] + split_alternates(a.get("name_alt"))
        country = first(countries.get(cc, ""), a.get("admin"))
        places.append((94, place_entries(en, [o for o in others if isinstance(o, str)], "region",
                                         a["longitude"], a["latitude"], 94, None, country, cc)))
    for a, name in city_rows(ne):
        cc = iso2(a, "ISO_A2")
        en = first(a.get("NAME_EN"), name)
        local = a.get("NAME_" + LOCAL_NAME[cc].upper()) if cc in LOCAL_NAME else None
        others = [name, a.get("NAMEASCII"), a.get("NAMEPAR"), a.get("MEGANAME"), local] + \
            split_alternates(a.get("NAMEALT"))
        rank = city_rank(a.get("POP_MAX"), city_capital(a))
        country = first(countries.get(cc, ""), a.get("ADM0NAME"))
        detail = ", ".join(x for x in (first(a.get("ADM1NAME")), country) if x and x != en)
        latin = first(a.get("NAMEASCII")) if not is_ascii(en) else None
        places.append((rank, place_entries(en, [o for o in others if isinstance(o, str)], "city",
                                           a["LONGITUDE"], a["LATITUDE"], rank, latin, detail, cc)))
    # Most important first; a place's main name stays ahead of its other names.
    places.sort(key=lambda p: -p[0])
    items = [row for _, rows in places for row in rows]
    kinds = {}
    for _, rows in places:
        kinds[rows[0][1]] = kinds.get(rows[0][1], 0) + 1
    log(f"world index: {len(places)} places ({', '.join(f'{n} {k}' for k, n in sorted(kinds.items()))}), "
        f"{len(items)} names")
    return {"v": INDEX_VERSION, "region": "world", "attribution": ATTRIBUTION, "items": items}


def cmd_index(a):
    ne = NaturalEarth(a.natural_earth)
    write_json(a.out, build_index(ne), compact=True)


# --------------------------------------------------------------------------
# Region borders
# --------------------------------------------------------------------------
def geojson_rings(geometry):
    if not geometry:
        return []
    t, c = geometry.get("type"), geometry.get("coordinates") or []
    if t == "Polygon":
        return [[(p[0], p[1]) for p in ring] for ring in c]
    if t == "MultiPolygon":
        return [[(p[0], p[1]) for p in ring] for poly in c for ring in poly]
    return []


def poly_rings(text):
    """Rings of an osmosis .poly file (outer rings and holes alike)."""
    rings, cur = [], None
    lines = [ln.strip() for ln in text.splitlines()]
    for ln in lines[1:]:
        if not ln:
            continue
        if cur is None:
            if ln == "END":
                break
            cur = []
            continue
        if ln == "END":
            if len(cur) >= 3:
                rings.append(cur)
            cur = None
            continue
        parts = ln.split()
        if len(parts) >= 2:
            cur.append((float(parts[0]), float(parts[1])))
    return rings


def region_entry(rid, name, rings, tolerance, precision, **extra):
    simple = [r for r in (simplify_ring(r, tolerance) for r in rings) if r]
    if not simple:
        return None
    e = {"id": rid, "name": name}
    e.update({k: v for k, v in extra.items() if v not in (None, "", [])})
    e["bbox"] = bbox_of(simple)
    e["rings"] = [encode_polyline(r, precision) for r in simple]
    return e


def catalog_borders(catalog_path, index_path, polys_dir, tolerance, precision):
    with open(catalog_path, encoding="utf-8") as f:
        catalog = json.load(f)
    with open(index_path, encoding="utf-8") as f:
        index = json.load(f)
    geoms = {}
    for ft in index.get("features", []):
        p = ft.get("properties") or {}
        if p.get("id"):
            geoms[p["id"]] = ft.get("geometry")
    out, missing = [], []
    for r in catalog.get("regions", []):
        rings = geojson_rings(geoms.get((r.get("source") or {}).get("id")))
        if not rings and polys_dir:
            pf = os.path.join(polys_dir, r["id"] + ".poly")
            if os.path.isfile(pf):
                with open(pf, encoding="utf-8") as f:
                    rings = poly_rings(f.read())
        codes = r.get("countries") or r.get("codes") or []
        extra = dict(country=r.get("country") or (codes[0] if len(codes) == 1 else None), parent=r.get("parent"),
                     path=r.get("path"), continent=r.get("continent"))
        e = region_entry(r["id"], r.get("name", r["id"]), rings, tolerance, precision, **extra)
        if e is None and r.get("bbox"):
            # No boundary polygon: the catalogue's box stands in ("approx").
            w, so, ea, n = r["bbox"]
            e = region_entry(r["id"], r.get("name", r["id"]), [[(w, so), (ea, so), (ea, n), (w, n), (w, so)]],
                             0, precision, approx=True, **extra)
            missing.append(r["id"])
        if e is not None:
            out.append(e)
    return out, missing


def natural_earth_borders(ne, tolerance, precision, state_countries=STATE_COUNTRIES):
    out = []
    names = {}
    for a, geom in ne.records(COUNTRIES):
        if not geom or geom[0] != "Polygon":
            continue
        cc = iso2(a, "ISO_A2", "ISO_A2_EH")
        code = cc or first(a.get("ADM0_A3"))
        name = first(a.get("NAME"), a.get("NAME_EN"))
        names[first(a.get("ADM0_A3"))] = "country-" + code.lower()
        e = region_entry("country-" + code.lower(), name, geom[1], tolerance, precision, country=cc or None, level=0)
        if e:
            out.append(e)
    seen = set()
    for a, geom in ne.records(STATES):
        if not geom or geom[0] != "Polygon":
            continue
        cc = iso2(a, "iso_a2")
        if cc not in state_countries:
            continue
        code = first(a.get("adm1_code"), a.get("iso_3166_2"))
        rid = "state-" + re.sub(r"[^a-z0-9]+", "-", code.lower()).strip("-")
        if not code or rid in seen:
            continue
        seen.add(rid)
        e = region_entry(rid, first(a.get("name_en"), a.get("name")), geom[1], tolerance, precision,
                         country=cc, parent=names.get(first(a.get("adm0_a3"))), level=1)
        if e:
            out.append(e)
    return out


def cmd_borders(a):
    regions, source = [], None
    if a.catalog and a.geofabrik_index and os.path.isfile(a.catalog) and os.path.isfile(a.geofabrik_index):
        regions, approx = catalog_borders(a.catalog, a.geofabrik_index, a.polys, a.tolerance, a.precision)
        if approx:
            log(f"borders: {len(approx)} catalog regions have no boundary polygon, their box stands in: "
                f"{' '.join(approx[:20])}{' …' if len(approx) > 20 else ''}")
        source = "catalog"
    if not regions:
        if not a.natural_earth:
            sys.exit("borders: no catalog regions and no --natural-earth to fall back on")
        regions = natural_earth_borders(NaturalEarth(a.natural_earth), a.tolerance, a.precision)
        source = "natural-earth"
    doc = {"v": BORDERS_VERSION, "source": source, "precision": a.precision, "tolerance": a.tolerance,
           "regions": sorted(regions, key=lambda r: r["id"])}
    write_json(a.out, doc, compact=True)
    log(f"borders: {len(regions)} regions from {source}")


# --------------------------------------------------------------------------
# Manifest, lock, budget
# --------------------------------------------------------------------------
WORLD_FILES = (("map", "world.pmtiles"), ("search", "world-search.json"), ("borders", "world-borders.json"))


def file_info(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return {"bytes": os.path.getsize(path), "sha256": h.hexdigest()}


def join_url(base, name):
    return base.rstrip("/") + "/" + name if base else None


def cmd_manifest(a):
    files = []
    for kind, name in WORLD_FILES:
        p = os.path.join(a.files_dir, name)
        if not os.path.isfile(p):
            sys.exit(f"manifest: missing {p}")
        problem = check_file(kind, p)
        if problem:
            sys.exit(f"manifest: {name}: {problem}")
        e = {"kind": kind, "name": name}
        e.update(file_info(p))
        if a.url_base:
            e["url"] = join_url(a.url_base, name)
        gz = p + ".gz"
        if os.path.isfile(gz):
            g = {"name": name + ".gz"}
            g.update(file_info(gz))
            if a.url_base:
                g["url"] = join_url(a.url_base, name + ".gz")
            e["gzip"] = g
        files.append(e)
    built = a.built_at or dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    doc = {"v": MANIFEST_VERSION, "name": "world-base", "built_at": built,
           "version": a.version or built[:10].replace("-", ""), "maxzoom": a.maxzoom, "files": files}
    doc["download_bytes"] = download_bytes(doc)
    write_json(a.out, doc)


def check_file(kind, path):
    """None when the file looks like what the apps expect, else the problem."""
    with open(path, "rb") as f:
        head = f.read(127)
    if kind == "map":
        if len(head) < 127 or head[:7] != b"PMTiles" or head[7] != 3:
            return "not a PMTiles v3 file"
        return None
    try:
        with open(path, encoding="utf-8") as f:
            doc = json.load(f)
    except (ValueError, UnicodeDecodeError) as e:
        return f"not JSON ({e})"
    if kind == "search" and not (doc.get("v") == INDEX_VERSION and isinstance(doc.get("items"), list)):
        return f"not a v{INDEX_VERSION} search index"
    if kind == "borders" and not (doc.get("v") == BORDERS_VERSION and isinstance(doc.get("regions"), list)):
        return f"not a v{BORDERS_VERSION} border file"
    return None


def download_bytes(doc):
    return sum(f.get("gzip", f)["bytes"] for f in doc["files"])


def validate_manifest(doc):
    problems = []
    if doc.get("v") != MANIFEST_VERSION:
        problems.append(f"v must be {MANIFEST_VERSION}")
    kinds = [f.get("kind") for f in doc.get("files", [])]
    for kind, name in WORLD_FILES:
        if kind not in kinds:
            problems.append(f"no {kind} file ({name})")
    for f in doc.get("files", []):
        if not re.fullmatch(r"[0-9a-f]{64}", str(f.get("sha256", ""))):
            problems.append(f"{f.get('name')}: bad sha256")
        if not isinstance(f.get("bytes"), int) or f["bytes"] <= 0:
            problems.append(f"{f.get('name')}: bad bytes")
        url = f.get("url")
        if url is not None and not (re.match(r"^https?://", url) and url.endswith("/" + f["name"])):
            problems.append(f"{f.get('name')}: url must be http(s) and end with /{f['name']}")
    return problems


def cmd_lock(a):
    with open(a.manifest, encoding="utf-8") as f:
        doc = json.load(f)
    problems = validate_manifest(doc)
    if any("url" not in f for f in doc.get("files", [])):
        problems.append("every file needs a url (manifest --url-base)")
    if problems:
        sys.exit("lock: " + "; ".join(problems))
    lock = {"v": LOCK_VERSION, "version": doc["version"], "built_at": doc["built_at"], "maxzoom": doc["maxzoom"],
            "files": [{"kind": f["kind"], "name": f["name"], "url": f["url"], "bytes": f["bytes"],
                       "sha256": f["sha256"]} for f in doc["files"]]}
    write_json(a.out, lock)


def cmd_budget(a):
    with open(a.manifest, encoding="utf-8") as f:
        doc = json.load(f)
    total = download_bytes(doc)
    limit = int(a.max_mb * 1_000_000)
    rows = [(f["name"], f["bytes"], f.get("gzip", {}).get("bytes")) for f in doc["files"]]
    if a.markdown:
        print(f"| File | Bytes | gzip | MB (download) |")
        print("| --- | ---: | ---: | ---: |")
        for name, b, g in rows:
            print(f"| `{name}` | {b:,} | {g:,} | {(g or b) / 1e6:.2f} |" if g else
                  f"| `{name}` | {b:,} | | {b / 1e6:.2f} |")
        print(f"| **Total** | | | **{total / 1e6:.2f}** of {a.max_mb:g} |")
    else:
        for name, b, g in rows:
            print(f"{b:>12,}  {name}" + (f"  (gzip {g:,})" if g else ""))
        print(f"{total:>12,}  to download (budget {limit:,})")
    if total > limit:
        log(f"over budget: {total / 1e6:.2f} MB > {a.max_mb:g} MB (maxzoom {doc.get('maxzoom')})")
        sys.exit(3)


def write_json(path, doc, compact=False):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        if compact:
            json.dump(doc, f, ensure_ascii=False, separators=(",", ":"))
        else:
            json.dump(doc, f, ensure_ascii=False, indent=2)
        f.write("\n")
    os.replace(tmp, path)


def cmd_gzip(a):
    """Deterministic gzip copies (no name, no time), like gzip -9 -n."""
    for p in a.files:
        with open(p, "rb") as src, open(p + ".gz.part", "wb") as raw:
            with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
                shutil.copyfileobj(src, gz)
        os.replace(p + ".gz.part", p + ".gz")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    c = sub.add_parser("extract")
    c.add_argument("--natural-earth", required=True)
    c.add_argument("--out", required=True)

    c = sub.add_parser("prepare")
    c.add_argument("--natural-earth", required=True)
    c.add_argument("--out", required=True)
    c.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)

    c = sub.add_parser("index")
    c.add_argument("--natural-earth", required=True)
    c.add_argument("--out", required=True)

    c = sub.add_parser("borders")
    c.add_argument("--out", required=True)
    c.add_argument("--catalog")
    c.add_argument("--geofabrik-index")
    c.add_argument("--polys")
    c.add_argument("--natural-earth")
    c.add_argument("--tolerance", type=float, default=0.01, help="simplification in degrees (0.01 ~ 1 km)")
    c.add_argument("--precision", type=int, default=4)

    c = sub.add_parser("manifest")
    c.add_argument("--files-dir", required=True)
    c.add_argument("--out", required=True)
    c.add_argument("--url-base")
    c.add_argument("--maxzoom", type=int, default=DEFAULT_MAXZOOM)
    c.add_argument("--version")
    c.add_argument("--built-at")

    c = sub.add_parser("lock")
    c.add_argument("--manifest", required=True)
    c.add_argument("--out", required=True)

    c = sub.add_parser("budget")
    c.add_argument("--manifest", required=True)
    c.add_argument("--max-mb", type=float, default=DEFAULT_BUDGET_MB)
    c.add_argument("--markdown", action="store_true")

    c = sub.add_parser("gzip")
    c.add_argument("files", nargs="+")

    a = ap.parse_args(argv)
    {"extract": cmd_extract, "prepare": cmd_prepare, "index": cmd_index, "borders": cmd_borders,
     "manifest": cmd_manifest, "lock": cmd_lock, "budget": cmd_budget, "gzip": cmd_gzip}[a.cmd](a)


if __name__ == "__main__":
    main()
