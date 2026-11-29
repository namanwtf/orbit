#!/usr/bin/env python3
"""Tests for build_features_index.py: service-area amenities in "extra", toll
booth names, and that the rows old apps read keep their shape. Standard
library only; the small OSM fixture is fixtures/services.osm (made-up data).

When osmium-tool is installed, the fixture also goes through the real
`osmium tags-filter` expressions of build-search-index.sh and `osmium export`,
so a tag the builder needs but the filter drops fails here.

    python3 -I infra/scripts/test_build_features_index.py
"""
import importlib.util
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "build_features_index.py")
SHELL = os.path.join(HERE, "build-search-index.sh")
FIXTURE = os.path.join(HERE, "fixtures", "services.osm")


def load_builder():
    spec = importlib.util.spec_from_file_location("build_features_index", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


B = load_builder()


def osm_to_geojsonseq(path):
    """A tiny stand-in for `osmium export`: tagged nodes as points, closed tagged ways as
    polygons, open ones as lines (enough for the fixture)."""
    root = ET.parse(path).getroot()
    nodes, out = {}, []
    for n in root.iter("node"):
        nodes[n.get("id")] = [float(n.get("lon")), float(n.get("lat"))]
        tags = {t.get("k"): t.get("v") for t in n.iter("tag")}
        if tags:
            out.append({"type": "Feature", "geometry": {"type": "Point", "coordinates": nodes[n.get("id")]}, "properties": tags})
    for w in root.iter("way"):
        tags = {t.get("k"): t.get("v") for t in w.iter("tag")}
        coords = [nodes[nd.get("ref")] for nd in w.iter("nd")]
        if coords[0] == coords[-1] and len(coords) >= 4:
            geom = {"type": "Polygon", "coordinates": [coords]}
        else:
            geom = {"type": "LineString", "coordinates": coords}
        out.append({"type": "Feature", "geometry": geom, "properties": tags})
    return out


def build(features, tmp):
    src = os.path.join(tmp, "in.geojsonseq")
    with open(src, "w", encoding="utf-8") as f:
        for feat in features:
            f.write("\x1e" + json.dumps(feat, ensure_ascii=False) + "\n")
    dst = os.path.join(tmp, "out.json")
    p = subprocess.run([sys.executable, "-I", SCRIPT, src, dst], capture_output=True, text=True)
    if p.returncode != 0:
        raise AssertionError(p.stderr)
    with open(dst, encoding="utf-8") as f:
        return f.read()


def by_label(items):
    return {r[3]: r for r in items}


class FixtureChecks:
    """Assertions on the index built from fixtures/services.osm (by either export)."""

    def test_rows_keep_their_shape(self):
        # apps/android RoadFeatures.parse and apps/web roadFeatures.ts read [kind, lon, lat, label, extra]
        self.assertEqual(self.index["v"], 1)
        for r in self.items:
            self.assertEqual(len(r), 5, r)
            self.assertIsInstance(r[0], str)
            self.assertIsInstance(r[3], str)
            self.assertIsInstance(r[4], str)  # extra stays a string for old readers

    def test_service_area_amenities_from_objects_inside(self):
        r = by_label(self.items)["Helong Service Area"]
        self.assertEqual(r[0], "services")
        self.assertEqual(r[4], "a=pfctrs;fuel=Sinopec;ev=State Grid")

    def test_node_service_area_takes_what_is_close(self):
        r = by_label(self.items)["Qiaotou Services"]
        # its own fuel=yes and the toilets 80 m away; not the café 400 m away (r) nor the private car park (p)
        self.assertEqual(r[4], "a=ft")

    def test_rest_area_with_only_its_own_tags(self):
        rest = [r for r in self.items if r[0] == "rest_area"]
        self.assertEqual(len(rest), 1)
        self.assertEqual(rest[0][4], "a=t")

    def test_toll_booths_keep_kind_and_name(self):
        tolls = [r for r in self.items if r[0] == "toll"]
        self.assertEqual(sorted(r[3] for r in tolls), ["", "Shatian Toll Station"])
        self.assertTrue(all(r[4] == "" for r in tolls))

    def test_amenities_alone_make_no_rows(self):
        kinds = sorted(r[0] for r in self.items)
        self.assertEqual(kinds, ["charging", "fuel", "fuel", "parking", "rest_area", "services", "services", "toll", "toll"])
        shell = [r for r in self.items if r[0] == "fuel" and r[4] == "Shell"]
        self.assertEqual(len(shell), 1)


class PythonExportTest(FixtureChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            cls.raw = build(osm_to_geojsonseq(FIXTURE), tmp)
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


def filter_expressions():
    """The tags-filter expressions of the road-features step in build-search-index.sh."""
    with open(SHELL, encoding="utf-8") as f:
        src = f.read()
    m = re.search(r'osmium tags-filter[^\n]*features\.osm\.pbf"[^\n]*\\\n((?:[^\n]*\\\n)*[^\n]*)\n', src)
    if not m:
        raise AssertionError("road-features tags-filter not found in build-search-index.sh")
    return shlex.split(m.group(1).replace("\\\n", " "))


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class OsmiumExportTest(FixtureChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            pbf = os.path.join(tmp, "features.osm.pbf")
            seq = os.path.join(tmp, "features.geojsonseq")
            subprocess.run(["osmium", "tags-filter", "--overwrite", "-o", pbf, FIXTURE, *filter_expressions()], check=True, capture_output=True)
            subprocess.run(["osmium", "export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf], check=True, capture_output=True)
            dst = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, dst], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(dst, encoding="utf-8") as f:
                cls.raw = f.read()
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]

    def test_filter_keeps_the_amenity_tags(self):
        exprs = " ".join(filter_expressions())
        for tag in ("toilets", "restaurant", "fast_food", "cafe", "food_court", "nwr/shop", "hotel", "rest_area"):
            self.assertIn(tag, exprs)


class EncodingTest(unittest.TestCase):
    def test_letters_in_fixed_order_and_empty_when_unknown(self):
        self.assertEqual(B.encode_extra({"h", "p", "t"}, [], []), "a=pth")
        self.assertEqual(B.encode_extra(set(), [], []), "")

    def test_brands_most_common_first_at_most_two(self):
        self.assertEqual(B.encode_extra({"f"}, ["Shell", "BP", "Shell", "Esso"], []), "a=f;fuel=Shell / BP")
        self.assertEqual(B.encode_extra({"c"}, [], ["", "Tesla"]), "a=c;ev=Tesla")

    def test_values_never_carry_separators(self):
        self.assertEqual(B.clean("A;B=C|D  E\n"), "A B C D E")
        self.assertEqual(len(B.clean("x" * 100)), 40)
        extra = B.encode_extra({"f"}, ["Fuel;Co=1"], [])
        self.assertEqual(extra.split(";"), ["a=f", "fuel=Fuel Co 1"])

    def test_own_tags(self):
        self.assertEqual(B.own_amenities({"highway": "services", "toilets": "yes", "fuel": "no", "shop": "yes"}), {"t", "s"})
        self.assertEqual(B.own_amenities({"highway": "rest_area"}), set())

    def test_amenity_of(self):
        self.assertEqual(B.amenity_of({"amenity": "fuel", "operator": "PetroChina"}), ({"f"}, "PetroChina", ""))
        self.assertEqual(B.amenity_of({"amenity": "fast_food"})[0], {"r"})
        self.assertEqual(B.amenity_of({"shop": "convenience"})[0], {"s"})
        self.assertEqual(B.amenity_of({"tourism": "motel"})[0], {"h"})
        self.assertEqual(B.amenity_of({"amenity": "parking", "access": "private"})[0], set())
        # a service area inside another (node and way) does not count as an amenity
        self.assertEqual(B.amenity_of({"highway": "services", "toilets": "yes"})[0], set())


class SizeTest(unittest.TestCase):
    def test_extra_stays_short(self):
        # letters (at most 7), two fuel and two charging names of at most 40 characters each
        longest = B.encode_extra(set(B.AMENITY_ORDER), ["F" * 50, "G" * 50], ["E" * 50, "H" * 50])
        self.assertLessEqual(len(longest), 2 + 7 + 1 + 5 + 83 + 1 + 3 + 83)
        self.assertEqual(longest.split(";")[0], "a=pfctrsh")


if __name__ == "__main__":
    unittest.main()
