#!/usr/bin/env python3
"""Tests for flyover_decks.py (raised road bridges as deck polygons in the map
tiles): which OSM ways become decks (road class, bridge, layer, length), the
width from width / lanes / the class, the ramps down to a landing, the
polygon geometry, the tile layer written into a small PMTiles archive (other
layers and zooms untouched, metadata), config.sh's map options and
add-flyover-decks.sh with a stand-in osmium. Standard library only, no
network.

    python3 -I infra/scripts/test_flyover_decks.py
"""
import gzip
import importlib.util
import json
import math
import os
import shutil
import subprocess
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "flyover_decks.py")
CONFIG = os.path.join(HERE, "config.sh")
ADD = os.path.join(HERE, "add-flyover-decks.sh")


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


fd = load("flyover_decks", SCRIPT)
TOB = load("test_open_buildings", os.path.join(HERE, "test_open_buildings.py"))  # archive fixture
T = TOB.T
ob = fd.ob
st = fd.st
TX, TY = TOB.TX, TOB.TY

# Metres per degree of longitude / latitude near Noida (28.6° N).
LAT0 = 28.62
M_LON = 111320.0 * math.cos(math.radians(LAT0))
M_LAT = 110574.0


def tile_lonlat(fx, fy):
    """(lon, lat) at a fraction of the test tile (TX, TY)."""
    return TOB.lonlat(TX * ob.EXTENT + fx * ob.EXTENT, TY * ob.EXTENT + fy * ob.EXTENT)


def east(start, metres, n=2):
    """A line going east from start (lon, lat), n points over metres."""
    lon, lat = start
    m_lon = 111320.0 * math.cos(math.radians(lat))
    return [(lon + metres * i / (n - 1) / m_lon, lat) for i in range(n)]


def shift_east(p, metres):
    """(lon, lat) metres east of p."""
    lon, lat = p
    return (lon + metres / (111320.0 * math.cos(math.radians(lat))), lat)


def north(start, metres, n=2):
    """A line going north from start (lon, lat), n points over metres."""
    lon, lat = start
    return [(lon, lat + metres * i / (n - 1) / M_LAT) for i in range(n)]


def way(pts, **tags):
    tags.setdefault("highway", "trunk")
    tags.setdefault("bridge", "yes")
    return (tags, list(pts))


def geojsonseq(ways, rs=True):
    lines = []
    for tags, pts in ways:
        f = {"type": "Feature", "geometry": {"type": "LineString", "coordinates": [list(p) for p in pts]},
             "properties": tags}
        lines.append(("\x1e" if rs else "") + json.dumps(f))
    return "\n".join(lines) + "\n"


def ring_metrics(ring):
    """(area m², length of the longer side m) of a closed ring in world units (floats). The shoelace sum is
    taken about the ring's first vertex: world coordinates are ~1e8, so the raw products cancel badly and a
    small ring's area would wobble with its position (the real pack uses per-tile coordinates, not these)."""
    ox, oy = ring[0]
    a = 0.0
    for (x0, y0), (x1, y1) in zip(ring, ring[1:]):
        a += (x0 - ox) * (y1 - oy) - (x1 - ox) * (y0 - oy)
    mpu = fd.metres_per_unit(ring[0][1])
    return abs(a) / 2 * mpu * mpu, mpu


class TagsTest(unittest.TestCase):
    def test_level(self):
        self.assertEqual(fd.deck_level({"highway": "trunk", "bridge": "yes"}), 1, "no layer: 1")
        self.assertEqual(fd.deck_level({"highway": "primary", "bridge": "viaduct", "layer": "2"}), 2)
        self.assertEqual(fd.deck_level({"highway": "motorway_link", "bridge": "yes", "layer": "3;2"}), 3)
        self.assertEqual(fd.deck_level({"highway": "trunk", "bridge": "yes", "layer": "9"}), fd.MAX_LEVEL)
        for tags in ({"highway": "trunk", "bridge": "yes", "layer": "0"},
                     {"highway": "trunk", "bridge": "yes", "layer": "-1"},
                     {"highway": "trunk", "bridge": "no", "layer": "1"},
                     {"highway": "trunk", "layer": "1"},
                     {"highway": "residential", "bridge": "yes", "layer": "1"},
                     {"highway": "footway", "bridge": "yes"},
                     {"railway": "rail", "bridge": "yes"}):
            self.assertIsNone(fd.deck_level(tags), tags)

    def test_width(self):
        self.assertEqual(fd.width_m({"highway": "trunk", "width": "12.5"}), 12.5)
        self.assertEqual(fd.width_m({"highway": "trunk", "width": "9 m", "lanes": "6"}), 9.0, "width wins")
        self.assertEqual(fd.width_m({"highway": "trunk", "lanes": "3"}), 3 * 3.5 + 1)
        self.assertEqual(fd.width_m({"highway": "trunk", "lanes": "2;3"}), 2 * 3.5 + 1)
        self.assertEqual(fd.width_m({"highway": "trunk", "width": "400", "lanes": "2"}), 8.0, "bad width ignored")
        self.assertEqual(fd.width_m({"highway": "trunk"}), 4 * 3.5 + 1)
        self.assertEqual(fd.width_m({"highway": "trunk", "oneway": "yes"}), 2 * 3.5 + 1)
        self.assertEqual(fd.width_m({"highway": "motorway"}), 2 * 3.5 + 1, "motorways are one-way")
        self.assertEqual(fd.width_m({"highway": "trunk_link", "oneway": "yes"}), 1 * 3.5 + 1)
        self.assertEqual(fd.width_m({"highway": "secondary"}), 2 * 3.5 + 1)
        self.assertEqual(fd.width_m({"highway": "tertiary", "oneway": "yes", "lanes": "x"}), 1 * 3.5 + 1)


