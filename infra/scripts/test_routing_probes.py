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
        # Streets: Quebec's old town has the most of them here, then Old Montreal (whose
        # streets reach Pointe-du-Moulin); East Angus and Ottawa have none in Quebec's extract.
        row("Rue Saint-Jean", "road", -71.215, 46.811, 30),
        row("Grande Allée", "road", -71.218, 46.808, 30),
        row("Côte de la Montagne", "road", -71.205, 46.814, 30),
        row("Rue Notre-Dame", "road", -73.564, 45.502, 30),
        row("Rue de la Commune", "road", -73.553, 45.5005, 30),
    ]


def poly_text(name, rings):
    """An Osmosis .poly file with these outer rings."""
    return name + "\n" + "".join(f"{i}\n" + "".join(f"   {x} {y}\n" for x, y in ring) + "END\n"
                                  for i, ring in enumerate(rings, 1)) + "END\n"


def street_chain(a, b, step=0.003, name="Street"):
    """Street rows every `step` degrees from a to b: the mapped streets of a town."""
    n = max(1, round(max(abs(b[0] - a[0]), abs(b[1] - a[1])) / step))
    return [row(f"{name} {i}", "road", round(a[0] + (b[0] - a[0]) * i / n, 6), round(a[1] + (b[1] - a[1]) * i / n, 6), 30)
            for i in range(n + 1)]


# Taiwan as the 2026-12-11 pack run had it: Wuqiu, a township of two islets off the coast of
# China with no road or ferry between them, came out as a main place, and its drive went to
# Xiaoqiu Village on the other islet ("Impossible route between points"). Wuqiu has more
# names in the index than the cities here, few streets; Taipei, Kaohsiung and Magong (on
# Penghu, an island with its own roads) have many.
TW_BBOX = (119.3, 21.8, 122.1, 25.4)
WUQIU, XIAOQIU = (119.45316, 24.99160), (119.437, 25.001)


def tw_items(cities=True):
    rows = [row("Wuqiu", "city", *WUQIU)] + [row(f"Wuqiu {i}", "city", *WUQIU) for i in range(5)]
    rows += [row("Xiaoqiu Village", "area", *XIAOQIU, 70)]
    if cities:
        rows += [row("Taipei", "city", 121.5654, 25.033), row("臺北", "city", 121.5654, 25.033),
                 row("Kaohsiung", "city", 120.3014, 22.6273), row("高雄", "city", 120.3014, 22.6273)]
    rows += [row("Magong", "city", 119.5664, 23.5655), row("Huxi", "area", 119.6, 23.58, 70)]
    if cities:
        rows += [row("Zhongzheng", "area", 121.518, 25.0324, 70), row("Zuoying", "area", 120.294, 22.687, 70)]
    # Daqiu, Wuqiu's islet: three streets within 300 m. Xiaoqiu: one, 2 km of sea away.
    rows += [row("Daqiu Road", "road", 119.4545, 24.9925, 30), row("Daqiu Harbour", "road", 119.452, 24.9905, 30),
             row("Daqiu Lane", "road", 119.456, 24.99, 30), row("Xiaoqiu Road", "road", 119.4375, 25.0015, 30)]
    if cities:
        rows += street_chain((121.518, 25.0324), (121.5654, 25.033), name="Zhongxiao Road")
        rows += street_chain((121.55, 25.02), (121.58, 25.05), name="Dunhua Road")
        rows += street_chain((120.3014, 22.6273), (120.294, 22.687), name="Bo'ai Road")
        rows += street_chain((120.29, 22.615), (120.32, 22.64), name="Zhonghua Road")
    rows += street_chain((119.5664, 23.5655), (119.6, 23.58), name="Zhongzheng Road")
    return rows


