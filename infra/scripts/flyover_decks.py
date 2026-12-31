#!/usr/bin/env python3
"""Raised flyover decks: OpenStreetMap road bridges as polygons in a region's map tiles.

  flyover_decks.py add IN.pmtiles BRIDGES.geojsonseq OUT.pmtiles [--min-length M]
  flyover_decks.py stats BRIDGES.geojsonseq
  flyover_decks.py version          the rules' version (config.sh's map options)

The map style draws roads as lines, and MapLibre draws every line on the
ground: a flyover can look lifted (a shadow, a wider casing) but cannot be
raised. Only a fill-extrusion layer stands up off the ground, and it needs
polygons. So the pack builder turns each road bridge into the outline of its
carriageway and writes it into a layer of its own, "flyover_deck", in the
region's max-zoom (z14) tiles; the app style extrudes it as a slab (style
layer "flyover-deck", from zoom 15).

BRIDGES is `osmium export -f geojsonseq` of the region's ways tagged bridge
(add-flyover-decks.sh). A way becomes a deck when it is

  * a road of the classes a flyover carries: motorway, trunk, primary,
    secondary, tertiary and their links (minor streets' bridges are mostly
    short crossings of a drain or canal; they keep the flat bridge look);
  * a bridge (bridge=* other than no) on a layer above the ground: OSM
    `layer` > 0, 1 where it has none (the style's bridges assume the same);
    layers above MAX_LEVEL count as MAX_LEVEL;
  * part of a bridge (the bridge ways that share nodes) at least
    --min-length metres long (MIN_LENGTH_M): shorter ones are culverts.

Each deck gets

  * its width: `width` (metres) when given, else `lanes` × LANE_M plus
    EDGE_M for the kerbs and parapets, else a default for its class and
    whether it is one-way (DEFAULT_LANES);
  * its centreline simplified (SIMPLIFY_M) and offset to both sides, with
    mitred joins;
  * attributes `class` (the OpenMapTiles class: motorway, trunk, primary…),
    `level` (the layer, 1…MAX_LEVEL) and, near an end where the bridge comes
    down to the ground or to a lower bridge, `ramp`: the share of the full
    height in RAMP_UNITS (hundredths; 1…99, absent for full height). The deck
    steps down to its landing over RAMP_M metres in short RAMP_STEP_M pieces,
    so it meets the road it leads to with a smooth incline instead of ending
    in a wall or a coarse staircase. The style turns class, level and ramp
    into metres, so the heights can be tuned without a rebuild.

Under the decks of a bridge at least PILLAR_MIN_BRIDGE_M long, pillars: a
PILLAR_M square post every PILLAR_SPACING_M along each way, where its deck
is at full height (not on a ramp, not within PILLAR_END_M of a piece's
end), in a layer of their own, "flyover_pillar" (attributes `class` and
`level` of the deck they carry; the style raises each one to the deck's
underside, style layer "flyover-pillar"). A layer apart from the decks so
that an older app, whose style extrudes every feature of flyover_deck as
a deck, never draws a post as a floating slab.

Decks (and pillars) with the same attributes share one MultiPolygon feature
per tile, as Planetiler does with buildings. Nothing else in the archive
changes (other layers and zooms are copied byte for byte); the metadata gets
both layers in "vector_layers" and "orbit_flyover_decks" (counts and
settings). OSM data only (ODbL, already credited).

Standard library only.
"""
import argparse
import gzip
import importlib.util
import json
import math
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def _load(name):
    if name in sys.modules:
        return sys.modules[name]
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, name + ".py"))
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


ob = _load("open_buildings")  # tile ids, clipping, MVT polygons, the archive rewrite
st = ob.st

