#!/usr/bin/env python3
"""Tests for border_gateways.py: where major roads cross a region's boundary, which way they may
be driven there, and how the rows reach the features index. Standard library only.

    python3 -I infra/scripts/test_border_gateways.py
"""
import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


G = load("border_gateways")
B = load("build_features_index")

# A square region, 10 x 10 degrees at the equator is too coarse for metres: use 1 x 1 degree.
SQUARE = G.bbox_boundary(10.0, 50.0, 11.0, 51.0)


def jload(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def way(coords, **tags):
    return {"type": "Feature", "properties": tags, "geometry": {"type": "LineString", "coordinates": coords}}


class BoundaryTests(unittest.TestCase):
    def test_square_contains_its_inside_only(self):
        self.assertTrue(SQUARE.contains(10.5, 50.5))
        self.assertFalse(SQUARE.contains(9.9, 50.5))
        self.assertFalse(SQUARE.contains(10.5, 51.1))

    def test_polygon_with_a_notch(self):
        # A "U": the notch between x 10.4 and 10.6 above y 50.5 is outside.
        ring = [(10, 50), (11, 50), (11, 51), (10.6, 51), (10.6, 50.5), (10.4, 50.5), (10.4, 51), (10, 51)]
        b = G.Boundary([ring])
        self.assertTrue(b.contains(10.2, 50.9))
        self.assertTrue(b.contains(10.5, 50.2))
        self.assertFalse(b.contains(10.5, 50.8))

    def test_poly_file_outer_rings_and_holes(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "r.poly")
            with open(path, "w") as f:
                f.write("name\n1\n 10 50\n 11 50\n 11 51\n 10 51\n 10 50\nEND\n!2\n 10.4 50.4\n 10.6 50.4\n 10.6 50.6\n 10.4 50.6\nEND\nEND\n")
            rings = G.read_poly(path)
            self.assertEqual(len(rings), 1)
            self.assertEqual(rings[0][0], (10.0, 50.0))
            self.assertTrue(G.Boundary(rings).contains(10.5, 50.5))  # holes are not cut out

    def test_a_boundary_needs_a_ring(self):
        with self.assertRaises(ValueError):
            G.Boundary([[(0, 0), (1, 1)]])


class CrossingTests(unittest.TestCase):
    def rows(self, *features):
        return G.gateway_rows(list(features), SQUARE)

    def test_a_road_leaving_east_crosses_on_the_boundary(self):
        rows = self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="primary", ref="NH 8"))
        self.assertEqual(len(rows), 1)
        kind, lon, lat, label, extra = rows[0]
        self.assertEqual(kind, "gateway")
        self.assertAlmostEqual(lon, 11.0, places=4)
        self.assertAlmostEqual(lat, 50.5, places=4)
        self.assertEqual(label, "NH 8")
        self.assertEqual(extra, "hw=primary;d=both;b=90")

    def test_bearing_is_always_out_of_the_region(self):
        # Drawn from outside to inside: the bearing still points out (west here).
        rows = self.rows(way([[9.8, 50.5], [10.2, 50.5]], highway="secondary"))
        self.assertEqual(rows[0][4], "hw=secondary;d=both;b=270")

    def test_one_way_direction_is_relative_to_the_region(self):
        leaving = self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="trunk", oneway="yes"))
        entering = self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="trunk", oneway="-1"))
        self.assertIn("d=out", leaving[0][4])
        self.assertIn("d=in", entering[0][4])
        # Drawn inward and one-way forward: into the region.
        inward = self.rows(way([[11.2, 50.5], [10.9, 50.5]], highway="trunk", oneway="yes"))
        self.assertIn("d=in", inward[0][4])

    def test_motorways_are_one_way_unless_tagged(self):
        out = self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="motorway"))
        self.assertIn("d=out", out[0][4])
        two = self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="motorway", oneway="no"))
        self.assertIn("d=both", two[0][4])

    def test_minor_roads_and_ways_inside_make_no_gateway(self):
        self.assertEqual(self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="residential")), [])
        self.assertEqual(self.rows(way([[10.2, 50.5], [10.8, 50.5]], highway="primary")), [])
        self.assertEqual(self.rows(way([[11.2, 50.5], [11.4, 50.5]], highway="primary")), [])
        self.assertEqual(self.rows({"type": "Feature", "properties": {"highway": "primary"}, "geometry": {"type": "Point", "coordinates": [10.5, 50.5]}}), [])

    def test_a_road_that_wiggles_across_crosses_each_time(self):
        rows = self.rows(way([[10.9, 50.2], [11.1, 50.2], [10.9, 50.4], [11.1, 50.6]], highway="primary", name="Ring"))
        self.assertEqual(len(rows), 3)
        self.assertEqual(sorted(round(r[2], 1) for r in rows), [50.2, 50.3, 50.5])

    def test_the_two_lanes_of_one_road_are_one_gateway_per_direction(self):
        out = way([[10.9, 50.5], [11.2, 50.5]], highway="primary", oneway="yes")
        back = way([[11.2, 50.5003], [10.9, 50.5003]], highway="primary", oneway="yes")
        also_out = way([[10.9, 50.5004], [11.2, 50.5004]], highway="primary", oneway="yes", name="Main St")
        rows = self.rows(out, back, also_out)
        self.assertEqual(sorted(r[4].split(";")[1] for r in rows), ["d=in", "d=out"])
        # The one with a name wins its cell.
        self.assertEqual([r[3] for r in rows if "d=out" in r[4]], ["Main St"])

    def test_best_roads_first_and_the_list_is_capped(self):
        ways = [
            way([[10.9, 50.1], [11.2, 50.1]], highway="tertiary"),
            way([[10.9, 50.3], [11.2, 50.3]], highway="motorway", oneway="no"),
            way([[10.9, 50.2], [11.2, 50.2]], highway="primary"),
        ]
        rows = self.rows(*ways)
        self.assertEqual([r[4].split(";")[0] for r in rows], ["hw=motorway", "hw=primary", "hw=tertiary"])
        old = G.MAX_GATEWAYS
        try:
            G.MAX_GATEWAYS = 2
            self.assertEqual([r[4].split(";")[0] for r in self.rows(*ways)], ["hw=motorway", "hw=primary"])
        finally:
            G.MAX_GATEWAYS = old

    def test_label_has_no_separators(self):
        rows = self.rows(way([[10.9, 50.5], [11.2, 50.5]], highway="primary", name="A;B=C"))
        self.assertEqual(rows[0][3], "A,B C")
        self.assertEqual(len(rows[0][4].split(";")), 3)