# Dadra and Nagar Haveli and Daman and Diu: three enclaves in a box that is mostly Gujarat,
# Maharashtra and sea (BBOX of its catalog profile; the pieces as boxes round
# openstreetmap.fr's polygon of the extract).
DNH_BBOX = (70.85, 20.02, 73.24, 20.79)
DNH_PIECES = [
    [(70.855, 20.68), (71.03, 20.68), (71.03, 20.765), (70.855, 20.765)],     # Diu
    [(71.125, 20.74), (71.175, 20.74), (71.175, 20.79), (71.125, 20.79)],     # Simbor, an islet of Diu
    [(72.8, 20.345), (72.92, 20.345), (72.92, 20.49), (72.8, 20.49)],         # Daman
    [(72.905, 20.025), (73.24, 20.025), (73.24, 20.385), (72.905, 20.385)],  # Dadra and Nagar Haveli
]


def dnh_items():
    rows = [row("Vapi", "city", 72.93, 20.40), row("Una", "city", 71.04, 20.82),  # Gujarat, in the box
            row("Silvassa", "city", 73.0169, 20.2738), row("Daman", "city", 72.8328, 20.417),
            row("Diu", "city", 70.9874, 20.7141)]
    rows += street_chain((72.93, 20.40), (72.99, 20.43), name="Vapi Road")  # the biggest town of all
    rows += street_chain((73.0169, 20.2738), (73.05, 20.3), name="Silvassa Road")
    rows += street_chain((72.8328, 20.417), (72.85, 20.43), name="Daman Road")
    rows += street_chain((70.9874, 20.7141), (70.97, 20.72), name="Diu Road")
    return rows


# Xiamen and Gulangyu (Fujian), as the 2026-12-15 pack run had them: Gulangyu is a car-free
# island about 500 m off Xiamen island. Siming, Xiamen's old centre, was a main place, and its
# drive went to 龙头社区 on Gulangyu ("Impossible route between points"): entries on both
# shores (Lujiang Road on Xiamen, the Koxinga statue on Gulangyu) put cells of the ~550 m
# patch grid in touch across the strait, so the two islands were one patch.
XM_BBOX = (117.9, 24.3, 118.3, 24.6)
SIMING = (118.0778, 24.44829)
LONGTOU = (118.06512, 24.44709)


def xm_items():
    rows = [row("Siming", "city", *SIMING), row("思明区", "city", *SIMING),
            row("龙头社区", "area", *LONGTOU, 70), row("Gulangyu", "area", 118.06243, 24.44738, 70),
            row("内厝社区", "area", 118.05829, 24.45016, 70),
            row("Fu Yu", "area", 118.07462, 24.46249, 70), row("Kaiyuan", "area", 118.09196, 24.45895, 70),
            row("Lujiang", "area", 118.07678, 24.46759, 70)]
    # Gulangyu's lanes reach its east shore (118.0715); Xiamen's streets start at its west
    # shore (118.0765), 500 m of sea away, and run north and east.
    rows += street_chain((118.058, 24.444), (118.0715, 24.4475), step=0.002, name="Gulangyu Lane")
    rows += street_chain((118.060, 24.451), (118.070, 24.441), step=0.002, name="Longtou Road")
    rows += street_chain((118.0765, 24.4483), (118.10, 24.47), step=0.002, name="Lujiang Road")
    rows += street_chain((118.078, 24.445), (118.08, 24.47), step=0.002, name="Siming Road")
    return rows


def locations(req):
    return [(p["lon"], p["lat"]) for p in req["locations"]]


