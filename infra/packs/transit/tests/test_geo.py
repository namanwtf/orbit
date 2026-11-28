import random
import unittest

from orbit_transit.geo import PointGrid, haversine_m


class GeoTest(unittest.TestCase):
    def test_haversine(self):
        # one degree of latitude ~ 111.2 km on the mean-radius sphere
        self.assertAlmostEqual(haversine_m(0, 0, 1, 0), 111_195, delta=5)
        self.assertAlmostEqual(haversine_m(52.37, 4.89, 52.37, 4.89), 0.0)

    def test_grid_matches_brute_force_at_many_latitudes(self):
        rng = random.Random(7)
        for lat0, lon0 in [(-1.28, 36.8), (52.37, 4.9), (69.65, 18.96), (-33.9, 151.2), (35.68, 139.76)]:
            pts = [(lat0 + rng.uniform(-0.02, 0.02), lon0 + rng.uniform(-0.03, 0.03)) for _ in range(400)]
            grid = PointGrid(pts, 300)
            for q in pts[:60]:
                got = sorted(i for i, _ in grid.within(q[0], q[1], 300))
                want = sorted(i for i, p in enumerate(pts) if haversine_m(q[0], q[1], p[0], p[1]) <= 300)
                self.assertEqual(got, want, f"near {lat0},{lon0}")


if __name__ == "__main__":
    unittest.main()
