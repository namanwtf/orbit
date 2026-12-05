#!/usr/bin/env python3
"""Tests for terrain.py: the parts that need no GDAL (tile maths, Terrarium, GLO-30 names, the
archive writer with a synthetic cone as the DEM) and the optional pack parts in packs_manifest.py."""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import terrain  # noqa: E402

try:
    import numpy as np
    from PIL import Image
    import pmtiles  # noqa: F401
    HAVE_STACK = True
except ImportError:
    HAVE_STACK = False

DELHI = (76.84, 28.40, 77.35, 28.88)


class TileMathTest(unittest.TestCase):
    def test_world_tile_at_zoom_0(self):
        self.assertEqual(terrain.tile_range((-180, -80, 180, 80), 0), (0, 0, 0, 0))

    def test_known_tile(self):
        # Amsterdam centre is in z10 tile 525/336.
        self.assertEqual(terrain.lon_to_x(4.9, 10), 525)
        self.assertEqual(terrain.lat_to_y(52.37, 10), 336)

    def test_range_is_inclusive_and_ordered(self):
        x0, y0, x1, y1 = terrain.tile_range(DELHI, 10)
        self.assertLessEqual(x0, x1)
        self.assertLessEqual(y0, y1)
        self.assertEqual(terrain.count_tiles(DELHI, 10, 10), (x1 - x0 + 1) * (y1 - y0 + 1))

    def test_poles_and_dateline_are_clamped(self):
        self.assertEqual(terrain.lat_to_y(90, 5), 0)
        self.assertEqual(terrain.lat_to_y(-90, 5), 31)
        self.assertEqual(terrain.lon_to_x(180, 5), 31)

    def test_bounds_roundtrip(self):
        w, s, e, n = terrain.tile_bounds_lonlat(10, 525, 336)
        self.assertTrue(w < 4.9 < e and s < 52.37 < n)
        minx, miny, maxx, maxy = terrain.tile_bounds_3857(0, 0, 0)
        self.assertAlmostEqual(maxx, 20037508.34, 1)
        self.assertAlmostEqual(miny, -20037508.34, 1)

    def test_estimate_is_a_range(self):
        lo, hi = terrain.estimate_bytes(DELHI, 0, 12)
        self.assertTrue(0 < lo < hi)
        # A region the size of Delhi NCR stays near the "+40 MB" the app shows.
        self.assertLess(hi, 80_000_000)


class TerrariumTest(unittest.TestCase):
    def test_sea_level_and_known_value(self):
        self.assertEqual(terrain.terrarium_encode(0), (128, 0, 0))
        self.assertEqual(terrain.terrarium_encode(-32768), (0, 0, 0))

    def test_roundtrip_within_a_256th_of_a_metre(self):
        for h in (-430.5, -1.25, 0, 0.004, 216.37, 2240.0, 8848.86):
            self.assertAlmostEqual(terrain.terrarium_decode(*terrain.terrarium_encode(h)), h, delta=1 / 256 + 1e-9)

    def test_out_of_range_is_clamped(self):
        self.assertEqual(terrain.terrarium_encode(-99999), (0, 0, 0))
        r, g, b = terrain.terrarium_encode(99999)
        self.assertEqual((r, g), (255, 255))


class Glo30Test(unittest.TestCase):
    def test_names(self):
        self.assertEqual(terrain.glo30_name(28, 76), "Copernicus_DSM_COG_10_N28_00_E076_00_DEM")
        self.assertEqual(terrain.glo30_name(-34, -59), "Copernicus_DSM_COG_10_S34_00_W059_00_DEM")
        self.assertEqual(terrain.glo30_name(0, 0), "Copernicus_DSM_COG_10_N00_00_E000_00_DEM")

    def test_files_cover_the_box(self):
        names = terrain.glo30_names(DELHI)
        # 28..29 N and 76..78 E: two columns, one row.
        self.assertEqual(len(names), 2)
        self.assertIn("Copernicus_DSM_COG_10_N28_00_E076_00_DEM", names)
        self.assertIn("Copernicus_DSM_COG_10_N28_00_E077_00_DEM", names)

    def test_exact_degree_edges_do_not_add_a_file(self):
        self.assertEqual(len(terrain.glo30_names((4.0, 52.0, 5.0, 53.0))), 1)

    def test_url(self):
        stem = terrain.glo30_name(28, 76)
        self.assertEqual(terrain.glo30_url(stem), f"https://copernicus-dem-30m.s3.amazonaws.com/{stem}/{stem}.tif")


