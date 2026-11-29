#!/usr/bin/env python3
"""Tests for build_features_index.py: service-area amenities in "extra", toll
booth names, traffic signals, average-speed check zones, and that the rows old
apps read keep their shape. Standard library only; the small OSM fixtures are
fixtures/services.osm and fixtures/enforcement.osm (made-up data).

When osmium-tool is installed, the fixtures also go through the real
`osmium tags-filter` expressions of build-search-index.sh and `osmium export`
(`osmium cat -f osm` for the enforcement relations), so a tag the builder
needs but the filter drops fails here.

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
ENFORCEMENT = os.path.join(HERE, "fixtures", "enforcement.osm")
LANES = os.path.join(HERE, "fixtures", "lanes.osm")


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


def build(features, tmp, enforcement=None):
    src = os.path.join(tmp, "in.geojsonseq")
    with open(src, "w", encoding="utf-8") as f:
        for feat in features:
            f.write("\x1e" + json.dumps(feat, ensure_ascii=False) + "\n")
    dst = os.path.join(tmp, "out.json")
    p = subprocess.run([sys.executable, "-I", SCRIPT, src, dst, *([enforcement] if enforcement else [])], capture_output=True, text=True)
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


def filter_expressions(output="features"):
    """The tags-filter expressions of the step writing /data/tmp/<output>.osm.pbf in build-search-index.sh."""
    with open(SHELL, encoding="utf-8") as f:
        src = f.read()
    m = re.search(r'osmium tags-filter[^\n]*/' + re.escape(output) + r'\.osm\.pbf"[^\n]*\\\n((?:[^\n]*\\\n)*[^\n]*)\n', src)
    if not m:
        raise AssertionError(f"{output} tags-filter not found in build-search-index.sh")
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


class EnforcementChecks:
    """Assertions on the index built from fixtures/enforcement.osm (signals and average-speed zones)."""

    def rows(self, kind):
        return [r for r in self.items if r[0] == kind]

    def test_index_lists_the_kinds_it_can_have(self):
        # Readers tell "no signals mapped here" (kind listed, no rows) from "built before signals" (not listed).
        self.assertEqual(self.index["kinds"], list(B.KINDS))
        for k in ("signals", "avgspeed_start", "avgspeed_end"):
            self.assertIn(k, self.index["kinds"])

    def test_rows_keep_their_shape(self):
        for r in self.items:
            self.assertEqual(len(r), 5, r)
            self.assertTrue(all(isinstance(r[i], str) for i in (0, 3, 4)), r)

    def test_one_signal_row_per_junction_and_pedestrian_lights(self):
        signals = self.rows("signals")
        self.assertEqual(sorted((r[1], r[2]) for r in signals), [(114.0, 22.5), (114.0032, 22.5)])
        self.assertTrue(all(r[3] == "" and r[4] == "" for r in signals))

    def test_zone_from_its_from_and_to_members(self):
        start = [r for r in self.rows("avgspeed_start") if "zone=9001" in r[4]]
        end = [r for r in self.rows("avgspeed_end") if "zone=9001" in r[4]]
        self.assertEqual(len(start), 1)
        self.assertEqual(len(end), 1)
        self.assertEqual((start[0][1], start[0][2]), (114.0, 22.55))
        self.assertEqual((end[0][1], end[0][2]), (114.05, 22.55))
        self.assertEqual(start[0][4], "zone=9001;maxspeed=80")
        self.assertEqual(end[0][4], start[0][4])
        self.assertEqual(start[0][3], "Tunnel section")

    def test_zone_from_devices_takes_the_device_limit_and_unit(self):
        start = [r for r in self.rows("avgspeed_start") if "zone=9002" in r[4]]
        end = [r for r in self.rows("avgspeed_end") if "zone=9002" in r[4]]
        self.assertEqual([(r[1], r[2]) for r in start], [(114.0, 22.56)])
        self.assertEqual([(r[1], r[2]) for r in end], [(114.02, 22.56)])
        self.assertEqual(start[0][4], "zone=9002;maxspeed=50;unit=mph")

    def test_incomplete_and_other_enforcement_make_no_zone(self):
        zones = {r[4].split(";")[0] for r in self.items if r[0].startswith("avgspeed_")}
        self.assertEqual(zones, {"zone=9001", "zone=9002"})

    def test_average_speed_cameras_say_so_after_their_limit(self):
        cams = sorted(r[4] for r in self.rows("camera"))
        self.assertEqual(cams, ["", "maxspeed=50 mph", "maxspeed=80;enforcement=average_speed", "maxspeed=80;enforcement=average_speed"])
        # old readers take the limit with /maxspeed=(\d+)/
        self.assertTrue(all(re.search(r"maxspeed=(\d+)", c).group(1) == "80" for c in cams if "average" in c))


class EnforcementPythonTest(EnforcementChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            cls.raw = build(osm_to_geojsonseq(ENFORCEMENT), tmp, ENFORCEMENT)
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]

    def test_without_the_relations_file_signals_still_come(self):
        with tempfile.TemporaryDirectory() as tmp:
            index = json.loads(build(osm_to_geojsonseq(ENFORCEMENT), tmp))
        kinds = {r[0] for r in index["items"]}
        self.assertIn("signals", kinds)
        self.assertNotIn("avgspeed_start", kinds)


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class EnforcementOsmiumTest(EnforcementChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            pbf = os.path.join(tmp, "features.osm.pbf")
            seq = os.path.join(tmp, "features.geojsonseq")
            rel_pbf = os.path.join(tmp, "enforcement.osm.pbf")
            rel_xml = os.path.join(tmp, "enforcement.osm")
            run = lambda *a: subprocess.run(["osmium", *a], check=True, capture_output=True)  # noqa: E731
            run("tags-filter", "--overwrite", "-o", pbf, ENFORCEMENT, *filter_expressions())
            run("export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf)
            run("tags-filter", "--overwrite", "-o", rel_pbf, ENFORCEMENT, *filter_expressions("enforcement"))
            run("cat", "--overwrite", "-f", "osm", "-o", rel_xml, rel_pbf)
            dst = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, dst, rel_xml], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(dst, encoding="utf-8") as f:
                cls.raw = f.read()
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


def decode_polyline(text, precision=5):
    factor = 10 ** precision
    pts, i, lat, lon = [], 0, 0, 0
    while i < len(text):
        vals = []
        for _ in range(2):
            shift = result = 0
            while True:
                b = ord(text[i]) - 63
                i += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            vals.append(~(result >> 1) if result & 1 else result >> 1)
        lat += vals[0]
        lon += vals[1]
        pts.append([lon / factor, lat / factor])
    return pts


class LaneChecks:
    """Assertions on the index built from fixtures/lanes.osm (closed lanes)."""

    def rows(self):
        out = {}
        for r in self.items:
            if r[0] != "lane_closed":
                continue
            fields = dict(f.split("=", 1) for f in r[4].split(";"))
            out.setdefault(round(r[2], 4), []).append((r, fields["lanes"], decode_polyline(fields["line"])))
        return out

    def test_kind_is_listed_and_rows_keep_their_shape(self):
        self.assertIn("lane_closed", self.index["kinds"])
        for r in self.items:
            self.assertEqual(len(r), 5, r)
            self.assertEqual(r[3], "")

    def test_one_way_bus_lane(self):
        [(r, lanes, line)] = self.rows()[24.0]
        self.assertEqual(lanes, "--b")
        # placed where the lanes lead: the way's last point, the line in travel order
        self.assertEqual((r[1], r[2]), (115.002, 24.0))
        self.assertEqual(line, [[115.0, 24.0], [115.001, 24.0], [115.002, 24.0]])

    def test_two_way_road_per_direction(self):
        rows = sorted(self.rows()[24.001], key=lambda t: t[0][1])
        self.assertEqual([t[1] for t in rows], ["b-", "-x"])
        backward, forward = rows
        self.assertEqual((forward[0][1], backward[0][1]), (115.002, 115.0))
        self.assertEqual(backward[2][0], [115.002, 24.001])

    def test_hov_and_psv_lanes(self):
        self.assertEqual([t[1] for t in self.rows()[24.002]], ["h--"])
        # motorway: one-way without the tag; motorcar:lanes=yes beats access:lanes=no
        self.assertEqual([t[1] for t in self.rows()[24.009]], ["--b"])

    def test_one_way_against_the_drawing(self):
        [(r, lanes, line)] = self.rows()[24.007]
        self.assertEqual(lanes, "x-")
        self.assertEqual((r[1], r[2]), (115.0, 24.007))
        self.assertEqual(line[0], [115.002, 24.007])

    def test_unsure_or_pointless_rules_make_no_row(self):
        # conditional, mismatched lists, cars explicitly allowed, plain :lanes on a two-way road, all closed
        for lat in (24.003, 24.004, 24.005, 24.006, 24.008):
            self.assertNotIn(lat, self.rows(), lat)
        self.assertEqual(sum(len(v) for v in self.rows().values()), 6)


class LanePythonTest(LaneChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            cls.raw = build(osm_to_geojsonseq(LANES), tmp)
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class LaneOsmiumTest(LaneChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            pbf = os.path.join(tmp, "features.osm.pbf")
            seq = os.path.join(tmp, "features.geojsonseq")
            subprocess.run(["osmium", "tags-filter", "--overwrite", "-o", pbf, LANES, *filter_expressions()], check=True, capture_output=True)
            subprocess.run(["osmium", "export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf], check=True, capture_output=True)
            dst = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, dst], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(dst, encoding="utf-8") as f:
                cls.raw = f.read()
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]

    def test_filter_keeps_every_lane_key(self):
        exprs = filter_expressions()
        for k in B.LANE_KEYS:
            self.assertIn("w/" + k, exprs)


class LaneLettersTest(unittest.TestCase):
    def test_letters(self):
        L = B.lane_letters
        self.assertEqual(L({"bus:lanes": "|designated"}, "forward", 1), "-b")
        self.assertEqual(L({"access:lanes": "private|yes"}, "forward", 1), "x-")
        self.assertIsNone(L({"access:lanes": "private|yes"}, "backward", 1))
        self.assertEqual(L({"vehicle:lanes:backward": "yes|no"}, "backward", 0), "-x")
        self.assertIsNone(L({"bus:lanes": "designated"}, "forward", 1))  # one lane
        self.assertIsNone(L({"bus:lanes": "designated|yes", "bus:lanes:conditional": "yes|yes @ (Su)"}, "forward", 1))

    def test_oneway(self):
        self.assertEqual(B.oneway_of({"highway": "primary", "oneway": "yes"}), 1)
        self.assertEqual(B.oneway_of({"highway": "primary", "oneway": "-1"}), -1)
        self.assertEqual(B.oneway_of({"highway": "motorway"}), 1)
        self.assertEqual(B.oneway_of({"highway": "motorway", "oneway": "no"}), 0)
        self.assertEqual(B.oneway_of({"highway": "primary", "junction": "roundabout"}), 1)
        self.assertEqual(B.oneway_of({"highway": "primary"}), 0)

    def test_polyline_has_no_separators(self):
        pts = [[115.0, 24.0], [-0.12345, 51.5], [179.99999, -89.9]]
        text = B.encode_polyline(pts)
        self.assertNotIn(";", text)
        self.assertNotIn("=", text)
        self.assertEqual(decode_polyline(text), pts)


class SpeedValueTest(unittest.TestCase):
    def test_numeric_limits_only(self):
        self.assertEqual(B.speed_value("80"), (80, ""))
        self.assertEqual(B.speed_value("50 mph"), (50, "mph"))
        self.assertEqual(B.speed_value("60 km/h"), (60, ""))
        for v in ("none", "signals", "RU:urban", "", None, "0", "80;60"):
            self.assertIsNone(B.speed_value(v), v)

    def test_zone_extra(self):
        self.assertEqual(B.zone_extra("7", None), "zone=7")
        self.assertEqual(B.zone_extra("7", (70, "mph")), "zone=7;maxspeed=70;unit=mph")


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
