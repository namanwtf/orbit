#!/usr/bin/env python3
"""Tests for region_checks.py (standard library only, no data needed).

    python3 -I infra/scripts/test_region_checks.py
"""
import importlib.util
import io
import json
import os
import struct
import subprocess
import sys
import tarfile
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "region_checks.py")
_spec = importlib.util.spec_from_file_location("region_checks", SCRIPT)
rc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(rc)

# Delhi NCR's box; Noida, Ghaziabad and Greater Noida (Uttar Pradesh) are its east.
DELHI = (76.8, 28.3, 77.6, 28.9)


def run(*args, stdin=None):
    p = subprocess.run([sys.executable, "-I", SCRIPT, *args], capture_output=True, text=True, input=stdin)
    return p.returncode, p.stderr


def level2(lon, lat):
    """The tar member name of the Valhalla level-2 tile at lon, lat."""
    tid = int((lat + 90) // 0.25) * 1440 + int((lon + 180) // 0.25)
    digits = f"{tid:09d}"
    return f"2/{digits[:3]}/{digits[3:6]}/{digits[6:]}.gph"


def grid(box, step):
    w, s, e, n = box
    out = []
    y = s + step / 2
    while y < n:
        x = w + step / 2
        while x < e:
            out.append((round(x, 5), round(y, 5)))
            x += step
        y += step
    return out


def write_pack(d, rid, *, osm=(), overture=(), tiles=None, features=3, map_tiles=500, pad=None):
    """Region files for the checks: search rows at the given points (OSM, Overture), Valhalla
    level-2 tiles under `tiles` (default: under every OSM point) plus a level-0 tile."""
    items = [[f"osm {i}", "street", x, y, 10] for i, (x, y) in enumerate(osm)]
    items += [[f"ovt {i}", "cafe", x, y, 9, {"s": "o"}] for i, (x, y) in enumerate(overture)]
    search = {"v": 3, "region": rid, "attribution": "test", "items": items}
    if pad:
        search["pad"] = "x" * pad.get("search", 0)
    with open(os.path.join(d, f"{rid}-search.json"), "w", encoding="utf-8") as f:
        json.dump(search, f)
    with open(os.path.join(d, f"{rid}-features.json"), "w", encoding="utf-8") as f:
        json.dump({"v": 1, "items": [["fuel", 77.2, 28.6, "", ""]] * features}, f)
    head = bytearray(b"PMTiles\x03" + bytes(119))
    struct.pack_into("<QQ", head, 64, 1000 if map_tiles else 0, map_tiles)
    with open(os.path.join(d, f"{rid}.pmtiles"), "wb") as f:
        f.write(bytes(head) + b"\0" * (pad or {}).get("map", 0))
    names = sorted({level2(x, y) for x, y in (osm if tiles is None else tiles)}) + ["0/003/015.gph"]
    with tarfile.open(os.path.join(d, f"{rid}-valhalla.tar"), "w") as t:
        for name in ["index.bin"] + names:
            data = b"tile" if name != "index.bin" else bytes(24)
            info = tarfile.TarInfo(name)
            info.size = len(data)
            t.addfile(info, io.BytesIO(data))


class PackCheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def check(self, rid="delhi-ncr", box=DELHI, *extra):
        return run("pack", "--id", rid, "--packs-dir", self.d, "--bbox=" + ",".join(map(str, box)), *extra)

    def test_a_complete_region_passes(self):
        pts = grid(DELHI, 0.04)
        write_pack(self.d, "delhi-ncr", osm=pts, overture=pts)
        code, err = self.check()
        self.assertEqual(code, 0, err)
        self.assertIn("delhi-ncr: counts: 600 search entries (300 from Overture), 3 road features, 500 map tiles", err)
        self.assertIn("0 of them no OSM entry (0%)", err)

    def test_the_small_test_region_passes(self):
        # android-e2e.yml builds a 0.09 x 0.05 degree clip of central Amsterdam.
        box = (4.85, 52.345, 4.94, 52.395)
        pts = grid(box, 0.01)
        write_pack(self.d, "e2e-amsterdam", osm=pts, overture=pts[:5], features=1, map_tiles=40)
        code, err = self.check("e2e-amsterdam", box)
        self.assertEqual(code, 0, err)

    def test_empty_layers_fail(self):
        write_pack(self.d, "delhi-ncr", osm=[], overture=[], tiles=[], features=0, map_tiles=0)
        with open(os.path.join(self.d, "delhi-ncr.pmtiles"), "r+b") as f:
            f.seek(64)
            f.write(bytes(16))  # no tile data, no tile count
        code, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn("the search index has 0 entries, fewer than 10", err)
        self.assertIn("the map has 0 tiles", err)
        self.assertIn("no local roads", err)
        code, err = self.check("delhi-ncr", DELHI, "--min-search", "0", "--min-map-tiles", "0", "--min-routing-tiles", "0")
        self.assertEqual(code, 0, err)
        code, err = self.check("delhi-ncr", DELHI, "--min-search", "0", "--min-map-tiles", "0", "--min-routing-tiles", "0",
                               "--min-features", "1")
        self.assertIn("the road features index has 0 entries", err)

    def test_an_extract_missing_the_east_of_the_box_fails(self):
        # Delhi NCR built from Geofabrik's northern-zone: no Uttar Pradesh. Overture still has
        # Noida's places; the OSM index and the routing tiles stop at the state border.
        pts = grid(DELHI, 0.04)
        west = [p for p in pts if p[0] < 77.3]
        write_pack(self.d, "delhi-ncr", osm=west, overture=pts)
        code, err = self.check()
        self.assertEqual(code, 1, err)
        self.assertIn("of the region's cells with places have no OSM data (more than 25%)", err)
        self.assertIn("e.g. around 77.3", err)
        # A looser limit (CHECK_MAX_GAP) lets it through.
        code, err = self.check("delhi-ncr", DELHI, "--max-gap", "0.5")
        self.assertEqual(code, 0, err)

    def test_sea_and_desert_never_count(self):
        # Nothing at all in the east of the box (water): not a gap.
        pts = [p for p in grid(DELHI, 0.04) if p[0] < 77.3]
        write_pack(self.d, "delhi-ncr", osm=pts, overture=pts)
        code, err = self.check()
        self.assertEqual(code, 0, err)

    def test_osm_data_without_routing_tiles_fails(self):
        pts = grid(DELHI, 0.04)
        write_pack(self.d, "delhi-ncr", osm=pts, overture=pts, tiles=[(77.0, 28.6)])
        code, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn("of the region's cells with OSM data have no routing tiles", err)

    def test_cells_outside_the_region_polygon_are_left_out(self):
        pts = grid(DELHI, 0.04)
        west = [p for p in pts if p[0] < 77.3]
        write_pack(self.d, "delhi-ncr", osm=west, overture=pts)
        poly = os.path.join(self.d, "west.poly")
        with open(poly, "w", encoding="utf-8") as f:
            f.write("west\n1\n 76.8 28.3\n 77.3 28.3\n 77.3 28.9\n 76.8 28.9\n 76.8 28.3\nEND\nEND\n")
        code, err = self.check("delhi-ncr", DELHI, "--poly", poly)
        self.assertEqual(code, 0, err)

    def test_without_overture_rows_the_osm_gap_cannot_be_told(self):
        pts = [p for p in grid(DELHI, 0.04) if p[0] < 77.3]
        write_pack(self.d, "delhi-ncr", osm=pts, overture=[])
        code, err = self.check()
        self.assertEqual(code, 0, err)
        self.assertIn("too few Overture places", err)

    def published(self, rid="delhi-ncr", **sizes):
        entry = {"id": rid, "version": "20261201", "files": {
            k: {"name": rc.NAMES[k].format(id=rid), "bytes": v, "sha256": "0" * 64} for k, v in sizes.items()}}
        path = os.path.join(self.d, "published.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "regions": [entry]}, f)
        return path

    def test_a_file_much_smaller_than_the_published_one_fails(self):
        pts = grid(DELHI, 0.04)
        write_pack(self.d, "delhi-ncr", osm=pts, overture=pts, pad={"map": 3_000_000})
        size = os.path.getsize(os.path.join(self.d, "delhi-ncr.pmtiles"))
        pub = self.published(map=int(size / 0.7))  # 30 % smaller now
        code, err = self.check("delhi-ncr", DELHI, "--published", pub)
        self.assertEqual(code, 1)
        self.assertIn("delhi-ncr.pmtiles is %d bytes, 30%% smaller than the published one" % size, err)
        self.assertIn("PACK_ALLOW_SHRINK", err)
        code, err = self.check("delhi-ncr", DELHI, "--published", pub, "--allow-shrink")
        self.assertEqual(code, 0, err)
        self.assertIn("not compared with the published files (allowed to shrink)", err)
        # 20 % smaller is within the limit; and files published under 1 MB are not compared.
        pub = self.published(map=int(size / 0.8))
        self.assertEqual(self.check("delhi-ncr", DELHI, "--published", pub)[0], 0)
        pub = self.published(routing=900_000)
        self.assertEqual(self.check("delhi-ncr", DELHI, "--published", pub)[0], 0)
        # A region not published yet has nothing to compare with.
        pub = self.published("tokyo", map=size * 10)
        code, err = self.check("delhi-ncr", DELHI, "--published", pub)
        self.assertEqual(code, 0, err)
        self.assertIn("delhi-ncr is not in", err)

    def test_a_search_index_without_overture_is_not_compared(self):
        # An Overture fetch that fails leaves the OSM part of the index, by design.
        pts = grid(DELHI, 0.04)
        write_pack(self.d, "delhi-ncr", osm=pts, overture=[], pad={"search": 2_000_000})
        size = os.path.getsize(os.path.join(self.d, "delhi-ncr-search.json"))
        pub = self.published(search=size * 2)
        code, err = self.check("delhi-ncr", DELHI, "--published", pub)
        self.assertEqual(code, 0, err)
        self.assertIn("not compared (no Overture places in this build)", err)
        write_pack(self.d, "delhi-ncr", osm=pts, overture=pts[:3], pad={"search": 2_000_000})
        self.assertEqual(self.check("delhi-ncr", DELHI, "--published", pub)[0], 1)


class ClipCheckTest(unittest.TestCase):
    def info(self, bbox, nodes=100, ways=10):
        return json.dumps({"data": {"bbox": bbox, "count": {"nodes": nodes, "ways": ways, "relations": 1}}})

    def test_a_clip_of_the_region_passes(self):
        code, err = run("clip", "--bbox=76.8,28.3,77.6,28.9", "-", stdin=self.info([76.79, 28.31, 77.62, 28.9]))
        self.assertEqual(code, 0, err)
        self.assertIn("clip: 100 nodes, 10 ways, 1 relations", err)
        # osmium's older nested form
        self.assertEqual(rc.clip_errors(json.loads(self.info([[76.8, 28.3], [77.6, 28.9]])), DELHI), [])

    def test_an_empty_clip_fails(self):
        code, err = run("clip", "--bbox=76.8,28.3,77.6,28.9", "-", stdin=self.info([0, 0, 0, 0], nodes=0, ways=0))
        self.assertEqual(code, 1)
        self.assertIn("the clip has 0 nodes and 0 ways: the source extract does not cover the region", err)

    def test_a_clip_outside_or_in_a_corner_of_the_box_fails(self):
        self.assertIn("lies outside the region's box", rc.clip_errors(json.loads(self.info([10, 10, 11, 11])), DELHI)[0])
        errors = rc.clip_errors(json.loads(self.info([76.8, 28.3, 76.85, 28.9])), DELHI)
        self.assertIn("spans only 6% of the region's box from west to east", errors[0])
        self.assertEqual(rc.clip_errors(json.loads(self.info([76.8, 28.3, 76.85, 28.9])), DELHI, 0.05), [])

    def test_unreadable_fileinfo_fails(self):
        code, err = run("clip", "--bbox=76.8,28.3,77.6,28.9", "-", stdin="not json")
        self.assertEqual(code, 1)
        self.assertIn("not readable", err)


class PublishedTest(unittest.TestCase):
    def test_published_kind(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "packs.json")
            with open(path, "w", encoding="utf-8") as f:
                json.dump({"v": 2, "regions": [{"id": "amsterdam", "files": {"map": {}, "transit": {}}},
                                               {"id": "nairobi", "files": {"map": {}}}]}, f)
            self.assertEqual(run("published", "--manifest", path, "--id", "amsterdam", "--kind", "transit")[0], 0)
            self.assertEqual(run("published", "--manifest", path, "--id", "nairobi", "--kind", "transit")[0], 1)
            self.assertEqual(run("published", "--manifest", path, "--id", "tokyo", "--kind", "transit")[0], 1)
            self.assertEqual(run("published", "--manifest", os.path.join(d, "none.json"), "--id", "x", "--kind", "map")[0], 1)
            self.assertEqual(run("published", "--id", "x", "--kind", "map")[0], 1)


if __name__ == "__main__":
    unittest.main()