class CommandsTest(unittest.TestCase):
    def test_contour_commands(self):
        self.assertEqual(terrain.contour_command("d.tif", "o.geojsons", 20),
                         ["gdal_contour", "-a", "ele", "-i", "20", "-f", "GeoJSONSeq", "d.tif", "o.geojsons"])
        args = terrain.tippecanoe_args("o.pmtiles", "in.geojsons")
        self.assertIn("contour", args)
        self.assertEqual(args[args.index("-Z") + 1], "11")
        self.assertEqual(args[args.index("-z") + 1], "14")
        self.assertIn(terrain.ATTRIBUTION, args)


@unittest.skipUnless(HAVE_STACK, "numpy, Pillow and pmtiles are not installed")
class ArchiveTest(unittest.TestCase):
    def cone(self, z, x, y):
        """A synthetic mountain: 1000 m at the box centre, falling with distance, sea level outside."""
        w, s, e, n = terrain.tile_bounds_lonlat(z, x, y)
        lons = np.linspace(w, e, terrain.TILE_SIZE)
        lats = np.linspace(n, s, terrain.TILE_SIZE)
        lon, lat = np.meshgrid(lons, lats)
        d = np.hypot(lon - 5.0, lat - 52.0)
        return np.clip(1000.0 - d * 4000.0, 0.0, None).astype(np.float32)

    def test_writes_a_readable_terrarium_archive(self):
        from pmtiles.reader import Reader, MmapSource
        from pmtiles.tile import zxy_to_tileid  # noqa: F401
        bbox = (4.9, 51.9, 5.1, 52.1)
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "t.pmtiles")
            n = terrain.write_terrain_archive(out, bbox, 6, 8, self.cone)
            self.assertEqual(n, terrain.count_tiles(bbox, 6, 8))
            with open(out, "rb") as f:
                head = f.read(8)
                self.assertEqual(head[:7], b"PMTiles")
                self.assertEqual(head[7], 3)
                f.seek(0)
                reader = Reader(MmapSource(f))
                header = reader.header()
                self.assertEqual(header["min_zoom"], 6)
                self.assertEqual(header["max_zoom"], 8)
                meta = reader.metadata()
                self.assertEqual(meta["attribution"], terrain.ATTRIBUTION)
                self.assertEqual(meta["encoding"], "terrarium")
                x, y = terrain.lon_to_x(5.0, 8), terrain.lat_to_y(52.0, 8)
                png = reader.get(8, x, y)
            import io
            px = np.asarray(Image.open(io.BytesIO(png)).convert("RGB"))
            heights = px[..., 0] * 256.0 + px[..., 1] + px[..., 2] / 256.0 - 32768.0
            self.assertGreater(heights.max(), 800)
            self.assertGreaterEqual(heights.min(), 0)

    def test_tiles_without_data_are_left_out(self):
        bbox = (4.9, 51.9, 5.1, 52.1)
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaises(RuntimeError):
                terrain.write_terrain_archive(os.path.join(d, "t.pmtiles"), bbox, 6, 6, lambda z, x, y: None)


class OptionalPackPartsTest(unittest.TestCase):
    def test_manifest_knows_terrain_and_contours(self):
        import packs_manifest as pm
        self.assertEqual(pm.OPTIONAL_FILES["terrain"], "{id}-terrain.pmtiles")
        self.assertEqual(pm.OPTIONAL_FILES["contours"], "{id}-contours.pmtiles")
        # They are not part of the default download the apps show.
        self.assertNotIn("terrain", pm.FILES)
        self.assertNotIn("contours", pm.FILES)


if __name__ == "__main__":
    unittest.main()
