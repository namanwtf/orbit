#!/usr/bin/env python3
"""Tests for open_buildings.py (open building footprints in the map tiles):
which Overture footprints are kept (OSM-sourced, underground, licences, the
region), the height mapping, WKB, the tile maths, clipping and MVT polygons,
the merge into a small PMTiles archive written by the test (other layers and
zooms untouched, de-duplication against OSM buildings, new tiles, metadata),
config.sh's map options, and add-open-buildings.sh with a stand-in fetch. No
network. The convert test needs pyarrow (requirements-overture.txt) and is
skipped without it; everything else is standard library only.

    python3 -I infra/scripts/test_open_buildings.py
"""
import gzip
import importlib.util
import json
import math
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "open_buildings.py")
CONFIG = os.path.join(HERE, "config.sh")
ADD = os.path.join(HERE, "add-open-buildings.sh")


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module  # the worker processes look functions up by module name
    spec.loader.exec_module(module)
    return module


T = load("test_slim_tiles", os.path.join(HERE, "test_slim_tiles.py"))  # MVT/PMTiles fixture helpers
ob = load("open_buildings", SCRIPT)
st = ob.st

try:
    import pyarrow  # noqa: F401
    HAVE_PYARROW = True
except ImportError:
    HAVE_PYARROW = False

Z = 14
# Tiles around Noida Sector 62 (z14/11712/6831)
TX, TY = 11712, 6831


def lonlat(wx, wy, z=Z):
    """Inverse of world_xy: tile units of zoom z → (lon, lat)."""
    size = ob.EXTENT << z
    lon = wx / size * 360.0 - 180.0
    lat = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * wy / size))))
    return lon, lat


def square(tx, ty, x0, y0, x1, y1):
    """A footprint ring (lon/lat, closed) from tile-unit corners in tile (tx, ty)."""
    ox, oy = tx * ob.EXTENT, ty * ob.EXTENT
    pts = [(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)]
    return [lonlat(ox + x, oy + y) for x, y in pts]


def wkb_polygon(rings, order="<"):
    out = bytearray([1 if order == "<" else 0])
    out += struct.pack(order + "I", 3)
    out += struct.pack(order + "I", len(rings))
    for r in rings:
        out += struct.pack(order + "I", len(r))
        for x, y in r:
            out += struct.pack(order + "dd", x, y)
    return bytes(out)


def row(rings, sources=(("Microsoft ML Buildings", "ODbL-1.0"),), **extra):
    """An Overture building as pyarrow's to_pylist gives it (the columns open_buildings reads)."""
    xs = [p[0] for p in rings[0]]
    ys = [p[1] for p in rings[0]]
    r = {"sources": [{"property": "", "dataset": d, "license": lic} for d, lic in sources],
         "height": None, "min_height": None, "num_floors": None, "is_underground": False,
         "geometry": wkb_polygon(rings), "bbox": {"xmin": min(xs), "xmax": max(xs), "ymin": min(ys), "ymax": max(ys)}}
    r.update(extra)
    return r


def ring_pts(geom):
    return ob.decode_rings(geom)


class FilterTest(unittest.TestCase):
    RING = [(77.0, 28.0), (77.001, 28.0), (77.001, 28.001), (77.0, 28.001), (77.0, 28.0)]

    def test_ml_footprint_is_kept(self):
        rec, why = ob.to_footprint(row([self.RING]))
        self.assertIsNone(why)
        self.assertEqual(rec["s"], ["Microsoft ML Buildings"])
        self.assertEqual(len(rec["g"]), 1)
        self.assertEqual(rec["g"][0][0][0], (77.0, 28.0))
        self.assertNotIn("h", rec, "no height: the style's default applies")

    def test_osm_sourced_is_dropped(self):
        rec, why = ob.to_footprint(row([self.RING], sources=(("OpenStreetMap", "ODbL-1.0"),)))
        self.assertEqual((rec, why), (None, "osm"))
        # OSM named for any property (e.g. the height) means OSM has the building too
        r = row([self.RING], sources=(("Google Open Buildings", "ODbL-1.0"), ("OpenStreetMap", "ODbL-1.0")))
        self.assertEqual(ob.to_footprint(r), (None, "osm"))

    def test_underground_licence_region_and_geometry(self):
        self.assertEqual(ob.to_footprint(row([self.RING], is_underground=True))[1], "underground")
        self.assertEqual(ob.to_footprint(row([self.RING], sources=(("Somebody", "proprietary"),)))[1], "license")
        self.assertEqual(ob.to_footprint(row([self.RING], sources=()))[1], "license")
        inside = lambda x, y: x < 77.0  # noqa: E731
        self.assertEqual(ob.to_footprint(row([self.RING]), inside)[1], "outside")
        self.assertIsNone(ob.to_footprint(row([self.RING]), lambda x, y: True)[1])
        self.assertEqual(ob.to_footprint(row([self.RING], geometry=b"\x01\x01\x00\x00\x00"))[1], "geometry")

    def test_convert_counts(self):
        rows = [row([self.RING]), row([self.RING], sources=(("OpenStreetMap", "ODbL-1.0"),)),
                row([self.RING], sources=(("Google Open Buildings", "ODbL-1.0"),), height=21.4)]
        recs, datasets, dropped = ob.convert(rows)
        self.assertEqual(len(recs), 2)
        self.assertEqual(dropped, {"osm": 1})
        self.assertEqual(datasets, {"Microsoft ML Buildings": "ODbL-1.0", "Google Open Buildings": "ODbL-1.0"})
        self.assertEqual(recs[1]["h"], 21)


