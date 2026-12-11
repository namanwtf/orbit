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
        self.assertEqual(cams, ["", "maxspeed=50;unit=mph", "maxspeed=80;enforcement=average_speed", "maxspeed=80;enforcement=average_speed"])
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


LANDMARKS = os.path.join(HERE, "fixtures", "landmarks.osm")


def single_line_expressions(output):
    """The tags-filter expressions of a one-line step writing /data/tmp/<output>.osm.pbf in build-search-index.sh."""
    with open(SHELL, encoding="utf-8") as f:
        src = f.read()
    m = re.search(r'osmium tags-filter[^\n]*-o "/data/tmp/' + re.escape(output) + r'\.osm\.pbf" "[^"]+" ([^\n\\]+)\n', src)
    if not m:
        raise AssertionError(f"{output} tags-filter not found in build-search-index.sh")
    return shlex.split(m.group(1))


class LandmarkChecks:
    """Assertions on the index built from fixtures/landmarks.osm (landmarks, station gates, walking features)."""

    def rows(self, kind):
        return [r for r in self.items if r[0] == kind]

    def test_kinds_are_listed(self):
        for k in ("landmark", "gate", "steps", "footbridge", "underpass", "level_crossing"):
            self.assertIn(k, self.index["kinds"])

    def test_rows_keep_their_shape(self):
        for r in self.items:
            self.assertEqual(len(r), 5, r)
            self.assertTrue(all(isinstance(r[i], str) for i in (0, 3, 4)), r)

    def test_landmarks_with_category_and_brand_flag(self):
        got = {r[3]: r[4] for r in self.rows("landmark")}
        self.assertEqual(got["HDFC Bank"], "bank;b")
        self.assertEqual(got["SBI"], "bank")
        self.assertEqual(got["ICICI Bank"], "atm;b")
        self.assertEqual(got["Axis Bank"], "atm")  # an operator-only machine is named after the operator
        self.assertEqual(got["Shiv Mandir"], "temple")
        self.assertEqual(got["Jama Masjid"], "mosque;b")
        self.assertEqual(got["Gurudwara Bangla Sahib"], "gurdwara")
        self.assertEqual(got["St Mary"], "church")
        self.assertEqual(got["Digambar Jain Mandir"], "worship")
        self.assertEqual(got["Rajiv Chowk"], "metro;b")
        self.assertEqual(got["New Delhi"], "rail;b")
        self.assertEqual(got["City Hospital"], "hospital;b")
        self.assertEqual(got["Model School"], "school")
        self.assertEqual(got["Delhi University"], "college")
        self.assertEqual(got["Connaught Place Police Station"], "police")
        self.assertEqual(got["Head Post Office"], "post")
        self.assertEqual(got["Select Citywalk"], "mall")
        self.assertEqual(got["McDonald's"], "restaurant;b")

    def test_unnamed_unbranded_and_duplicate_places_make_no_row(self):
        names = [r[3] for r in self.rows("landmark")]
        self.assertEqual(names.count("HDFC Bank"), 1)  # two nodes 20 m apart are one place
        self.assertNotIn("Old Tram", names)
        self.assertNotIn("Sharma Dhaba", names)  # a restaurant without a brand
        self.assertTrue(all(r[3] for r in self.rows("landmark")))
        self.assertEqual(len(self.rows("landmark")), 18)

    def test_station_gates(self):
        gates = sorted(self.rows("gate"), key=lambda r: r[4])
        self.assertEqual([(r[3], r[4]) for r in gates], [("", "ref=1"), ("Rajiv Chowk Gate 3", "ref=3"), ("", "ref=4;exit")])
        self.assertEqual((gates[1][1], gates[1][2]), (77.2102, 28.634))

    def test_footbridge_underpass_steps_and_crossings(self):
        [bridge] = self.rows("footbridge")
        self.assertEqual(bridge[3], "Skywalk")
        # half way along the three-node way: the middle node
        self.assertEqual((bridge[1], bridge[2]), (77.2103, 28.641))
        self.assertRegex(bridge[4], r"^len=(5\d|6\d)$")
        [under] = self.rows("underpass")
        self.assertRegex(under[4], r"^len=\d+$")
        [steps] = self.rows("steps")
        self.assertTrue(steps[4].endswith(";n=24"), steps)
        # The road crossing and the footpath one are told apart, so a car warning skips the footpath.
        self.assertEqual(sorted(r[4] for r in self.rows("level_crossing")), ["foot", "road"])
        road = [r for r in self.rows("level_crossing") if r[4] == "road"]
        self.assertEqual([(r[1], r[2]) for r in road], [(77.21, 28.64)])

    def test_roads_on_bridges_and_plain_footways_are_not_footbridges(self):
        self.assertEqual(len(self.rows("footbridge")), 1)
        self.assertEqual(len(self.rows("underpass")), 1)

    def test_landmark_rows_are_compact(self):
        rows = self.rows("landmark")
        size = sum(len(json.dumps(r, ensure_ascii=False, separators=(",", ":"))) + 1 for r in rows) / len(rows)
        # [kind, lon, lat, name, "cat;b"]: well under 80 bytes a row, ~45 for typical names
        self.assertLess(size, 80)


