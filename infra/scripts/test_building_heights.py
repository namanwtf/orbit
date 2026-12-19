#!/usr/bin/env python3
"""Tests for building_heights.py (plausible heights where the data gives none):
the type/class mapping, the area ranges and clamps, deterministic variation
that is stable across runs, the metre conversion and its bounds, and the
footprint-area helper. Pure standard library, no network.

    python3 -I infra/scripts/test_building_heights.py
"""
import importlib.util
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


bh = load("building_heights", os.path.join(HERE, "building_heights.py"))


class NormalizeKindTest(unittest.TestCase):
    def test_class_wins_over_subtype(self):
        self.assertEqual(bh.normalize_kind("residential", "apartments"), "apartments")
        self.assertEqual(bh.normalize_kind("commercial", "warehouse"), "warehouse")

    def test_subtype_is_the_fallback(self):
        self.assertEqual(bh.normalize_kind("residential", None), "residential")
        self.assertEqual(bh.normalize_kind("medical", "unmapped_class"), "medical")
        self.assertEqual(bh.normalize_kind("education", ""), "education")

    def test_canonical_class_names_pass_through(self):
        self.assertEqual(bh.normalize_kind(None, "office"), "office")
        self.assertEqual(bh.normalize_kind(None, "industrial"), "industrial")

    def test_case_and_whitespace_insensitive(self):
        self.assertEqual(bh.normalize_kind(None, "  Apartments "), "apartments")
        self.assertEqual(bh.normalize_kind("RESIDENTIAL", None), "residential")

    def test_unknown_is_none(self):
        self.assertIsNone(bh.normalize_kind(None, None))
        self.assertIsNone(bh.normalize_kind("nonsense", "also_nonsense"))
        self.assertIsNone(bh.normalize_kind(123, 4.5), "non-strings ignored")

    def test_every_table_target_is_a_known_type(self):
        for table in (bh._CLASS, bh._SUBTYPE):
            for target in table.values():
                self.assertIn(target, bh.TYPE_FLOORS, target)


class FloorRangeTest(unittest.TestCase):
    def test_type_ranges(self):
        self.assertEqual(bh.floor_range("house", 120), (1, 2))
        self.assertEqual(bh.floor_range("apartments", 400), (3, 8))
        self.assertEqual(bh.floor_range("warehouse", 3000), (1, 1))

    def test_tiny_footprint_caps_any_type(self):
        lo, hi = bh.floor_range("apartments", 20)  # 20 m²: not a tower whatever the label
        self.assertEqual(hi, 1)
        self.assertLessEqual(lo, hi)
        self.assertEqual(bh.floor_range("office", 40)[1], 2)
        self.assertEqual(bh.floor_range("office", 70)[1], 4)

    def test_typeless_is_area_driven(self):
        self.assertEqual(bh.floor_range(None, 30), (1, 2))
        self.assertEqual(bh.floor_range(None, 200), (1, 3))
        self.assertEqual(bh.floor_range(None, 800), (2, 4))
        self.assertEqual(bh.floor_range(None, 5000), (1, 2), "a big footprint with no type is low-rise")
        self.assertEqual(bh.floor_range(None, None), (1, 3), "no area either")

    def test_bounds_always_sane(self):
        for kind in list(bh.TYPE_FLOORS) + [None]:
            for area in (None, 0, 1, 50, 500, 1e6):
                lo, hi = bh.floor_range(kind, area)
                self.assertGreaterEqual(lo, bh.MIN_FLOORS)
                self.assertLessEqual(hi, bh.MAX_EST_FLOORS)
                self.assertLessEqual(lo, hi)


class EstimateTest(unittest.TestCase):
    def test_within_range(self):
        for key in range(200):
            f = bh.estimate_floors("apartments", 400, key)
            self.assertGreaterEqual(f, 3)
            self.assertLessEqual(f, 8)

    def test_deterministic(self):
        a = bh.estimate_height_m("apartments", 400, bh.variation_key(7731234, 2862345))
        b = bh.estimate_height_m("apartments", 400, bh.variation_key(7731234, 2862345))
        self.assertEqual(a, b)

    def test_variation_spreads(self):
        seen = {bh.estimate_floors("apartments", 400, k) for k in range(500)}
        self.assertGreater(len(seen), 1, "neighbours should not all be identical")
        self.assertEqual(seen, {3, 4, 5, 6, 7, 8}, "the whole range is reachable")

    def test_single_value_range_has_no_variation(self):
        self.assertEqual({bh.estimate_floors("warehouse", 3000, k) for k in range(50)}, {1})

    def test_height_is_floors_times_floor_m(self):
        key = 0  # the low end of the range
        self.assertEqual(bh.estimate_height_m("apartments", 400, key), 3 * int(bh.FLOOR_M))
        self.assertEqual(bh.estimate_height_m("house", 120, key), 1 * int(bh.FLOOR_M))

    def test_never_below_one_storey_or_above_cap(self):
        for kind in list(bh.TYPE_FLOORS) + [None]:
            for area in (0, 10, 100, 1000, 1e7):
                for key in (0, 1, 7, 99999):
                    h = bh.estimate_height_m(kind, area, key)
                    self.assertGreaterEqual(h, int(bh.FLOOR_M))
                    self.assertLessEqual(h, bh.MAX_EST_HEIGHT_M)


class VariationKeyTest(unittest.TestCase):
    def test_stable_across_runs(self):
        # a fixed expectation guards against a change that would reshuffle every
        # estimate (and so every pack) silently
        self.assertEqual(bh.variation_key(7731234, 2862345), 12175675461293454716)

    def test_rounds_so_jitter_does_not_change_it(self):
        self.assertEqual(bh.variation_key(100.1, 200.4), bh.variation_key(100.0, 200.0))
        self.assertNotEqual(bh.variation_key(100, 200), bh.variation_key(101, 200))

    def test_non_negative(self):
        for parts in [(0, 0), (-5, -9), (1e9, -1e9)]:
            self.assertGreaterEqual(bh.variation_key(*parts), 0)


class PolygonAreaTest(unittest.TestCase):
    def test_square_metres(self):
        # ~0.001° of longitude at the equator is ~111.32 m; a 0.001°×0.001° box
        lat = 0.0
        ring = [(0.0, lat), (0.001, lat), (0.001, lat + 0.001), (0.0, lat + 0.001)]
        a = bh.polygon_area_m2(ring)
        self.assertAlmostEqual(a, 111.32 * 111.32, delta=5.0)

    def test_degenerate(self):
        self.assertEqual(bh.polygon_area_m2([(0, 0), (1, 1)]), 0.0)
        self.assertEqual(bh.polygon_area_m2([]), 0.0)


if __name__ == "__main__":
    unittest.main()