class HeightTest(unittest.TestCase):
    def h(self, **r):
        return ob.heights(r)

    def test_height_floors_and_none(self):
        self.assertEqual(self.h(height=12.6), (13, None))
        self.assertEqual(self.h(num_floors=4), (12, None), "num_floors × 3 m")
        self.assertEqual(self.h(height=30.0, num_floors=4), (30, None), "height wins")
        self.assertEqual(self.h(), (None, None))
        self.assertEqual(self.h(height=0, num_floors=0), (None, None))
        self.assertEqual(self.h(height=0.3), (1, None), "at least 1 m")

    def test_min_height_and_bad_values(self):
        self.assertEqual(self.h(height=40.0, min_height=10.2), (40, 10))
        self.assertEqual(self.h(height=10.0, min_height=12.0), (10, None), "base above the top")
        self.assertEqual(self.h(min_height=5.0), (None, None), "a base alone says nothing")
        self.assertEqual(self.h(height=5000.0), (None, None), "absurd")
        self.assertEqual(self.h(height=True, num_floors=True), (None, None))
        self.assertEqual(self.h(height=float("nan")), (None, None))


class EstimateFootprintTest(unittest.TestCase):
    """Population A: an Overture footprint with no height/num_floors gets a
    plausible render_height from its type/class and area; real data is kept."""
    RING = FilterTest.RING  # ~0.001° square at 28° N, several thousand m²

    def test_type_drives_a_varied_height(self):
        rec, why = ob.to_footprint(row([self.RING], **{"class": "apartments"}), estimate=True)
        self.assertIsNone(why)
        self.assertIn("h", rec, "no exact height, so it is estimated")
        self.assertTrue(9 <= rec["h"] <= 24, rec["h"])  # apartments 3-8 storeys × 3 m

    def test_off_by_default_and_with_the_flag(self):
        self.assertNotIn("h", ob.to_footprint(row([self.RING], **{"class": "apartments"}))[0],
                         "estimate is off unless asked")
        self.assertNotIn("h", ob.to_footprint(row([self.RING], **{"class": "apartments"}), estimate=False)[0])

    def test_real_height_is_never_overwritten(self):
        rec, _ = ob.to_footprint(row([self.RING], height=30.0, **{"class": "house"}), estimate=True)
        self.assertEqual(rec["h"], 30, "a mapped height wins over the estimate")
        rec, _ = ob.to_footprint(row([self.RING], num_floors=5), estimate=True)
        self.assertEqual(rec["h"], 15, "mapped levels win over the estimate")

    def test_typeless_still_gets_a_height_from_area(self):
        rec, _ = ob.to_footprint(row([self.RING]), estimate=True)  # no class/subtype
        self.assertIn("h", rec)
        self.assertTrue(3 <= rec["h"] <= 12, rec["h"])

    def test_deterministic(self):
        a = ob.to_footprint(row([self.RING], **{"class": "office"}), estimate=True)[0]["h"]
        b = ob.to_footprint(row([self.RING], **{"class": "office"}), estimate=True)[0]["h"]
        self.assertEqual(a, b)

    def test_convert_stream_fills_only_when_asked(self):
        rows = [row([self.RING], **{"class": "apartments"})]
        self.assertNotIn("h", ob.convert(rows)[0][0])
        self.assertIn("h", ob.convert(rows, estimate=True)[0][0])


class WkbTest(unittest.TestCase):
    def test_polygon_multipolygon_and_byte_order(self):
        ring = [(1.0, 2.0), (3.0, 2.0), (3.0, 4.0), (1.0, 2.0)]
        self.assertEqual(ob.parse_wkb(wkb_polygon([ring])), [[ring]])
        self.assertEqual(ob.parse_wkb(wkb_polygon([ring], ">")), [[ring]])
        multi = bytearray([1]) + struct.pack("<II", 6, 2) + wkb_polygon([ring]) + wkb_polygon([ring, ring])
        self.assertEqual(ob.parse_wkb(bytes(multi)), [[ring], [ring, ring]])

    def test_z_and_bad(self):
        z = bytearray([1]) + struct.pack("<III", 1003, 1, 4)
        for x, y in [(1, 2), (3, 2), (3, 4), (1, 2)]:
            z += struct.pack("<ddd", x, y, 9.0)
        self.assertEqual(ob.parse_wkb(bytes(z)), [[[(1, 2), (3, 2), (3, 4), (1, 2)]]])
        zm = bytearray([1]) + struct.pack("<III", 3003, 1, 4)
        for x, y in [(1, 2), (3, 2), (3, 4), (1, 2)]:
            zm += struct.pack("<dddd", x, y, 9.0, 0.0)
        self.assertEqual(ob.parse_wkb(bytes(zm)), [[[(1, 2), (3, 2), (3, 4), (1, 2)]]])
        ewkb = bytearray([1]) + struct.pack("<III", 0x80000003, 1, 4)
        for x, y in [(1, 2), (3, 2), (3, 4), (1, 2)]:
            ewkb += struct.pack("<ddd", x, y, 9.0)
        self.assertEqual(ob.parse_wkb(bytes(ewkb)), [[[(1, 2), (3, 2), (3, 4), (1, 2)]]])
        self.assertEqual(ob.parse_wkb(b"\x01\x01\x00\x00\x00" + b"\x00" * 16), [], "a point")
        self.assertEqual(ob.parse_wkb(b"\x01\x03"), [], "truncated")


