#!/usr/bin/env python3
"""Tests for satellite.py: the parts that need no GDAL and no network (size budgeting, the STAC
query, season windows, scene selection, the SCL cloud mask, true-colour correction, least-cloud
compositing, and the archive writer with a synthetic gradient as the imagery) and the optional
pack part in packs_manifest.py. The heavy scene download and per-tile warp are NOT tested here;
they need real Sentinel-2 data (see the module doc and infra/README.md)."""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import satellite  # noqa: E402

try:
    import numpy as np
    from PIL import Image
    import pmtiles  # noqa: F401
    HAVE_STACK = True
except ImportError:
    HAVE_STACK = False

DELHI = (76.84, 28.40, 77.35, 28.88)


class BudgetTest(unittest.TestCase):
    def test_estimate_is_a_range(self):
        lo, hi = satellite.estimate_bytes(DELHI, 0, 13)
        self.assertTrue(0 < lo < hi)

    def test_budget_grows_with_zoom(self):
        _lo_lo, hi_lo = satellite.estimate_bytes(DELHI, 0, 10)
        _lo_hi, hi_hi = satellite.estimate_bytes(DELHI, 0, 13)
        self.assertLess(hi_lo, hi_hi)

    def test_within_budget(self):
        # A small box at low zoom fits any sane budget; a big box at high zoom does not.
        self.assertTrue(satellite.within_budget((4.9, 52.3, 5.0, 52.4), 0, 10, 200))
        self.assertFalse(satellite.within_budget((-10, 35, 30, 60), 0, 13, 50))

    def test_budget_of_zero_or_none_never_warns(self):
        self.assertTrue(satellite.within_budget((-10, 35, 30, 60), 0, 14, 0))
        self.assertTrue(satellite.within_budget((-10, 35, 30, 60), 0, 14, None))


class StacQueryTest(unittest.TestCase):
    def test_body_shape(self):
        body = satellite.build_stac_search(DELHI, "2024-06-01T00:00:00Z/2024-09-30T23:59:59Z", 20)
        self.assertEqual(body["collections"], ["sentinel-2-l2a"])
        self.assertEqual(body["bbox"], list(DELHI))
        self.assertEqual(body["query"]["eo:cloud_cover"]["lte"], 20)
        self.assertEqual(body["sortby"][0]["direction"], "asc")

    def test_season_range(self):
        self.assertEqual(satellite.season_range("06-09", 2024),
                         "2024-06-01T00:00:00Z/2024-09-30T23:59:59Z")
        # February's last day in a non-leap year.
        self.assertTrue(satellite.season_range("02-02", 2023).endswith("2023-02-28T23:59:59Z"))

    def test_season_window_wraps_the_new_year(self):
        r = satellite.season_range("12-02", 2024)
        self.assertTrue(r.startswith("2024-12-01"))
        self.assertIn("2025-02-28", r)  # 2025 is not a leap year

    def test_bad_season(self):
        with self.assertRaises(ValueError):
            satellite.season_range("13-02", 2024)


def scene(id_, cloud, assets=("red", "green", "blue", "scl")):
    return {"id": id_, "properties": {"eo:cloud_cover": cloud, "datetime": "2024-07-01T00:00:00Z"},
            "assets": {k: {"href": f"https://example.invalid/{id_}/{k}.tif"} for k in assets}}


class SceneSelectionTest(unittest.TestCase):
    def test_cloud_cover_default(self):
        self.assertEqual(satellite.cloud_cover({"properties": {}}), 100.0)
        self.assertEqual(satellite.cloud_cover(scene("a", 12.5)), 12.5)

    def test_selects_least_cloud_and_respects_limit(self):
        items = [scene("a", 40), scene("b", 5), scene("c", 18), scene("d", 90)]
        picked = satellite.select_scenes(items, max_cloud=20, limit=2)
        self.assertEqual([p["id"] for p in picked], ["b", "c"])

    def test_ties_break_by_id_for_idempotence(self):
        items = [scene("z", 10), scene("a", 10), scene("m", 10)]
        self.assertEqual([p["id"] for p in satellite.select_scenes(items, 20, 3)], ["a", "m", "z"])

    def test_drops_everything_over_threshold(self):
        self.assertEqual(satellite.select_scenes([scene("a", 50), scene("b", 80)], max_cloud=20), [])

    def test_asset_urls(self):
        urls = satellite.scene_asset_urls(scene("a", 5))
        self.assertEqual(set(urls), {"red", "green", "blue", "scl"})
        self.assertTrue(urls["red"].endswith("/a/red.tif"))
        # A scene missing the SCL band simply omits it.
        self.assertNotIn("scl", satellite.scene_asset_urls(scene("b", 5, assets=("red", "green", "blue"))))


class ReflectanceTest(unittest.TestCase):
    def test_to_reflectance(self):
        # Baseline 04.00: DN 2000 → (2000-1000)/10000 = 0.1 reflectance.
        self.assertAlmostEqual(satellite.to_reflectance(2000), 0.1)
        self.assertAlmostEqual(satellite.to_reflectance(1000), 0.0)

    def test_true_colour_scalar(self):
        self.assertEqual(satellite.true_colour_8bit(0.0), 0)
        self.assertEqual(satellite.true_colour_8bit(-0.5), 0)  # negative clamps to black
        self.assertEqual(satellite.true_colour_8bit(1.0), 255)  # above max clamps to white
        mid = satellite.true_colour_8bit(satellite.DEFAULT_MAX_REFLECTANCE)
        self.assertEqual(mid, 255)
        # The gamma lift brightens mid-tones: 0.15 reflectance (half of max) is well above 128.
        self.assertGreater(satellite.true_colour_8bit(0.15), 128)