class LandmarkPythonTest(LandmarkChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            cls.raw = build(osm_to_geojsonseq(LANDMARKS), tmp)
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class LandmarkOsmiumTest(LandmarkChecks, unittest.TestCase):
    """The same through the real tags-filter expressions and the two-pass bridge filter of build-search-index.sh."""

    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            run = lambda *a: subprocess.run(["osmium", *a], check=True, capture_output=True)  # noqa: E731
            pbf, seq = os.path.join(tmp, "features.osm.pbf"), os.path.join(tmp, "features.geojsonseq")
            run("tags-filter", "--overwrite", "-o", pbf, LANDMARKS, *filter_expressions())
            run("export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf)
            bridges, walk = os.path.join(tmp, "walk-bridges.osm.pbf"), os.path.join(tmp, "walk.osm.pbf")
            run("tags-filter", "--overwrite", "-o", bridges, LANDMARKS, *single_line_expressions("walk-bridges"))
            run("tags-filter", "--overwrite", "-o", walk, bridges, *single_line_expressions("walk"))
            walk_seq = os.path.join(tmp, "walk.geojsonseq")
            run("export", "--overwrite", "-f", "geojsonseq", "-o", walk_seq, walk)
            with open(seq, "ab") as out, open(walk_seq, "rb") as w:
                out.write(w.read())
            dst = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, dst], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(dst, encoding="utf-8") as f:
                cls.raw = f.read()
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


BUMPS = os.path.join(HERE, "fixtures", "bumps.osm")


class BumpChecks:
    """Assertions on the index built from fixtures/bumps.osm (speed breakers)."""

    def rows(self, kind):
        return [r for r in self.items if r[0] == kind]

    def test_kind_is_listed(self):
        self.assertIn("bump", self.index["kinds"])

    def test_bumps_keep_their_subtype_and_no_label(self):
        got = sorted((r[2], r[4]) for r in self.rows("bump"))
        self.assertEqual(got, [
            (28.5, "bump"), (28.501, "hump"), (28.502, "table"), (28.503, "cushion"), (28.504, "rumble_strip"),
            (28.505, "yes"), (28.506, "bump"), (28.506, "bump"), (28.507, "table"),
        ])
        self.assertTrue(all(r[3] == "" for r in self.rows("bump")))

    def test_the_same_place_twice_is_one_row_and_the_other_carriageway_is_kept(self):
        at = [(r[1], r[2]) for r in self.rows("bump") if r[2] == 28.506]
        self.assertEqual(sorted(at), [(77.3, 28.506), (77.30005, 28.506)])

    def test_narrowings_islands_markings_no_and_ways_are_not_bumps(self):
        self.assertFalse([r for r in self.rows("bump") if r[2] >= 28.51])
        self.assertNotIn("bump", [r[0] for r in self.items if r[2] >= 28.51])

    def test_a_raised_crossing_with_lights_is_also_a_signal(self):
        self.assertEqual([(r[1], r[2]) for r in self.rows("signals")], [(77.3, 28.507)])

    def test_rows_keep_their_shape(self):
        for r in self.items:
            self.assertEqual(len(r), 5, r)
            self.assertTrue(all(isinstance(r[i], str) for i in (0, 3, 4)), r)


class BumpPythonTest(BumpChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            cls.raw = build(osm_to_geojsonseq(BUMPS), tmp)
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class BumpOsmiumTest(BumpChecks, unittest.TestCase):
    """The same through the real tags-filter expressions of build-search-index.sh (they must keep traffic_calming nodes)."""

    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            run = lambda *a: subprocess.run(["osmium", *a], check=True, capture_output=True)  # noqa: E731
            pbf, seq = os.path.join(tmp, "features.osm.pbf"), os.path.join(tmp, "features.geojsonseq")
            run("tags-filter", "--overwrite", "-o", pbf, BUMPS, *filter_expressions())
            run("export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf)
            dst = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, dst], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(dst, encoding="utf-8") as f:
                cls.raw = f.read()
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]


class BumpOfTest(unittest.TestCase):
    def test_values(self):
        point = {"type": "Point", "coordinates": [77.3, 28.5]}
        for v in ("bump", "hump", "table", "cushion", "rumble_strip", "yes", "mini_bumps", " Bump "):
            self.assertEqual(B.bump_of({"traffic_calming": v}, point), v.strip().lower(), v)
        for v in ("island", "choker", "chicane", "no", "planter", "painted_table", "", None):
            self.assertIsNone(B.bump_of({"traffic_calming": v}, point), v)
        self.assertIsNone(B.bump_of({"traffic_calming": "bump"}, {"type": "LineString", "coordinates": [[77.3, 28.5], [77.3, 28.6]]}))


class SizeTest(unittest.TestCase):
    def test_extra_stays_short(self):
        # letters (at most 7), two fuel and two charging names of at most 40 characters each
        longest = B.encode_extra(set(B.AMENITY_ORDER), ["F" * 50, "G" * 50], ["E" * 50, "H" * 50])
        self.assertLessEqual(len(longest), 2 + 7 + 1 + 5 + 83 + 1 + 3 + 83)
        self.assertEqual(longest.split(";")[0], "a=pfctrsh")


class CameraDirectionTest(unittest.TestCase):
    """A speed camera's `direction` tag goes into its row so the app can drop the other carriageway's."""

    def test_degrees_and_compass_points(self):
        self.assertEqual(B.camera_direction({"direction": "90"}), 90)
        self.assertEqual(B.camera_direction({"direction": "359.6"}), 0)
        self.assertEqual(B.camera_direction({"direction": "-90"}), 270)
        self.assertEqual(B.camera_direction({"direction": "SW"}), 225)
        self.assertEqual(B.camera_direction({"direction": "nne"}), 22)

    def test_nothing_usable_gives_none(self):
        for v in (None, "", "forward", "backward", "both", "90;270", "nan"):
            self.assertIsNone(B.camera_direction({"direction": v} if v is not None else {}), v)

    def test_camera_row_extra(self):
        self.assertEqual(B.classify({"highway": "speed_camera", "maxspeed": "60", "direction": "180"}), ("camera", "maxspeed=60;direction=180"))
        self.assertEqual(B.classify({"highway": "speed_camera", "direction": "forward"}), ("camera", ""))
        # Not read for anything else.
        self.assertEqual(B.classify({"barrier": "toll_booth", "direction": "90"}), ("toll", ""))

    def test_camera_limit_is_normalised_with_its_unit(self):
        cam = lambda v: B.classify({"highway": "speed_camera", "maxspeed": v})[1]
        self.assertEqual(cam("30 mph"), "maxspeed=30;unit=mph")
        self.assertEqual(cam("30mph"), "maxspeed=30;unit=mph")
        self.assertEqual(cam("50"), "maxspeed=50")
        self.assertEqual(cam("50 km/h"), "maxspeed=50")
        for v in ("RU:urban", "none", "signals", "walk", "0"):
            self.assertEqual(cam(v), "", v)
        self.assertEqual(B.classify({"highway": "speed_camera", "maxspeed": "40 mph", "direction": "90"})[1], "maxspeed=40;unit=mph;direction=90")


class ChargingExtraTest(unittest.TestCase):
    """A charging row says its capacity, operator and sockets, only as OSM tags them (never power or prices)."""

    def test_all_fields(self):
        p = {"amenity": "charging_station", "capacity": "4", "operator": "Tata Power", "brand": "Tata",
             "socket:type2": "2", "socket:type2_combo": "yes", "socket:chademo": "no", "socket:type2_combo:output": "50 kW"}
        self.assertEqual(B.classify(p), ("charging", "c=4;op=Tata Power;s=type2_combo,type2"))

    def test_brand_when_no_operator_and_nothing_else(self):
        self.assertEqual(B.charging_extra({"brand": "Ionity"}), "op=Ionity")
        self.assertEqual(B.charging_extra({}), "")

    def test_unusable_values_are_left_out(self):
        p = {"capacity": "lots", "operator": "A;B=C", "socket:type1": "0", "socket:schuko": "unknown"}
        self.assertEqual(B.charging_extra(p), "op=A B C")
        self.assertEqual(B.charging_extra({"capacity": "0"}), "")

    def test_fixture_station(self):
        p = {"amenity": "charging_station", "operator": "State Grid", "capacity": "8"}
        self.assertEqual(B.charging_extra(p), "c=8;op=State Grid")


if __name__ == "__main__":
    unittest.main()