class TileMathTest(unittest.TestCase):
    def test_tile_ids(self):
        self.assertEqual([ob.tile_id(1, 0, 0), ob.tile_id(1, 0, 1), ob.tile_id(1, 1, 1), ob.tile_id(1, 1, 0)],
                         [1, 2, 3, 4])
        for z, x, y in ((14, TX, TY), (5, 3, 30), (0, 0, 0), (14, 0, 16383)):
            self.assertEqual(ob.tile_zxy(ob.tile_id(z, x, y)), (z, x, y))
            self.assertEqual(ob.tile_id(z, x, y), T.tile_id(z, x, y))

    def test_world_xy(self):
        wx, wy = ob.world_xy(77.3650, 28.6250)
        self.assertEqual((wx // ob.EXTENT, wy // ob.EXTENT), (TX, TY))
        lon, lat = lonlat(wx, wy)
        self.assertAlmostEqual(lon, 77.3650, 5)
        self.assertAlmostEqual(lat, 28.6250, 5)

    def test_clip_orient_and_slivers(self):
        ox, oy = TX * ob.EXTENT, TY * ob.EXTENT
        # counter-clockwise on screen (negative area): reversed into an exterior ring
        ccw = [(ox + 100, oy + 100), (ox + 100, oy + 200), (ox + 200, oy + 200), (ox + 200, oy + 100),
               (ox + 100, oy + 100)]
        (poly,) = ob.tile_polygons([[ccw]], ox, oy)
        self.assertGreater(ob.ring_area2(poly[0]), 0)
        self.assertEqual(len(poly[0]), 4, "closing point dropped")
        # crossing the right edge: clipped to EXTENT + BUFFER
        wide = [(ox + 4000, oy + 10), (ox + 4400, oy + 10), (ox + 4400, oy + 50), (ox + 4000, oy + 50)]
        (poly,) = ob.tile_polygons([[wide]], ox, oy)
        self.assertEqual(max(x for x, _ in poly[0]), ob.EXTENT + ob.BUFFER)
        # the same footprint seen from the right-hand neighbour
        (poly,) = ob.tile_polygons([[wide]], ox + ob.EXTENT, oy)
        self.assertEqual(min(x for x, _ in poly[0]), -ob.BUFFER)
        # a sliver left inside the buffer is dropped
        edge = [(ox + 4159, oy + 10), (ox + 4300, oy + 10), (ox + 4300, oy + 13), (ox + 4159, oy + 13)]
        self.assertEqual(ob.tile_polygons([[edge]], ox, oy), [])
        # far outside
        self.assertEqual(ob.tile_polygons([[[(ox - 900, oy), (ox - 800, oy), (ox - 800, oy + 50)]]], ox, oy), [])

    def test_holes_are_counter_clockwise(self):
        outer = [(0, 0), (1000, 0), (1000, 1000), (0, 1000)]
        hole = [(100, 100), (200, 100), (200, 200), (100, 200)]  # clockwise like the exterior
        (poly,) = ob.tile_polygons([[outer, hole]], 0, 0)
        self.assertGreater(ob.ring_area2(poly[0]), 0)
        self.assertLess(ob.ring_area2(poly[1]), 0)
        geom = ob.encode_polygon([poly])
        self.assertEqual(ring_pts(geom), poly)

    def test_overlap(self):
        shapes = ob.Shapes([[(0, 0), (100, 0), (100, 100), (0, 100)]])
        self.assertTrue(shapes.overlaps([(40, 40), (60, 40), (60, 60), (40, 60)]), "inside an OSM building")
        self.assertTrue(shapes.overlaps([(-50, -50), (150, -50), (150, 150), (-50, 150)]), "covers one")
        self.assertFalse(shapes.overlaps([(90, 90), (300, 90), (300, 300), (90, 300)]), "touches a corner")
        self.assertFalse(ob.Shapes().overlaps([(0, 0), (1, 0), (1, 1)]))


class ArchiveBase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def p(self, name):
        return os.path.join(self.dir, name)

    def archive(self):
        """z13 tile; z14 (TX, TY) with an OSM building and water; (TX+1, TY) water only;
        (TX, TY+1) and (TX, TY+2) the same tile, stored once (run-length); (TX+2, TY) missing."""
        osm = T.layer_bytes("building", [(3, {"render_height": 5}, [(1000, 1000), (1200, 1000), (1200, 1200),
                                                                     (1000, 1200), (1000, 1000)], None)])
        water = T.layer_bytes("water", [(3, {}, [(0, 0), (50, 0), (50, 50), (0, 50), (0, 0)], None)])
        self.water = water
        a = bytes([0x1a]) + _len(osm) + osm + bytes([0x1a]) + _len(water) + water
        b = bytes([0x1a]) + _len(water) + water
        z13 = T.tile_bytes({"water": [(3, {}, [(0, 0), (9, 0), (9, 9), (0, 9), (0, 0)], None)]})
        tiles = {ob.tile_id(13, TX // 2, TY // 2): z13, ob.tile_id(Z, TX, TY): a, ob.tile_id(Z, TX + 1, TY): b}
        data = bytearray()
        entries = []
        for tid in sorted(tiles):
            comp = gzip.compress(tiles[tid], 6, mtime=0)
            entries.append((tid, 1, len(comp), len(data)))
            data += comp
        # a run of identical tiles (Planetiler writes them once)
        shared = gzip.compress(b, 6, mtime=0)
        run = sorted((ob.tile_id(Z, TX, TY + 1), ob.tile_id(Z, TX, TY + 2)))
        self.assertEqual(run[1], run[0] + 1, "fixture: neighbours in Hilbert order")
        entries.append((run[0], 2, len(shared), len(data)))
        data += shared
        entries.sort()
        with open(self.p("archive.data"), "wb") as f:
            f.write(data)
        h = {"tile_type": 1, "min_zoom": 0, "max_zoom": Z, "bounds": (0, 0, 0, 0), "center_zoom": 14,
             "center": (0, 0)}
        meta = {"attribution": "<a>&copy; OpenStreetMap contributors</a>",
                "vector_layers": [{"id": "building", "fields": {"render_height": "Number"}}, {"id": "water"}]}
        st.write_archive(self.p("in.pmtiles"), h, meta, entries, self.p("archive.data"), len(data), len(entries))
        self.run_ids = run
        return self.p("in.pmtiles")

    def buildings(self, recs):
        path = self.p("b.jsonl.gz")
        ob.write(path, "2026-11-18.0", (77, 28, 78, 29), iter(recs),
                 {"Microsoft ML Buildings": "ODbL-1.0"}, {"osm": 3})
        return path

    def tiles(self, path):
        h, meta, entries = st.read_archive(path)
        out = {}
        with open(path, "rb") as f:
            for tid, rl, ln, off in entries:
                f.seek(off)
                raw = gzip.decompress(f.read(ln))
                for t in range(tid, tid + rl):
                    out[t] = raw
        return h, meta, out



class MergeTest(ArchiveBase):
    def test_merge(self):
        src = self.archive()
        recs = [
            {"g": [[square(TX, TY, 2000, 2000, 2100, 2080)]], "h": 12, "s": ["x"]},       # added, with a height
            {"g": [[square(TX, TY, 1050, 1050, 1150, 1150)]], "s": ["x"]},                # inside the OSM building
            {"g": [[square(TX, TY, 4000, 500, 4200, 600)]], "s": ["x"]},                  # across the edge: 2 tiles
            {"g": [[square(TX + 2, TY, 100, 100, 300, 300)]], "h": 30, "mh": 9, "s": ["x"]},  # tile not in the archive
            {"g": [[square(TX, TY + 2, 500, 500, 600, 600)]], "s": ["x"]},                # in the run of shared tiles
        ]
        before = self.tiles(src)[2]
        summary = ob.merge(src, self.buildings(recs), self.p("out.pmtiles"), jobs=1, log=lambda m: None)
        self.assertEqual(summary["footprints"], 5)
        self.assertEqual(summary["added"], 5, "4 footprints, one of them in two tiles; one left out")
        self.assertEqual(summary["left_out_overlapping_osm"], 1)
        h, meta, after = self.tiles(self.p("out.pmtiles"))
        self.assertEqual(h["max_zoom"], Z)
        # untouched: the z13 tile, and the other tile of the run
        z13 = ob.tile_id(13, TX // 2, TY // 2)
        self.assertEqual(after[z13], before[z13])
        other = ob.tile_id(Z, TX, TY + 1)
        self.assertEqual(after[other], before[other])
        a = T.read_tile(after[ob.tile_id(Z, TX, TY)])
        self.assertEqual(sorted(a), ["building", "water"])
        self.assertEqual(T.read_tile(before[ob.tile_id(Z, TX, TY)])["water"], a["water"], "other layers as they were")
        feats = a["building"]["features"]
        self.assertEqual(len(feats), 3, "the OSM building, the tall one, the one across the edge")
        self.assertEqual(feats[0][1], {"render_height": 5}, "OSM's own first, unchanged")
        self.assertEqual(feats[1][1], {"render_height": 12})
        self.assertEqual(feats[2][1], {}, "no height: the style's default")
        for kind, _props, geom, _fid in feats:
            self.assertEqual(kind, 3)
            for ring in ring_pts(geom):
                self.assertGreater(ob.ring_area2(ring), 0)
        (edge,) = ring_pts(feats[2][2])
        self.assertEqual(max(x for x, _ in edge), ob.EXTENT + ob.BUFFER)
        b = T.read_tile(after[ob.tile_id(Z, TX + 1, TY)])
        self.assertEqual(len(b["building"]["features"]), 1, "new building layer in a tile without one")
        self.assertEqual(min(x for x, _ in ring_pts(b["building"]["features"][0][2])[0]), -ob.BUFFER)
        c = T.read_tile(after[ob.tile_id(Z, TX + 2, TY)])
        self.assertEqual(c["building"]["features"][0][1], {"render_height": 30, "render_min_height": 9})
        self.assertEqual(c["building"]["extent"], 4096)
        d = T.read_tile(after[ob.tile_id(Z, TX, TY + 2)])
        self.assertEqual(len(d["building"]["features"]), 1)
        self.assertIn("water", d)
        # metadata
        self.assertIn("OpenStreetMap", meta["attribution"])
        self.assertIn("Overture Maps Foundation", meta["attribution"])
        ob_meta = meta["orbit_open_buildings"]
        self.assertEqual(ob_meta["release"], "2026-11-18.0")
        self.assertEqual(ob_meta["datasets"], {"Microsoft ML Buildings": "ODbL-1.0"})
        self.assertEqual(ob_meta["license"], "ODbL-1.0")
        self.assertEqual(meta["vector_layers"][0]["fields"],
                         {"render_height": "Number", "render_min_height": "Number"})
        # counts at a point
        lon, lat = lonlat(TX * ob.EXTENT + 10, TY * ob.EXTENT + 10)
        self.assertEqual(ob.count(self.p("out.pmtiles"), [(lon, lat)])[0][5:], (3, 2))
        self.assertEqual(ob.count(src, [(lon, lat)])[0][5:], (1, 1))

    def test_grouped_footprints_and_min_area(self):
        src = self.archive()
        recs = [{"g": [[square(TX, TY, 2000 + 200 * i, 2000, 2100 + 200 * i, 2080)]], "s": ["x"]} for i in range(5)]
        recs.append({"g": [[square(TX, TY, 3000, 3000, 3004, 3004)]], "s": ["x"]})  # ~4 m²
        recs.append({"g": [[square(TX, TY, 3000, 3200, 3100, 3300)]], "h": 9, "s": ["x"]})
        s = ob.merge(src, self.buildings(recs), self.p("g.pmtiles"), jobs=1, log=lambda m: None)
        self.assertEqual(s["added"], 7)
        feats = T.read_tile(self.tiles(self.p("g.pmtiles"))[2][ob.tile_id(Z, TX, TY)])["building"]["features"]
        self.assertEqual([f[1] for f in feats], [{"render_height": 5}, {}, {"render_height": 9}],
                         "one MultiPolygon per set of attributes")
        rings = ring_pts(feats[1][2])
        self.assertEqual(len(rings), 6)
        self.assertTrue(all(ob.ring_area2(r) > 0 for r in rings))
        self.assertEqual(ob.count(self.p("g.pmtiles"), [lonlat(TX * ob.EXTENT + 9, TY * ob.EXTENT + 9)])[0][5:],
                         (8, 2), "count: polygons, not features")
        s = ob.merge(src, self.buildings(recs), self.p("n.pmtiles"), group=False, min_area=10, jobs=1,
                     log=lambda m: None)
        self.assertEqual(s["added"], 6, "the 4 m² one is left out")
        feats = T.read_tile(self.tiles(self.p("n.pmtiles"))[2][ob.tile_id(Z, TX, TY)])["building"]["features"]
        self.assertEqual(len(feats), 7, "one feature per footprint")
        _, meta, _ = self.tiles(self.p("n.pmtiles"))
        self.assertEqual(meta["orbit_open_buildings"]["min_area_m2"], 10)

    def test_unit_m2(self):
        # a z14 tile unit is ~0.52 m at 28.6° N
        self.assertAlmostEqual(math.sqrt(ob.unit_m2(TY)), 0.5245, 3)

    def test_no_dedupe_and_nothing_to_add(self):
        src = self.archive()
        recs = [{"g": [[square(TX, TY, 1050, 1050, 1150, 1150)]], "s": ["x"]}]
        s = ob.merge(src, self.buildings(recs), self.p("out.pmtiles"), dedupe=False, jobs=1, log=lambda m: None)
        self.assertEqual((s["added"], s["left_out_overlapping_osm"]), (1, 0))
        s = ob.merge(src, self.buildings(recs), self.p("out2.pmtiles"), jobs=1, log=lambda m: None)
        self.assertEqual((s["added"], s["left_out_overlapping_osm"]), (0, 1))
        _, _, before = self.tiles(src)
        _, meta, after = self.tiles(self.p("out2.pmtiles"))
        self.assertEqual(before, after, "every tile as it was")
        self.assertEqual(meta["orbit_open_buildings"]["added"], 0)

    def test_cli(self):
        src = self.archive()
        b = self.buildings([{"g": [[square(TX, TY, 2000, 2000, 2100, 2080)]], "s": ["x"]}])
        p = subprocess.run([sys.executable, "-I", SCRIPT, "merge", src, b, self.p("out.pmtiles"), "--jobs", "1"],
                           capture_output=True, text=True, timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("1 footprints in 1 z14 tiles; 1 added", p.stderr)
        lon, lat = lonlat(TX * ob.EXTENT + 10, TY * ob.EXTENT + 10)
        p = subprocess.run([sys.executable, "-I", SCRIPT, "count", self.p("out.pmtiles"), "--at", f"{lon},{lat}"],
                           capture_output=True, text=True, timeout=60)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn(f"z14/{TX}/{TY}  2 buildings (1 with a height)", p.stdout)

    def test_write_read_round_trip(self):
        datasets, dropped = {}, {}
        rows = [row([FilterTest.RING]), row([FilterTest.RING], is_underground=True)]
        path = self.p("rt.jsonl.gz")
        n = ob.write(path, "r", (1, 2, 3, 4), ob.convert_stream(rows, None, datasets, dropped), datasets, dropped)
        self.assertEqual(n, 1)
        head, recs = ob.read(path)
        self.assertEqual(head["buildings"], 1)
        self.assertEqual(head["dropped"], {"underground": 1}, "the header is written after the stream")
        self.assertEqual(head["datasets"], {"Microsoft ML Buildings": "ODbL-1.0"})
        self.assertEqual(len(list(recs)), 1)
        self.assertEqual(sorted(os.listdir(self.dir)), ["rt.jsonl.gz"], "no temporary files left")


class EstimateTileTest(ArchiveBase):
    """Population B: the estimate pass fills a render_height on the tiles' own
    building polygons that carry none, and leaves everything else untouched."""

    def square(self, x0, y0, x1, y1):
        return [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]  # clockwise in tile units

    def est_archive(self):
        """A z13 tile (no building layer) and a z14 tile whose building layer
        mixes heighted, un-heighted, hidden and point features, plus water."""
        building = T.layer_bytes("building", [
            (3, {"render_height": 5}, self.square(1000, 1000, 1200, 1200), 1),   # OMT 5 m unknown default: estimated
            (3, {}, self.square(2000, 2000, 2200, 2200), 2),                     # no height: a big low-rise
            (3, {}, self.square(2500, 2500, 2560, 2560), 3),                     # no height: a mid footprint
            (3, {"hide_3d": True}, self.square(3000, 3000, 3100, 3100), 4),      # hidden from 3D: left alone
            (3, {"render_min_height": 4}, self.square(3200, 3200, 3300, 3300), 5),  # only a base: left alone
            (1, {}, [(500, 500)], 6),                                            # a point: not extruded
            (3, {"render_height": 12}, self.square(3400, 3400, 3600, 3600), 7),  # a real mapped height: kept as is
        ])
        water = T.layer_bytes("water", [(3, {}, self.square(0, 0, 50, 50), None)])
        z14 = bytes([0x1a]) + _len(building) + building + bytes([0x1a]) + _len(water) + water
        z13 = T.tile_bytes({"water": [(3, {}, self.square(0, 0, 9, 9), None)]})
        tiles = {ob.tile_id(13, TX // 2, TY // 2): z13, ob.tile_id(Z, TX, TY): z14}
        data = bytearray()
        entries = []
        for tid in sorted(tiles):
            comp = gzip.compress(tiles[tid], 6, mtime=0)
            entries.append((tid, 1, len(comp), len(data)))
            data += comp
        with open(self.p("archive.data"), "wb") as f:
            f.write(data)
        h = {"tile_type": 1, "min_zoom": 0, "max_zoom": Z, "bounds": (0, 0, 0, 0), "center_zoom": 14,
             "center": (0, 0)}
        meta = {"vector_layers": [{"id": "building", "fields": {"render_height": "Number"}}, {"id": "water"}]}
        st.write_archive(self.p("in.pmtiles"), h, meta, entries, self.p("archive.data"), len(data), len(entries))
        return self.p("in.pmtiles")

    def test_fills_only_the_un_heighted_polygons(self):
        src = self.est_archive()
        before = self.tiles(src)[2]
        summary = ob.estimate_heights(src, self.p("out.pmtiles"), jobs=1, log=lambda m: None)
        # Three candidates: the two with no height, and the one with OpenMapTiles' 5 m unknown default.
        self.assertEqual(summary["candidates"], 3, "two un-heighted polygons and the OMT 5 m sentinel")
        self.assertEqual(summary["filled"], 3)
        _, meta, after = self.tiles(self.p("out.pmtiles"))
        feats = {f[3]: f for f in T.read_tile(after[ob.tile_id(Z, TX, TY)])["building"]["features"]}
        self.assertEqual(feats[7][1], {"render_height": 12}, "a real mapped height is untouched")
        self.assertEqual(feats[4][1], {"hide_3d": True}, "hidden-from-3D building left alone")
        self.assertEqual(feats[5][1], {"render_min_height": 4}, "a base-only building left alone")
        self.assertNotIn("render_height", feats[6][1], "the point is not extruded")
        # The OMT 5 m sentinel is replaced by an estimate (a storey multiple, never left at the flat 5).
        for fid in (1, 2, 3):
            h = feats[fid][1]["render_height"]
            self.assertTrue(3 <= h <= 24 and h % 3 == 0, (fid, h))
            self.assertNotEqual(h, 5, (fid, "the sentinel is replaced"))
        self.assertEqual(meta["orbit_estimated_heights"], {"filled": 3, "candidates": 3, "floor_m": 3.0})

    def test_geometry_and_other_layers_preserved(self):
        src = self.est_archive()
        before = self.tiles(src)[2]
        ob.estimate_heights(src, self.p("out.pmtiles"), jobs=1, log=lambda m: None)
        after = self.tiles(self.p("out.pmtiles"))[2]
        # the z13 tile (no building layer) is byte-for-byte identical
        z13 = ob.tile_id(13, TX // 2, TY // 2)
        self.assertEqual(after[z13], before[z13])
        b = T.read_tile(before[ob.tile_id(Z, TX, TY)])
        a = T.read_tile(after[ob.tile_id(Z, TX, TY)])
        self.assertEqual(a["water"], b["water"], "water layer unchanged")
        bg = {f[3]: f[2] for f in b["building"]["features"]}
        ag = {f[3]: f[2] for f in a["building"]["features"]}
        self.assertEqual(ag, bg, "every geometry is preserved exactly")

    def test_deterministic_and_idempotent(self):
        src = self.est_archive()
        ob.estimate_heights(src, self.p("a.pmtiles"), jobs=1, log=lambda m: None)
        ob.estimate_heights(src, self.p("b.pmtiles"), jobs=1, log=lambda m: None)
        self.assertEqual(self.tiles(self.p("a.pmtiles"))[2], self.tiles(self.p("b.pmtiles"))[2],
                         "same input, same tiles every run")
        # running it again fills nothing more (everything now has a height)
        s = ob.estimate_heights(self.p("a.pmtiles"), self.p("c.pmtiles"), jobs=1, log=lambda m: None)
        self.assertEqual(s["filled"], 0)

    def test_cli(self):
        src = self.est_archive()
        p = subprocess.run([sys.executable, "-I", SCRIPT, "estimate", src, self.p("out.pmtiles"), "--jobs", "1"],
                           capture_output=True, text=True, timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("3 of 3 un-heighted buildings", p.stderr)


def _len(b):
    out = bytearray()
    st.put_varint(out, len(b))
    return bytes(out)


def write_parquet(path, rows):
    """Overture-like buildings GeoParquet (the columns open_buildings reads, plus an id), one row group per row."""
    import pyarrow as pa
    import pyarrow.parquet as pq
    src_t = pa.struct([("property", pa.string()), ("dataset", pa.string()), ("license", pa.string())])
    table = pa.table({
        "id": [str(i) for i in range(len(rows))],
        "sources": pa.array([r["sources"] for r in rows], pa.list_(src_t)),
        "height": pa.array([r["height"] for r in rows], pa.float64()),
        "min_height": pa.array([r["min_height"] for r in rows], pa.float64()),
        "num_floors": pa.array([r["num_floors"] for r in rows], pa.int32()),
        "is_underground": [r["is_underground"] for r in rows],
        "geometry": pa.array([r["geometry"] for r in rows], pa.binary()),
        "bbox": pa.array([r["bbox"] for r in rows], pa.struct([(k, pa.float64()) for k in
                                                                ("xmin", "xmax", "ymin", "ymax")])),
    })
    os.makedirs(os.path.dirname(path), exist_ok=True)
    pq.write_table(table, path, row_group_size=1, compression="zstd")


RING = [(77.31, 28.56), (77.3101, 28.56), (77.3101, 28.5601), (77.31, 28.5601), (77.31, 28.56)]
FAR = [(78.5, 28.56), (78.5001, 28.56), (78.5001, 28.5601), (78.5, 28.56)]
MUMBAI = [(72.8, 19.0), (72.8001, 19.0), (72.8001, 19.0001), (72.8, 19.0)]


@unittest.skipUnless(HAVE_PYARROW, "needs pyarrow (pip install -r infra/scripts/requirements-overture.txt)")
class ConvertTest(unittest.TestCase):
    def test_convert_parquet(self):
        rows = [row([RING], num_floors=5), row([RING], sources=(("OpenStreetMap", "ODbL-1.0"),)), row([FAR])]
        with tempfile.TemporaryDirectory() as d:
            src = os.path.join(d, "b.parquet")
            write_parquet(src, rows)
            out = os.path.join(d, "out.jsonl.gz")
            p = subprocess.run([sys.executable, "-I", SCRIPT, "convert", "--bbox=77.3,28.55,77.4,28.63",
                                "--release", "2026-11-18.0", src, out], capture_output=True, text=True, timeout=120)
            self.assertEqual(p.returncode, 0, p.stderr)
            self.assertIn("1 of 1 files, 2 row groups overlap the region", p.stderr)
            head, recs = ob.read(out)
            recs = list(recs)
        self.assertEqual(head["release"], "2026-11-18.0")
        self.assertEqual(head["buildings"], 1)
        self.assertEqual(head["dropped"], {"osm": 1}, "the far row group is not read at all")
        self.assertEqual(recs[0]["h"], 15)


@unittest.skipUnless(HAVE_PYARROW, "needs pyarrow (pip install -r infra/scripts/requirements-overture.txt)")
class FetchTest(unittest.TestCase):
    """fetch from a stand-in for Overture's bucket (test_overture_places.Bucket), with the row-group index."""

    def setUp(self):
        import http.server
        import threading
        TO = load("test_overture_places", os.path.join(HERE, "test_overture_places.py"))
        self.tmp = tempfile.mkdtemp()
        d = os.path.join(self.tmp, "release", "2026-11-18.0", "theme=buildings", "type=building")
        write_parquet(os.path.join(d, "part-00000.zstd.parquet"), [row([RING]), row([FAR])])
        write_parquet(os.path.join(d, "part-00001.zstd.parquet"), [row([MUMBAI])])
        requests = self.requests = []

        class Counting(TO.Bucket):
            def do_GET(self):
                requests.append(self.path)
                super().do_GET()
        Counting.root = self.tmp
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Counting)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}/"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        shutil.rmtree(self.tmp)

    def fetch(self, *args):
        out = os.path.join(self.tmp, "out.jsonl.gz")
        e = dict(os.environ, OVERTURE_BASE_URL=self.base)
        e.pop("OVERTURE_RELEASE", None)
        p = subprocess.run([sys.executable, "-I", SCRIPT, "fetch", "--bbox=77.3,28.55,77.4,28.63", *args, out],
                           capture_output=True, text=True, env=e, timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        head, recs = ob.read(out)
        return p.stderr, head, list(recs)

    def test_fetch_and_index(self):
        index = os.path.join(self.tmp, "index.json")
        log, head, recs = self.fetch("--index", index)
        self.assertEqual(head["release"], "2026-11-18.0")
        self.assertEqual((head["buildings"], len(recs)), (1, 1))
        self.assertIn("1 of 2 files, 1 row groups overlap the region", log)
        self.assertTrue(any("part-00001" in r for r in self.requests), "both footers read the first time")
        with open(index) as f:
            saved = json.load(f)
        self.assertEqual(saved["release"], "2026-11-18.0")
        self.assertEqual(len(saved["files"]), 2)
        del self.requests[:]
        log, head, recs = self.fetch("--index", index)
        self.assertIn("row-group index", log)
        self.assertEqual(head["buildings"], 1)
        self.assertFalse(any("part-00001" in r for r in self.requests), "a file the index puts elsewhere is not read")

    def test_unreachable(self):
        self.base += "missing-bucket/"
        out = os.path.join(self.tmp, "out.jsonl.gz")
        p = subprocess.run([sys.executable, "-I", SCRIPT, "fetch", "--bbox=77.3,28.55,77.4,28.63", out],
                           capture_output=True, text=True, env=dict(os.environ, OVERTURE_BASE_URL=self.base),
                           timeout=120)
        self.assertEqual(p.returncode, 1)
        self.assertIn("open buildings: failed", p.stderr)
        self.assertFalse(os.path.exists(out))


# --------------------------------------------------------------------------
# config.sh and add-open-buildings.sh
# --------------------------------------------------------------------------
STUB_PYTHON = r"""#!/usr/bin/env bash
for a in "$@"; do [[ "$a" == -c ]] && exit 0; done
echo "$*" >> "$STUB_DIR/calls"
out="${@: -1}"
case "${STUB_FETCH:-ok}" in
  ok) cp "$STUB_DIR/buildings.jsonl.gz" "$out" ;;
  fail) echo "open buildings: failed: URLError: stub" >&2; exit 1 ;;
  hang) exec sleep 30 ;;
esac
"""


@unittest.skipUnless(shutil.which("bash") and shutil.which("timeout"), "needs bash and timeout")
class ShellTest(ArchiveBase):
    def env(self, **over):
        e = dict(os.environ, DATA_DIR=self.p("data"), REGION="testregion", BBOX="77.0,28.4,77.7,28.6",
                 OSM_EXTRACT_URL="stub", MAP_SLIM="0", STUB_DIR=self.dir,
                 OVERTURE_PYTHON=self.p("python-stub"))
        e.update(over)
        return e

    def options(self, **env):
        p = subprocess.run(["bash", "-c", f'source "{CONFIG}" && map_options'], capture_output=True, text=True,
                           env=self.env(**env), timeout=60)
        self.assertEqual(p.returncode, 0, p.stderr)
        return p.stdout

    def test_map_options(self):
        off = self.options()
        self.assertNotIn("open_buildings", off, "off: the options (and old builds' stamps) are unchanged")
        on = self.options(MAP_OPEN_BUILDINGS="1")
        self.assertEqual(on, off.replace("flyover_decks=", "open_buildings=1 release=newest min_area=50\nflyover_decks="))
        self.assertIn("release=2026-11-18.0", self.options(MAP_OPEN_BUILDINGS="1", OVERTURE_RELEASE="2026-11-18.0"))
        self.assertIn("min_area=0\n", self.options(MAP_OPEN_BUILDINGS="1", MAP_OPEN_BUILDINGS_MIN_AREA="0"))

    def test_on_for_delhi_ncr_only(self):
        """The delhi-ncr profile turns the footprints on (an explicit 0 still wins); the other profiles do not."""
        regions = os.path.join(HERE, "..", "regions")
        for name in sorted(os.listdir(regions)):
            if not name.endswith(".env"):
                continue
            region = name[:-4]
            env = {k: v for k, v in self.env().items() if k not in ("BBOX", "OSM_EXTRACT_URL")}
            env["REGION"] = region
            p = subprocess.run(["bash", "-c", f'source "{CONFIG}" && map_options'], capture_output=True, text=True,
                               env=env, timeout=60)
            self.assertEqual(p.returncode, 0, p.stderr)
            want = "open_buildings=1 release=newest min_area=50\n" if region == "delhi-ncr" else None
            got = next((line + "\n" for line in p.stdout.splitlines() if line.startswith("open_buildings")), None)
            self.assertEqual(got, want, region)
        env = {k: v for k, v in self.env().items() if k not in ("BBOX", "OSM_EXTRACT_URL")}
        env.update(REGION="delhi-ncr", MAP_OPEN_BUILDINGS="0")
        p = subprocess.run(["bash", "-c", f'source "{CONFIG}" && map_options'], capture_output=True, text=True,
                           env=env, timeout=60)
        self.assertNotIn("open_buildings", p.stdout)

    def add(self, recs=None, **env):
        with open(self.p("python-stub"), "w") as f:
            f.write(STUB_PYTHON)
        os.chmod(self.p("python-stub"), 0o755)
        os.makedirs(self.p("data/tiles"), exist_ok=True)
        shutil.copy(self.archive(), self.p("data/tiles/testregion.pmtiles"))
        self.buildings(recs or [{"g": [[square(TX, TY, 2000, 2000, 2100, 2080)]], "s": ["x"]}])
        os.replace(self.p("b.jsonl.gz"), self.p("buildings.jsonl.gz"))
        return subprocess.run(["bash", ADD], capture_output=True, text=True, env=self.env(**env), timeout=120)

    def test_add(self):
        p = self.add()
        self.assertEqual(p.returncode, 0, p.stderr)
        with open(self.p("calls")) as f:
            (call,) = f.read().splitlines()
        self.assertIn("fetch --bbox=77.0,28.4,77.7,28.6 --poly  --release  --estimate-heights --index ", call)

    def test_add_no_estimate_flag(self):
        p = self.add(MAP_ESTIMATE_BUILDING_HEIGHTS="0")
        self.assertEqual(p.returncode, 0, p.stderr)
        with open(self.p("calls")) as f:
            (call,) = f.read().splitlines()
        self.assertIn("--release  --no-estimate-heights --index ", call)
        _, meta, _ = self.tiles(self.p("data/tiles/testregion.pmtiles"))
        self.assertEqual(meta["orbit_open_buildings"]["added"], 1)
        self.assertEqual(meta["orbit_open_buildings"]["min_area_m2"], 50)
        self.assertEqual(sorted(os.listdir(self.p("data/tiles"))), ["testregion.pmtiles"], "nothing left over")

    def test_add_leaves_out_small_footprints(self):
        # 20 x 20 tile units at 28.6° N: ~110 m²; 10 x 10: ~27 m², under the default 50 m²
        small = [{"g": [[square(TX, TY, 2000, 2000, 2020, 2020)]], "s": ["x"]},
                 {"g": [[square(TX, TY, 3000, 3000, 3010, 3010)]], "s": ["x"]}]
        for env, added in (({}, 1), ({"MAP_OPEN_BUILDINGS_MIN_AREA": "0"}, 2), ({"MAP_OPEN_BUILDINGS_MIN_AREA": "200"}, 0)):
            p = self.add(recs=small, **env)
            self.assertEqual(p.returncode, 0, p.stderr)
            _, meta, _ = self.tiles(self.p("data/tiles/testregion.pmtiles"))
            self.assertEqual(meta["orbit_open_buildings"]["added"], added, env)

    def test_unavailable(self):
        for env, why in (({"STUB_FETCH": "fail"}, "exit 1"),
                         ({"STUB_FETCH": "hang", "MAP_OPEN_BUILDINGS_TIMEOUT": "1"}, "no answer within 1 s"),
                         ({"OVERTURE_PYTHON": "false"}, "no Python with pyarrow")):
            p = self.add(**env)
            self.assertEqual(p.returncode, 3, p.stderr)
            self.assertIn(f"open buildings unavailable ({why}); the map has OpenStreetMap's buildings only", p.stderr)
            _, meta, _ = self.tiles(self.p("data/tiles/testregion.pmtiles"))
            self.assertNotIn("orbit_open_buildings", meta, "the map is left as it is")


if __name__ == "__main__":
    unittest.main()