LAYER = "flyover_deck"
PILLAR_LAYER = "flyover_pillar"
# Part of the map options (config.sh): raise it when a change here should rebuild the published maps.
# 2: pillars (PILLAR_LAYER). 3: finer ramp pieces and twentieth-height quantization (smoother inclines).
# 4: endpoint snapping + gap bridging (multi-part flyovers read as one continuous raised road).
# 5: much finer ramp stepping (RAMP_STEP_M 1 m) and percent-height quantization (RAMP_UNITS 100), so an
#    incline reads as a smooth slope at drive zoom instead of a coarse staircase of blocks.
# 6: finer centreline simplification (SIMPLIFY_M), so a curved elevated carriageway follows its bend as a
#    smooth ribbon instead of a few long straight chords that read as "block, block, block".
# 7: shorter landings (RAMP_M 30 m) and coarser ramp treads (RAMP_STEP_M 2 m). A fill-extrusion cannot
#    slope, so a long ramp cut into dozens of thin slabs rendered as a corrugated staircase ("stack of
#    paper") along the carriageway — worst where short bridge ways, free at both ends, were *all* ramp.
#    A shorter landing keeps the deck flat at full height for most of its length (a smooth ribbon) with the
#    step only in a short end zone, and fewer, longer treads read as a clean transition, not corrugation —
#    at a third to a quarter of the ramp geometry (lighter pack). Height resolution (RAMP_UNITS) is
#    unchanged, so the route ribbon and lifted car still sit on the deck top (DeckHeight stays in sync).
# 8: fewer, chunkier support piers (PILLAR_M 4.5 m, PILLAR_SPACING_M 60 m) so they read as real viaduct
#    columns, not a row of thin posts — changes pillar output, so rebuilt packs must republish.
VERSION = 8
# OSM highway → OpenMapTiles class (the style colours decks by it).
CLASSES = {
    "motorway": "motorway", "motorway_link": "motorway",
    "trunk": "trunk", "trunk_link": "trunk",
    "primary": "primary", "primary_link": "primary",
    "secondary": "secondary", "secondary_link": "secondary",
    "tertiary": "tertiary", "tertiary_link": "tertiary",
}
MAX_LEVEL = 5
LANE_M = 3.5
EDGE_M = 1.0
# Lanes of a deck without width or lanes tags: (one-way, two-way), by class; links are narrower.
DEFAULT_LANES = {
    "motorway": (2, 4), "trunk": (2, 4), "primary": (2, 4), "secondary": (2, 2), "tertiary": (1, 2),
}
LINK_LANES = (1, 2)
MIN_WIDTH_M, MAX_WIDTH_M = 3.0, 60.0
MIN_LENGTH_M = 30.0
# Douglas-Peucker tolerance for a deck's centreline: the most a flat chord of the extruded ribbon may
# stray sideways from the true carriageway. The deck is a wide, up-close extrusion, so a coarse tolerance
# that is invisible on a thin map line reads as faceting on a bend: at 0.75 m a gentle curve collapses to
# 18-57 m chords (a visible "block, block, block"). Kept small so a curve follows its bend as a smooth
# ribbon, while a straight run still collapses to its two ends (no extra vertices, no battery cost); the
# finer geometry is baked into the pack at build time, not computed per frame.
SIMPLIFY_M = 0.25
# A deck stays at full height and comes down to its landing over RAMP_M metres: short, so the deck is flat
# (a smooth ribbon) for most of its length and only the short end zone steps. A fill-extrusion has a flat
# top and cannot slope, so a long landing cut into many thin slabs rendered as a corrugated staircase; a
# short landing confines the unavoidable stepping to a small end transition and leaves short bridge ways
# (free at both ends) mostly at full height instead of all-ramp.
RAMP_M = 30.0
# The landing is cut into RAMP_STEP_M pieces, each a flat-topped slab at a quantized share of the full
# height in RAMP_UNITS (hundredths; 1…RAMP_UNITS-1 near a landing, absent for full height). The tread is a
# few metres so the short landing reads as a handful of clean steps (a deliberate transition) rather than
# fine corrugation, and the piece count stays low. The style turns class, level and ramp into metres
# (DECK_TOP: × ramp / RAMP_UNITS), so the heights tune without a rebuild. RAMP_UNITS (the height
# resolution, unchanged) is mirrored in the style (apps/web/src/map/style.ts DECK_RAMP_UNITS) and the app
# (DeckHeight.RAMP_UNITS); change the three together.
RAMP_STEP_M = 2.0
RAMP_UNITS = 100
# Join bridge ways that should be one raised road but were digitised apart. Ends within SNAP_M share a
# node (for connectivity and landing). Across a longer gap, two free, collinear ends of one class and
# level are bridged by a synthesised full-height deck, up to GAP_MAX_M long and within GAP_STRAIGHT_DEG
# of a straight continuation (stricter than needed, to avoid bridging a non-elevated road).
SNAP_M = 2.0
GAP_MAX_M = 40.0
GAP_STRAIGHT_DEG = 30.0
# Pillars: under the full-height decks of bridges this long, a square post this wide this far apart,
# none this close to the end of a deck piece (where a ramp or a landing begins).
PILLAR_MIN_BRIDGE_M = 100.0
PILLAR_SPACING_M = 60.0
PILLAR_M = 4.5
PILLAR_END_M = 6.0
NO_VALUES = ("no", "false", "0")


# --------------------------------------------------------------------------
# OSM tags
# --------------------------------------------------------------------------
def first_number(v):
    """The first number in a tag value ("2", "3;2", "12 m", "7.5"), or None."""
    if v is None:
        return None
    m = re.search(r"-?\d+(?:[.,]\d+)?", str(v))
    return float(m.group(0).replace(",", ".")) if m else None


