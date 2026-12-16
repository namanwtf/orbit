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
    """Region files for the checks: search rows at the given points (OSM: named roads, or
    (lon, lat, kind)), Overture), Valhalla level-2 tiles under `tiles` (default: under every
    OSM point) plus a level-0 tile."""
    items = [[f"osm {i}", p[2] if len(p) > 2 else "road", p[0], p[1], 10] for i, p in enumerate(osm)]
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
    names = sorted({level2(p[0], p[1]) for p in (osm if tiles is None else tiles)}) + ["0/003/015.gph"]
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
        write_pack(self.d, "delhi-ncr", osm=pts, overture=grid(DELHI, 0.02))
        code, err = self.check()
        self.assertEqual(code, 0, err)
        self.assertIn("delhi-ncr: counts: 1500 search entries (1200 from Overture), 3 road features, 500 map tiles", err)
        self.assertIn("192 cells of 0.05° have 3 or more Overture places, 0 of them no OSM entry (0%)", err)
        self.assertIn("12 cells of 0.25° have 3 or more named roads or addresses, 0 of them no local routing tile (0%)",
                      err)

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
        write_pack(self.d, "delhi-ncr", osm=west, overture=grid(DELHI, 0.02))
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
        write_pack(self.d, "delhi-ncr", osm=pts, overture=[p for p in grid(DELHI, 0.02) if p[0] < 77.3])
        code, err = self.check()
        self.assertEqual(code, 0, err)

    def test_osm_data_without_routing_tiles_fails(self):
        pts = grid(DELHI, 0.04)
        write_pack(self.d, "delhi-ncr", osm=pts, overture=grid(DELHI, 0.02), tiles=[(77.0, 28.6)])
        code, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn("of the region's cells with OSM roads have no routing tiles", err)

    def test_cells_outside_the_region_polygon_are_left_out(self):
        pts = grid(DELHI, 0.04)
        west = [p for p in pts if p[0] < 77.3]
        write_pack(self.d, "delhi-ncr", osm=west, overture=grid(DELHI, 0.02))
        poly = os.path.join(self.d, "west.poly")
        with open(poly, "w", encoding="utf-8") as f:
            f.write("west\n1\n 76.8 28.3\n 77.3 28.3\n 77.3 28.9\n 76.8 28.9\n 76.8 28.3\nEND\nEND\n")
        code, err = self.check("delhi-ncr", DELHI, "--poly", poly)
        self.assertEqual(code, 0, err)

    # Dadra and Nagar Haveli and Daman and Diu: three enclaves (boxes round the pieces of
    # openstreetmap.fr's polygon of the extract) in a box that is mostly Gujarat,
    # Maharashtra and sea. The extract holds the enclaves; Overture's places cover the box.
    DNH_BBOX = (70.85, 20.02, 73.24, 20.79)
    DNH_PIECES = {"diu": (70.855, 20.68, 71.03, 20.765), "simbor": (71.125, 20.74, 71.175, 20.79),
                  "daman": (72.8, 20.345, 72.92, 20.49), "dnh": (72.905, 20.025, 73.24, 20.385)}

    def dnh_poly(self, pieces=None):
        poly = os.path.join(self.d, "dnh.poly")
        with open(poly, "w", encoding="utf-8") as f:
            f.write("dnh\n")
            for i, (w, s, e, n) in enumerate((pieces or self.DNH_PIECES).values(), 1):
                f.write(f"{i}\n {w} {s}\n {e} {s}\n {e} {n}\n {w} {n}\n {w} {s}\nEND\n")
            f.write("END\n")
        return poly

    def dnh_pack(self, osm_pieces):
        land = [p for p in grid(self.DNH_BBOX, 0.02) if p[1] > 20.05 or p[0] > 72.7]  # Gujarat, Maharashtra
        inside = [p for name in self.DNH_PIECES for p in grid(self.DNH_PIECES[name], 0.01)]
        osm = [p for name in osm_pieces for p in grid(self.DNH_PIECES[name], 0.01)]
        write_pack(self.d, "dnh", osm=osm, overture=land + inside)

    def test_a_region_of_pieces_is_judged_on_its_pieces(self):
        rid = "dnh"
        self.dnh_pack(self.DNH_PIECES)
        # By its box (the 2026-12-11 run: no polygon in its profile) most cells with places
        # are other states: the check failed although nothing is missing.
        code, err = self.check(rid, self.DNH_BBOX, "--max-gap", "0.5")
        self.assertEqual(code, 1, err)
        self.assertIn("of the region's cells with places have no OSM data (more than 50%)", err)
        code, err = self.check(rid, self.DNH_BBOX, "--max-gap", "0.5", "--poly", self.dnh_poly())
        self.assertEqual(code, 0, err)
        self.assertIn("0 of them no OSM entry (0%)", err)

    def test_a_missing_piece_still_fails(self):
        # The extract without Dadra and Nagar Haveli, the biggest piece (71% of the cells
        # with places): fails at the world catalog's limit.
        self.dnh_pack(["diu", "simbor", "daman"])
        code, err = self.check("dnh", self.DNH_BBOX, "--max-gap", "0.5", "--poly", self.dnh_poly())
        self.assertEqual(code, 1, err)
        self.assertIn("the OSM extract is missing part of the region, e.g. around 72.9", err)
        # Without Daman and Diu (29%): more than the 25% of a hand-written profile.
        self.dnh_pack(["dnh"])
        code, err = self.check("dnh", self.DNH_BBOX, "--poly", self.dnh_poly())
        self.assertEqual(code, 1, err)
        self.assertIn("14 of them no OSM entry (28%)", err)
        self.assertIn("e.g. around 70.8", err)

    def test_pieces_smaller_than_a_cell_count(self):
        # Four islets, each smaller than a coverage cell and off every cell's centre (which
        # the check used to test): two have no OSM data, and that is still seen.
        pieces = {f"islet{i}": (70.86 + 0.5 * i, 20.03, 70.87 + 0.5 * i, 20.04) for i in range(4)}
        poly = self.dnh_poly(pieces)
        pts = {k: grid(v, 0.004) for k, v in pieces.items()}
        write_pack(self.d, "dnh", osm=pts["islet0"] + pts["islet1"], overture=[p for v in pts.values() for p in v])
        code, err = self.check("dnh", self.DNH_BBOX, "--poly", poly)
        self.assertEqual(code, 1, err)
        self.assertIn("4 cells of 0.0678° have 3 or more Overture places, 2 of them no OSM entry (50%)", err)

    def test_without_overture_rows_the_osm_gap_cannot_be_told(self):
        pts = [p for p in grid(DELHI, 0.04) if p[0] < 77.3]
        write_pack(self.d, "delhi-ncr", osm=pts, overture=[])
        code, err = self.check()
        self.assertEqual(code, 0, err)
        self.assertIn("too few Overture places", err)

    # Kivalliq (Nunavut), as the 2026-12-15 run built it: a few hamlets with their own
    # streets and no road between them, in a box of tundra (cells of 0.792°). Boundary stones
    # along 60° N, lakes and hills, and a closed weather station with its airstrip
    # (Ennadai) are named in OSM, far from any road; Overture's 64 places are the hamlets'
    # shops and offices, plus single listings scattered over the tundra (a church in Lagos,
    # a cycle path in Quebec, capes and hills placed there). The pack failed both coverage
    # steps (60% and 70%) although nothing was missing.
    NU_BBOX = (-105.01, 56.96, -80.02, 67.0)
    NU_HAMLETS = {"Rankin Inlet": (-92.09, 62.81), "Arviat": (-94.06, 61.11), "Baker Lake": (-96.03, 64.32),
                  "Coral Harbour": (-83.16, 64.14), "Naujaat": (-86.23, 66.52)}

    def nunavut_pack(self, osm_hamlets=None, routed_hamlets=None):
        """The Kivalliq pack: OSM rows of the hamlets in osm_hamlets (default: all), local
        routing tiles under the streets of routed_hamlets (default: those)."""
        osm_hamlets = list(self.NU_HAMLETS) if osm_hamlets is None else osm_hamlets
        routed_hamlets = osm_hamlets if routed_hamlets is None else routed_hamlets
        osm, tiles, overture = [], [], []
        for name, (x, y) in self.NU_HAMLETS.items():
            streets = [(round(x + 0.004 * i, 4), round(y + 0.003 * (i % 3), 4), "road") for i in range(8)]
            if name in osm_hamlets:
                osm += streets + [(x, y, "city"), (x + 0.002, y, "shop"), (x, y + 0.002, "office")]
            if name in routed_hamlets:
                tiles += streets
            overture += [(x + 0.003 * i, y + 0.001) for i in range(5)]
        osm += [(-102.0 + 0.4 * i, 60.0, "landmark") for i in range(18) for _ in range(2)]  # stone, borne
        osm += [(-100.5 + 1.6 * i + 0.1 * j, 63.0 + 0.1 * j, "landmark") for i in range(6) for j in range(3)]
        osm += [(-101.2, 61.13, "area"), (-101.2, 61.13, "area"), (-101.19, 61.12, "airport")]
        overture += [(-103.5 + 1.6 * i, 58.0 + 0.6 * (i % 12) + 0.1 * (i // 12)) for i in range(15)]
        write_pack(self.d, "kivalliq", osm=osm, overture=overture, tiles=tiles)

    def test_a_region_without_roads_between_its_towns_passes(self):
        self.nunavut_pack()
        code, err = self.check("kivalliq", self.NU_BBOX, "--max-gap", "0.5")
        self.assertEqual(code, 0, err)
        self.assertIn("5 cells of 0.792° have 3 or more Overture places, 0 of them no OSM entry (0%)", err)
        self.assertIn("5 cells of 0.792° have 3 or more named roads or addresses, 0 of them no local routing tile (0%)",
                      err)
        # The rule before: every cell with an Overture place needed OSM data, and every cell
        # with three OSM entries of any kind a routing tile (under the tile's centre).
        items = rc.load_items(os.path.join(self.d, "kivalliq-search.json"))
        tiles = rc.routing_tiles(os.path.join(self.d, "kivalliq-valhalla.tar"))
        w, s, cell = self.NU_BBOX[0], self.NU_BBOX[1], 0.792

        def key(lon, lat, x0=w, y0=s):
            return int((lon - x0) // cell), int((lat - y0) // cell)
        places = {key(it[2], it[3]) for it in items if rc.is_overture(it)}
        osm = [it for it in items if not rc.is_overture(it)]
        self.assertGreater(len(places - {key(it[2], it[3]) for it in osm}) / len(places), 0.5)
        counts = {}
        for it in osm:
            k = key(it[2], it[3], -180, -90)
            counts[k] = counts.get(k, 0) + 1
        centres = {key(-180 + (t % 1440 + 0.5) * 0.25, -90 + (t // 1440 + 0.5) * 0.25, -180, -90)
                   for level, t in tiles if level == 2}
        expected = {k for k, c in counts.items() if c >= 3}
        self.assertGreater(len(expected - centres) / len(expected), 0.5)

    def test_a_road_less_region_missing_its_towns_roads_still_fails(self):
        # Routing tiles without three of the five hamlets.
        self.nunavut_pack(routed_hamlets=["Rankin Inlet", "Arviat"])
        code, err = self.check("kivalliq", self.NU_BBOX, "--max-gap", "0.5")
        self.assertEqual(code, 1, err)
        self.assertIn("5 cells of 0.792° have 3 or more named roads or addresses, 3 of them no local routing tile (60%)",
                      err)
        self.assertIn("60% of the region's cells with OSM roads have no routing tiles (more than 50%)", err)

    def test_a_road_less_region_missing_part_of_its_extract_still_fails(self):
        # The extract without Baker Lake, Coral Harbour and Naujaat: Overture still has their places.
        self.nunavut_pack(osm_hamlets=["Rankin Inlet", "Arviat"])
        code, err = self.check("kivalliq", self.NU_BBOX, "--max-gap", "0.5")
        self.assertEqual(code, 1, err)
        self.assertIn("5 cells of 0.792° have 3 or more Overture places, 3 of them no OSM entry (60%)", err)
        self.assertIn("the OSM extract is missing part of the region", err)

    def test_roads_in_a_tile_whose_centre_is_in_the_next_cell(self):
        # Cells of 0.9° from 180° W: the cell edge at 0.9° E cuts the tile from 0.75° to
        # 1° E, whose centre (0.875°) is west of it. Rankin Inlet's streets lay so (-92.06°).
        box = (0.0, 0.0, 18.0, 18.0)
        roads = [["Street", "road", 0.92 + 0.01 * i, 5.1, 30] for i in range(5)]
        roads += [["Street", "road", 5.1 + 0.9 * j + 0.01 * i, 5.1, 30] for j in range(3) for i in range(3)]
        tiles = [(2, rc.level2_tile(r[2], r[3])) for r in roads]
        lines, errors = rc.coverage(roads, tiles, box)
        self.assertEqual(errors, [])
        self.assertIn("coverage: 4 cells of 0.9° have 3 or more named roads or addresses, 0 of them no local "
                      "routing tile (0%)", lines)
        self.assertEqual(rc.level2_tile(0.95, 5.1), rc.level2_tile(0.76, 5.01))
        # Without the tile under the first five streets, that cell is a gap.
        lines, errors = rc.coverage(roads, tiles[5:], box, max_gap=0.2)
        self.assertIn("1 of them no local routing tile (25%)", lines[1])
        self.assertTrue(errors)
        # Other kinds never make a cell expect roads.
        others = [["Hut", kind, 10.1 + 0.01 * i, 10.1, 15] for kind in ("building", "landmark", "airport", "area")
                  for i in range(4)]
        lines, errors = rc.coverage(roads + others, tiles, box)
        self.assertIn("4 cells of 0.9°", lines[1])
        self.assertEqual(errors, [])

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

    # Nauru: Geofabrik's polygon (the catalog box) is the island's sea area; its own extract
    # holds the island and its territorial sea (Packs run 49001220407, 2026-12-12).
    NAURU = (163.7, -3.78, 168.56, 2.7)
    NAURU_DATA = [166.7106737, -0.7526654, 167.1600334, -0.3033259]

    def test_an_island_countrys_own_extract_passes(self):
        info = self.info(self.NAURU_DATA, nodes=37533, ways=4106)
        # As a cut from another extract: too little of the box.
        errors = rc.clip_errors(json.loads(info), self.NAURU)
        self.assertIn("spans only 9% of the region's box from west to east and 7% from south to north", errors[0])
        # As the region's own extract, used as it is: no span rule.
        self.assertEqual(rc.clip_errors(json.loads(info), self.NAURU, own_extract=True), [])
        code, err = run("clip", "--bbox=163.7,-3.78,168.56,2.7", "--own-extract", "-", stdin=info)
        self.assertEqual(code, 0, err)
        self.assertIn("clip: 37533 nodes, 4106 ways, 1 relations", err)
        self.assertIn("own extract spans 9% of the box from west to east and 7% from south to north; not held to 20%",
                      err)
        code, err = run("clip", "--bbox=163.7,-3.78,168.56,2.7", "-", stdin=info)
        self.assertEqual(code, 1)
        self.assertIn("the source extract covers a small part of the region", err)

    def test_an_own_extract_that_misses_the_region_still_fails(self):
        own = dict(own_extract=True)
        self.assertIn("0 nodes and 0 ways",
                      rc.clip_errors(json.loads(self.info([0, 0, 0, 0], nodes=0, ways=0)), self.NAURU, **own)[0])
        # Kiribati's Tarawa, not Nauru: no overlap with the box.
        self.assertIn("lies outside the region's box",
                      rc.clip_errors(json.loads(self.info([172.9, 1.3, 173.2, 1.5])), self.NAURU, **own)[0])
        self.assertIn("lies outside the region's box",
                      rc.clip_errors(json.loads(self.info([10, 10, 11, 11])), DELHI, **own)[0])
        self.assertEqual(rc.clip_errors({"data": {"count": {"nodes": 9, "ways": 3}}}, self.NAURU, **own),
                         ["the clip has no data bounding box"])
        code, err = run("clip", "--bbox=163.7,-3.78,168.56,2.7", "--own-extract", "-",
                        stdin=self.info([172.9, 1.3, 173.2, 1.5]))
        self.assertEqual(code, 1)
        self.assertIn("lies outside the region's box", err)
        self.assertNotIn("not held to", err)
        # A whole box of data needs no note.
        code, err = run("clip", "--bbox=76.8,28.3,77.6,28.9", "--own-extract", "-", stdin=self.info([76.79, 28.31, 77.62, 28.9]))
        self.assertEqual(code, 0, err)
        self.assertNotIn("not held to", err)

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



# A stand-in transit pack builder (python3 -m orbit_transit in packs/transit): it records its
# arguments and exits with $STUB_RC, writing the pack (-o) when that is 0.
FAKE_BUILDER = """import os, sys
args = sys.argv[1:]
with open(os.environ["STUB_CALLS"], "a", encoding="utf-8") as f:
    f.write(" ".join(args) + "\\n")
rc = int(os.environ.get("STUB_RC", "0"))
if rc == 0:
    with open(args[args.index("-o") + 1], "wb") as f:
        f.write(b"ORTP")
sys.exit(rc)
"""


class KeepTransitTest(unittest.TestCase):
    """The transit section of package-region.sh (between its "transit timetables" and "optional
    terrain" markers), run as written with a stand-in builder: PACK_KEEP_TRANSIT keeps the published
    transit file and builds none; a region it does not name is handled as before."""

    @classmethod
    def setUpClass(cls):
        with open(os.path.join(HERE, "package-region.sh"), encoding="utf-8") as f:
            text = f.read()
        start = text.index("# --- transit timetables")
        cls.section = text[start:text.index("# --- optional terrain", start)]
        # The manifest entry gets the kept file from the published manifest.
        cls.entry_line = next(line for line in text.splitlines() if "--keep-published transit" in line)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name
        transit = os.path.join(self.d, "infra", "packs", "transit")
        os.makedirs(os.path.join(transit, "orbit_transit"))
        with open(os.path.join(transit, "orbit_transit", "__main__.py"), "w", encoding="utf-8") as f:
            f.write(FAKE_BUILDER)
        open(os.path.join(transit, "orbit_transit", "__init__.py"), "w").close()
        with open(os.path.join(transit, "regions.json"), "w", encoding="utf-8") as f:
            json.dump({"delhi-ncr": {"feeds": []}, "amsterdam": {"feeds": []}}, f)
        self.packs = os.path.join(self.d, "packs")
        os.makedirs(self.packs)
        self.profile = os.path.join(self.d, "delhi-ncr.env")
        open(self.profile, "w").close()
        self.published = os.path.join(self.d, "published.json")
        with open(self.published, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "regions": [{"id": "delhi-ncr", "files": {"map": {}, "transit": {"name": "x"}}},
                                           {"id": "amsterdam", "files": {"map": {}, "transit": {"name": "y"}}},
                                           {"id": "nairobi", "files": {"map": {}}}]}, f)

    def tearDown(self):
        self.tmp.cleanup()

    def run_section(self, region="delhi-ncr", builder_rc=3, **env):
        script = ("set -euo pipefail\n"
                  'log() { echo "log: $*" >&2; }\n'
                  'die() { echo "die: $*" >&2; exit 1; }\n'
                  + self.section
                  + 'echo "keep_transit=$keep_transit has_transit=$has_transit"\n')
        e = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "here": HERE, "REGION": region,
             "PACKS_DIR": self.packs, "INFRA_DIR": os.path.join(self.d, "infra"), "BUILD": "1",
             "profile": self.profile, "PACKS_WORK_DIR": os.path.join(self.d, "work"), "TRANSIT": "1",
             "TRANSIT_GTFS": "", "TRANSIT_START": "yesterday", "TRANSIT_DAYS": "28", "TRANSIT_MAX_MB": "16",
             "TRANSIT_CACHE_DIR": os.path.join(self.d, "cache"), "TRANSIT_STRICT": "auto",
             "TRANSIT_GTFS_LICENSE": "", "PACK_ALLOW_SHRINK": "0", "PUBLISHED_MANIFEST": self.published,
             "PACK_KEEP_TRANSIT": "", "STUB_CALLS": os.path.join(self.d, "calls"), "STUB_RC": str(builder_rc)}
        e.update(env)
        p = subprocess.run(["bash", "-c", script], env=e, capture_output=True, text=True)
        calls = ""
        if os.path.exists(e["STUB_CALLS"]):
            with open(e["STUB_CALLS"], encoding="utf-8") as f:
                calls = f.read()
            os.remove(e["STUB_CALLS"])
        return p.returncode, p.stdout + p.stderr, calls

    def test_a_region_not_named_is_handled_as_before(self):
        # Published with transit, no open feed left: the build fails (PACK_ALLOW_SHRINK would accept it).
        rc, out, calls = self.run_section(PACK_KEEP_TRANSIT="amsterdam")
        self.assertEqual(rc, 1, out)
        self.assertIn("but the published pack has transit: delhi-ncr is not packaged", out)
        self.assertIn("region delhi-ncr", calls)
        self.assertIn("--require-all-feeds", calls)
        rc, out, calls = self.run_section(PACK_ALLOW_SHRINK="delhi-ncr")
        self.assertEqual(rc, 0, out)
        self.assertIn("keep_transit=0 has_transit=0", out)
        # Feeds with service: a transit file is built.
        rc, out, calls = self.run_section(builder_rc=0)
        self.assertEqual(rc, 0, out)
        self.assertIn("keep_transit=0 has_transit=1", out)
        self.assertTrue(os.path.exists(os.path.join(self.packs, "delhi-ncr-transit.bin")))

    def test_a_named_region_keeps_its_published_transit_and_builds_none(self):
        # A transit file from an earlier local build is not packaged.
        for name in ("delhi-ncr-transit.bin", "delhi-ncr-transit.bin.gz", "delhi-ncr-transit.bin.xz"):
            open(os.path.join(self.packs, name), "w").close()
        for keep in ("delhi-ncr", "amsterdam delhi-ncr tokyo", " delhi-ncr "):
            with self.subTest(keep=keep):
                rc, out, calls = self.run_section(PACK_KEEP_TRANSIT=keep)
                self.assertEqual(rc, 0, out)
                self.assertIn("keep_transit=1 has_transit=0", out)
                self.assertIn("keeping the published delhi-ncr-transit.bin as it is (PACK_KEEP_TRANSIT); "
                              "no feed is downloaded", out)
                self.assertEqual(calls, "")  # the builder never ran: no feed downloaded
                self.assertEqual(os.listdir(self.packs), [])
        self.assertIn('optional+=(--keep-published transit --published "$PUBLISHED_MANIFEST")', self.entry_line)
        self.assertIn('if [[ "$keep_transit" == 1 ]]', self.entry_line)

    def test_a_named_region_needs_a_published_transit_file(self):
        rc, out, calls = self.run_section(region="nairobi", PACK_KEEP_TRANSIT="nairobi")
        self.assertEqual(rc, 1, out)
        self.assertIn("PACK_KEEP_TRANSIT names nairobi, but the published manifest", out)
        self.assertIn("has no transit file for it: there is none to keep", out)
        self.assertEqual(calls, "")
        for published in ("", os.path.join(self.d, "missing.json")):
            with self.subTest(published=published):
                rc, out, calls = self.run_section(PACK_KEEP_TRANSIT="delhi-ncr", PUBLISHED_MANIFEST=published)
                self.assertEqual(rc, 1, out)
                self.assertIn("there is no published manifest (PUBLISHED_MANIFEST)", out)
                self.assertEqual(calls, "")

    def test_a_named_region_cannot_also_leave_out_or_build_transit(self):
        for env in ({"TRANSIT": "0"}, {"TRANSIT_GTFS": self.d}):
            with self.subTest(env=env):
                rc, out, calls = self.run_section(PACK_KEEP_TRANSIT="delhi-ncr", **env)
                self.assertEqual(rc, 1, out)
                self.assertIn("it cannot go with TRANSIT=0 or TRANSIT_GTFS", out)
                self.assertEqual(calls, "")


if __name__ == "__main__":
    unittest.main()