class GeometryTest(unittest.TestCase):
    def test_simplify(self):
        pts = [(0, 0), (1, 0.01), (2, 0), (3, 5), (4, 0)]
        self.assertEqual(fd.simplify(pts, 0.1), [(0, 0), (2, 0), (3, 5), (4, 0)])
        self.assertEqual(fd.simplify(pts[:2], 10), pts[:2])

    def test_with_cuts(self):
        pts, cum, at = fd.with_cuts([(0, 0), (10, 0), (10, 10)], [0, 5, 10, 20])
        self.assertEqual(pts, [(0, 0), (5.0, 0.0), (10, 0), (10, 10)])
        self.assertEqual(cum, [0, 5, 10, 20])
        self.assertEqual(at, [0, 1, 2, 3])

    def test_offsets_mitre(self):
        norm = fd.offsets([(0, 0), (10, 0), (10, 10)])
        self.assertEqual(norm[0], (0.0, -1.0))
        self.assertEqual(norm[2], (1.0, -0.0))
        self.assertAlmostEqual(norm[1][0], 1.0)
        self.assertAlmostEqual(norm[1][1], -1.0, msg="a right-angle join: the mitre is sqrt(2) long")
        # a hairpin is capped at twice the width
        sharp = fd.offsets([(0, 0), (10, 0), (0, 0.5)])
        self.assertLessEqual(math.hypot(*sharp[1]), 2.0 + 1e-9)

    def test_ramps(self):
        # A 200 m deck between two ground roads: stays full height for most of its length and comes down to
        # each landing over a short RAMP_M end zone, cut into a handful of coarse RAMP_STEP_M steps.
        full = fd.RAMP_UNITS
        p = fd.pieces(200.0, 0.0, 0.0)
        self.assertEqual((p[0][0], p[-1][1]), (0.0, 200.0))
        for (_a, b, _t), (a2, _b2, _t2) in zip(p, p[1:]):
            self.assertEqual(b, a2, "end to end")
        # Ramp pieces are no longer than one tread (RAMP_STEP_M); the full-height middle is one long piece.
        self.assertTrue(all(b - a <= fd.RAMP_STEP_M + 1e-6 for a, b, t in p if t < full), "ramp pieces are RAMP_STEP_M short")
        tops = [t for _a, _b, t in p]
        first_full = next(i for i, t in enumerate(tops) if t == full)
        last_full = len(tops) - 1 - next(i for i, t in enumerate(reversed(tops)) if t == full)
        # Climbs monotonically from a low step to full, then back down, symmetric.
        self.assertTrue(0 < tops[0] < full, "the free end starts at a low step and climbs")
        self.assertTrue(all(x < y for x, y in zip(tops[:first_full], tops[1:first_full + 1])), "strictly climbing")
        self.assertEqual(max(tops), full)
        self.assertEqual(tops[:first_full + 1], list(reversed(tops[last_full:])), "symmetric ramps")
        # One full-height stretch in the middle, spanning roughly from RAMP_M in to RAMP_M from the end.
        self.assertEqual(sum(1 for t in tops if t == full), 1, "one full-height piece")
        mid_a, mid_b = p[first_full][0], p[last_full][1]
        self.assertAlmostEqual(mid_a, fd.RAMP_M, delta=fd.RAMP_STEP_M + 1e-6)
        self.assertAlmostEqual(mid_b, 200.0 - fd.RAMP_M, delta=fd.RAMP_STEP_M + 1e-6)
        # Few pieces: only the two short end zones step (coarse treads), not the whole deck — no corrugation.
        self.assertLess(len(p), 2 * (fd.RAMP_M / fd.RAMP_STEP_M) + 4)
        # Both ends land on decks of its own level: one piece at full height.
        self.assertEqual(fd.pieces(200.0, 1.0, 1.0), [(0.0, 200.0, full)])
        # Landing on a deck one level lower (a level-2 deck from a level-1 one): from half the height.
        half = fd.pieces(200.0, 0.5, 1.0)
        self.assertAlmostEqual(half[0][2], full // 2, delta=fd.RAMP_STEP_M + 1)
        self.assertEqual(half[-1][2], full)
        self.assertTrue(all(x <= y for x, y in zip([t for *_x, t in half], [t for *_x, t in half][1:])), "climbs to full")
        # A short bridge does not reach its full height.
        short = fd.pieces(40.0, 0.0, 0.0)
        self.assertLess(max(t for *_x, t in short), full)
        self.assertGreaterEqual(min(t for *_x, t in short), 1)


class DecksTest(unittest.TestCase):
    def test_a_flyover(self):
        start = (77.36, LAT0)
        ways = [
            way(east(start, 300, 4), lanes="4", layer="1", name="flyover"),
            way(east((77.37, LAT0), 20), layer="1"),                       # a culvert: too short
            way(east((77.38, LAT0), 100), highway="footway"),              # not a road a flyover carries
            way(east((77.39, LAT0), 100), layer="-1"),                     # under the ground
        ]
        out, counts = fd.decks(ways)
        self.assertEqual((counts["ways"], counts["short"]), (1, 1))
        self.assertEqual(counts["pieces"], len(out))
        self.assertEqual({(c, lv) for _r, c, lv, _t in out}, {("trunk", 1)})
        # A 300 m deck between two ground roads: climbs from the lowest step to full height in the middle
        # and back down — a smooth incline at each end (exact heights depend on the projected length).
        tops = [t for *_x, t in out]
        self.assertTrue(0 < tops[0] < fd.RAMP_UNITS and 0 < tops[-1] < fd.RAMP_UNITS, "both free ends ramp up")
        self.assertEqual(max(tops), fd.RAMP_UNITS)
        first_full, last_full = tops.index(fd.RAMP_UNITS), len(tops) - 1 - tops[::-1].index(fd.RAMP_UNITS)
        self.assertTrue(all(x < y for x, y in zip(tops[:first_full], tops[1:first_full + 1])), "climbs")
        self.assertTrue(all(x > y for x, y in zip(tops[last_full:], tops[last_full + 1:])), "descends")
        area = 0.0
        for ring, *_x in out:
            self.assertEqual(ring[0], ring[-1], "closed")
            a, _mpu = ring_metrics(ring)
            area += a
        # 300 m x (4 lanes x 3.5 m + 1 m) = 4,500 m²
        self.assertAlmostEqual(area / 4500.0, 1.0, delta=0.01)
        full = next(r for r, _c, _lv, t in out if t == fd.RAMP_UNITS)
        a, mpu = ring_metrics(full)
        ys = [p[1] for p in full]
        self.assertAlmostEqual((max(ys) - min(ys)) * mpu, 15.0, delta=0.05, msg="15 m wide, centred on the way")

    def test_curved_deck_follows_the_bend_as_short_chords(self):
        # A long curved flyover (a quarter-circle arc, radius 150 m, finely mapped). The full-height middle
        # must trace the bend as many short chords, not a few long straight segments that read as a coarse
        # "block, block, block". The fine centreline tolerance (SIMPLIFY_M) bounds how long a chord can get.
        R = 150.0
        start = (77.40, LAT0)
        m_lon = 111320.0 * math.cos(math.radians(start[1]))
        n = 60
        arc = []
        for i in range(n + 1):
            a = (math.pi / 2) * i / n
            arc.append((start[0] + (R * math.sin(a)) / m_lon, start[1] + (R * (1 - math.cos(a))) / M_LAT))
        out, _counts = fd.decks([way(arc, layer="1", lanes="2")])
        full = [r for r, _c, _lv, t in out if t == fd.RAMP_UNITS]
        self.assertEqual(len(full), 1, "one full-height middle piece along the curve")
        ring = full[0]
        mpu = fd.metres_per_unit(ring[0][1])
        seglens = [math.hypot(x1 - x0, y1 - y0) * mpu for (x0, y0), (x1, y1) in zip(ring, ring[1:])]
        # The curve is cut into many short pieces (not two long chords), and the longest chord stays short
        # enough that the ribbon reads as a smooth bend. At the old 0.75 m tolerance the longest chord was
        # ~27 m; the fine tolerance keeps it well under 20 m.
        self.assertGreater(len(ring), 12, "the bend is traced by many vertices, not a few long chords")
        self.assertLess(max(seglens), 18.0, "no long straight chord along the curved carriageway")

    def test_straight_deck_keeps_the_minimal_ribbon(self):
        # A straight full-height carriageway stays a single rectangle: finer curve tracing must not add
        # vertices (and GPU cost) where the road does not bend.
        out, _counts = fd.decks([way(east((77.36, LAT0), 300, 4), layer="1", lanes="4")])
        full = [r for r, _c, _lv, t in out if t == fd.RAMP_UNITS]
        self.assertEqual(len(full), 1)
        self.assertEqual(len(full[0]), 5, "four corners and the closing point: no extra vertices on a straight run")

    def test_ways_of_one_bridge(self):
        # A flyover in two ways (split where a lane count changes) and a ramp joining it mid-way, a level up.
        a = east((77.36, LAT0), 150, 3)
        b = east(a[-1], 150, 2)
        mid = a[1]
        ramp = [(mid[0], mid[1] - 80 / M_LAT), mid]
        out, counts = fd.decks([way(a, layer="1"), way(b, layer="1", lanes="3"), way(ramp, highway="trunk_link")])
        self.assertEqual(counts["ways"], 3)
        # a: ramp at its start only; b: ramp at its end only; the link lands on the deck (a middle node of a)
        tenths = [t for *_x, t in out]
        # a: ramps up from its free start, full at the b join; b: full at the a join, ramps down to its free
        # end; the link lands on the deck (a middle node of a) and reaches full height there.
        self.assertLess(tenths[0], fd.RAMP_UNITS, "a ramps up from its free start")
        self.assertEqual(max(tenths), fd.RAMP_UNITS)
        self.assertEqual(tenths[-1], fd.RAMP_UNITS, "the link reaches the deck at full height")

    def test_pillars(self):
        # The 300 m flyover of test_a_flyover: ramps over its first and last RAMP_M, full height between.
        start = (77.36, LAT0)
        posts = []
        out, counts = fd.decks([way(east(start, 300, 4), lanes="4", layer="1")], pillars=posts)
        self.assertEqual(counts["pieces"], len(fd.pieces(300.0, 0.0, 0.0)))
        full = [(a, b) for a, b, t in fd.pieces(300.0, 0.0, 0.0) if t == fd.RAMP_UNITS]
        spots = fd.pillar_spots(300.0, fd.pieces(300.0, 0.0, 0.0))
        self.assertEqual(counts["pillars"], len(spots))
        self.assertEqual(len(posts), len(spots))
        # Every 30 m from 15 m in, only where the deck is at full height and 6 m clear of a piece's end.
        self.assertTrue(spots and all(abs((d - 15.0) / 30.0 - round((d - 15.0) / 30.0)) < 1e-9 for d in spots))
        for d in spots:
            self.assertTrue(any(a + fd.PILLAR_END_M <= d <= b - fd.PILLAR_END_M for a, b in full), d)
        self.assertEqual(spots, [45.0, 75.0, 105.0, 135.0, 165.0, 195.0, 225.0, 255.0])
        for ring, cls, level in posts:
            self.assertEqual((cls, level), ("trunk", 1))
            self.assertEqual(ring[0], ring[-1], "closed")
            area, mpu = ring_metrics(ring)
            self.assertAlmostEqual(area, fd.PILLAR_M ** 2, delta=0.05, msg="a 2 m square post")
        # Under the middle of the deck: on the way's line (the way runs east, so at its latitude).
        _x, y0 = fd.project(*start)
        for ring, _c, _l in posts:
            cy = sum(p[1] for p in ring[:-1]) / 4
            self.assertAlmostEqual(cy, y0, delta=0.01)
        # Without a list nothing is counted (the deck counts stay as they were).
        self.assertNotIn("pillars", fd.decks([way(east(start, 300, 4), layer="1")])[1])

    def test_no_pillars_under_short_bridges_or_ramps(self):
        posts = []
        fd.decks([way(east((77.36, LAT0), 90, 2), layer="1")], pillars=posts)
        self.assertEqual(posts, [], "a bridge under PILLAR_MIN_BRIDGE_M stands on its abutments")
        # No posts under a ramp piece (anything below full height), whatever its length.
        self.assertEqual(fd.pillar_spots(100.0, [(0.0, 100.0, fd.RAMP_UNITS - 1)]), [], "no posts under a ramp")
        self.assertEqual(fd.pillar_spots(100.0, [(0.0, 100.0, fd.RAMP_UNITS)]), [15.0, 45.0, 75.0])

    def test_point_at(self):
        line = [(0.0, 0.0), (10.0, 0.0), (10.0, 10.0)]
        cum = fd.cumulative(line)
        self.assertEqual(fd.point_at(line, cum, 5.0), (5.0, 0.0, (1.0, 0.0)))
        self.assertEqual(fd.point_at(line, cum, 15.0), (10.0, 5.0, (0.0, 1.0)))
        self.assertEqual(fd.point_at(line, cum, 99.0), (10.0, 10.0, (0.0, 1.0)), "clamped to the end")

    def test_short_parts_of_a_long_bridge_are_kept(self):
        a = east((77.36, LAT0), 25, 2)
        b = east(a[-1], 25, 2)
        out, counts = fd.decks([way(a), way(b)])
        self.assertEqual((counts["ways"], counts["short"]), (2, 0), "50 m together")
        out, counts = fd.decks([way(a), way(b)], min_length=60)
        self.assertEqual((counts["ways"], counts["short"], out), (0, 2, []))

    def test_read_ways(self):
        text = geojsonseq([way([(77.0, 28.0), (77.001, 28.0)], layer="1")])
        point = json.dumps({"type": "Feature", "geometry": {"type": "Point", "coordinates": [77, 28]},
                            "properties": {"highway": "traffic_signals"}})
        multi = json.dumps({"type": "Feature", "geometry": {"type": "MultiLineString", "coordinates": [
            [[77, 28], [77.001, 28]], [[77.002, 28], [77.003, 28]], [[77.004, 28]]]}, "properties": {"bridge": "yes"}})
        ways = fd.read_ways((text + "\x1e" + point + "\n\n" + multi + "\n").splitlines())
        self.assertEqual(len(ways), 3, "the line and the two parts of the multi-line with two points or more")
        self.assertEqual(ways[0][0]["layer"], "1")

    def test_snap_near_touching_ways_into_one_deck(self):
        # Two collinear bridge ways whose ends are ~1.5 m apart (separate digitisation) snap into one continuous
        # raised road: both hold full height across the join instead of each ramping down into a mid-air cliff.
        start = (77.36, LAT0)
        a = east(start, 100)
        b = east(shift_east(a[-1], 1.5), 100)
        out, counts = fd.decks([way(a, layer="1"), way(b, layer="1")])
        self.assertEqual((counts["ways"], counts["short"]), (2, 0))
        tenths = [t for *_x, t in out]
        # a: free start, lands full on b at the join; b: lands full on a at the join, free end. Each free outer
        # end ramps up from the bottom; the two pieces meeting at the join both sit at full height there.
        self.assertLess(tenths[0], fd.RAMP_UNITS, "a ramps up from its free start")
        self.assertLess(tenths[-1], fd.RAMP_UNITS, "b ramps down to its free end")
        self.assertEqual(max(tenths), fd.RAMP_UNITS, "the join is held at full height")
        n_a = len(fd.pieces(100.0, 0.0, 1.0))
        self.assertEqual((tenths[n_a - 1], tenths[n_a]), (fd.RAMP_UNITS, fd.RAMP_UNITS),
                         "the two pieces meeting at the join are both full height")
        # Further apart than SNAP_M they stay two free components, run exactly as two independent decks (no join
        # held full across the gap): each is a free-both-ends deck that ramps up from both its own outer ends.
        far = east(shift_east(a[-1], 50), 100)
        far_out, _ = fd.decks([way(a, layer="1"), way(far, layer="1")])
        a_alone, _ = fd.decks([way(a, layer="1")])
        far_alone, _ = fd.decks([way(far, layer="1")])
        self.assertEqual(far_out, a_alone + far_alone, "too far to snap: two independent decks")
        self.assertLess(a_alone[0][3], fd.RAMP_UNITS, "each free end ramps up on its own")

    def test_gap_bridge_only_when_collinear_and_near(self):
        start = (77.36, LAT0)
        a = east(start, 100)
        n_a = len(fd.pieces(100.0, 0.0, 1.0))
        n_b = len(fd.pieces(100.0, 1.0, 0.0))
        # Two free collinear ends ~20 m apart (a short untagged connector), same class and level: a full-height
        # connecting deck is synthesised and neither end ramps into the gap.
        b = east(shift_east(a[-1], 20), 100)
        out, counts = fd.decks([way(a, layer="1"), way(b, layer="1")])
        self.assertEqual(counts["ways"], 2)
        tenths = [t for *_x, t in out]
        # One synthesised connector piece on top of the two real decks; it is a full-height trunk deck, and each
        # real end lands full at the join rather than ramping down into the gap.
        self.assertEqual(len(out), n_a + n_b + 1, "exactly one synthesised connector piece")
        self.assertEqual(out[-1][1:], ("trunk", 1, fd.RAMP_UNITS), "the connector is a full-height trunk deck")
        self.assertLess(tenths[0], fd.RAMP_UNITS, "a ramps up from its free outer end")
        self.assertEqual((tenths[n_a - 1], tenths[n_a]), (fd.RAMP_UNITS, fd.RAMP_UNITS),
                         "both inner ends sit full at the gap, not ramping into it")
        self.assertLess(tenths[n_a + n_b - 1], fd.RAMP_UNITS, "b ramps down to its free outer end")
        # Too far apart (> GAP_MAX_M): not bridged — the output is just the two decks run independently (same
        # projection → exact), no connector, each end ramping on its own rather than held full across the gap.
        far = east(shift_east(a[-1], 50), 100)
        far_out, _ = fd.decks([way(a, layer="1"), way(far, layer="1")])
        a_alone, _ = fd.decks([way(a, layer="1")])
        far_alone, _ = fd.decks([way(far, layer="1")])
        self.assertEqual(far_out, a_alone + far_alone, "no connector when too far apart")
        self.assertLess(a_alone[-1][3], fd.RAMP_UNITS, "the inner end ramps down on its own, not held full")
        # A side road leaving near the same point but not a straight continuation (a T): not bridged.
        tee = north((a[-1][0], a[-1][1] + 20 / M_LAT), 100)
        tee_out, _ = fd.decks([way(a, layer="1"), way(tee, layer="1")])
        tee_alone, _ = fd.decks([way(tee, layer="1")])
        self.assertEqual(tee_out, a_alone + tee_alone, "no connector across a T")

    def test_perpendicular_crossing_is_not_merged_or_bridged(self):
        # Two bridges crossing at a shared mid-span node, running across each other: a real junction, not a gap.
        # Neither snapping (mid-span, not an end) nor gap-bridging adds a connector or alters their ramps.
        start = (77.36, LAT0)
        a = east(start, 200, 3)
        mid = a[1]
        b = [(mid[0], mid[1] - 100 / M_LAT), mid, (mid[0], mid[1] + 100 / M_LAT)]
        out, counts = fd.decks([way(a, layer="1"), way(b, highway="primary", layer="1")])
        self.assertEqual(counts["ways"], 2)
        # Each way alone, run through the same projection, gives a free-both-ends deck; crossing them changes
        # nothing — the combined output is exactly the two independent decks, with no connector added between.
        a_alone, _ = fd.decks([way(a, layer="1")])
        b_alone, _ = fd.decks([way(b, highway="primary", layer="1")])
        self.assertEqual(out, a_alone + b_alone, "no synthesised connector, ramps unchanged by the crossing")
        self.assertTrue(a_alone[0][3] < fd.RAMP_UNITS and a_alone[-1][3] < fd.RAMP_UNITS, "a's free ends both ramp up")


class AddTest(TOB.ArchiveBase):
    def bridges(self, ways):
        path = self.p("bridges.geojsonseq")
        with open(path, "w", encoding="utf-8") as f:
            f.write(geojsonseq(ways))
        return path

    def test_add(self):
        src = self.archive()
        start = tile_lonlat(0.2, 0.5)
        ways = [way(east(start, 250, 3), layer="1", lanes="4"),
                way(east(tile_lonlat(0.2, 0.7), 250, 3), highway="primary", layer="2", oneway="yes")]
        s = fd.add(src, self.bridges(ways), self.p("out.pmtiles"), log=lambda m: None)
        self.assertEqual((s["ways"], s["tiles"]), (2, 1))
        _, before = self.tiles(src)[1:]
        _, meta, after = self.tiles(self.p("out.pmtiles"))
        z13 = ob.tile_id(13, TX // 2, TY // 2)
        self.assertEqual(after[z13], before[z13], "other zooms untouched")
        for t in (ob.tile_id(TOB.Z, TX + 1, TY), ob.tile_id(TOB.Z, TX, TY + 1)):
            self.assertEqual(after[t], before[t], "other tiles untouched")
        tile = T.read_tile(after[ob.tile_id(TOB.Z, TX, TY)])
        old = T.read_tile(before[ob.tile_id(TOB.Z, TX, TY)])
        self.assertEqual(sorted(tile), ["building", fd.LAYER, fd.PILLAR_LAYER, "water"])
        self.assertEqual(tile["building"], old["building"])
        self.assertEqual(tile["water"], old["water"])
        layer = tile[fd.LAYER]
        self.assertEqual(layer["extent"], ob.EXTENT)
        props = [f[1] for f in layer["features"]]
        # one MultiPolygon per (class, level, ramp); full height has no ramp attribute
        self.assertIn({"class": "trunk", "level": 1}, props)
        self.assertIn({"class": "primary", "level": 2}, props)
        self.assertTrue(any(p.get("class") == "trunk" and p.get("level") == 1 and "ramp" in p for p in props),
                        "a ramp piece carries a ramp attribute (1…RAMP_UNITS-1)")
        self.assertTrue(all(1 <= p["ramp"] < fd.RAMP_UNITS for p in props if "ramp" in p))
        self.assertEqual(len(props), len({json.dumps(p, sort_keys=True) for p in props}))
        for kind, _props, geom, _fid in layer["features"]:
            self.assertEqual(kind, 3)
            for ring in TOB.ring_pts(geom):
                self.assertGreater(ob.ring_area2(ring), 0, "exterior rings clockwise on screen")
        meta_layer = next(x for x in meta["vector_layers"] if x["id"] == fd.LAYER)
        self.assertEqual(meta_layer["fields"], {"class": "String", "level": "Number", "ramp": "Number"})
        # Pillars in a layer of their own (an older app's style extrudes every deck feature as a deck),
        # one MultiPolygon per (class, level), never a ramp attribute.
        posts = tile[fd.PILLAR_LAYER]
        self.assertEqual(sorted(json.dumps(f[1], sort_keys=True) for f in posts["features"]),
                         sorted(json.dumps(p, sort_keys=True) for p in ({"class": "trunk", "level": 1}, {"class": "primary", "level": 2})))
        for kind, _props, geom, _fid in posts["features"]:
            self.assertEqual(kind, 3)
            for ring in TOB.ring_pts(geom):
                self.assertGreater(ob.ring_area2(ring), 0, "exterior rings clockwise on screen")
        pillar_layer = next(x for x in meta["vector_layers"] if x["id"] == fd.PILLAR_LAYER)
        self.assertEqual(pillar_layer["fields"], {"class": "String", "level": "Number"})
        self.assertEqual(meta["orbit_flyover_decks"]["pillars"], s["pillars"])
        self.assertGreater(s["pillars"], 0)
        self.assertEqual(meta["orbit_flyover_decks"]["ways"], 2)
        self.assertEqual(meta["orbit_flyover_decks"]["version"], fd.VERSION)
        # The scale the ramp shares are in, so the manifest and the apps read this map's ramps right.
        self.assertEqual(meta["orbit_flyover_decks"]["ramp_units"], fd.RAMP_UNITS)
        # Again on its own output: the layer is replaced, not doubled.
        fd.add(self.p("out.pmtiles"), self.bridges(ways), self.p("again.pmtiles"), log=lambda m: None)
        _, meta2, again = self.tiles(self.p("again.pmtiles"))
        self.assertEqual(again, after)
        self.assertEqual([x["id"] for x in meta2["vector_layers"]].count(fd.LAYER), 1)
        self.assertEqual([x["id"] for x in meta2["vector_layers"]].count(fd.PILLAR_LAYER), 1)

    def test_across_tiles_and_a_new_tile(self):
        src = self.archive()
        # From the test tile into the one east of it, and on into the tile two east, which the archive lacks.
        ways = [way(east(tile_lonlat(0.9, 0.3), 3000, 30), layer="1")]
        s = fd.add(src, self.bridges(ways), self.p("out.pmtiles"), log=lambda m: None)
        self.assertGreaterEqual(s["tiles"], 3)
        _, _meta, after = self.tiles(self.p("out.pmtiles"))
        for dx in (0, 1, 2):
            tile = T.read_tile(after[ob.tile_id(TOB.Z, TX + dx, TY)])
            self.assertIn(fd.LAYER, tile, dx)
            for _k, _p, geom, _fid in tile[fd.LAYER]["features"]:
                for ring in TOB.ring_pts(geom):
                    self.assertTrue(all(-ob.BUFFER <= x <= ob.EXTENT + ob.BUFFER for x, _y in ring))

    def test_nothing_to_add(self):
        src = self.archive()
        s = fd.add(src, self.bridges([way(east(tile_lonlat(0.5, 0.5), 100), highway="footway")]),
                   self.p("out.pmtiles"), log=lambda m: None)
        self.assertEqual((s["ways"], s["tiles"]), (0, 0))
        _, _, before = self.tiles(src)
        _, meta, after = self.tiles(self.p("out.pmtiles"))
        self.assertEqual(before, after)
        self.assertEqual(meta["orbit_flyover_decks"]["ways"], 0)

    def test_cli(self):
        src = self.archive()
        b = self.bridges([way(east(tile_lonlat(0.2, 0.5), 250, 3), layer="1")])
        n = len(fd.pieces(250.0, 0.0, 0.0))  # the 250 m test deck, ramps at both ends
        p = subprocess.run([sys.executable, "-I", SCRIPT, "add", src, b, self.p("out.pmtiles")],
                           capture_output=True, text=True, timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn(f"1 raised road bridges as {n} deck pieces in 1 z14 tiles", p.stderr)
        p = subprocess.run([sys.executable, "-I", SCRIPT, "stats", b], capture_output=True, text=True, timeout=60)
        self.assertEqual(json.loads(p.stdout)["pieces_by_class_level"], {"trunk/1": n})
        p = subprocess.run([sys.executable, "-I", SCRIPT, "version"], capture_output=True, text=True, timeout=60)
        self.assertEqual(p.stdout.strip(), str(fd.VERSION))


# --------------------------------------------------------------------------
# config.sh and add-flyover-decks.sh
# --------------------------------------------------------------------------
STUB_OSMIUM = r"""#!/usr/bin/env bash
echo "$*" >> "$STUB_DIR/osmium-calls"
out=""
prev=""
for a in "$@"; do
  if [[ "$prev" == -o ]]; then out="$a"; fi
  prev="$a"
done
case "$1" in
  tags-filter) : > "$out" ;;
  export) cp "$STUB_DIR/bridges.geojsonseq" "$out" ;;
esac
"""


@unittest.skipUnless(shutil.which("bash"), "needs bash")
class ShellTest(TOB.ArchiveBase):
    def env(self, **over):
        e = dict(os.environ, DATA_DIR=self.p("data"), REGION="testregion", BBOX="77.0,28.4,77.7,28.6",
                 OSM_EXTRACT_URL="stub", MAP_SLIM="0", MAP_ESTIMATE_BUILDING_HEIGHTS="0", STUB_DIR=self.dir,
                 PATH=self.p("bin") + os.pathsep + os.environ.get("PATH", ""), USE_HOST_OSMIUM="1")
        e.update(over)
        return e

    def options(self, **env):
        p = subprocess.run(["bash", "-c", f'source "{CONFIG}" && map_options'], capture_output=True, text=True,
                           env=self.env(**env), timeout=60)
        self.assertEqual(p.returncode, 0, p.stderr)
        return p.stdout

    def test_map_options(self):
        on = self.options()
        self.assertTrue(on.endswith(f"flyover_decks={fd.VERSION}\n"), on)
        off = self.options(MAP_FLYOVER_DECKS="0")
        self.assertEqual(off + f"flyover_decks={fd.VERSION}\n", on)

    def test_add(self):
        os.makedirs(self.p("bin"))
        with open(self.p("bin/osmium"), "w") as f:
            f.write(STUB_OSMIUM)
        os.chmod(self.p("bin/osmium"), 0o755)
        os.makedirs(self.p("data/tiles"))
        os.makedirs(self.p("data/osm"))
        with open(self.p("data/osm/testregion.osm.pbf"), "wb") as f:
            f.write(b"stub")
        shutil.copy(self.archive(), self.p("data/tiles/testregion.pmtiles"))
        with open(self.p("bridges.geojsonseq"), "w") as f:
            f.write(geojsonseq([way(east(tile_lonlat(0.2, 0.5), 250, 3), layer="1")]))
        p = subprocess.run(["bash", ADD], capture_output=True, text=True, env=self.env(), timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        with open(self.p("osmium-calls")) as f:
            calls = f.read().splitlines()
        data = self.p("data")
        self.assertEqual(calls[0], f"tags-filter --overwrite -o {data}/tmp/testregion-bridges.osm.pbf "
                                   f"{data}/osm/testregion.osm.pbf w/bridge")
        self.assertIn("w/highway=motorway,motorway_link,trunk,", calls[1])
        self.assertTrue(calls[2].startswith("export --overwrite --geometry-types=linestring -f geojsonseq"))
        _, meta, _ = self.tiles(self.p("data/tiles/testregion.pmtiles"))
        self.assertEqual(meta["orbit_flyover_decks"]["ways"], 1)
        self.assertEqual(sorted(os.listdir(self.p("data/tiles"))), ["testregion.pmtiles"])
        self.assertEqual(os.listdir(self.p("data/tmp")), [], "nothing left over")


if __name__ == "__main__":
    unittest.main()