class ProbeTest(unittest.TestCase):
    def setUp(self):
        self.region = P.G.Boundary([QC_POLY])

    def test_centre_first_then_main_places_inside_the_region(self):
        got = P.probes(QC_BBOX, qc_items(), self.region)
        self.assertTrue(got[0][0].startswith("the centre of the box"))
        self.assertEqual(locations(got[0][1]), [(-68.465, 53.805), (-66.188, 55.57)])
        starts = [locations(req)[0] for _, req, _ in got[1:]]
        # Toronto and Ottawa lie outside Quebec's polygon: never a probe, although they come
        # first in the index (Toronto is what the check drove from, and failed, before).
        self.assertNotIn((-79.38393, 43.65348), starts)
        self.assertNotIn((-75.69011, 45.42088), starts)
        # Quebec and Montreal have the most streets around them; East Angus (none) comes last.
        self.assertEqual(starts, [(-71.20841, 46.81374), (-73.56981, 45.50318), (-71.65948, 45.48286)])
        self.assertIn("Quebec (-71.20841, 46.81374) to Saint-Jean-Baptiste", [label for label, *_ in got])

    def test_the_box_alone_still_leaves_out_a_place_outside_it(self):
        # No polygon (a hand-written profile): Toronto is south of the box, Ottawa inside it.
        got = P.probes(QC_BBOX, qc_items(), None, limit=5)
        starts = [locations(req)[0] for _, req, _ in got[1:]]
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

    def test_main_population_centres_first(self):
        got = P.probes(TW_BBOX, tw_items(), None)
        starts = [locations(req)[0] for _, req, _ in got[1:]]
        # Wuqiu has the most names (six) but three streets: the cities with the most
        # streets come first, and it is left out.
        self.assertEqual(starts, [(121.5654, 25.033), (120.3014, 22.6273), (119.5664, 23.5655)])
        self.assertNotIn(WUQIU, starts)
        self.assertIn("Taipei (121.56540, 25.03300) to Zhongzheng", [label for label, *_ in got])
        # By names alone (the rule before), Wuqiu came first.
        inside = P.places(tw_items(), P.G.bbox_boundary(*TW_BBOX))
        self.assertEqual(P.main_places(inside, 1)[0]["name"], "Wuqiu")

    def test_a_drive_stays_on_its_island(self):
        items = tw_items()
        inside = P.places(items, P.G.bbox_boundary(*TW_BBOX))
        grid = P.DataGrid(items, (TW_BBOX[1] + TW_BBOX[3]) / 2)
        wuqiu = next(p for p in inside if p["name"] == "Wuqiu")
        # Without the patches (the rule before): the village on the other islet, 2 km of sea away.
        self.assertEqual(P.drive_end(wuqiu, inside)[1]["name"], "Xiaoqiu Village")
        self.assertNotIn(grid.key(*XIAOQIU), grid.patch(*WUQIU))
        end, to = P.drive_end(wuqiu, inside, grid)
        # The farthest mapped point of Daqiu itself: a short drive, on the islet.
        self.assertEqual(end, (119.456, 24.99))
        self.assertEqual(to["name"], "a mapped point (119.45600, 24.99000)")
        self.assertLess(P.km(WUQIU, end), P.NEAR_MIN_KM)
        # Streets that reach the next place make it one patch: Magong drives to Huxi.
        magong = next(p for p in inside if p["name"] == "Magong")
        self.assertEqual(P.drive_end(magong, inside, grid)[1]["name"], "Huxi")
        # A place node without any streets around it keeps the old offset.
        lone = [row("Lone", "city", 120.0, 23.0)]
        a = P.places(lone, P.G.bbox_boundary(*TW_BBOX))
        self.assertEqual(P.drive_end(a[0], a, P.DataGrid(lone, 23.0)), ((120.0 + P.OFFSET[0], 23.0 + P.OFFSET[1]), None))

    def test_a_drive_across_a_narrow_strait_has_other_ends(self):
        items = xm_items()
        inside = P.places(items, P.G.bbox_boundary(*XM_BBOX))
        grid = P.DataGrid(items, (XM_BBOX[1] + XM_BBOX[3]) / 2)
        siming = next(p for p in inside if p["name"] == "Siming")
        # The patch grid cannot tell the islands apart: Gulangyu is on Siming's patch.
        self.assertIn(grid.key(*LONGTOU), grid.patch(*SIMING))
        self.assertEqual(P.drive_end(siming, inside, grid)[1]["name"], "龙头社区")
        ends = P.drive_ends(siming, inside, grid)
        # The nearest first; Gulangyu (270 m from 龙头社区) and 内厝社区 (770 m) are skipped as
        # too close to it; then the places of Xiamen, each 1 km or more from the ends before it.
        self.assertEqual([to["name"] for _, to in ends], ["龙头社区", "Fu Yu", "Kaiyuan"])
        self.assertEqual(len(ends), P.MAX_ENDS)
        for i, (a, _) in enumerate(ends):
            for b, _ in ends[:i]:
                self.assertGreaterEqual(P.km(a, b), P.END_SPREAD_KM)
        # Fewer places than ends: the farthest mapped point of the patch comes last.
        few = [r for r in items if r[0] not in ("Fu Yu", "Kaiyuan", "Lujiang")]
        fewer = P.places(few, P.G.bbox_boundary(*XM_BBOX))
        ends = P.drive_ends(next(p for p in fewer if p["name"] == "Siming"), fewer, P.DataGrid(few, 24.45))
        self.assertEqual(ends[0][1]["name"], "龙头社区")
        self.assertTrue(ends[-1][1]["name"].startswith("a mapped point"), ends)
        # The probes carry them: the drive, then its other ends.
        got = P.probes(XM_BBOX, items, None)
        label, req, more = got[1]
        self.assertEqual(label, "Siming (118.07780, 24.44829) to 龙头社区")
        self.assertEqual([lab for lab, _ in more], ["Siming (118.07780, 24.44829) to Fu Yu",
                                                     "Siming (118.07780, 24.44829) to Kaiyuan"])
        self.assertEqual({locations(r)[0] for _, r in more}, {SIMING})
        self.assertEqual(P.probes(XM_BBOX, items, None, ends=1)[1][2], [])
        self.assertEqual(got[0][2], [])  # the box's centre has one end

    def test_a_region_of_pieces_drives_inside_them(self):
        region = P.G.Boundary(DNH_PIECES)
        centre = ((DNH_BBOX[0] + DNH_BBOX[2]) / 2, (DNH_BBOX[1] + DNH_BBOX[3]) / 2)
        self.assertFalse(region.contains(*centre))  # the Arabian Sea off Daman (2026-12-11: "could not snap")
        got = P.probes(DNH_BBOX, dnh_items(), region)
        label, req, _ = got[0]
        self.assertTrue(label.startswith("the middle of the region's largest piece"), label)
        start, end = locations(req)
        self.assertTrue(P.G.Boundary([DNH_PIECES[3]]).contains(*start), start)  # Dadra and Nagar Haveli
        self.assertTrue(region.contains(*end), end)
        starts = sorted(locations(r)[0] for _, r, _ in got[1:])
        # Vapi and Una (Gujarat) lie in the box, not in the region: never a drive.
        self.assertEqual(starts, sorted([(73.0169, 20.2738), (72.8328, 20.417), (70.9874, 20.7141)]))
        # Without a polygon the box's centre stays the first drive.
        self.assertTrue(P.probes(DNH_BBOX, dnh_items(), None)[0][0].startswith("the centre of the box (72.04500"))
        # A concave piece whose centroid lies outside it: a point inside it is found.
        ell = [(0, 0), (3, 0), (3, 1), (1, 1), (1, 3), (0, 3)]
        mid = P.ring_middle(ell)
        self.assertTrue(P.G.Boundary([ell]).contains(*mid), mid)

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
            label, req = out[1].split("\t")[:2]
            self.assertTrue(label.startswith("Quebec (-71.20841, 46.81374) to Saint-Jean-Baptiste"), label)
            self.assertEqual(json.loads(req)["costing"], "auto")
            self.assertEqual(locations(json.loads(req)), [(-71.20841, 46.81374), (-71.22299, 46.80969)])
            p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "routing_probes.py"), "--bbox=1,1,0,0"],
                               capture_output=True, text=True)
            self.assertNotEqual(p.returncode, 0)


