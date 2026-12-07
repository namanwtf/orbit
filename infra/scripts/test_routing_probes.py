#!/usr/bin/env python3
"""Tests for routing_probes.py (the drives of the routing check) and for
check-routing.sh itself, with a stand-in `docker` on PATH that answers route
requests the way valhalla_service does: no Docker, no tiles, no network.
Standard library only.

    python3 -I infra/scripts/test_routing_probes.py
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


P = load("routing_probes")

# Quebec, as the 2026-12-05 world rebuild cut it out of the Canada extract
# (openstreetmap.fr fallback, clipped along Geofabrik's polygon): the box is the
# pack's, the polygon a rough outline that leaves Ontario out.
QC_BBOX = (-79.85, 44.98, -57.08, 62.63)
QC_POLY = [(-79.5, 46.3), (-75.0, 45.6), (-74.3, 45.0), (-71.0, 45.0), (-64.0, 48.0), (-57.1, 51.4), (-64.0, 60.5),
           (-78.0, 62.6), (-79.8, 51.0)]


def row(name, kind, lon, lat, rank=100):
    return [name, kind, lon, lat, rank]


def qc_items():
    """Index rows in the builder's order: by rank, then OSM id. Toronto and Ottawa come
    first (the lowest node ids): the clip brought their place nodes in as the
    admin_centre of Ontario's and Canada's boundary relations, without their roads."""
    return [
        row("Toronto", "city", -79.38393, 43.65348),
        row("Ottawa", "city", -75.69011, 45.42088),
        row("Оттава", "city", -75.69011, 45.42088),
        row("Quebec", "city", -71.20841, 46.81374),
        row("Ville de Québec", "city", -71.20841, 46.81374),
        row("Kebek", "city", -71.20841, 46.81374),
        row("East Angus", "city", -71.65948, 45.48286),
        row("Montreal", "city", -73.56981, 45.50318),
        row("Montréal", "city", -73.56981, 45.50318),
        row("Монреаль", "city", -73.56981, 45.50318),
        row("Saint-Jean-Baptiste", "area", -71.22299, 46.80969, 70),
        row("Pointe-du-Moulin", "area", -73.54969, 45.49959, 70),
        row("Hochelaga", "area", -73.53, 45.545, 70),
        row("Rue Saint-Jean", "road", -71.215, 46.811, 30),
    ]


def locations(req):
    return [(p["lon"], p["lat"]) for p in req["locations"]]


class ProbeTest(unittest.TestCase):
    def setUp(self):
        self.region = P.G.Boundary([QC_POLY])

    def test_centre_first_then_main_places_inside_the_region(self):
        got = P.probes(QC_BBOX, qc_items(), self.region)
        self.assertTrue(got[0][0].startswith("the centre of the box"))
        self.assertEqual(locations(got[0][1]), [(-68.465, 53.805), (-66.188, 55.57)])
        starts = [locations(req)[0] for _, req in got[1:]]
        # Toronto and Ottawa lie outside Quebec's polygon: never a probe, although they come
        # first in the index (Toronto is what the check drove from, and failed, before).
        self.assertNotIn((-79.38393, 43.65348), starts)
        self.assertNotIn((-75.69011, 45.42088), starts)
        # Montreal and Quebec have the most names; East Angus (one name) comes last.
        self.assertEqual(starts, [(-71.20841, 46.81374), (-73.56981, 45.50318), (-71.65948, 45.48286)])
        self.assertIn("Quebec (-71.20841, 46.81374) to Saint-Jean-Baptiste", [label for label, _ in got])

    def test_the_box_alone_still_leaves_out_a_place_outside_it(self):
        # No polygon (a hand-written profile): Toronto is south of the box, Ottawa inside it.
        got = P.probes(QC_BBOX, qc_items(), None, limit=5)
        starts = [locations(req)[0] for _, req in got[1:]]
        self.assertNotIn((-79.38393, 43.65348), starts)
        self.assertIn((-75.69011, 45.42088), starts)

    def test_a_drive_ends_at_the_nearest_place_in_range(self):
        inside = P.places(qc_items(), self.region)
        quebec = next(p for p in inside if p["name"] == "Quebec")
        self.assertEqual(quebec["names"], 3)
        end, to = P.drive_end(quebec, inside)
        self.assertEqual(to["name"], "Saint-Jean-Baptiste")
        self.assertEqual(end, (-71.22299, 46.80969))
        # A road is not a place to drive to; a place nearer than NEAR_MIN_KM is skipped.
        montreal = next(p for p in inside if p["name"] == "Montreal")
        self.assertEqual(P.drive_end(montreal, inside)[1]["name"], "Pointe-du-Moulin")
        near = [row("A", "city", 10.0, 50.0), row("B", "area", 10.005, 50.0, 70)]
        a = P.places(near, P.G.bbox_boundary(9, 49, 11, 51))
        end, to = P.drive_end(a[0], a)
        self.assertIsNone(to)
        self.assertEqual(end, (10.0 + P.OFFSET[0], 50.0 + P.OFFSET[1]))

    def test_tiers_villages_then_any_entry(self):
        box = P.G.bbox_boundary(0, 0, 1, 1)
        villages = [row("Lighthouse", "landmark", 0.5, 0.5, 75), row("Hamlet", "area", 0.2, 0.2, 70)]
        self.assertEqual([p["name"] for p in P.main_places(P.places(villages, box))], ["Hamlet"])
        reef = [row("Reef light", "landmark", 0.5, 0.5, 75), row("Helipad", "airport", 0.3, 0.3, 95)]
        self.assertEqual([p["name"] for p in P.main_places(P.places(reef, box))], ["Helipad", "Reef light"])
        self.assertEqual(P.main_places([]), [])

    def test_at_most_n_places(self):
        items = [row(f"Town {i}", "city", 0.1 * i, 0.1 * i) for i in range(1, 9)]
        got = P.probes((0, 0, 1, 1), items, None, limit=3)
        self.assertEqual(len(got), 4)
        self.assertEqual(len(P.probes((0, 0, 1, 1), items, None, limit=0)), 1)

    def test_bad_rows_and_missing_index(self):
        items = [None, "x", ["short"], ["Bad", "city", "1", 2, 100], ["NaN", "city", float("nan"), 0.5, 100],
                 ["Ok", "city", 0.5, 0.5, 100, "latin", {"p": "1"}]]
        self.assertEqual([p["name"] for p in P.places(items, P.G.bbox_boundary(0, 0, 1, 1))], ["Ok"])
        self.assertEqual(P.read_items(""), [])
        self.assertEqual(P.read_items(os.path.join(HERE, "no-such-index.json")), [])
        with tempfile.TemporaryDirectory() as d:
            bad = os.path.join(d, "bad.json")
            with open(bad, "w", encoding="utf-8") as f:
                f.write("[1, 2")
            self.assertEqual(P.read_items(bad), [])
            listy = os.path.join(d, "list.json")
            with open(listy, "w", encoding="utf-8") as f:
                f.write("[1, 2]")
            self.assertEqual(P.read_items(listy), [])

    def test_labels_stay_on_one_line(self):
        got = P.probes((0, 0, 1, 1), [row("Two\tWords\nhere", "city", 0.5, 0.5)], None)
        self.assertEqual(got[1][0], "Two Words here (0.50000, 0.50000)")

    def test_poly_file_and_fallback_to_the_box(self):
        with tempfile.TemporaryDirectory() as d:
            poly = os.path.join(d, "qc.poly")
            with open(poly, "w", encoding="utf-8") as f:
                f.write("canada-quebec\n1\n" + "".join(f"   {x} {y}\n" for x, y in QC_POLY) + "END\nEND\n")
            region = P.boundary(QC_BBOX, poly)
            self.assertFalse(region.contains(-75.69011, 45.42088))
            self.assertTrue(region.contains(-71.20841, 46.81374))
            # No such file: the box.
            self.assertTrue(P.boundary(QC_BBOX, os.path.join(d, "missing.poly")).contains(-75.69011, 45.42088))
            empty = os.path.join(d, "empty.poly")
            with open(empty, "w", encoding="utf-8") as f:
                f.write("empty\nEND\n")
            self.assertTrue(P.boundary(QC_BBOX, empty).contains(-75.69011, 45.42088))

    def test_command_line(self):
        with tempfile.TemporaryDirectory() as d:
            index = os.path.join(d, "qc.json")
            with open(index, "w", encoding="utf-8") as f:
                json.dump({"v": 3, "items": qc_items()}, f)
            out = subprocess.run([sys.executable, "-I", os.path.join(HERE, "routing_probes.py"),
                                  "--bbox=-79.85,44.98,-57.08,62.63", "--search", index, "--places", "2"],
                                 capture_output=True, text=True, check=True).stdout.splitlines()
            self.assertEqual(len(out), 3)
            label, req = out[1].split("\t")
            self.assertTrue(label.startswith("Quebec (-71.20841, 46.81374) to Saint-Jean-Baptiste"), label)
            self.assertEqual(json.loads(req)["costing"], "auto")
            self.assertEqual(locations(json.loads(req)), [(-71.20841, 46.81374), (-71.22299, 46.80969)])
            p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "routing_probes.py"), "--bbox=1,1,0,0"],
                               capture_output=True, text=True)
            self.assertNotEqual(p.returncode, 0)


# A stand-in docker: `docker info` works; `docker run … valhalla_service CONFIG route JSON`
# answers like valhalla_service in OSRM format: a route on the side STUB_SIDE when the
# drive's start lies inside one of the boxes in STUB_ROADS ("w,s,e,n;w,s,e,n"), else
# NoSegment (no road within reach).
DOCKER = r"""#!/usr/bin/env bash
if [[ "$1" == info ]]; then exit 0; fi
printf '%s\n' "${@: -1}" >> "$STUB_DIR/requests"
exec python3 -I -c '
import json, os, sys
req = json.loads(sys.argv[1])
x, y = req["locations"][0]["lon"], req["locations"][0]["lat"]
for box in filter(None, os.environ.get("STUB_ROADS", "").split(";")):
    w, s, e, n = map(float, box.split(","))
    if w <= x <= e and s <= y <= n:
        step = {"driving_side": os.environ.get("STUB_SIDE", "right")}
        print(json.dumps({"code": "Ok", "routes": [{"distance": 1234.4, "legs": [{"steps": [step]}]}]}))
        sys.exit()