def deck_level(tags):
    """The deck's level (1…MAX_LEVEL) of a way's tags, or None when it is not a raised road bridge."""
    if CLASSES.get(tags.get("highway")) is None:
        return None
    bridge = tags.get("bridge")
    if bridge is None or str(bridge).strip().lower() in NO_VALUES:
        return None
    layer = first_number(tags.get("layer"))
    level = 1 if layer is None else int(layer)
    if level < 1:
        return None
    return min(level, MAX_LEVEL)


def is_oneway(tags):
    v = str(tags.get("oneway", "")).strip().lower()
    return v in ("yes", "true", "1", "-1") or tags.get("highway") in ("motorway", "motorway_link")


def width_m(tags):
    """Carriageway width in metres: width, else lanes × LANE_M + EDGE_M, else the class's default."""
    w = first_number(tags.get("width"))
    if w is not None and MIN_WIDTH_M <= w <= MAX_WIDTH_M:
        return w
    lanes = first_number(tags.get("lanes"))
    if lanes is not None and 1 <= lanes <= 16:
        return int(lanes) * LANE_M + EDGE_M
    hw = tags.get("highway") or ""
    one, two = LINK_LANES if hw.endswith("_link") else DEFAULT_LANES.get(CLASSES.get(hw), LINK_LANES)
    return (one if is_oneway(tags) else two) * LANE_M + EDGE_M