@unittest.skipUnless(HAVE_STACK, "numpy is not installed")
class MaskAndCompositeTest(unittest.TestCase):
    def test_scl_mask(self):
        scl = np.array([[4, 5, 6], [8, 9, 3], [0, 1, 10]])  # row 0 valid, rows 1-2 all masked
        mask = satellite.scl_valid_mask(scl)
        self.assertTrue(mask[0].all())
        self.assertFalse(mask[1:].any())

    def test_true_colour_array(self):
        refl = np.array([0.0, satellite.DEFAULT_MAX_REFLECTANCE, 1.0], dtype=np.float32)
        out = satellite.true_colour_8bit(refl)
        self.assertEqual(out.dtype, np.uint8)
        self.assertEqual(list(out), [0, 255, 255])

    def test_composite_takes_first_valid(self):
        red = np.full((2, 2, 3), [255, 0, 0], dtype=np.uint8)
        green = np.full((2, 2, 3), [0, 255, 0], dtype=np.uint8)
        # Scene 1 (least cloud) valid only top-left; scene 2 valid everywhere.
        v1 = np.array([[True, False], [False, False]])
        v2 = np.ones((2, 2), dtype=bool)
        out, covered = satellite.composite_least_cloud([(red, v1), (green, v2)])
        self.assertTrue(covered.all())
        self.assertEqual(list(out[0, 0]), [255, 0, 0])  # from scene 1
        self.assertEqual(list(out[1, 1]), [0, 255, 0])  # filled from scene 2

    def test_composite_marks_uncovered_pixels(self):
        rgb = np.zeros((2, 2, 3), dtype=np.uint8)
        valid = np.array([[True, False], [False, False]])
        _out, covered = satellite.composite_least_cloud([(rgb, valid)])
        self.assertTrue(covered[0, 0])
        self.assertFalse(covered[1, 1])

    def test_empty_layers_raise(self):
        with self.assertRaises(ValueError):
            satellite.composite_least_cloud([])


@unittest.skipUnless(HAVE_STACK, "numpy, Pillow and pmtiles are not installed")
class ArchiveTest(unittest.TestCase):
    def gradient(self, z, x, y):
        """A synthetic RGB tile: a smooth blue→green gradient, so every tile has imagery."""
        ramp = np.linspace(0, 255, satellite.TILE_SIZE, dtype=np.uint8)
        r = np.zeros((satellite.TILE_SIZE, satellite.TILE_SIZE), dtype=np.uint8)
        g = np.tile(ramp, (satellite.TILE_SIZE, 1))
        b = np.tile(ramp[::-1], (satellite.TILE_SIZE, 1))
        return np.stack([r, g, b], axis=-1)

    def test_writes_a_readable_jpeg_archive(self):
        from pmtiles.reader import Reader, MmapSource
        from pmtiles.tile import TileType
        bbox = (4.9, 51.9, 5.1, 52.1)
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "s.pmtiles")
            n = satellite.write_satellite_archive(out, bbox, 6, 8, self.gradient, fmt="jpeg")
            self.assertEqual(n, satellite.terrain.count_tiles(bbox, 6, 8))
            with open(out, "rb") as f:
                head = f.read(8)
                self.assertEqual(head[:7], b"PMTiles")
                self.assertEqual(head[7], 3)
                f.seek(0)
                reader = Reader(MmapSource(f))
                header = reader.header()
                self.assertEqual(header["min_zoom"], 6)
                self.assertEqual(header["max_zoom"], 8)
                self.assertEqual(header["tile_type"], TileType.JPEG)
                meta = reader.metadata()
                self.assertEqual(meta["attribution"], satellite.ATTRIBUTION)
                self.assertEqual(meta["format"], "jpeg")
                x, y = satellite.terrain.lon_to_x(5.0, 8), satellite.terrain.lat_to_y(52.0, 8)
                jpg = reader.get(8, x, y)
            import io
            px = np.asarray(Image.open(io.BytesIO(jpg)).convert("RGB"))
            self.assertEqual(px.shape, (satellite.TILE_SIZE, satellite.TILE_SIZE, 3))

    def test_webp_archive(self):
        from pmtiles.reader import Reader, MmapSource
        from pmtiles.tile import TileType
        bbox = (4.9, 51.9, 5.1, 52.1)
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "s.pmtiles")
            satellite.write_satellite_archive(out, bbox, 6, 7, self.gradient, fmt="webp")
            with open(out, "rb") as f:
                reader = Reader(MmapSource(f))
                self.assertEqual(reader.header()["tile_type"], TileType.WEBP)
                self.assertEqual(reader.metadata()["format"], "webp")

    def test_tiles_without_imagery_are_left_out(self):
        bbox = (4.9, 51.9, 5.1, 52.1)
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaises(RuntimeError):
                satellite.write_satellite_archive(os.path.join(d, "s.pmtiles"), bbox, 6, 6,
                                                  lambda z, x, y: None)

    def test_bad_format_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaises(ValueError):
                satellite.write_satellite_archive(os.path.join(d, "s.pmtiles"), (4.9, 51.9, 5.1, 52.1),
                                                  6, 6, self.gradient, fmt="gif")


class OptionalPackPartTest(unittest.TestCase):
    def test_manifest_knows_satellite(self):
        import packs_manifest as pm
        self.assertEqual(pm.OPTIONAL_FILES["satellite"], "{id}-satellite.pmtiles")
        self.assertIn("satellite", pm.XZ_KINDS)
        # Not part of the default download the apps show.
        self.assertNotIn("satellite", pm.FILES)
        self.assertNotIn("satellite", pm.DEFAULT_OPTIONAL)


if __name__ == "__main__":
    unittest.main()