class PipelineTests(unittest.TestCase):
    def test_command_line_writes_rows_the_features_builder_adds(self):
        with tempfile.TemporaryDirectory() as d:
            ways = os.path.join(d, "ways.geojsonseq")
            with open(ways, "w") as f:
                f.write("\x1e" + json.dumps(way([[10.9, 50.5], [11.2, 50.5]], highway="primary", ref="NH 8")) + "\n")
            out = os.path.join(d, "gateways.json")
            p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "border_gateways.py"), ways, out, "--poly", "", "--bbox=10,50,11,51"],
                               capture_output=True, text=True)
            self.assertEqual(p.returncode, 0, p.stderr)
            rows = jload(out)["items"]
            self.assertEqual(len(rows), 1)
            # An empty features source plus the gateways file.
            src = os.path.join(d, "features.geojsonseq")
            open(src, "w").close()
            dst = os.path.join(d, "features.json")
            B.main(src, dst, None, out)
            index = jload(dst)
            self.assertIn("gateway", index["kinds"])
            self.assertEqual([r[0] for r in index["items"]], ["gateway"])
            self.assertEqual(index["items"][0][3], "NH 8")

    def test_an_unreadable_poly_falls_back_to_the_bbox(self):
        with tempfile.TemporaryDirectory() as d:
            ways = os.path.join(d, "ways.geojsonseq")
            with open(ways, "w") as f:
                f.write(json.dumps(way([[10.9, 50.5], [11.2, 50.5]], highway="primary")) + "\n")
            out = os.path.join(d, "g.json")
            G.main([ways, out, "--poly", os.path.join(d, "missing.poly"), "--bbox=10,50,11,51"])
            self.assertEqual(len(jload(out)["items"]), 1)

    def test_the_shell_step_runs_the_gateways_before_the_features_builder(self):
        with open(os.path.join(HERE, "build-search-index.sh"), encoding="utf-8") as f:
            text = f.read()
        self.assertIn("w/highway=motorway,trunk,primary,secondary,tertiary", text)
        self.assertLess(text.index("border_gateways.py"), text.rindex("build_features_index.py"))
        self.assertIn("--bbox=\"$BBOX\"", text)
        # Every class the builder reads is in the osmium filter.
        for c in G.CLASSES:
            self.assertIn(c, text)


if __name__ == "__main__":
    unittest.main()