# --------------------------------------------------------------------------
# Geometry (world units of zoom ob.MAX_ZOOM: EXTENT per tile, floats)
# --------------------------------------------------------------------------
def project(lon, lat, z=ob.MAX_ZOOM):
    size = ob.EXTENT << z
    lat = max(-85.05112878, min(85.05112878, lat))
    x = (lon + 180.0) / 360.0 * size
    y = (1.0 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2.0 * size
    return x, y


def metres_per_unit(y, z=ob.MAX_ZOOM):
    size = ob.EXTENT << z
    lat = math.atan(math.sinh(math.pi * (1 - 2 * y / size)))
    return 40075016.686 * math.cos(lat) / size


def simplify(pts, tol):
    """Douglas-Peucker: pts with every point within tol of the result dropped (the ends kept)."""
    if len(pts) < 3:
        return list(pts)
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        a, b = stack.pop()
        ax, ay = pts[a]
        bx, by = pts[b]
        dx, dy = bx - ax, by - ay
        ll = math.hypot(dx, dy)
        best, at = -1.0, None
        for i in range(a + 1, b):
            px, py = pts[i]
            d = abs(dy * (px - ax) - dx * (py - ay)) / ll if ll else math.hypot(px - ax, py - ay)
            if d > best:
                best, at = d, i
        if at is not None and best > tol:
            keep[at] = True
            stack += [(a, at), (at, b)]
    return [p for p, k in zip(pts, keep) if k]


def dedupe(pts):
    out = []
    for p in pts:
        if not out or math.hypot(p[0] - out[-1][0], p[1] - out[-1][1]) > 1e-6:
            out.append(p)
    return out


def cumulative(pts):
    cum = [0.0]
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        cum.append(cum[-1] + math.hypot(x1 - x0, y1 - y0))
    return cum


def with_cuts(pts, cuts):
    """(points, cumulative lengths, index of each cut): pts with a vertex inserted at each distance in cuts
    (sorted, along the line) unless one is already there."""
    cum = cumulative(pts)
    out, ocum, at = [pts[0]], [0.0], []
    ci = 0
    for i in range(1, len(pts)):
        while ci < len(cuts) and cuts[ci] < cum[i] - 1e-6:
            d = cuts[ci]
            if d <= ocum[-1] + 1e-6:
                at.append(len(out) - 1)
            else:
                f = (d - cum[i - 1]) / (cum[i] - cum[i - 1])
                x0, y0 = pts[i - 1]
                x1, y1 = pts[i]
                out.append((x0 + (x1 - x0) * f, y0 + (y1 - y0) * f))
                ocum.append(d)
                at.append(len(out) - 1)
            ci += 1
        out.append(pts[i])
        ocum.append(cum[i])
    while ci < len(cuts):
        at.append(len(out) - 1)
        ci += 1
    return out, ocum, at


def offsets(pts):
    """Unit offset vector at each point (left of the direction of travel, y down), mitred at joins
    (at most twice as long, for joins sharper than 120°)."""
    segs = []
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        ll = math.hypot(x1 - x0, y1 - y0)
        segs.append(((y1 - y0) / ll, -(x1 - x0) / ll))
    out = [segs[0]]
    for a, b in zip(segs, segs[1:]):
        mx, my = a[0] + b[0], a[1] + b[1]
        ml = math.hypot(mx, my)
        if ml < 1e-9:  # turns back on itself
            out.append(b)
            continue
        mx, my = mx / ml, my / ml
        cos_half = mx * b[0] + my * b[1]
        s = 1.0 / max(cos_half, 0.5)
        out.append((mx * s, my * s))
    out.append(segs[-1])
    return out


def ramp_at(d, length, start_from, end_from):
    """Share of the full height at d metres along a deck of length metres whose start lands at
    start_from and end at end_from (shares of its height; 1: no ramp at that end)."""
    f = 1.0
    if start_from < 1:
        f = min(f, start_from + (1 - start_from) * d / RAMP_M)
    if end_from < 1:
        f = min(f, end_from + (1 - end_from) * (length - d) / RAMP_M)
    return max(0.0, min(1.0, f))


def pieces(length, start_from, end_from):
    """[(from, to, ramp in RAMP_UNITS 1…RAMP_UNITS)] along a deck: RAMP_STEP_M pieces where it comes down to a
    landing lower than itself (within RAMP_M of that end), one piece elsewhere; neighbours of one value merged.
    The short pieces and fine height unit make the incline a smooth slope, not a coarse staircase."""
    cuts = {0.0, length}
    # Both ramps' cuts fall on one shared k·RAMP_STEP_M grid from 0, so where the two ramps overlap on a
    # short bridge they do not interleave into sub-metre slivers (which bloat the tiles and show as jagged
    # edges); a cut is kept only within RAMP_M of a ramping end, so the full-height middle stays one piece.
    if start_from < 1 or end_from < 1:
        k = 1
        while True:
            d = k * RAMP_STEP_M
            if d >= length:
                break
            if (start_from < 1 and d <= RAMP_M) or (end_from < 1 and d >= length - RAMP_M):
                cuts.add(d)
            k += 1
    cuts = sorted(c for c in cuts if 0 <= c <= length)
    out = []
    for a, b in zip(cuts, cuts[1:]):
        if b - a < 1e-6:
            continue
        units = max(1, min(RAMP_UNITS, int(math.floor(RAMP_UNITS * ramp_at((a + b) / 2, length, start_from, end_from) + 0.5))))
        if out and out[-1][2] == units:
            out[-1] = (out[-1][0], b, units)
        else:
            out.append((a, b, units))
    return out


# --------------------------------------------------------------------------
# Bridges → decks
# --------------------------------------------------------------------------
def read_ways(lines):
    """[(tags, [(lon, lat)…])] of the line features of osmium's GeoJSONSeq (RS separators allowed)."""
    out = []
    for line in lines:
        line = line.strip().lstrip("\x1e").strip()
        if not line:
            continue
        f = json.loads(line)
        g = f.get("geometry") or {}
        tags = f.get("properties") or {}
        if g.get("type") == "LineString":
            parts = [g.get("coordinates") or []]
        elif g.get("type") == "MultiLineString":
            parts = g.get("coordinates") or []
        else:
            continue
        for part in parts:
            pts = [(float(p[0]), float(p[1])) for p in part if len(p) >= 2]
            if len(pts) >= 2:
                out.append((tags, pts))
    return out


def node_key(lon, lat):
    return (round(lon * 1e7), round(lat * 1e7))


def point_at(line, cum, d):
    """(x, y, unit direction) d world units along a polyline with cumulative lengths cum (clamped to it)."""
    d = max(0.0, min(cum[-1], d))
    i = 0
    while i < len(cum) - 2 and cum[i + 1] < d:
        i += 1
    (x0, y0), (x1, y1) = line[i], line[i + 1]
    seg = cum[i + 1] - cum[i]
    f = (d - cum[i]) / seg if seg > 0 else 0.0
    ll = math.hypot(x1 - x0, y1 - y0) or 1.0
    return x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, ((x1 - x0) / ll, (y1 - y0) / ll)


def pillar_spots(length, parts):
    """Distances (m) along a deck of length metres, cut into parts [(from, to, ramp units)], where a pillar
    stands: every PILLAR_SPACING_M from half a spacing in, on full-height parts only, at least PILLAR_END_M
    from a part's ends."""
    out = []
    d = PILLAR_SPACING_M / 2
    while d < length:
        for a, b, units in parts:
            if units == RAMP_UNITS and a + PILLAR_END_M <= d <= b - PILLAR_END_M:
                out.append(d)
                break
        d += PILLAR_SPACING_M
    return out


def pillar_ring(x, y, direction, half):
    """A closed square ring of half-width half (world units) centred on (x, y), turned along direction."""
    ux, uy = direction
    vx, vy = -uy, ux
    corners = [(x + (su * ux + sv * vx) * half, y + (su * uy + sv * vy) * half)
               for su, sv in ((-1, -1), (1, -1), (1, 1), (-1, 1))]
    return corners + [corners[0]]


def _unit(p, q):
    """Unit vector from q to p (the outward direction at an end p whose last interior neighbour is q)."""
    dx, dy = p[0] - q[0], p[1] - q[1]
    ll = math.hypot(dx, dy) or 1.0
    return (dx / ll, dy / ll)


def _straight_ring(pa, pb, half):
    """A closed rectangular deck ring of half-width half (world units) from pa to pb; same winding as decks()."""
    (ax, ay), (bx, by) = pa, pb
    dx, dy = bx - ax, by - ay
    ll = math.hypot(dx, dy) or 1.0
    nx, ny = dy / ll, -dx / ll
    left = [(ax + nx * half, ay + ny * half), (bx + nx * half, by + ny * half)]
    right = [(ax - nx * half, ay - ny * half), (bx - nx * half, by - ny * half)]
    ring = left + right[::-1]
    ring.append(ring[0])
    return ring


def _clusters(points, mpus, snap_m):
    """Cluster ids for (x, y) world-unit points: two share an id when within snap_m metres (mpus[i] is metres
    per world unit at point i). A spatial grid keeps it near-linear. Exact-coincident points always cluster, so
    exact node sharing stays a subset of this snapping."""
    n = len(points)
    parent = list(range(n))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    if n == 0:
        return []
    cell = snap_m / min(mpus)  # world units: at least the snap distance everywhere, so the grid misses no pair
    grid = {}
    for i, (x, y) in enumerate(points):
        grid.setdefault((int(math.floor(x / cell)), int(math.floor(y / cell))), []).append(i)
    for i, (x, y) in enumerate(points):
        cx, cy = int(math.floor(x / cell)), int(math.floor(y / cell))
        for gx in (cx - 1, cx, cx + 1):
            for gy in (cy - 1, cy, cy + 1):
                for j in grid.get((gx, gy), ()):
                    if j <= i:
                        continue
                    dist = math.hypot(x - points[j][0], y - points[j][1])
                    if dist * (mpus[i] + mpus[j]) / 2 <= snap_m:
                        ri, rj = root(i), root(j)
                        if ri != rj:
                            parent[rj] = ri
    return [root(i) for i in range(n)]


def decks(ways, min_length=MIN_LENGTH_M, pillars=None):
    """The deck pieces of the bridge ways [(tags, [(lon, lat)…])]: [(ring in world units (floats, closed),
    class, level, ramp twentieths)], and counts {"ways", "short", "pieces"}. With a list for pillars, the pillars
    under them are appended to it as (ring, class, level) and counted as "pillars".

    Bridge ways join into one raised road when they share a node (exact, ~1 cm) or their ends nearly touch
    (within SNAP_M): a way's end then lands on the highest other deck reaching that end, so a multi-part flyover
    holds its height across the joins instead of each part ramping down into a false gap. Across a longer gap
    (up to GAP_MAX_M) between two free, collinear ends of the same class and level, a short full-height deck is
    synthesised, so the road reads continuous there too."""
    cand = []
    for tags, pts in ways:
        level = deck_level(tags)
        if level is not None:
            cand.append((tags, pts, level))
    parent = list(range(len(cand)))

    def root(i):
        while parent[i] != i:
            parent[i] = parent[parent[i]]
            i = parent[i]
        return i

    def union(a, b):
        ra, rb = root(a), root(b)
        if ra != rb:
            parent[rb] = ra

    # Shared nodes (exact): a way can T-join another along its span, not only end to end.
    by_node = {}
    for i, (_tags, pts, _level) in enumerate(cand):
        for lon, lat in pts:
            by_node.setdefault(node_key(lon, lat), []).append(i)
    for idx in by_node.values():
        for j in idx[1:]:
            union(idx[0], j)
    # Project each way once; keep its length and its two ends (for endpoint snapping).
    proj, lengths, ends, ep_owner, ep_mpu = [], [], [], [], []
    for i, (_tags, pts, _level) in enumerate(cand):
        w = dedupe([project(lon, lat) for lon, lat in pts])
        mpu = metres_per_unit(w[0][1]) if w else 1.0
        proj.append((w, mpu))
        lengths.append(cumulative(w)[-1] * mpu if len(w) >= 2 else 0.0)
        if len(w) >= 2:
            ends += [w[0], w[-1]]
            ep_owner += [(i, 0), (i, 1)]
            ep_mpu += [mpu, mpu]
    # Endpoint snapping: ends within SNAP_M share a cluster; ways whose ends cluster become one bridge.
    cl = _clusters(ends, ep_mpu, SNAP_M)
    members, ep_cluster = {}, {}
    for k, (i, which) in enumerate(ep_owner):
        ep_cluster[(i, which)] = cl[k]
        members.setdefault(cl[k], []).append(i)
    for ms in members.values():
        for j in ms[1:]:
            union(ms[0], j)
    # A way is a deck when its bridge (its connected component) reaches min_length.
    comp = {}
    for i in range(len(cand)):
        comp[root(i)] = comp.get(root(i), 0.0) + lengths[i]
    deck = [len(proj[i][0]) >= 2 and comp[root(i)] >= min_length for i in range(len(cand))]

    def landing(i, which, lon, lat):
        """A deck way's end: max(other decks' level at that end)/level, or 0 (a free end that ramps to ground).
        "At that end" is any way sharing the exact node, or whose own end is in the same snap cluster."""
        level = cand[i][2]
        others = [cand[j][2] for j in by_node.get(node_key(lon, lat), ()) if j != i]
        others += [cand[j][2] for j in members.get(ep_cluster.get((i, which)), ()) if j != i]
        return min(1.0, max(others) / level) if others else 0.0

    start_from, end_from = {}, {}
    for i, (_tags, pts, _level) in enumerate(cand):
        if deck[i]:
            start_from[i] = landing(i, 0, *pts[0])
            end_from[i] = landing(i, 1, *pts[-1])
    # Conservative gap bridge: join two free, collinear ends (same class and level) across a short untagged
    # connector with a synthesised full-height deck, so neither end ramps down into the gap. Strict on purpose:
    # a wrongly-added deck over a non-elevated road is worse than a small remaining gap.
    free = []
    for i in range(len(cand)):
        if not deck[i]:
            continue
        w, _mpu = proj[i]
        if start_from[i] == 0.0:
            free.append((i, 0, w[0], _unit(w[0], w[1]), _mpu))
        if end_from[i] == 0.0:
            free.append((i, 1, w[-1], _unit(w[-1], w[-2]), _mpu))
    connectors = []
    if free:
        cos_lim = math.cos(math.radians(GAP_STRAIGHT_DEG))
        cell = GAP_MAX_M / min(f[4] for f in free)
        grid = {}
        for fi, (_i, _wh, p, _od, _m) in enumerate(free):
            grid.setdefault((int(math.floor(p[0] / cell)), int(math.floor(p[1] / cell))), []).append(fi)
        used = [False] * len(free)
        for fa in range(len(free)):
            if used[fa]:
                continue
            ia, wha, pa, oda, mpua = free[fa]
            clsa, lva = CLASSES[cand[ia][0]["highway"]], cand[ia][2]
            best, best_m = None, None
            cx, cy = int(math.floor(pa[0] / cell)), int(math.floor(pa[1] / cell))
            for gx in (cx - 1, cx, cx + 1):
                for gy in (cy - 1, cy, cy + 1):
                    for fb in grid.get((gx, gy), ()):
                        if fb == fa or used[fb]:
                            continue
                        ib, _whb, pb, odb, _m = free[fb]
                        if ib == ia or cand[ib][2] != lva or CLASSES[cand[ib][0]["highway"]] != clsa:
                            continue
                        dist = math.hypot(pb[0] - pa[0], pb[1] - pa[1])
                        gap_m = dist * mpua
                        if gap_m <= 1e-9 or gap_m > GAP_MAX_M:
                            continue
                        conn = ((pb[0] - pa[0]) / dist, (pb[1] - pa[1]) / dist)
                        # both ends must continue roughly straight across the gap (not a side road, and not a
                        # parallel carriageway offset sideways)
                        if oda[0] * conn[0] + oda[1] * conn[1] < cos_lim:
                            continue
                        if odb[0] * conn[0] + odb[1] * conn[1] > -cos_lim:
                            continue
                        if best_m is None or gap_m < best_m:
                            best, best_m = fb, gap_m
            if best is not None:
                used[fa] = used[best] = True
                ib, whb, pb, _odb, _m = free[best]
                (start_from if wha == 0 else end_from)[ia] = 1.0
                (start_from if whb == 0 else end_from)[ib] = 1.0
                union(ia, ib)
                half = min(width_m(cand[ia][0]), width_m(cand[ib][0])) / 2 / mpua
                connectors.append((_straight_ring(pa, pb, half), clsa, lva))
    out = []
    counts = {"ways": 0, "short": 0, "pieces": 0}
    if pillars is not None:
        counts["pillars"] = 0
    comp = {}
    for i in range(len(cand)):
        comp[root(i)] = comp.get(root(i), 0.0) + lengths[i]
    for i, (tags, pts, level) in enumerate(cand):
        w, mpu = proj[i]
        if len(w) < 2:
            continue
        if not deck[i]:
            counts["short"] += 1
            continue
        counts["ways"] += 1
        line = dedupe(simplify(w, SIMPLIFY_M / mpu))
        if len(line) < 2:
            continue
        length = cumulative(line)[-1] * mpu
        parts = pieces(length, start_from[i], end_from[i])
        cuts = [a / mpu for a, _b, _t in parts] + [parts[-1][1] / mpu]
        dense, _cum, at = with_cuts(line, cuts)
        norm = offsets(dense) if len(dense) >= 2 else []
        hw = width_m(tags) / 2 / mpu
        left = [(x + nx * hw, y + ny * hw) for (x, y), (nx, ny) in zip(dense, norm)]
        right = [(x - nx * hw, y - ny * hw) for (x, y), (nx, ny) in zip(dense, norm)]
        cls = CLASSES[tags["highway"]]
        for k, (_a, _b, units) in enumerate(parts):
            i0, i1 = at[k], at[k + 1]
            if i1 <= i0:
                continue
            ring = left[i0:i1 + 1] + right[i0:i1 + 1][::-1]
            ring.append(ring[0])
            out.append((ring, cls, level, units))
            counts["pieces"] += 1
        if pillars is not None and comp[root(i)] >= PILLAR_MIN_BRIDGE_M:
            dcum = cumulative(dense)
            for d in pillar_spots(length, parts):
                x, y, direction = point_at(dense, dcum, d / mpu)
                pillars.append((pillar_ring(x, y, direction, PILLAR_M / 2 / mpu), cls, level))
                counts["pillars"] += 1
    for ring, cls, level in connectors:
        out.append((ring, cls, level, RAMP_UNITS))  # a synthesised gap bridge is full height (no ramp)
        counts["pieces"] += 1
    return out, counts


# --------------------------------------------------------------------------
# Tiles
# --------------------------------------------------------------------------
def bucket(deck_list, z=ob.MAX_ZOOM):
    """{(x, y): {(class, level, ramp): [polygons in tile coordinates]}} of the tiles the decks reach."""
    tiles = {}
    for ring, cls, level, twentieth in deck_list:
        iring = [(int(round(x)), int(round(y))) for x, y in ring]
        xs = [p[0] for p in iring]
        ys = [p[1] for p in iring]
        for tx in range((min(xs) - ob.BUFFER) // ob.EXTENT, (max(xs) + ob.BUFFER) // ob.EXTENT + 1):
            for ty in range((min(ys) - ob.BUFFER) // ob.EXTENT, (max(ys) + ob.BUFFER) // ob.EXTENT + 1):
                if not (0 <= tx < (1 << z) and 0 <= ty < (1 << z)):
                    continue
                polys = ob.tile_polygons([[iring[:-1]]], tx * ob.EXTENT, ty * ob.EXTENT)
                if polys:
                    tiles.setdefault((tx, ty), {}).setdefault((cls, level, twentieth), []).extend(polys)
    return tiles


def _value(v):
    out = bytearray()
    if isinstance(v, str):
        st.put_bytes(out, 1, v.encode())
    else:
        st.put_varint(out, 5 << 3)
        st.put_varint(out, v)
    return bytes(out)


def layer_bytes(groups, name=LAYER, full=RAMP_UNITS):
    """The flyover_deck layer (or another of that name) of one tile: a MultiPolygon feature per (class, level,
    ramp). Full-height pieces (ramp == full) get no ramp attribute, so the style reads full height for them."""
    keys, vals, val_ix = [], [], {}

    def tag(k, v):
        if k not in keys:
            keys.append(k)
        vb = _value(v)
        if vb not in val_ix:
            val_ix[vb] = len(vals)
            vals.append(vb)
        return [keys.index(k), val_ix[vb]]

    out = bytearray()
    st.put_varint(out, 15 << 3)
    st.put_varint(out, 2)
    st.put_bytes(out, 1, name.encode())
    for (cls, level, twentieth) in sorted(groups):
        polys = sorted(groups[(cls, level, twentieth)], key=lambda p: (p[0][0][1] // 256, p[0][0][0]))
        tags = tag("class", cls) + tag("level", level)
        if twentieth < full:
            tags += tag("ramp", twentieth)
        f = bytearray()
        t = bytearray()
        for x in tags:
            st.put_varint(t, x)
        st.put_bytes(f, 2, t)
        st.put_varint(f, 3 << 3)
        st.put_varint(f, 3)
        st.put_bytes(f, 4, ob.encode_polygon(polys))
        st.put_bytes(out, 2, f)
    for k in keys:
        st.put_bytes(out, 3, k.encode())
    for v in vals:
        st.put_bytes(out, 4, v)
    st.put_varint(out, 5 << 3)
    st.put_varint(out, ob.EXTENT)
    return bytes(out)


def with_layer(raw, layer, names=(LAYER,)):
    """Tile bytes raw with layer appended, replacing the layers it has of the given names (the flyover_deck
    layer by default); layer may also be a list of layers, appended in order."""
    out = bytearray()
    if raw:
        for fn, _wt, v in st.fields(raw):
            if fn != 3:
                continue
            name = None
            for lfn, _lwt, lv in st.fields(v):
                if lfn == 1:
                    name = bytes(lv).decode()
                    break
            if name not in names:
                st.put_bytes(out, 3, bytes(v))
    for one in (layer if isinstance(layer, list) else [layer]):
        st.put_bytes(out, 3, one)
    return bytes(out)


def add(src, bridges, dst, min_length=MIN_LENGTH_M, level=9, log=print):
    """Write src with the decks of the bridge ways in the GeoJSONSeq file bridges to dst; returns a summary."""
    h, meta, entries = st.read_archive(src)
    if h["tile_type"] != 1 or h["tile_comp"] != 2:
        raise ValueError("not an MVT archive with gzip tiles")
    z = h["max_zoom"]
    with open(bridges, encoding="utf-8") as f:
        ways = read_ways(f)
    pillar_list = []
    deck_list, counts = decks(ways, min_length, pillars=pillar_list)
    tiles = bucket(deck_list, z)
    posts = bucket([(ring, cls, lv, RAMP_UNITS) for ring, cls, lv in pillar_list], z)
    replaced = {}
    with open(src, "rb") as fin:
        for (x, y) in sorted(set(tiles) | set(posts)):
            tid = ob.tile_id(z, x, y)
            hit = ob.find(entries, tid)
            raw = b""
            if hit:
                fin.seek(hit[1])
                raw = gzip.decompress(fin.read(hit[0]))
            new = []
            if (x, y) in tiles:
                new.append(layer_bytes(tiles[(x, y)]))
            if (x, y) in posts:
                new.append(layer_bytes(posts[(x, y)], PILLAR_LAYER))
            replaced[tid] = gzip.compress(with_layer(raw, new, (LAYER, PILLAR_LAYER)), compresslevel=level, mtime=0)
    meta = dict(meta)
    layers = [x for x in (meta.get("vector_layers") or []) if x.get("id") not in (LAYER, PILLAR_LAYER)]
    layers.append({"id": LAYER, "fields": {"class": "String", "level": "Number", "ramp": "Number"},
                   "minzoom": z, "maxzoom": z})
    layers.append({"id": PILLAR_LAYER, "fields": {"class": "String", "level": "Number"}, "minzoom": z, "maxzoom": z})
    meta["vector_layers"] = layers
    meta["orbit_flyover_decks"] = {"version": VERSION, "ramp_units": RAMP_UNITS, "ways": counts["ways"],
                                   "pieces": counts["pieces"], "tiles": len(tiles), "left_out_short": counts["short"],
                                   "min_length_m": min_length, "pillars": counts["pillars"],
                                   "pillar_tiles": len(posts), "pillar_spacing_m": PILLAR_SPACING_M,
                                   "pillar_min_bridge_m": PILLAR_MIN_BRIDGE_M}
    ob.rewrite(src, dst, h, meta, entries, replaced)
    before, after = os.path.getsize(src), os.path.getsize(dst)
    summary = dict(counts, tiles=len(tiles), bytes_before=before, bytes_after=after)
    log(f"{len(ways):,} bridge ways read; {counts['ways']:,} raised road bridges as {counts['pieces']:,} deck "
        f"pieces in {len(tiles):,} z{z} tiles ({counts['short']:,} on bridges under {min_length:g} m left out), "
        f"{counts['pillars']:,} pillars; "
        f"{before:,} -> {after:,} bytes (+{(after - before) / 1e3:.1f} kB, "
        f"+{100 * (after - before) / max(before, 1):.2f} %)")
    return summary


# --------------------------------------------------------------------------
def log(msg):
    print(f"flyover decks: {msg}", file=sys.stderr)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("add")
    a.add_argument("input")
    a.add_argument("bridges")
    a.add_argument("output")
    a.add_argument("--min-length", type=float, default=MIN_LENGTH_M, help="shortest bridge drawn raised (m)")
    a.add_argument("--gzip-level", type=int, default=9, choices=range(1, 10))
    s = sub.add_parser("stats")
    s.add_argument("bridges")
    s.add_argument("--min-length", type=float, default=MIN_LENGTH_M)
    sub.add_parser("version")
    args = ap.parse_args(argv)
    if args.cmd == "version":
        print(VERSION)
    elif args.cmd == "add":
        add(args.input, args.bridges, args.output, args.min_length, args.gzip_level, log=log)
    else:
        with open(args.bridges, encoding="utf-8") as f:
            ways = read_ways(f)
        deck_list, counts = decks(ways, args.min_length, pillars=[])
        by = {}
        for _ring, cls, level, _t in deck_list:
            by[(cls, level)] = by.get((cls, level), 0) + 1
        print(json.dumps({"bridge_ways": len(ways), **counts,
                          "pieces_by_class_level": {f"{c}/{lv}": n for (c, lv), n in sorted(by.items())}}, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