print(json.dumps({"code": "NoSegment",
                  "message": "One of the supplied input coordinates could not snap to street segment."}))
' "${@: -1}"
"""


class CheckRoutingTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        d = self.d = self.tmp.name
        self.bin = os.path.join(d, "bin")
        os.makedirs(self.bin)
        with open(os.path.join(self.bin, "docker"), "w", encoding="utf-8") as f:
            f.write(DOCKER)
        os.chmod(os.path.join(self.bin, "docker"), 0o755)
        self.data = os.path.join(d, "data")
        self.catalog = os.path.join(d, "catalog")
        for sub in ("search", "valhalla"):
            os.makedirs(os.path.join(self.data, sub))
        for sub in ("regions", "polys"):
            os.makedirs(os.path.join(self.catalog, sub))
        for name in ("valhalla.json", "valhalla_tiles.tar"):
            with open(os.path.join(self.data, "valhalla", name), "w", encoding="utf-8") as f:
                f.write("stub\n")

    def tearDown(self):
        self.tmp.cleanup()

    def region(self, rid, items=None, side="right", poly=True):
        lines = [f'REGION_NAME="{rid}"', 'BBOX="-79.85,44.98,-57.08,62.63"',
                 'OSM_EXTRACT_URL="https://download.geofabrik.de/north-america/canada/quebec-latest.osm.pbf"',
                 f'DRIVING_SIDE="{side}"']
        if poly:
            lines.append(f"OSM_CLIP_POLY='../polys/{rid}.poly'")
            with open(os.path.join(self.catalog, "polys", rid + ".poly"), "w", encoding="utf-8") as f:
                f.write(rid + "\n1\n" + "".join(f"   {x} {y}\n" for x, y in QC_POLY) + "END\nEND\n")
        with open(os.path.join(self.catalog, "regions", rid + ".env"), "w", encoding="utf-8") as f:
            f.write("\n".join(lines) + "\n")
        if items is not None:
            with open(os.path.join(self.data, "search", rid + ".json"), "w", encoding="utf-8") as f:
                json.dump({"v": 3, "items": items}, f)

    def check(self, *ids, roads="", side="right", **extra):
        env = {"PATH": self.bin + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"), "HOME": self.d,
               "STUB_DIR": self.d, "STUB_ROADS": roads, "STUB_SIDE": side, "DATA_DIR": self.data,
               "CATALOG_DIR": self.catalog, "VALHALLA_DIR": os.path.join(self.data, "valhalla"),
               "REGION": ids[0], **extra}
        return subprocess.run(["bash", os.path.join(HERE, "check-routing.sh"), *ids],
                              capture_output=True, text=True, env=env)

    def requests(self):
        with open(os.path.join(self.d, "requests"), encoding="utf-8") as f:
            return [json.loads(line) for line in f]

    # Roads around Quebec City, Montreal and East Angus; none at the box's centre, Toronto or Ottawa.
    QC_ROADS = "-71.4,46.7,-71.0,46.95;-73.8,45.4,-73.4,45.7;-71.8,45.4,-71.5,45.6"

    def test_quebec_routes_from_its_main_place_not_from_toronto(self):
        self.region("canada-quebec", qc_items())
        p = self.check("canada-quebec", roads=self.QC_ROADS)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("check canada-quebec: ok — 3 of 4 drives route; 1234 m drive from Quebec (-71.20841, 46.81374) to "
                      "Saint-Jean-Baptiste, right-hand traffic", p.stderr)
        # The centre of a country-sized box may be wilderness: logged, not required.
        self.assertIn("no route from the centre of the box (-68.46500, 53.80500): One of the supplied input "
                      "coordinates could not snap to street segment.", p.stderr)
        starts = [locations(r)[0] for r in self.requests()]
        self.assertEqual(starts, [(-68.465, 53.805), (-71.20841, 46.81374), (-73.56981, 45.50318), (-71.65948, 45.48286)])

    def test_every_drive_from_a_main_place_must_route(self):
        # Routing tiles without the Eastern Townships: East Angus has no road. One drive
        # routing is not enough any more (ROUTING_CHECK=any keeps the old rule).
        self.region("canada-quebec", qc_items())
        roads = "-71.4,46.7,-71.0,46.95;-73.8,45.4,-73.4,45.7"
        p = self.check("canada-quebec", roads=roads)
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("check canada-quebec: 1 of the 4 drives do not route (from East Angus (-71.65948, 45.48286))", p.stderr)
        self.assertIn("routing check failed for: canada-quebec", p.stderr)
        p = self.check("canada-quebec", roads=roads, ROUTING_CHECK="any")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("check canada-quebec: ok — 1 of 4 drives route", p.stderr)

    def test_a_profile_without_a_polygon_uses_the_box(self):
        # Before, the "main place" was the index's first city: Toronto here, no road near it
        # in Quebec's tiles. Without the polygon the box still leaves Toronto out (it is south of it).
        self.assertEqual(max((i for i in qc_items() if i[1] == "city"), key=lambda i: i[4])[0], "Toronto")
        self.region("canada-quebec", qc_items(), poly=False)
        # Tiles clipped by the box hold Ottawa too, and Ottawa is now one of the drives.
        p = self.check("canada-quebec", roads=self.QC_ROADS + ";-75.9,45.3,-75.5,45.5")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertNotIn((-79.38393, 43.65348), [locations(r)[0] for r in self.requests()])

    def test_no_roads_near_any_place_fails_and_lists_every_drive(self):
        self.region("canada-quebec", qc_items())
        p = self.check("canada-quebec", roads="")
        self.assertNotEqual(p.returncode, 0)
        for label in ("the centre of the box", "Quebec (-71.20841, 46.81374) to Saint-Jean-Baptiste",
                      "Montreal (-73.56981, 45.50318) to Pointe-du-Moulin", "East Angus (-71.65948, 45.48286)"):
            self.assertIn(f"no route from {label}", p.stderr)
        self.assertIn("none of the 4 drives routes", p.stderr)
        self.assertIn("routing check failed for: canada-quebec", p.stderr)
        self.assertEqual(len(self.requests()), 4)

    def test_wrong_driving_side_fails(self):
        self.region("canada-quebec", qc_items())
        p = self.check("canada-quebec", roads=self.QC_ROADS, side="left")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("driving side is 'left', the profile says 'right'", p.stderr)

    def test_no_search_index_tries_the_centre_only(self):
        self.region("canada-quebec")
        p = self.check("canada-quebec", roads="-69,53,-68,54")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("drive from the centre of the box", p.stderr)
        p = self.check("canada-quebec", roads="")
        self.assertIn("none of the 1 drives routes", p.stderr)

    def test_each_region_reads_its_own_profile(self):
        self.region("canada-quebec", qc_items())
        self.region("left-quebec", qc_items(), side="left")
        p = self.check("canada-quebec", "left-quebec", roads=self.QC_ROADS)
        self.assertIn("check canada-quebec: ok", p.stderr)
        self.assertIn("check left-quebec: driving side is 'right', the profile says 'left'", p.stderr)
        self.assertIn("routing check failed for: left-quebec", p.stderr)


if __name__ == "__main__":
    unittest.main()