# A stand-in docker: `docker info` works; `docker run … valhalla_service CONFIG route JSON`
# answers like valhalla_service in OSRM format: a route on the side STUB_SIDE when the
# drive's start lies inside one of the boxes in STUB_ROADS ("w,s,e,n;w,s,e,n"), else
# NoSegment (no road within reach). With STUB_ISLANDS=1 every box is a road network of
# its own (an island): the drive's end snaps to the nearest box, and a drive whose end
# snaps to another box than its start gets NoRoute ("Impossible route between points").
DOCKER = r"""#!/usr/bin/env bash
if [[ "$1" == info ]]; then exit 0; fi
printf '%s\n' "${@: -1}" >> "$STUB_DIR/requests"
exec python3 -I -c '
import json, os, sys
req = json.loads(sys.argv[1])
(x, y), (ex, ey) = [(p["lon"], p["lat"]) for p in req["locations"]]
boxes = [tuple(map(float, b.split(","))) for b in filter(None, os.environ.get("STUB_ROADS", "").split(";"))]
def gap(b, px, py):
    w, s, e, n = b
    return max(w - px, 0, px - e) ** 2 + max(s - py, 0, py - n) ** 2
for box in boxes:
    if gap(box, x, y) == 0:
        if os.environ.get("STUB_ISLANDS") == "1" and min(boxes, key=lambda b: gap(b, ex, ey)) != box:
            print(json.dumps({"code": "NoRoute", "message": "Impossible route between points"}))
            sys.exit()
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

    def region(self, rid, items=None, side="right", poly=True, bbox=QC_BBOX, rings=(QC_POLY,)):
        lines = [f'REGION_NAME="{rid}"', f'BBOX="{",".join(map(str, bbox))}"',
                 'OSM_EXTRACT_URL="https://download.geofabrik.de/north-america/canada/quebec-latest.osm.pbf"',
                 f'DRIVING_SIDE="{side}"']
        if poly:
            lines.append(f"OSM_CLIP_POLY='../polys/{rid}.poly'")
            with open(os.path.join(self.catalog, "polys", rid + ".poly"), "w", encoding="utf-8") as f:
                f.write(poly_text(rid, rings))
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

    def test_an_islet_without_a_road_link_routes_on_itself(self):
        # Islands only: Wuqiu and Magong are the main places. Each box of roads is its own
        # network; before, Wuqiu's drive went to Xiaoqiu and failed the region.
        self.region("taiwan", tw_items(cities=False), poly=False, bbox=TW_BBOX)
        roads = "119.45,24.988,119.458,24.995;119.435,24.999,119.44,25.004;119.55,23.55,119.62,23.6"
        p = self.check("taiwan", roads=roads, STUB_ISLANDS="1")
        self.assertEqual(p.returncode, 0, p.stderr)
        # The centre of the box is in the mountains (no road here): tolerated, as before.
        self.assertIn("check taiwan: ok — 2 of 3 drives route", p.stderr)
        self.assertNotIn("Xiaoqiu", p.stderr)
        wuqiu = [r for r in self.requests() if locations(r)[0] == WUQIU]
        self.assertEqual([locations(r)[1] for r in wuqiu], [(119.456, 24.99)])

    def test_routing_tiles_missing_a_main_city_still_fail(self):
        self.region("taiwan", tw_items(), poly=False, bbox=TW_BBOX)
        taipei, kaohsiung, magong = "121.5,25.0,121.6,25.06", "120.28,22.6,120.32,22.7", "119.55,23.55,119.62,23.6"
        p = self.check("taiwan", roads=";".join((taipei, kaohsiung, magong)), STUB_ISLANDS="1")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("check taiwan: ok — 3 of 4 drives route", p.stderr)
        # Tiles without Taipei: the region fails, as it should.
        p = self.check("taiwan", roads=";".join((kaohsiung, magong)), STUB_ISLANDS="1")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("check taiwan: 1 of the 4 drives do not route (from Taipei (121.56540, 25.03300) to Zhongzheng)",
                      p.stderr)

    # Xiamen island's roads, and Gulangyu's (a network of its own: no road or car ferry).
    XIAMEN, GULANGYU = "118.074,24.44,118.12,24.5", "118.055,24.438,118.0725,24.455"

    def test_an_end_on_a_car_free_island_tries_the_next_end(self):
        self.region("china-fujian", xm_items(), poly=False, bbox=XM_BBOX)
        p = self.check("china-fujian", roads=";".join((self.XIAMEN, self.GULANGYU)), STUB_ISLANDS="1")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("check china-fujian: no route from Siming (118.07780, 24.44829) to 龙头社区: Impossible route "
                      "between points; trying the drive's next end", p.stderr)
        self.assertIn("check china-fujian: ok — 2 of 2 drives route", p.stderr)
        ends = [locations(r)[1] for r in self.requests() if locations(r)[0] == SIMING]
        self.assertEqual(ends, [LONGTOU, (118.07462, 24.46249)])

    def test_a_drive_whose_every_end_is_cut_off_fails(self):
        # Siming's streets joined to nothing (tiles that lost the links): each end is "impossible".
        self.region("china-fujian", xm_items(), poly=False, bbox=XM_BBOX)
        cut_off = "118.0775,24.448,118.0781,24.4486"
        p = self.check("china-fujian", roads=";".join((cut_off, self.XIAMEN, self.GULANGYU)), STUB_ISLANDS="1")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("no route from Siming (118.07780, 24.44829) to Kaiyuan: Impossible route between points\n",
                      p.stderr)
        self.assertIn("check china-fujian: 1 of the 2 drives do not route (from Siming (118.07780, 24.44829) to "
                      "龙头社区 (and 2 other ends))", p.stderr)
        self.assertEqual(len([r for r in self.requests() if locations(r)[0] == SIMING]), 3)

    def test_no_road_near_a_drive_fails_without_trying_other_ends(self):
        # Routing tiles without Siming's part of Xiamen (the box's centre, east of it, is still
        # there): "could not snap", not "impossible": no other end is tried.
        self.region("china-fujian", xm_items(), poly=False, bbox=XM_BBOX)
        p = self.check("china-fujian", roads=";".join(("118.09,24.44,118.11,24.46", self.GULANGYU)), STUB_ISLANDS="1")
        self.assertNotEqual(p.returncode, 0)
        self.assertIn("1 of the 2 drives do not route (from Siming (118.07780, 24.44829) to 龙头社区)", p.stderr)
        self.assertNotIn("trying the drive's next end", p.stderr)
        self.assertEqual(len([r for r in self.requests() if locations(r)[0] == SIMING]), 1)

    def test_a_region_of_pieces(self):
        self.region("dnh", dnh_items(), side="left", bbox=DNH_BBOX, rings=DNH_PIECES)
        p = self.check("dnh", roads=";".join(",".join(f"{v}" for v in (r[0][0], r[0][1], r[2][0], r[2][1]))
                                             for r in DNH_PIECES), side="left")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertIn("check dnh: ok — 4 of 4 drives route", p.stderr)
        self.assertNotIn("the centre of the box", p.stderr)
        start = locations(self.requests()[0])[0]
        self.assertTrue(P.G.Boundary([DNH_PIECES[3]]).contains(*start), start)

    def test_each_region_reads_its_own_profile(self):
        self.region("canada-quebec", qc_items())
        self.region("left-quebec", qc_items(), side="left")
        p = self.check("canada-quebec", "left-quebec", roads=self.QC_ROADS)
        self.assertIn("check canada-quebec: ok", p.stderr)
        self.assertIn("check left-quebec: driving side is 'right', the profile says 'left'", p.stderr)
        self.assertIn("routing check failed for: left-quebec", p.stderr)


if __name__ == "__main__":
    unittest.main()
