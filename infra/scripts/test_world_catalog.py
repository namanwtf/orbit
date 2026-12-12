#!/usr/bin/env python3
"""Tests for world_catalog.py on a small fixture in the format of Geofabrik's
index (fixtures/geofabrik-index-v1.json: a few dozen entries with Geofabrik's
ids, URL scheme and fields, boxes for geometries). Standard library only.

    python3 -I infra/scripts/test_world_catalog.py
"""
import datetime as dt
import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest
import unittest.mock

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "world_catalog.py")
FIXTURE = os.path.join(HERE, "fixtures", "geofabrik-index-v1.json")
POLYS = os.path.join(HERE, "fixtures", "polys")
INFRA = os.path.dirname(HERE)
# A path under download.openstreetmap.fr/extracts/ (without -latest.osm.pbf).
OSMFR_PATH = r"^[a-z]+(-[a-z]+)?(/[a-z0-9_-]+)*$"

spec = importlib.util.spec_from_file_location("world_catalog", SCRIPT)
wc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(wc)


def run(*args):
    # The fixture's world without BORDER_SPLITS (japan-kanto stays whole) unless
    # a test asks for borders (BorderSplitTest).
    if args and args[0] == "build" and "--borders" not in args:
        args = (*args, "--borders", "")
    p = subprocess.run([sys.executable, "-I", SCRIPT, *args], capture_output=True, text=True)
    return p.returncode, p.stderr


class CatalogTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.out = os.path.join(cls.tmp.name, "catalog")
        rc, err = run("build", "--index", FIXTURE, "--polys", POLYS, "--reserved", os.path.join(INFRA, "regions"),
                      "--out-dir", cls.out)
        assert rc == 0, err
        cls.err = err
        with open(os.path.join(cls.out, "catalog.json"), encoding="utf-8") as f:
            cls.catalog = json.load(f)
        cls.by_id = {r["id"]: r for r in cls.catalog["regions"]}

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_one_region_per_country_split_where_listed(self):
        ids = set(self.by_id)
        # Whole countries.
        for rid in ("austria", "switzerland", "kenya", "taiwan", "malta", "new-zealand"):
            self.assertIn(rid, ids)
        # The Netherlands by province (too big for one pack).
        self.assertNotIn("netherlands", ids)
        provinces = sorted(r for r in ids if r.startswith("netherlands-"))
        self.assertEqual(provinces, ["netherlands-" + p for p in (
            "drenthe", "flevoland", "friesland", "gelderland", "groningen", "limburg", "noord-brabant",
            "noord-holland", "overijssel", "utrecht", "zeeland", "zuid-holland")])
        # Split countries: their sub-regions instead, recursively where listed.
        for rid in ("germany", "germany-bayern", "india", "japan", "us", "us-california", "great-britain",
                    "great-britain-england", "russia", "france", "china", "canada"):
            self.assertNotIn(rid, ids)
        for rid in ("germany-bayern-oberbayern", "germany-bayern-niederbayern", "germany-berlin",
                    "germany-baden-wuerttemberg", "india-northern-zone", "india-southern-zone", "japan-kanto",
                    "us-california-norcal", "us-california-socal", "us-georgia", "great-britain-england-kent",
                    "great-britain-scotland", "russia-central-fed-district", "france-ile-de-france",
                    "canada-ontario"):
            self.assertIn(rid, ids)
        # A listed country without sub-regions in the index stays whole.
        self.assertIn("australia", ids)
        self.assertIn("antarctica", ids)

    def test_china_by_province_from_openstreetmap_fr(self):
        china = [r for r in self.catalog["regions"] if r["parent"] == "china"]
        self.assertEqual(len(china), 31)
        gd = self.by_id["china-guangdong"]
        self.assertEqual(gd["source"]["url"], "https://download.openstreetmap.fr/extracts/asia/china/guangdong.osm.pbf")
        self.assertEqual(gd["source"]["path"], "asia/china/guangdong")
        self.assertEqual((gd["country"], gd["driving_side"], gd["languages"]), ("CN", "right", "en,zh"))
        self.assertEqual(gd["release"], "packs-asia-china")
        # Hong Kong and Macao: their own countries, left-hand traffic.
        for rid, code in (("hong-kong", "HK"), ("macau", "MO")):
            r = self.by_id[rid]
            self.assertEqual((r["country"], r["driving_side"], r["parent"], r["release"]), (code, "left", None, "packs-asia"))
        self.assertEqual(self.by_id["macau"]["valhalla_name"], "Macao")

    def test_groupings_skipped_and_real_multi_country_extracts_kept(self):
        for rid in ("dach", "alps", "britain-and-ireland", "us-west"):
            self.assertNotIn(rid, self.by_id)
        msb = self.by_id["malaysia-singapore-brunei"]
        self.assertEqual((msb["country"], msb["countries"], msb["driving_side"]), ("", ["MY", "SG", "BN"], "left"))
        self.assertEqual((msb["admin_country"], msb["valhalla_name"]), ("MY", "Malaysia"))
        gcc = self.by_id["gcc-states"]
        self.assertEqual((gcc["country"], gcc["driving_side"], gcc["admin_country"]), ("", "right", "BH"))
        ini = self.by_id["ireland-and-northern-ireland"]
        self.assertEqual((ini["countries"], ini["driving_side"]), (["IE", "GB"], "left"))

    def test_south_east_asia_is_a_grouping(self):
        # Geofabrik's South-East Asia (asia/sea) has no ISO codes, so the
        # coverage rule cannot see that its countries are regions already:
        # GROUPINGS skips it (built whole, its map and routing files were over
        # GitHub's 2 GiB asset limit).
        self.assertIn("sea", wc.GROUPINGS)
        self.assertNotIn("sea", self.by_id)
        self.assertIn("thailand", self.by_id)
        self.assertIn("malaysia-singapore-brunei", self.by_id)
        self.assertNotIn("sea:", self.err)

    def test_code_less_aggregates_are_reported(self):
        with open(FIXTURE, encoding="utf-8") as f:
            data = json.load(f)
        # Matched by the region id (the extract's path) too, whatever the index id.
        renamed = json.loads(json.dumps(data))
        for feat in renamed["features"]:
            if feat["properties"]["id"] == "sea":
                feat["properties"]["id"] = "south-east-asia"
        self.assertTrue(wc.Index(renamed).is_grouping("south-east-asia"))
        # Without its GROUPINGS entry, build keeps it but says what it duplicates.
        with unittest.mock.patch.object(wc, "GROUPINGS", wc.GROUPINGS - {"sea"}):
            index = wc.Index(data)
            self.assertFalse(index.is_grouping("sea"))
            self.assertEqual(wc.aggregate_cover(index, "sea"), ["malaysia-singapore-brunei", "thailand"])
            regions, problems, fatal = wc.build_catalog(index, POLYS, borders_dir="")
            self.assertIn("sea", {r["id"] for r in regions})
            self.assertIn("sea: no ISO code in the index, and its area lies in 2 smaller extracts "
                          "(malaysia-singapore-brunei thailand) that are regions too: one of Geofabrik's groupings? "
                          "Built, it repeats their data; list it in GROUPINGS in world_catalog.py", problems)
            self.assertEqual(fatal, [])
            # Part of its area in no other extract: not an aggregate.
            extra = json.loads(json.dumps(data))
            for feat in extra["features"]:
                if feat["properties"]["id"] == "sea":
                    feat["geometry"]["coordinates"].append([[[120, 10], [126, 10], [126, 18], [120, 18], [120, 10]]])
            self.assertEqual(wc.aggregate_cover(wc.Index(extra), "sea"), [])
        # An entry without codes inside a bigger one (the Azores in Portugal)
        # is no aggregate.
        island = {"type": "Feature", "properties": {"id": "islet", "parent": "asia", "name": "Islet", "urls": {
            "pbf": "https://download.geofabrik.de/asia/islet-latest.osm.pbf"}}, "geometry": {
            "type": "Polygon", "coordinates": [[[100, 10], [101, 10], [101, 11], [100, 11], [100, 10]]]}}
        index = wc.Index({"features": data["features"] + [island]})
        self.assertEqual(wc.aggregate_cover(index, "islet"), [])
        self.assertAlmostEqual(wc.rings_area([(False, [(0, 0), (2, 0), (2, 1), (0, 1)]),
                                              (True, [(0, 0), (1, 0), (1, 1), (0, 1)])]), 1.0, places=3)

    def test_driving_side(self):
        left = ("great-britain-scotland", "india-northern-zone", "japan-kanto", "kenya", "australia", "fiji",
                "malta", "isle-of-man", "sri-lanka", "new-zealand", "us-virgin-islands", "hong-kong")
        right = ("netherlands-utrecht", "germany-berlin", "us-georgia", "china-beijing", "taiwan", "somalia",
                 "russia-central-fed-district", "canada-ontario", "france-ile-de-france", "georgia")
        for rid in left:
            self.assertEqual(self.by_id[rid]["driving_side"], "left", rid)
        for rid in right:
            self.assertEqual(self.by_id[rid]["driving_side"], "right", rid)
        self.assertEqual(self.by_id["antarctica"]["driving_side"], "")
        # A territory with its own ISO code inside a split country.
        vi = self.by_id["us-virgin-islands"]
        self.assertEqual((vi["country"], vi["valhalla_name"]), ("VI", "United States Virgin Islands"))

    def test_valhalla_names(self):
        # Left-hand countries must use the exact name in Valhalla's admin rules.
        self.assertEqual(self.by_id["fiji"]["valhalla_name"], "Viti")
        self.assertEqual(self.by_id["great-britain-england-kent"]["valhalla_name"], "United Kingdom")
        # Valhalla drops an admin_level 2 boundary named "France".
        self.assertEqual(self.by_id["france-ile-de-france"]["valhalla_name"], "Metropolitan France")
        self.assertEqual(self.by_id["us-georgia"]["valhalla_name"], "United States")
        self.assertEqual(self.by_id["somalia"]["valhalla_name"], "Somalia")
        for code, name in wc.LEFT_HAND.items():
            self.assertEqual(wc.VALHALLA_NAMES[code], name, code)

    def test_languages(self):
        self.assertEqual(self.by_id["switzerland"]["languages"], "en,de,fr,it")
        self.assertEqual(self.by_id["india-southern-zone"]["languages"], "en,hi")
        self.assertEqual(self.by_id["great-britain-scotland"]["languages"], "en")
        self.assertEqual(self.by_id["antarctica"]["languages"], "en")
        for r in self.catalog["regions"]:
            langs = r["languages"].split(",")
            self.assertEqual(langs[0], "en")
            self.assertLessEqual(len(langs), wc.MAX_LANGUAGES)
            self.assertEqual(len(langs), len(set(langs)))

    def test_ids_are_url_safe_unique_and_from_paths(self):
        for r in self.catalog["regions"]:
            self.assertRegex(r["id"], r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
            self.assertLessEqual(len(r["id"]), 64)
        # Same Geofabrik file name, different places.
        self.assertEqual(self.by_id["georgia"]["country"], "GE")
        self.assertEqual(self.by_id["us-georgia"]["country"], "US")
        self.assertIn("guinea", self.by_id)
        self.assertIn("guinea-bissau", self.by_id)
        self.assertEqual(self.by_id["germany-bayern-oberbayern"]["source"]["path"], "europe/germany/bayern/oberbayern")
        self.assertEqual(self.by_id["russia-central-fed-district"]["continent"], "europe")

    def test_ids_are_stable(self):
        with tempfile.TemporaryDirectory() as d:
            rc, err = run("build", "--index", FIXTURE, "--polys", POLYS, "--out-dir", d)
            self.assertEqual(rc, 0, err)
            with open(os.path.join(d, "catalog.json"), encoding="utf-8") as f:
                again = json.load(f)
        self.assertEqual(again["regions"], self.catalog["regions"])
        # Reordering the index changes nothing either.
        with open(FIXTURE, encoding="utf-8") as f:
            data = json.load(f)
        data["features"].reverse()
        index = wc.Index(data)
        regions, _problems, fatal = wc.build_catalog(index, POLYS, borders_dir=None)
        self.assertEqual(fatal, [])
        self.assertEqual([r["id"] for r in regions], [r["id"] for r in self.catalog["regions"]])

    def test_parent_and_path(self):
        ob = self.by_id["germany-bayern-oberbayern"]
        self.assertEqual((ob["parent"], ob["path"], ob["country_name"]), ("germany-bayern", ["Germany", "Bayern"], "Germany"))
        kent = self.by_id["great-britain-england-kent"]
        self.assertEqual((kent["parent"], kent["path"]), ("great-britain-england", ["United Kingdom", "England"]))
        self.assertEqual(self.by_id["us-georgia"]["path"], ["United States"])
        self.assertEqual(self.by_id["kenya"]["parent"], None)
        self.assertEqual(self.by_id["kenya"]["path"], [])
        nh = self.by_id["netherlands-noord-holland"]
        self.assertEqual((nh["parent"], nh["path"], nh["country"], nh["release"]),
                         ("netherlands", ["Netherlands"], "NL", "packs-europe-netherlands"))

    def test_bboxes(self):
        for r in self.catalog["regions"]:
            w, s, e, n = r["bbox"]
            self.assertTrue(-180 <= w < e <= 180 and -90 <= s < n <= 90, r["id"])
        self.assertEqual(self.by_id["netherlands-noord-holland"]["bbox"], [4.49, 52.16, 5.38, 53.21])
        # From the .poly file (the index entry has no geometry), holes included.
        berlin = self.by_id["germany-berlin"]
        self.assertEqual((berlin["bbox"], berlin["bbox_from"]), ([13.08, 52.33, 13.77, 52.68], "poly"))
        # Boundaries across the antimeridian keep their larger side.
        fiji = self.by_id["fiji"]
        self.assertTrue(fiji["antimeridian"])
        self.assertEqual(fiji["bbox"], [176.8, -19.3, 180.0, -12.4])
        fe = self.by_id["russia-far-eastern-fed-district"]
        self.assertTrue(fe["antimeridian"])
        self.assertEqual(fe["bbox"][0], 105.5)
        self.assertFalse(self.by_id["new-zealand"]["antimeridian"])
        self.assertEqual(self.by_id["antarctica"]["bbox"], [-180.0, -90.0, 180.0, -60.0])

    def test_bbox_helpers(self):
        self.assertEqual(wc.bbox_of_points([10, 20], [1, 2]), ([10, 1, 20, 2], False))
        box, wrapped = wc.bbox_of_points([170, 175, 179, -179, -178], [0, 1, 2, 3, 4])
        self.assertTrue(wrapped)
        self.assertEqual(box, [170, 0, 179, 2])
        self.assertEqual(wc.round_bbox([4.701, 52.27, 5.0999, 32.2]), [4.7, 52.27, 5.1, 32.2])
        self.assertEqual(wc.poly_points("x\n1\n\t1.5\t2.5\nEND\nEND\n"), ([1.5], [2.5]))

    def test_releases_fit_github_limits(self):
        per = {}
        for r in self.catalog["regions"]:
            self.assertRegex(r["release"], r"^packs-[a-z0-9-]+$")
            per[r["release"]] = per.get(r["release"], 0) + 1
        self.assertTrue(all(n * wc.ASSETS_PER_REGION <= 1000 for n in per.values()), per)
        self.assertEqual(self.by_id["kenya"]["release"], "packs-africa")
        self.assertEqual(self.by_id["germany-berlin"]["release"], "packs-europe-germany")
        self.assertEqual(self.by_id["us-virgin-islands"]["release"], "packs-north-america-us")
        # Too many regions for one release is an error, not a silent overflow.
        with open(FIXTURE, encoding="utf-8") as f:
            index = wc.Index(json.load(f))
        orig = wc.MAX_REGIONS_PER_RELEASE
        try:
            wc.MAX_REGIONS_PER_RELEASE = 30  # packs-asia-china has 31
            _r, _problems, fatal = wc.build_catalog(index, POLYS, borders_dir=None)
        finally:
            wc.MAX_REGIONS_PER_RELEASE = orig
        self.assertEqual(len(fatal), 1)
        self.assertIn("release packs-asia-china: 31 regions", fatal[0])
        # Two builds of a region are kept while a rebuild is published: a warning, not an error.
        orig = wc.COMFORTABLE_REGIONS_PER_RELEASE
        try:
            wc.COMFORTABLE_REGIONS_PER_RELEASE = 30
            _r, problems, fatal = wc.build_catalog(index, POLYS, borders_dir=None)
        finally:
            wc.COMFORTABLE_REGIONS_PER_RELEASE = orig
        self.assertEqual(fatal, [])
        self.assertTrue(any(p.startswith("packs-asia-china: 31 regions") for p in problems), problems)

    def test_missing_boundary(self):
        rc, err = run("build", "--index", FIXTURE, "--out-dir", os.path.join(self.tmp.name, "nopoly"))
        self.assertEqual(rc, 0, err)
        self.assertIn("germany-berlin: no boundary", err)
        rc, err = run("build", "--index", FIXTURE, "--strict", "--out-dir", os.path.join(self.tmp.name, "strict"))
        self.assertEqual(rc, 1)

    def test_reserved_ids(self):
        with tempfile.TemporaryDirectory() as d:
            reserved = os.path.join(d, "regions")
            os.makedirs(reserved)
            open(os.path.join(reserved, "kenya.env"), "w").close()
            rc, err = run("build", "--index", FIXTURE, "--polys", POLYS, "--reserved", reserved,
                          "--out-dir", os.path.join(d, "out"))
        self.assertEqual(rc, 1)
        self.assertIn("kenya: clashes with a hand-written profile", err)
        # The real hand-written profiles never clash.
        self.assertNotIn("clashes", self.err)

    def test_roadless_territories_are_left_out(self):
        # The fixture has none of them: nothing is left out, and catalog.json says so.
        self.assertEqual(self.catalog["left_out"], [])
        self.assertNotIn("left out:", self.err)
        for rid in wc.NO_ROADS:
            self.assertNotIn(rid, self.by_id)
        regions = list(self.catalog["regions"])
        kept, left = wc.leave_out_roadless(regions, {"malta": "Malta: a stand-in for this test"})
        self.assertEqual(left, [{"id": "malta", "name": "Malta", "reason": "Malta: a stand-in for this test"}])
        self.assertEqual(len(kept), len(regions) - 1)
        self.assertNotIn("malta", [r["id"] for r in kept])
        self.assertEqual(wc.leave_out_roadless(regions)[0], regions)

    def test_the_roadless_list(self):
        # Valid catalog ids (from the extract paths australia-oceania/australia/heard-mcdonald,
        # australia-oceania/ile-de-clipperton, …), each with its evidence, and never a
        # hand-written region.
        self.assertEqual(sorted(wc.NO_ROADS), ["australia-ashmore-cartier", "australia-coral-sea-islands",
                                               "australia-heard-mcdonald", "ile-de-clipperton"])
        hand = {f[:-4] for f in os.listdir(os.path.join(INFRA, "regions")) if f.endswith(".env")}
        for rid, reason in wc.NO_ROADS.items():
            self.assertIsNone(wc.id_problem(rid), rid)
            self.assertNotIn(rid, hand)
            self.assertIn("uninhabited", reason)
            self.assertRegex(reason, r"no (routable way|road)")

    def test_profiles_source_in_bash_and_config(self):
        prof = os.path.join(self.out, "regions")
        self.assertEqual(sorted(f[:-4] for f in os.listdir(prof)), sorted(self.by_id))
        script = 'source "$1"; printf "%s\\n" "$REGION_NAME" "$BBOX" "$COUNTRY" "$COUNTRY_NAME" "$DRIVING_SIDE" ' \
                 '"$MAP_LANGUAGES" "$CLIP" "$PACK_RELEASE" "$REGION_PATH" "$OSM_EXTRACT_URL"'
        out = subprocess.run(["bash", "-c", script, "_", os.path.join(prof, "france-provence-alpes-cote-d-azur.env")],
                             capture_output=True, text=True, check=True, env={}).stdout.splitlines()
        self.assertEqual(out, ["Provence Alpes-Côte-d'Azur", "4.23,42.98,7.72,45.13", "FR", "Metropolitan France",
                               "right", "en,fr", "0", "packs-europe-france", "France",
                               "https://download.geofabrik.de/europe/france/provence-alpes-cote-d-azur-latest.osm.pbf"])
        # Through config.sh, as every pipeline script reads it.
        script = ('source "$1"; printf "%s\\n" "$REGION_PROFILE" "$BBOX" "$CLIP" "$ADMIN_COUNTRY" '
                  '"$ADMIN_COUNTRY_NAME" "$COUNTRY" "$PACK_RELEASE"')
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "REGION": "malaysia-singapore-brunei",
               "CATALOG_DIR": self.out, "DATA_DIR": os.path.join(self.tmp.name, "data")}
        out = subprocess.run(["bash", "-c", script, "_", os.path.join(HERE, "config.sh")],
                             capture_output=True, text=True, check=True, env=env).stdout.splitlines()
        self.assertEqual(out, [os.path.join(prof, "malaysia-singapore-brunei.env"), "99.6,0.85,119.3,7.4", "0",
                               "MY", "Malaysia", "", "packs-asia"])
        # No driving side to check (Antarctica): the routing check is off.
        with open(os.path.join(prof, "antarctica.env"), encoding="utf-8") as f:
            self.assertIn('CHECK_ROUTING="0"', f.read())
        with open(os.path.join(prof, "kenya.env"), encoding="utf-8") as f:
            kenya_env = f.read()
        self.assertNotIn("CHECK_ROUTING", kenya_env)
        # The country-level extract is named, for the loose containment check, as well as being the
        # last candidate; a region whose extract is on openstreetmap.fr already has none.
        self.assertIn("OSMFR_COUNTRY_CANDIDATE=", kenya_env)
        country = [l for l in kenya_env.splitlines() if l.startswith("OSMFR_COUNTRY_CANDIDATE=")][0].split("=", 1)[1]
        cands = [l for l in kenya_env.splitlines() if l.startswith("OSMFR_CANDIDATES=")][0].split("=", 1)[1]
        self.assertTrue(country.strip("'\"") and cands.strip("'\"").endswith(country.strip("'\"")), (country, cands))
        # A hand-written profile keeps working, and wins over the catalog.
        env["REGION"] = "amsterdam"
        out = subprocess.run(["bash", "-c", script, "_", os.path.join(HERE, "config.sh")],
                             capture_output=True, text=True, check=True, env=env).stdout.splitlines()
        self.assertEqual(out, [os.path.join(INFRA, "regions", "amsterdam.env"), "4.70,52.27,5.10,52.46", "1",
                               "NL", "Netherlands", "NL", "packs-latest"])
        # The fallback settings, with the region's polygon found next to the catalog.
        script = 'source "$1"; printf "%s\\n" "$OSMFR_CANDIDATES" "$OSM_FALLBACK" "$OSM_CLIP_POLY" "$OSM_SOURCE"'
        env["REGION"] = "japan-kanto"
        out = subprocess.run(["bash", "-c", script, "_", os.path.join(HERE, "config.sh")],
                             capture_output=True, text=True, check=True, env=env).stdout.splitlines()
        self.assertEqual(out[:2], ["asia/japan/kanto|asia/japan", "parent osmfr"])
        self.assertEqual(os.path.realpath(out[2]), os.path.realpath(os.path.join(self.out, "polys", "japan-kanto.poly")))
        self.assertTrue(os.path.isfile(out[2]))
        self.assertEqual(out[3], "auto")

    def test_osmfr_fallback_for_every_region(self):
        table = wc.load_osmfr_table()
        # Every country code the catalog produces is either mapped to openstreetmap.fr
        # extracts or explicitly marked absent, and there is no warning about a missing one.
        codes = {c for r in self.catalog["regions"] for c in r["countries"]}
        self.assertEqual(sorted(c for c in codes if c not in table["countries"] and c not in table["absent"]), [])
        self.assertNotIn("no openstreetmap.fr extract for", self.err)
        self.assertEqual(sorted(set(table["countries"]) & set(table["absent"])), [])
        for code, why in table["absent"].items():
            self.assertRegex(code, r"^[A-Z]{2}$")
            self.assertTrue(why.strip(), code)
        owners = {}
        for code, value in table["countries"].items():
            self.assertRegex(code, r"^[A-Z]{2}$")
            paths = value.split()
            self.assertEqual(" ".join(paths), value, code)  # one or more paths, one space apart
            self.assertEqual(wc.merged(paths), paths, code)  # no repeats, none inside another
            for path in paths:
                self.assertRegex(path, OSMFR_PATH)
                owners.setdefault(path, []).append(code)
        # A path is one country's, except a continent shared by countries without an extract of their own.
        self.assertEqual({p: c for p, c in owners.items() if len(c) > 1 and "/" in p}, {})
        for r in self.catalog["regions"]:
            fb = r["fallback"]
            if r["source"]["provider"] != "geofabrik":
                self.assertIsNone(fb, r["id"])  # China's provinces: on openstreetmap.fr already
                continue
            if not r["countries"]:
                self.assertIsNone(fb, r["id"])  # Antarctica
                continue
            with open(os.path.join(self.out, "regions", r["id"] + ".env"), encoding="utf-8") as f:
                prof = f.read()
            self.assertIn(f'OSM_EXTRACT_URL="{r["source"]["url"]}"', prof)
            if any(c in table["absent"] for c in r["countries"]):
                # No country level for a code openstreetmap.fr lacks; here nothing smaller either.
                self.assertIsNone(fb, r["id"])
                self.assertIn('OSM_FALLBACK="parent"', prof)
                self.assertIn('OSMFR_CANDIDATES=""', prof)
                self.assertIn('OSMFR_COUNTRY_CANDIDATE=""', prof)
                continue
            # The country level (every code's extract, merged) is the last, safest candidate.
            self.assertEqual(fb["candidates"][-1], wc.merged([p for c in r["countries"]
                                                              for p in table["countries"][c].split()]), r["id"])
            self.assertEqual(fb["country"], fb["candidates"][-1], r["id"])
            self.assertEqual(fb["poly"], f"polys/{r['id']}.poly")
            # The region's polygon, written for every Geofabrik region.
            with open(os.path.join(self.out, fb["poly"]), encoding="utf-8") as f:
                rings = wc.poly_rings(f.read())
            lons = [x for _hole, pts in rings for x, _y in pts]
            lats = [y for _hole, pts in rings for _x, y in pts]
            box, _wrapped = wc.bbox_of_points(lons, lats)
            self.assertEqual(wc.round_bbox(box), r["bbox"], r["id"])
            self.assertIn(f'OSM_CLIP_POLY="../polys/{r["id"]}.poly"', prof)
            self.assertIn('OSM_FALLBACK="parent osmfr"', prof)
            # Every candidate is an extract openstreetmap.fr has.
            for alt in fb["candidates"]:
                for p in alt:
                    self.assertIn(p, table["paths"], r["id"])
        # Same-named sub-regions first where known, then the country.
        cands = {rid: self.by_id[rid]["fallback"]["candidates"] for rid in self.by_id if self.by_id[rid]["fallback"]}
        us = ["north-america/us-midwest", "north-america/us-northeast", "north-america/us-south", "north-america/us-west"]
        self.assertEqual(cands["japan-kanto"], [["asia/japan/kanto"], ["asia/japan"]])
        self.assertEqual(cands["brazil-sudeste"], [["south-america/brazil/southeast"], ["south-america/brazil"]])
        self.assertEqual(cands["kenya"], [["africa/kenya"]])
        self.assertEqual(cands["india-northern-zone"], [["asia/india"]])
        self.assertEqual(cands["germany-bayern-oberbayern"], [["europe/germany"]])
        # A US state: its census region's directory on openstreetmap.fr (no norcal there), the
        # census region, then the four census regions merged (there is no north-america/us).
        self.assertEqual(cands["us-california-norcal"], [["north-america/us-west/california"],
                                                         ["north-america/us-west"], us])
        self.assertEqual(cands["us-georgia"], [["north-america/us-south/georgia"], ["north-america/us-south"], us])
        self.assertEqual(cands["georgia"], [["asia/georgia"]])
        self.assertEqual(cands["us-virgin-islands"], [["central-america/united_states_virgin_islands"]])
        self.assertEqual(cands["gcc-states"], [["asia/bahrain", "asia/kuwait", "asia/oman", "asia/qatar",
                                                "asia/saudi_arabia", "asia/united_arab_emirates"]])
        self.assertEqual(cands["ireland-and-northern-ireland"],
                         [["europe/ireland", "europe/united_kingdom/northern_ireland"],
                          ["europe/ireland", "europe/united_kingdom"]])
        # Great Britain is europe/united_kingdom there, with England's regions but no counties,
        # Scotland or Wales: only names it lists are kept.
        self.assertEqual(cands["great-britain-england-greater-london"],
                         [["europe/united_kingdom/england/greater_london"], ["europe/united_kingdom/england"],
                          ["europe/united_kingdom"]])
        self.assertEqual(cands["great-britain-england-kent"],
                         [["europe/united_kingdom/england"], ["europe/united_kingdom"]])
        self.assertEqual(cands["great-britain-scotland"], [["europe/united_kingdom"]])
        self.assertEqual(cands["france-ile-de-france"], [["europe/france/ile_de_france"], ["europe/france"]])
        self.assertEqual(cands["canada-ontario"], [["north-america/canada/ontario"], ["north-america/canada"]])
        # Renamed or split there.
        self.assertEqual(cands["fiji"], [["oceania/fiji_east", "oceania/fiji_west"]])
        # No country extract there: the continent (at most ~20 GB).
        self.assertEqual(cands["somalia"], [["africa"]])
        self.assertEqual(cands["guinea-bissau"], [["africa"]])
        self.assertEqual(cands["sri-lanka"], [["asia"]])
        self.assertEqual(cands["taiwan"], [["asia"]])
        self.assertEqual(cands["new-zealand"], [["oceania"]])
        # A European country openstreetmap.fr lacks: no fallback (Europe is 41 GB), and no warning.
        for rid in ("malta", "isle-of-man"):
            self.assertIn(rid, self.by_id)
            self.assertIsNone(self.by_id[rid]["fallback"], rid)
            self.assertNotIn(f"{rid}:", self.err)
        # Regions not in the fixture: the two of the failed run, the two that kept failing
        # (estonia: none; nepal: Asia), and paths of the table's other kinds.
        for rid, path, countries, want in (
                ("japan-chugoku", "asia/japan/chugoku", ["JP"], [["asia/japan/chugoku"], ["asia/japan"]]),
                ("brazil-nordeste", "south-america/brazil/nordeste", ["BR"],
                 [["south-america/brazil/northeast"], ["south-america/brazil"]]),
                ("estonia", "europe/estonia", ["EE"], []),
                ("nepal", "asia/nepal", ["NP"], [["asia"]]),
                ("ukraine", "europe/ukraine", ["UA"], [table["countries"]["UA"].split()]),
                ("russia-crimean-fed-district", "russia/crimean-fed-district", ["RU"],
                 [["europe/ukraine/crimea", "europe/ukraine/sevastopol"], ["russia"]]),
                ("us-new-york", "north-america/us/new-york", ["US"],
                 [["north-america/us-northeast/new-york"], ["north-america/us-northeast"], us]),
                ("x", "north-america/us/new-york/new-york-city", ["US"],
                 [["north-america/us-northeast/new-york/new_york_city"], ["north-america/us-northeast/new-york"],
                  ["north-america/us-northeast"], us]),
                ("us-ohio", "north-america/us/ohio", ["US"], [["north-america/us-midwest"], us]),
                ("us-alaska", "north-america/us/alaska", ["US"], [["north-america"], us]),
                ("x", "south-america/x", ["BO", "PE"], [["south-america"]]),
                ("x", "south-america/x", ["AR", "UY"], [["south-america"]]),
                ("x", "europe/x", ["AT", "SI"], []),
                ("x", "africa/x", ["ZZ"], [])):
            got, missing = wc.osmfr_candidates({"id": rid, "source": {"path": path}, "countries": countries}, table)
            self.assertEqual(got, want, rid)
            self.assertEqual(missing, ["ZZ"] if countries == ["ZZ"] else [], rid)
        # openstreetmap.fr's europe/ukraine cannot be downloaded: Ukraine is its 27 parts merged.
        self.assertNotIn("europe/ukraine", table["paths"])
        self.assertEqual(len(table["countries"]["UA"].split()), 27)
        self.assertTrue(all(p.startswith("europe/ukraine/") for p in table["countries"]["UA"].split()))
        # Absent: no fallback and no problem; a code the table lacks: reported.
        problems = []
        r = {"id": "estonia", "source": {"path": "europe/estonia"}, "countries": ["EE"]}
        wc.fallback(r, table, problems)
        self.assertEqual((r["fallback"], problems), (None, []))
        r = {"id": "x", "source": {"path": "africa/x"}, "countries": ["ZZ"]}
        wc.fallback(r, table, problems)
        self.assertIsNone(r["fallback"])
        self.assertEqual(len(problems), 1)
        self.assertIn("x: no openstreetmap.fr extract for ZZ", problems[0])
        # Every path the hand-written profiles fall back to is listed as downloaded.
        for f in os.listdir(os.path.join(INFRA, "regions")):
            if f.endswith(".env"):
                for path in wc.read_profile(os.path.join(INFRA, "regions", f)).get("OSMFR_PATHS", "").split():
                    self.assertIn(path, table["downloaded"], f)

    def test_osmfr_table_paths_exist(self):
        # Every path the table names is in osmfr-paths.txt, the extracts listed on
        # download.openstreetmap.fr; so are the hand-written profiles' and the splits'.
        table = wc.load_osmfr_table()
        listed = table["paths"]
        self.assertGreater(len(listed), 1000)
        for p in listed:
            self.assertRegex(p, OSMFR_PATH)
        with open(os.path.join(INFRA, "regions", "osmfr-paths.txt"), encoding="utf-8") as f:
            lines = [l.strip() for l in f if l.strip() and not l.startswith("#")]
        self.assertEqual(lines, sorted(set(lines)))
        used = {}
        for code, value in table["countries"].items():
            for p in value.split():
                used.setdefault(p, f"countries {code}")
        for rid, alts in table["regions"].items():
            self.assertTrue(alts, rid)
            for alt in alts:
                self.assertEqual(" ".join(alt.split()), alt, rid)
                for p in alt.split():
                    self.assertRegex(p, OSMFR_PATH)
                    used.setdefault(p, f"regions {rid}")
        for gf, frs in table["prefixes"].items():
            self.assertRegex(gf, r"^[a-z-]+(/[a-z0-9-]+)*/$")
            self.assertIsInstance(frs, list, gf)
            self.assertTrue(frs, gf)
            for fr in frs:
                # A directory (its own extract, and the names under it that are listed) or a path.
                self.assertRegex(fr.rstrip("/"), OSMFR_PATH)
                used.setdefault(fr.rstrip("/"), f"prefixes {gf}")
        for p in table["downloaded"]:
            used.setdefault(p, "downloaded")
        for f in os.listdir(os.path.join(INFRA, "regions")):
            if f.endswith(".env"):
                for p in wc.read_profile(os.path.join(INFRA, "regions", f)).get("OSMFR_PATHS", "").split():
                    used.setdefault(p, f)
        for split in list(wc.OSMFR_SPLITS.values()) + list(wc.OSMFR_SUBSPLITS.values()):
            for part in split["parts"]:
                used.setdefault(f"{split['path']}/{part[0]}", "splits")
        self.assertEqual({p: why for p, why in used.items() if p not in listed}, {})
        # Continents used as a last resort are at most ~20 GB (north-america, 21.4 GB, only for
        # Greenland, Alaska and Hawaii); Europe (41 GB) never: its countries without an extract are absent.
        continents = {p for p in used if "/" not in p}
        self.assertEqual(continents, {"africa", "asia", "central-america", "north-america", "oceania",
                                      "south-america", "russia"})
        self.assertEqual(sorted(c for c, v in table["countries"].items() if v == "north-america"), ["GL"])
        self.assertEqual(sorted(gf for gf, frs in table["prefixes"].items() if "north-america" in frs),
                         ["north-america/us/alaska/", "north-america/us/hawaii/"])

    def test_containment(self):
        def rect(w, s, e, n):
            return [(False, [(w, s), (e, s), (e, n), (w, n), (w, s)])]

        region = rect(130.8, 33.7, 134.5, 35.8)
        self.assertTrue(wc.containment(region, [rect(122, 24, 146, 46)])[0])
        # 0.02° (~2 km) past the extract's edge: within the tolerance.
        self.assertTrue(wc.containment(region, [rect(130.82, 33.7, 134.5, 35.8)])[0])
        ok, n, bad, worst, example = wc.containment(region, [rect(131.5, 33.9, 134.4, 35.7)])
        self.assertFalse(ok)
        self.assertTrue(60 < worst < 70, worst)
        self.assertTrue(0 < bad < n)
        self.assertTrue(wc.containment(region, [rect(131.5, 33.9, 134.4, 35.7)], tolerance_km=100)[0])
        # A region that mostly lies inside but reaches out over water for a small
        # share of its boundary (India's Eastern Zone: 8 % of the points up to 100 km
        # out to sea) is contained within the allowed fraction, not without it.
        reach = [(False, [(131.0, 34.0), (134.0, 34.0), (134.0, 35.5), (131.0, 35.5), (131.0, 34.0)])]
        strict = wc.containment(reach, [rect(131.9, 33.9, 134.4, 35.7)])
        lenient = wc.containment(reach, [rect(131.9, 33.9, 134.4, 35.7)], max_outside_fraction=0.5)
        self.assertFalse(strict[0])
        self.assertTrue(lenient[0])
        self.assertEqual(strict[1:], lenient[1:])
        # ...but a real part of the region missing (most of it outside) still fails.
        self.assertFalse(wc.containment(reach, [rect(133.5, 33.9, 134.4, 35.7)], max_outside_fraction=0.12)[0])
        # Two extracts merged: together they contain it.
        self.assertTrue(wc.containment(region, [rect(130, 33, 133, 36), rect(132.9, 33, 135, 36)])[0])
        self.assertFalse(wc.containment(region, [rect(130, 33, 132, 36), rect(133, 33, 135, 36)])[0])
        # A hole in the extract right across the region's boundary.
        holed = rect(122, 24, 146, 46) + [(True, [(130, 34), (131.5, 34), (131.5, 35), (130, 35), (130, 34)])]
        self.assertFalse(wc.containment(region, [holed])[0])
        # The command line, on the fixture's polygons.
        poly = os.path.join(self.out, "polys", "japan-kanto.poly")
        big = os.path.join(self.tmp.name, "japan.poly")
        with open(big, "w", encoding="utf-8") as f:
            f.write(wc.poly_text("japan", rect(122, 24, 146, 46)))
        self.assertEqual(run("contains", "--region", poly, "--extract", big)[0], 0)
        rc, err = run("contains", "--region", os.path.join(self.out, "polys", "kenya.poly"), "--extract", big)
        self.assertEqual(rc, 1)
        self.assertIn("does not contain kenya.poly", err)
        # Holes and several rings survive the .poly round trip.
        with open(os.path.join(POLYS, "germany-berlin.poly"), encoding="utf-8") as f:
            rings = wc.poly_rings(f.read())
        self.assertEqual([hole for hole, _pts in rings], [False, True])
        self.assertEqual(wc.poly_rings(wc.poly_text("b", rings)), rings)
        self.assertFalse(wc.Area(rings).inside(13.32, 52.46))  # in the hole
        self.assertTrue(wc.Area(rings).inside(13.5, 52.5))

    def test_shell_quote(self):
        for value in ('plain', "Côte d'Azur", 'a "b" $HOME `x` \\n', ""):
            out = subprocess.run(["bash", "-c", f"X={wc.shell_quote(value)}; printf %s \"$X\""],
                                 capture_output=True, text=True, check=True).stdout
            self.assertEqual(out, value)

    def test_read_profile(self):
        p = wc.read_profile(os.path.join(INFRA, "regions", "amsterdam.env"))
        self.assertEqual(p["OSM_EXTRACT_URL"], "https://download.geofabrik.de/europe/netherlands/noord-holland-latest.osm.pbf")
        self.assertEqual(p["BBOX"], "4.70,52.27,5.10,52.46")
        p = wc.read_profile(os.path.join(self.out, "regions", "france-provence-alpes-cote-d-azur.env"))
        self.assertEqual(p["REGION_NAME"], "Provence Alpes-Côte-d'Azur")


class PlanTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.out = os.path.join(cls.tmp.name, "catalog")
        rc, err = run("build", "--index", FIXTURE, "--polys", POLYS, "--out-dir", cls.out)
        assert rc == 0, err
        cls.catalog = os.path.join(cls.out, "catalog.json")
        cls.profiles = os.path.join(INFRA, "regions")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def plan(self, scope, *extra):
        out = os.path.join(self.tmp.name, "plan.json")
        if os.path.exists(out):
            os.remove(out)
        rc, err = run("plan", "--scope", scope, "--catalog", self.catalog, "--profiles", self.profiles,
                      "--out", out, *extra)
        if rc != 0:
            return None, err
        with open(out, encoding="utf-8") as f:
            return json.load(f), err

    def test_scopes(self):
        p, err = self.plan("catalog:europe/germany")
        self.assertEqual(p["regions"], ["germany-baden-wuerttemberg", "germany-bayern-niederbayern",
                                        "germany-bayern-oberbayern", "germany-berlin"], err)
        p, _ = self.plan("catalog:asia/india")
        self.assertEqual(p["regions"], ["india-northern-zone", "india-southern-zone"])
        p, _ = self.plan("catalog:asia")
        self.assertIn("china-guangdong", p["regions"])
        self.assertIn("hong-kong", p["regions"])
        self.assertIn("malaysia-singapore-brunei", p["regions"])
        self.assertNotIn("kenya", p["regions"])
        p, _ = self.plan("catalog:europe")
        self.assertIn("russia-central-fed-district", p["regions"])
        p, _ = self.plan("catalog:north-america/us/california")
        self.assertEqual(p["regions"], ["us-california-norcal", "us-california-socal"])
        p, _ = self.plan("catalog:all")
        with open(self.catalog, encoding="utf-8") as f:
            self.assertEqual(len(p["regions"]), len(json.load(f)["regions"]))
        # Hand-made city profiles and catalog ids, mixed, deduplicated, in order.
        p, _ = self.plan("amsterdam delhi-ncr kenya amsterdam shenzhen")
        self.assertEqual(p["regions"], ["amsterdam", "delhi-ncr", "kenya", "shenzhen"])
        self.assertEqual(p["catalog"], ["kenya"])
        self.assertEqual([b["ids"] for b in p["batches"]], ["amsterdam", "delhi-ncr", "kenya", "shenzhen"])

    def test_bad_scopes(self):
        for scope, message in (("atlantis", "unknown region 'atlantis'"), ("catalog:mars", "matches no catalog region"),
                               ("rotation:9", "weekday must be 0-6")):
            p, err = self.plan(scope)
            self.assertIsNone(p, scope)
            self.assertIn(message, err)

    def test_roadless_territories_are_named_not_unknown(self):
        p, err = self.plan("ile-de-clipperton")
        self.assertIsNone(p)
        self.assertIn("ile-de-clipperton: left out of the catalog, it has no roads to route on "
                      "(Clipperton Island: uninhabited atoll, no routable way; NO_ROADS in world_catalog.py)", err)
        self.assertNotIn("unknown region", err)

    def test_hand_made_regions_without_catalog(self):
        out = os.path.join(self.tmp.name, "plan2.json")
        rc, err = run("plan", "--scope", "amsterdam tokyo", "--profiles", self.profiles, "--out", out)
        self.assertEqual(rc, 0, err)
        rc, err = run("plan", "--scope", "catalog:asia", "--profiles", self.profiles, "--out", out)
        self.assertEqual(rc, 1)
        self.assertIn("catalog is not available", err)
        # A catalog id without the catalog (Geofabrik's index unreachable) says so, not "unknown region".
        rc, err = run("plan", "--scope", "amsterdam nauru", "--profiles", self.profiles, "--out", out)
        self.assertEqual(rc, 1)
        self.assertIn("nauru: not a hand-made region, and the world catalog is not available", err)
        self.assertNotIn("unknown region", err)

    def test_rotation(self):
        manifest = os.path.join(self.tmp.name, "packs.json")
        ids = ["amsterdam", "delhi-ncr", "tokyo", "kenya", "netherlands-utrecht", "germany-berlin", "china-guangdong",
               "japan-kanto", "india-northern-zone", "fiji", "gone-region"]
        regions = [{"id": rid, "version": "20261101"} for rid in ids]
        regions.append({"id": "taiwan", "version": "20261128"})  # rebuilt yesterday: not again
        with open(manifest, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "regions": regions}, f)
        seen = []
        for day in range(7):
            p, err = self.plan(f"rotation:{day}", "--manifest", manifest, "--today", "2026-11-29")
            self.assertIsNotNone(p, err)
            for rid in p["regions"]:
                self.assertEqual(wc.weekday_slot(rid), day)
            seen += p["regions"]
        # Every published region with a profile, once a week; nothing twice.
        self.assertEqual(sorted(seen), sorted(set(ids) - {"gone-region"}))
        # "rotation" alone is today's weekday (2026-11-29 is a Sunday).
        p, _ = self.plan("rotation", "--manifest", manifest, "--today", "2026-11-29")
        q, _ = self.plan("rotation:6", "--manifest", manifest, "--today", "2026-11-29")
        self.assertEqual(p["regions"], q["regions"])
        self.assertEqual(dt.date(2026, 11, 29).weekday(), 6)
        # Slots spread the catalog over the week.
        with open(self.catalog, encoding="utf-8") as f:
            slots = [wc.weekday_slot(r["id"]) for r in json.load(f)["regions"]]
        self.assertEqual(sorted(set(slots)), list(range(7)))

    def test_batches(self):
        p, _ = self.plan("catalog:all", "--max-jobs", "10")
        self.assertLessEqual(len(p["batches"]), 10)
        ids = [rid for b in p["batches"] for rid in b["ids"].split()]
        self.assertEqual(sorted(ids), sorted(p["regions"]))
        for b in p["batches"]:
            self.assertRegex(b["key"], r"^[0-9a-f]{16}$")
            self.assertTrue(b["name"].startswith(b["ids"].split()[0]))
        q, _ = self.plan("catalog:all", "--max-jobs", "10")
        self.assertEqual(p["batches"], q["batches"])
        # Sizes: the biggest extracts get jobs of their own.
        sizes = {"https://download.geofabrik.de/europe/netherlands/zuid-holland-latest.osm.pbf": 1_300_000_000,
                 "https://download.geofabrik.de/asia/taiwan-latest.osm.pbf": 900_000_000}
        sf = os.path.join(self.tmp.name, "sizes.json")
        with open(sf, "w", encoding="utf-8") as f:
            json.dump(sizes, f)
        p, _ = self.plan("catalog:all", "--max-jobs", "10", "--sizes", sf)
        self.assertIn({"netherlands-zuid-holland"}, [set(b["ids"].split()) for b in p["batches"]])
        self.assertIn({"taiwan"}, [set(b["ids"].split()) for b in p["batches"]])
        self.assertEqual(p["source_bytes"], 2_200_000_000)
        # One region per job when the matrix has room; the cache key is the URL's.
        p, _ = self.plan("kenya amsterdam")
        self.assertEqual([b["ids"] for b in p["batches"]], ["kenya", "amsterdam"])
        self.assertNotEqual(p["batches"][0]["key"], p["batches"][1]["key"])


class RegionIdTest(unittest.TestCase):
    """Region ids of the dispatch whose build had doubled ids
    (india-southern-zone-southern-zone, kenya-kenya, …), China's published ids,
    and the guard against an id that ends in a repeated segment group."""

    DISPATCH = ("catalog:asia/india catalog:asia/japan catalog:europe/netherlands catalog:africa/kenya "
                "catalog:south-america/brazil catalog:north-america/mexico")
    # Published from the catalog:asia/china run; they must never change.
    CHINA = ["china-anhui", "china-beijing", "china-chongqing", "china-fujian", "china-gansu", "china-guangdong",
             "china-guangxi", "china-guizhou", "china-hainan", "china-hebei", "china-heilongjiang", "china-henan",
             "china-hubei", "china-hunan", "china-inner-mongolia", "china-jiangsu", "china-jiangxi", "china-jilin",
             "china-liaoning", "china-ningxia", "china-qinghai", "china-shaanxi", "china-shandong", "china-shanghai",
             "china-shanxi", "china-sichuan", "china-tianjin", "china-tibet", "china-xinjiang", "china-yunnan",
             "china-zhejiang", "hong-kong", "macau"]

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        # As the workflow does it: catalog under infra/data/catalog, the
        # hand-written profiles reserved, plan with --profiles infra/regions.
        cls.out = os.path.join(cls.tmp.name, "catalog")
        rc, err = run("build", "--index", FIXTURE, "--polys", POLYS, "--reserved", os.path.join(INFRA, "regions"),
                      "--out-dir", cls.out)
        assert rc == 0, err
        cls.catalog = os.path.join(cls.out, "catalog.json")

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def plan(self, scope, catalog=None):
        out = os.path.join(self.tmp.name, "plan.json")
        if os.path.exists(out):
            os.remove(out)
        rc, err = run("plan", "--scope", scope, "--catalog", catalog or self.catalog,
                      "--profiles", os.path.join(INFRA, "regions"), "--out", out)
        if rc != 0:
            return None, err
        with open(out, encoding="utf-8") as f:
            return json.load(f), err

    def test_directory_named_like_its_file(self):
        """An extract URL with a directory named like its file
        (africa/kenya/kenya-latest.osm.pbf) still gives the id kenya."""
        lines = []
        with open(FIXTURE, encoding="utf-8") as f:
            for line in f:
                if '"id":"kenya"' in line:
                    line = line.replace("africa/kenya-latest", "africa/kenya/kenya-latest")
                lines.append(line)
        index = os.path.join(self.tmp.name, "index-dir.json")
        with open(index, "w", encoding="utf-8") as f:
            f.writelines(lines)
        out = os.path.join(self.tmp.name, "catalog-dir")
        rc, err = run("build", "--index", index, "--polys", POLYS, "--reserved", os.path.join(INFRA, "regions"),
                      "--out-dir", out)
        self.assertEqual(rc, 0, err)
        p, err = self.plan("catalog:africa/kenya", catalog=os.path.join(out, "catalog.json"))
        self.assertIsNotNone(p, err)
        self.assertEqual(p["catalog"], ["kenya"])

    def test_dispatch_with_several_scopes(self):
        p, err = self.plan(self.DISPATCH)
        self.assertIsNotNone(p, err)
        expected = ["india-northern-zone", "india-southern-zone", "japan-hokkaido", "japan-kanto",
                    "netherlands-drenthe", "netherlands-flevoland", "netherlands-friesland", "netherlands-gelderland", "netherlands-groningen", "netherlands-limburg",
                    "netherlands-noord-brabant", "netherlands-noord-holland", "netherlands-overijssel", "netherlands-utrecht", "netherlands-zeeland", "netherlands-zuid-holland",
                    "kenya", "brazil-sudeste", "brazil-sul", "mexico"]
        self.assertEqual(p["regions"], expected)
        # The matrix (IDS of each build job) carries exactly these ids.
        self.assertEqual([rid for b in p["batches"] for rid in b["ids"].split()], expected)
        self.assertEqual(p["catalog"], expected)
        for rid in expected:
            self.assertIsNone(wc.repeated_tail(rid), rid)
            # The profile a build job reads is <id>.env and builds that region's extract.
            prof = wc.read_profile(os.path.join(self.out, "regions", rid + ".env"))
            self.assertRegex(prof["OSM_EXTRACT_URL"], r"^https://download\.geofabrik\.de/[a-z/-]+-latest\.osm\.pbf$")
            self.assertTrue(prof["OSM_EXTRACT_URL"].endswith("/" + rid.split("-", 1)[-1] + "-latest.osm.pbf")
                            or prof["OSM_EXTRACT_URL"].endswith("/" + rid + "-latest.osm.pbf"), rid)
        # Each scope alone gives the same ids as in the combined dispatch.
        alone = []
        for tok in self.DISPATCH.split():
            q, err = self.plan(tok)
            self.assertIsNotNone(q, err)
            alone += q["regions"]
        self.assertEqual(alone, expected)

    def test_ids_from_geofabrik_paths(self):
        with open(self.catalog, encoding="utf-8") as f:
            by_id = {r["id"]: r for r in json.load(f)["regions"]}
        for rid, path in (("india-southern-zone", "asia/india/southern-zone"), ("japan-kanto", "asia/japan/kanto"),
                          ("japan-hokkaido", "asia/japan/hokkaido"), ("brazil-sul", "south-america/brazil/sul"),
                          ("netherlands-zuid-holland", "europe/netherlands/zuid-holland"), ("kenya", "africa/kenya"),
                          ("mexico", "north-america/mexico")):
            self.assertEqual(by_id[rid]["source"]["path"], path)
            self.assertEqual(by_id[rid]["source"]["url"], f"https://download.geofabrik.de/{path}-latest.osm.pbf")
        self.assertEqual(by_id["brazil-sul"]["release"], "packs-south-america-brazil")
        self.assertEqual(by_id["mexico"]["release"], "packs-north-america")
        self.assertEqual(by_id["kenya"]["source"]["parent_url"], "https://download.geofabrik.de/africa-latest.osm.pbf")
        self.assertEqual(by_id["india-southern-zone"]["source"]["parent_url"],
                         "https://download.geofabrik.de/asia/india-latest.osm.pbf")
        self.assertEqual(by_id["china-guangdong"]["source"]["parent_url"], "")
        # The download fallback: the parent extract (when on disk), then the
        # openstreetmap.fr country extract, cut along the zone's polygon.
        prof = wc.read_profile(os.path.join(self.out, "regions", "india-southern-zone.env"))
        self.assertEqual((prof["OSMFR_PATHS"], prof["OSMFR_CANDIDATES"], prof["OSM_FALLBACK"],
                          prof["OSM_PARENT_EXTRACT_URL"], prof["OSM_CLIP_POLY"]),
                         ("", "asia/india", "parent osmfr", "https://download.geofabrik.de/asia/india-latest.osm.pbf",
                          "../polys/india-southern-zone.poly"))
        prof = wc.read_profile(os.path.join(self.out, "regions", "china-guangdong.env"))
        self.assertEqual((prof["OSMFR_PATHS"], prof["OSMFR_CANDIDATES"], prof["OSM_FALLBACK"]),
                         ("asia/china/guangdong", "", "none"))
        # No polygon of its extract in --polys: no OSM_CLIP_POLY (the checks use its box).
        self.assertNotIn("OSM_CLIP_POLY", prof)
        self.assertFalse(os.path.exists(os.path.join(self.out, "polys", "china-guangdong.poly")))
        # Every id in the catalog passes the guard.
        for rid in by_id:
            self.assertIsNone(wc.id_problem(rid), rid)

    def test_china_ids_unchanged(self):
        p, err = self.plan("catalog:asia/china")
        self.assertIsNotNone(p, err)
        self.assertEqual(sorted(p["regions"]), self.CHINA)
        with open(self.catalog, encoding="utf-8") as f:
            by_id = {r["id"]: r for r in json.load(f)["regions"]}
        self.assertEqual(by_id["china-guangdong"]["release"], "packs-asia-china")
        self.assertEqual(by_id["hong-kong"]["release"], "packs-asia")
        self.assertEqual(by_id["macau"]["release"], "packs-asia")
        self.assertEqual(by_id["china-guangdong"]["source"]["url"],
                         "https://download.openstreetmap.fr/extracts/asia/china/guangdong.osm.pbf")
        # China together with the other scopes: its ids stay as they are.
        p, err = self.plan("catalog:asia/china " + self.DISPATCH)
        self.assertIsNotNone(p, err)
        self.assertEqual(sorted(r for r in p["regions"] if r.startswith("china-") or r in ("hong-kong", "macau")),
                         self.CHINA)

    def test_repeated_tail(self):
        for rid, tail in (("kenya-kenya", "kenya"), ("netherlands-netherlands", "netherlands"),
                          ("india-southern-zone-southern-zone", "southern-zone"),
                          ("india-northern-zone-northern-zone", "northern-zone"), ("japan-kanto-kanto", "kanto"),
                          ("brazil-sul-sul", "sul"), ("mexico-mexico", "mexico"), ("a-b-c-b-c", "b-c")):
            self.assertEqual(wc.repeated_tail(rid), tail, rid)
            self.assertIn("twice", wc.id_problem(rid))
        for rid in ("kenya", "india-southern-zone", "japan-kanto", "guinea-bissau", "us-virgin-islands",
                    "china-guangdong", "hong-kong", "sao-tome-and-principe", "zone-southern-zone", "aa-a", "a-aa",
                    "papua-new-guinea", "bosnia-herzegovina"):
            self.assertIsNone(wc.repeated_tail(rid), rid)
            self.assertIsNone(wc.id_problem(rid), rid)

    def test_build_refuses_a_doubled_id(self):
        # An entry whose file name would give kenya-kenya (a directory named
        # like its file is collapsed, see test_directory_named_like_its_file):
        # the catalog build fails loudly instead of writing kenya-kenya.env.
        with open(FIXTURE, encoding="utf-8") as f:
            data = json.load(f)
        for feat in data["features"]:
            if feat["properties"]["id"] == "kenya":
                feat["properties"]["urls"]["pbf"] = "https://download.geofabrik.de/africa/kenya-kenya-latest.osm.pbf"
        index = wc.Index(data)
        _regions, _problems, fatal = wc.build_catalog(index, POLYS, borders_dir=None)
        self.assertEqual(len(fatal), 1, fatal)
        self.assertIn("kenya-kenya: the id ends with 'kenya' twice", fatal[0])
        bad = os.path.join(self.tmp.name, "bad-index.json")
        with open(bad, "w", encoding="utf-8") as f:
            json.dump(data, f)
        rc, err = run("build", "--index", bad, "--polys", POLYS, "--out-dir", os.path.join(self.tmp.name, "bad"))
        self.assertEqual(rc, 1)
        self.assertIn("error: kenya-kenya", err)

    def test_plan_refuses_doubled_ids_and_mismatched_profiles(self):
        # A catalog.json (e.g. from an older or broken build) with a doubled id:
        # the plan fails before any build job starts.
        d = os.path.join(self.tmp.name, "doubled")
        os.makedirs(os.path.join(d, "regions"), exist_ok=True)
        with open(self.catalog, encoding="utf-8") as f:
            cat = json.load(f)
        for r in cat["regions"]:
            if r["id"] == "kenya":
                r["id"] = "kenya-kenya"
        with open(os.path.join(d, "catalog.json"), "w", encoding="utf-8") as f:
            json.dump(cat, f)
        p, err = self.plan("catalog:africa/kenya", os.path.join(d, "catalog.json"))
        self.assertIsNone(p)
        self.assertIn("kenya-kenya: the id ends with 'kenya' twice", err)
        p, err = self.plan("kenya-kenya", os.path.join(d, "catalog.json"))
        self.assertIsNone(p)
        self.assertIn("twice", err)
        # A catalog id whose generated profile is missing, or builds another extract.
        d2 = os.path.join(self.tmp.name, "mismatch")
        os.makedirs(os.path.join(d2, "regions"), exist_ok=True)
        with open(self.catalog, encoding="utf-8") as f:
            two = [r for r in json.load(f)["regions"] if r["id"] in ("kenya", "mexico")]
        with open(os.path.join(d2, "catalog.json"), "w", encoding="utf-8") as f:
            json.dump({"v": 1, "regions": two}, f)
        with open(os.path.join(d2, "regions", "kenya.env"), "w", encoding="utf-8") as f:
            f.write('OSM_EXTRACT_URL="https://download.geofabrik.de/africa/somalia-latest.osm.pbf"\n')
        p, err = self.plan("kenya mexico", os.path.join(d2, "catalog.json"))
        self.assertIsNone(p)
        self.assertIn("kenya: its profile builds https://download.geofabrik.de/africa/somalia-latest.osm.pbf", err)
        self.assertIn("mexico: no generated profile", err)


class SubsplitTest(unittest.TestCase):
    """Geofabrik regions too big for one pack, replaced by openstreetmap.fr's
    smaller extracts (OSMFR_SUBSPLITS) when every part's polygon is there."""
    SUDESTE = ["sao-paulo", "minas-gerais", "rio-de-janeiro", "espirito-santo"]

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.polys = os.path.join(self.tmp.name, "polys")
        os.makedirs(self.polys)
        for f in os.listdir(POLYS):
            with open(os.path.join(POLYS, f), encoding="utf-8") as src, \
                    open(os.path.join(self.polys, f), "w", encoding="utf-8") as dst:
                dst.write(src.read())
        boxes = {"sao-paulo": (-53.11, -25.31, -44.16, -19.78), "minas-gerais": (-51.05, -22.93, -39.86, -14.23),
                 "rio-de-janeiro": (-44.89, -23.37, -40.96, -20.76), "espirito-santo": (-41.88, -21.3, -39.66, -17.89)}
        for name, (w, s, e, n) in boxes.items():
            rings = [(False, [(w, s), (e, s), (e, n), (w, n)])]
            with open(os.path.join(self.polys, f"brazil-sudeste-{name}.poly"), "w", encoding="utf-8") as f:
                f.write(wc.poly_text(name, rings))

    def tearDown(self):
        self.tmp.cleanup()

    def build(self):
        out = os.path.join(self.tmp.name, "catalog")
        rc, err = run("build", "--index", FIXTURE, "--polys", self.polys, "--out-dir", out)
        self.assertEqual(rc, 0, err)
        with open(os.path.join(out, "catalog.json"), encoding="utf-8") as f:
            return out, {r["id"]: r for r in json.load(f)["regions"]}, err

    def test_split_when_every_polygon_is_there(self):
        out, by_id, err = self.build()
        self.assertNotIn("brazil-sudeste", by_id)
        self.assertIn("brazil-sul", by_id, "a split without its polygons stays whole")
        self.assertIn("japan-kanto", by_id, "regions not in the table stay as they are")
        self.assertNotIn("japan-kanto: not split", err)
        sp = by_id["brazil-sudeste-sao-paulo"]
        self.assertEqual((sp["name"], sp["parent"], sp["path"], sp["country"], sp["driving_side"]),
                         ("São Paulo", "brazil-sudeste", ["Brazil", "Sudeste"], "BR", "right"))
        self.assertEqual(sp["bbox"], [-53.11, -25.31, -44.16, -19.78])
        self.assertEqual(sp["release"], "packs-south-america-brazil")
        self.assertEqual(sp["source"]["url"],
                         "https://download.openstreetmap.fr/extracts/south-america/brazil/southeast/sao-paulo.osm.pbf")
        self.assertIsNone(sp["fallback"])
        self.assertEqual(sorted(r for r in by_id if r.startswith("brazil-sudeste-")),
                         sorted("brazil-sudeste-" + p for p in self.SUDESTE))
        prof = wc.read_profile(os.path.join(out, "regions", "brazil-sudeste-sao-paulo.env"))
        self.assertEqual((prof["OSMFR_PATHS"], prof["OSM_FALLBACK"], prof["CLIP"], prof["COUNTRY"]),
                         ("south-america/brazil/southeast/sao-paulo", "none", "0", "BR"))
        self.assertEqual(prof["BBOX"], "-53.11,-25.31,-44.16,-19.78")
        # Its extract's polygon goes with it: the pack's checks judge the area the extract
        # covers. The extract is still used as it is (CLIP=0).
        self.assertEqual(prof["OSM_CLIP_POLY"], "../polys/brazil-sudeste-sao-paulo.poly")
        with open(os.path.join(out, "polys", "brazil-sudeste-sao-paulo.poly"), encoding="utf-8") as f:
            self.assertEqual(wc.poly_rings(f.read()), [(False, [(-53.11, -25.31), (-44.16, -25.31), (-44.16, -19.78),
                                                                (-53.11, -19.78)])])
        self.assertNotIn("_rings", by_id["brazil-sudeste-sao-paulo"])
        # Mexico's polygons are not in the fixture: it stays whole, with a warning.
        self.assertIn("mexico", by_id)
        self.assertIn("mexico: not split into its 32 openstreetmap.fr parts", err)
        # The scope of the Geofabrik path and the old id still select the parts.
        cat = os.path.join(out, "catalog.json")
        plan = os.path.join(self.tmp.name, "plan.json")
        for scope in ("catalog:south-america/brazil/sudeste", "brazil-sudeste"):
            rc, perr = run("plan", "--scope", scope, "--catalog", cat, "--profiles", os.path.join(INFRA, "regions"),
                           "--out", plan)
            self.assertEqual(rc, 0, perr)
            with open(plan, encoding="utf-8") as f:
                self.assertEqual(sorted(json.load(f)["regions"]), sorted("brazil-sudeste-" + p for p in self.SUDESTE))

    def test_one_polygon_missing_keeps_the_region_whole(self):
        os.remove(os.path.join(self.polys, "brazil-sudeste-espirito-santo.poly"))
        out, by_id, err = self.build()
        self.assertIn("brazil-sudeste", by_id)
        self.assertFalse([r for r in by_id if r.startswith("brazil-sudeste-")])
        self.assertIn("brazil-sudeste: not split", err)
        self.assertIn("brazil-sudeste-espirito-santo", err)
        # Its parts are published already: the whole region is not built again.
        manifest = os.path.join(self.tmp.name, "packs.json")
        with open(manifest, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "regions": [{"id": "brazil-sudeste-sao-paulo", "parent": "brazil-sudeste",
                                            "version": "20261101"}]}, f)
        plan = os.path.join(self.tmp.name, "plan.json")
        rc, perr = run("plan", "--scope", "brazil-sudeste brazil-sul", "--catalog", os.path.join(out, "catalog.json"),
                       "--manifest", manifest, "--out", plan)
        self.assertEqual(rc, 0, perr)
        self.assertIn("not building brazil-sudeste", perr)
        with open(plan, encoding="utf-8") as f:
            self.assertEqual(json.load(f)["regions"], ["brazil-sul"])

    def test_polygon_urls_and_ids(self):
        index = wc.Index(wc.load_json(FIXTURE))
        parts = dict(wc.subsplit_parts(index, "mexico"))
        self.assertEqual(len(parts), 32)
        self.assertEqual(parts["mexico-mexico-city"],
                         "https://download.openstreetmap.fr/polygons/north-america/mexico/mexico_city.poly")
        self.assertEqual(parts["mexico-state-of-mexico"],
                         "https://download.openstreetmap.fr/polygons/north-america/mexico/state_of_mexico.poly")
        south = dict(wc.subsplit_parts(index, "southern-zone"))
        self.assertIn("india-southern-zone-tamil-nadu", south)
        north = dict(wc.subsplit_parts(index, "northern-zone"))
        self.assertEqual(len(north), 8)
        self.assertEqual(north["india-northern-zone-national-capital-territory-of-delhi"],
                         "https://download.openstreetmap.fr/polygons/asia/india/national_capital_territory_of_delhi.poly")
        sul = dict(wc.subsplit_parts(index, "sul"))
        self.assertEqual(sorted(sul), ["brazil-sul-parana", "brazil-sul-rio-grande-do-sul", "brazil-sul-santa-catarina"])
        self.assertEqual(sul["brazil-sul-rio-grande-do-sul"],
                         "https://download.openstreetmap.fr/polygons/south-america/brazil/south/rio-grande-do-sul.poly")
        for rid in list(parts) + list(south) + list(north) + list(sul):
            self.assertIsNone(wc.id_problem(rid), rid)

    def test_table(self):
        # openstreetmap.fr has no prefecture polygons for Japan: Kanto and
        # Chubu stay whole (a split there would only ever warn about 404s).
        self.assertNotIn("kanto", wc.OSMFR_SUBSPLITS)
        self.assertNotIn("chubu", wc.OSMFR_SUBSPLITS)
        self.assertEqual({k: len(v["parts"]) for k, v in wc.OSMFR_SUBSPLITS.items()},
                         {"mexico": 32, "sudeste": 4, "nordeste": 9, "sul": 3, "southern-zone": 8,
                          "central-zone": 4, "northern-zone": 8, "eastern-zone": 4, "western-zone": 4})
        # No state in two parts of India (the six zones share one directory).
        india = [n for k, v in wc.OSMFR_SUBSPLITS.items() if v["path"] == "asia/india" for n, _ in v["parts"]]
        self.assertEqual(len(india), len(set(india)))
        self.assertEqual(len(india), 28)

    def test_a_part_of_pieces_keeps_its_pieces(self):
        # Puducherry (India's Southern Zone): four enclaves in three states, like Dadra and
        # Nagar Haveli and Daman and Diu (Western Zone), whose data check failed on its box
        # (2026-12-11). Its profile names the extract's polygon, so check-routing.sh,
        # region_checks.py, the Overture places and the border gateways see the enclaves.
        pieces = [(79.75, 11.85, 79.86, 12.03), (79.7, 10.85, 79.87, 11.01), (75.52, 11.68, 75.56, 11.72),
                  (82.19, 16.71, 82.24, 16.75)]
        for name, _display in wc.OSMFR_SUBSPLITS["southern-zone"]["parts"]:
            boxes = pieces if name == "puducherry" else [(74.0, 8.0, 80.0, 14.0)]
            rings = [(False, [(w, s), (e, s), (e, n), (w, n)]) for w, s, e, n in boxes]
            with open(os.path.join(self.polys, wc.subsplit_id("india-southern-zone", name) + ".poly"), "w",
                      encoding="utf-8") as f:
                f.write(wc.poly_text(name, rings))
        out, by_id, _err = self.build()
        rid = "india-southern-zone-puducherry"
        self.assertEqual(by_id[rid]["bbox"], [75.52, 10.85, 82.24, 16.75])
        prof = wc.read_profile(os.path.join(out, "regions", rid + ".env"))
        self.assertEqual((prof["OSM_CLIP_POLY"], prof["CLIP"], prof["OSM_FALLBACK"]),
                         (f"../polys/{rid}.poly", "0", "none"))
        with open(os.path.join(out, "polys", rid + ".poly"), encoding="utf-8") as f:
            self.assertEqual(len(wc.poly_rings(f.read())), 4)

    def test_china_provinces_take_their_polygon_when_there(self):
        poly = os.path.join(self.polys, "china-guangdong.poly")
        with open(poly, "w", encoding="utf-8") as f:
            f.write(wc.poly_text("guangdong", [(False, [(109.4, 20.1), (117.7, 20.1), (117.7, 25.5), (109.4, 25.5)])]))
        out, by_id, _err = self.build()
        prof = wc.read_profile(os.path.join(out, "regions", "china-guangdong.env"))
        self.assertEqual(prof["OSM_CLIP_POLY"], "../polys/china-guangdong.poly")
        self.assertTrue(os.path.isfile(os.path.join(out, "polys", "china-guangdong.poly")))
        self.assertEqual(by_id["china-guangdong"]["bbox"], [109.43, 20.1, 117.69, 25.54])  # still the table's
        self.assertNotIn("OSM_CLIP_POLY", wc.read_profile(os.path.join(out, "regions", "china-beijing.env")))
        # An unreadable polygon is left out, with a warning.
        with open(poly, "w", encoding="utf-8") as f:
            f.write("guangdong\n1\n  not numbers\nEND\nEND\n")
        out, by_id, err = self.build()
        self.assertNotIn("OSM_CLIP_POLY", wc.read_profile(os.path.join(out, "regions", "china-guangdong.env")))
        self.assertIn("china-guangdong.poly: not a .poly coordinate line", err)

    def test_polys_downloads_the_openstreetmap_fr_polygons(self):
        wanted = dict(wc.poly_downloads(wc.Index(wc.load_json(FIXTURE))))
        self.assertEqual(wanted["china-guangdong"], "https://download.openstreetmap.fr/polygons/asia/china/guangdong.poly")
        self.assertEqual(wanted["hong-kong"], "https://download.openstreetmap.fr/polygons/asia/china/hong_kong.poly")
        self.assertEqual(wanted["india-southern-zone-puducherry"],
                         "https://download.openstreetmap.fr/polygons/asia/india/puducherry.poly")
        self.assertEqual(len([k for k in wanted if k.startswith("china-")]) + 2, 33)

    def test_sul_splits_like_sudeste(self):
        boxes = {"parana": (-54.64, -26.74, -47.84, -22.5), "rio-grande-do-sul": (-57.67, -33.89, -49.48, -27.07),
                 "santa-catarina": (-53.85, -29.46, -48.08, -25.93)}
        for name, (w, s, e, n) in boxes.items():
            rings = [(False, [(w, s), (e, s), (e, n), (w, n)])]
            with open(os.path.join(self.polys, f"brazil-sul-{name}.poly"), "w", encoding="utf-8") as f:
                f.write(wc.poly_text(name, rings))
        _out, by_id, err = self.build()
        self.assertNotIn("brazil-sul", by_id)
        self.assertNotIn("brazil-sul: not split", err)
        rs = by_id["brazil-sul-rio-grande-do-sul"]
        self.assertEqual((rs["name"], rs["parent"], rs["release"], rs["source"]["url"]),
                         ("Rio Grande do Sul", "brazil-sul", "packs-south-america-brazil",
                          "https://download.openstreetmap.fr/extracts/south-america/brazil/south/rio-grande-do-sul.osm.pbf"))
        self.assertEqual(rs["bbox"], [-57.67, -33.89, -49.48, -27.07])


BORDERS_OPL = os.path.join(HERE, "fixtures", "borders.opl")
# Two made-up prefectures in fixtures/borders.opl: West (with a hole) and
# East, sharing boundary way w10; East lacks one member way (w99).
TEST_SPLIT = {"region": "japan-kanto", "parts": [("east", "East", "JP-90", 101), ("west", "West", "JP-91", 102)],
              "rest": "west"}


class BorderSplitTest(unittest.TestCase):
    """Regions split along OpenStreetMap boundary relations (BORDER_SPLITS):
    Japan's Kanto and Chubu by prefecture, cut out of their own extract."""
    KANTO = ["chiba", "gunma", "ibaraki", "kanagawa", "saitama", "tochigi", "tokyo"]
    CHUBU = ["aichi", "fukui", "gifu", "ishikawa", "nagano", "niigata", "shizuoka", "toyama", "yamanashi"]

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()

    def tearDown(self):
        self.tmp.cleanup()

    def table(self):
        return unittest.mock.patch.dict(wc.BORDER_SPLITS, {"testland": TEST_SPLIT})

    def test_read_opl(self):
        with open(BORDERS_OPL, encoding="utf-8") as f:
            nodes, ways, rels = wc.read_opl(f)
        self.assertEqual(nodes[2], (139.50049, 35.0004))
        self.assertEqual(ways[15], [4, 12, 11, 12, 5])  # locations on the way line are read too
        self.assertEqual(rels[101]["tags"]["name"], "East Land")
        self.assertEqual(rels[101]["members"][-1], ("n", 4, "admin_centre"))
        self.assertEqual(rels[102]["members"][-1], ("r", 101, "subarea"))
        with open(BORDERS_OPL, encoding="utf-8") as f:
            self.assertEqual(sorted(wc.read_opl(f, {102})[2]), [102])

    def test_rings_from_member_ways(self):
        with open(BORDERS_OPL, encoding="utf-8") as f:
            nodes, ways, rels = wc.read_opl(f)
        # West: two ways joined into one outer ring, and its hole.
        rings, skipped = wc.relation_rings(rels[102], nodes, ways)
        self.assertEqual(skipped, [])
        self.assertEqual([(hole, len(pts)) for hole, pts in rings], [(False, 4), (True, 4)])
        # East: four ways, one of them reversed; w99 is not in the extract.
        rings, skipped = wc.relation_rings(rels[101], nodes, ways)
        self.assertEqual([hole for hole, _pts in rings], [False])
        self.assertEqual(len(skipped), 1)
        self.assertIn("w99", skipped[0])
        # An open chain is left out, not closed by a straight line.
        broken = {"tags": {}, "members": [("w", 13, "outer"), ("w", 14, "outer")]}
        rings, skipped = wc.relation_rings(broken, nodes, ways)
        self.assertEqual(rings, [])
        self.assertIn("open outer chain", skipped[0])

    def test_snapping_keeps_neighbours_together(self):
        with open(BORDERS_OPL, encoding="utf-8") as f:
            nodes, ways, rels = wc.read_opl(f)
        west = wc.border_rings(rels[102], nodes, ways)[0]
        east = wc.border_rings(rels[101], nodes, ways)[0]
        # The shared way snaps to the same points on both sides.
        self.assertIn((139.5, 35.0), west[0][1])
        self.assertIn((139.5, 35.0), east[0][1])
        self.assertIn((139.5, 35.5), west[0][1])
        self.assertIn((139.5, 35.5), east[0][1])
        # Repeated points (n12, n11, n12 snap to one) are dropped.
        self.assertEqual(east[0][1].count((139.7, 35.2)), 1)
        self.assertEqual(wc.snap_ring([(0, 0), (1, 0), (2, 0), (1, 0), (1, 1)], 1), [(0, 0), (1, 0), (1, 1)])
        self.assertIsNone(wc.snap_ring([(0, 0), (0.0001, 0), (0, 0.0001)], 0.001))
        # A ring that would collapse keeps its own points.
        tiny = {"tags": {}, "members": [("w", 1, "outer")]}
        pts = {1: (5.0, 5.0), 2: (5.0001, 5.0), 3: (5.0001, 5.0001)}
        rings, _ = wc.border_rings(tiny, pts, {1: [1, 2, 3, 1]})
        self.assertEqual(rings, [(False, [(5.0, 5.0), (5.0001, 5.0), (5.0001, 5.0001)])])

    def test_border_files(self):
        with self.table(), open(BORDERS_OPL, encoding="utf-8") as f:
            files, problems = wc.border_files(f, ["testland"])
        self.assertEqual(problems, [])
        self.assertEqual(sorted(files), ["japan-kanto-east", "japan-kanto-west"])
        head = files["japan-kanto-west"].splitlines()[0]
        self.assertEqual(head, "japan-kanto-west: West (JP-91), OpenStreetMap relation 102; "
                               "(c) OpenStreetMap contributors, ODbL 1.0")
        self.assertIn("\t139.5\t35\n", files["japan-kanto-west"])  # compact numbers
        rings = wc.poly_rings(files["japan-kanto-west"])
        self.assertEqual([hole for hole, _pts in rings], [False, True])
        self.assertTrue(wc.Area(rings).inside(139.3, 35.3))
        self.assertFalse(wc.Area(rings).inside(139.15, 35.15))  # the hole
        # A relation id that differs from the table, or a code that is not
        # there, is refused: ids are never guessed.
        wrong = dict(TEST_SPLIT, parts=[("east", "East", "JP-90", 999), ("north", "North", "JP-92", 103)])
        with unittest.mock.patch.dict(wc.BORDER_SPLITS, {"testland": wrong}), \
                open(BORDERS_OPL, encoding="utf-8") as f:
            files, problems = wc.border_files(f, ["testland"])
        self.assertEqual(files, {})
        self.assertIn("japan-kanto-east: JP-90 is relation 101 in the extract, the table says 999 (not in the extract)",
                      problems)
        # (103 is there, but it is a historic boundary, not admin_level 4 administrative.)
        self.assertIn("japan-kanto-north: JP-92 is relation nowhere in the extract, the table says 103", problems)
        # Parts without an ISO code (Nunavut's regions): matched by another
        # tag at the entry's admin_level, nothing else.
        by_wikidata = {"region": "japan-kanto", "admin_level": "5", "code_tag": "wikidata",
                       "parts": [("lower-west", "Lower West", "Q91", 104), ("east", "East", "Q90", 101)]}
        with unittest.mock.patch.dict(wc.BORDER_SPLITS, {"testland": by_wikidata}), \
                open(BORDERS_OPL, encoding="utf-8") as f:
            files, problems = wc.border_files(f, ["testland"])
        self.assertEqual(sorted(files), ["japan-kanto-lower-west"])
        self.assertEqual(files["japan-kanto-lower-west"].splitlines()[0],
                         "japan-kanto-lower-west: Lower West (Q91), OpenStreetMap relation 104; "
                         "(c) OpenStreetMap contributors, ODbL 1.0")
        # (101 has wikidata Q90, but it is admin_level 4.)
        self.assertEqual(problems, ["japan-kanto-east: Q90 is relation nowhere in the extract, the table says 101"])

    def test_borders_command(self):
        out = os.path.join(self.tmp.name, "borders")
        rc, err = run("borders", "--opl", BORDERS_OPL, "--out", out, "kanto")
        self.assertEqual(rc, 1)
        self.assertIn("japan-kanto-tokyo: JP-13 is relation nowhere in the extract, the table says 1543125", err)
        self.assertFalse(os.path.exists(out))
        rc, err = run("borders", "--opl", BORDERS_OPL, "--out", out, "atlantis")
        self.assertEqual(rc, 1)
        self.assertIn("not in BORDER_SPLITS: atlantis", err)

    def test_table(self):
        # Kanto is JP-08 to JP-14, Chubu JP-15 to JP-23 (Geofabrik counts Mie,
        # JP-24, to Kansai): every prefecture once, ids from OSM.
        kanto, chubu = wc.BORDER_SPLITS["kanto"], wc.BORDER_SPLITS["chubu"]
        self.assertEqual((kanto["region"], chubu["region"]), ("japan-kanto", "japan-chubu"))
        self.assertEqual([n for n, *_ in kanto["parts"]], self.KANTO)
        self.assertEqual([n for n, *_ in chubu["parts"]], self.CHUBU)
        self.assertEqual(sorted(iso for _n, _d, iso, _r in kanto["parts"]), [f"JP-{i:02d}" for i in range(8, 15)])
        self.assertEqual(sorted(iso for _n, _d, iso, _r in chubu["parts"]), [f"JP-{i:02d}" for i in range(15, 24)])
        rels = [rel for s in (kanto, chubu) for *_x, rel in s["parts"]]
        self.assertEqual(len(rels), len(set(rels)))
        self.assertEqual(dict((n, r) for n, _d, _i, r in kanto["parts"])["tokyo"], 1543125)
        self.assertEqual(kanto["rest"], "tokyo")
        self.assertNotIn("rest", chubu)
        self.assertFalse(set(wc.BORDER_SPLITS) & set(wc.OSMFR_SUBSPLITS))
        # Nunavut by its three regions (admin_level 5, no ISO 3166-2 codes:
        # their wikidata ids); the islands of Hudson Bay are Qikiqtaaluk's.
        nu = wc.BORDER_SPLITS["nunavut"]
        self.assertEqual((nu["region"], wc.border_level(nu), wc.border_code_tag(nu), nu["rest"]),
                         ("canada-nunavut", "5", "wikidata", "qikiqtaaluk"))
        self.assertEqual(nu["parts"], [("kitikmeot", "Kitikmeot", "Q1457954", 9486614),
                                       ("kivalliq", "Kivalliq", "Q1508363", 9489819),
                                       ("qikiqtaaluk", "Qikiqtaaluk", "Q1421013", 9493166)])
        self.assertEqual((wc.border_level(kanto), wc.border_code_tag(kanto)), ("4", "ISO3166-2"))
        for split in wc.BORDER_SPLITS.values():
            self.assertIn(wc.border_code_tag(split), wc.BORDER_CODE_TAGS)
            self.assertIn(split.get("rest", split["parts"][0][0]), [n for n, *_ in split["parts"]])
        rels = [rel for s in wc.BORDER_SPLITS.values() for *_x, rel in s["parts"]]
        self.assertEqual(len(rels), len(set(rels)))
        # Keyed by the Geofabrik index id, or found by the region id.
        self.assertEqual((wc.border_split_key("nunavut", "canada-nunavut"),
                          wc.border_split_key("some-other-id", "canada-nunavut"),
                          wc.border_split_key("yukon", "canada-yukon")), ("nunavut", "nunavut", None))

    def test_committed_borders(self):
        # Each part's border is in infra/regions/borders, says where it came
        # from, and holds the prefecture's capital (and Tokyo's and Niigata's
        # islands); no capital falls in two parts.
        capitals = {"chiba": (140.123, 35.607), "gunma": (139.061, 36.391), "ibaraki": (140.447, 36.341),
                    "kanagawa": (139.638, 35.444), "saitama": (139.649, 35.861), "tochigi": (139.883, 36.555),
                    "tokyo": (139.767, 35.681), "aichi": (136.906, 35.181), "fukui": (136.222, 36.064),
                    "gifu": (136.761, 35.423), "ishikawa": (136.656, 36.561), "nagano": (138.194, 36.651),
                    "niigata": (139.036, 37.916), "shizuoka": (138.383, 34.975), "toyama": (137.211, 36.695),
                    "yamanashi": (138.568, 35.662)}
        # Nunavut: each region's seat and other communities; the Belcher
        # Islands (Sanikiluaq, in Hudson Bay) and Ellesmere Island (Grise
        # Fiord, Alert) are Qikiqtaaluk's.
        capitals.update({"kitikmeot": (-105.06, 69.12), "kivalliq": (-92.08, 62.81),
                         "qikiqtaaluk": (-68.52, 63.75)})
        communities = {"kitikmeot": [(-115.10, 67.83), (-95.88, 68.63), (-93.53, 69.54), (-89.82, 68.53)],
                       "kivalliq": [(-94.06, 61.11), (-96.08, 64.32), (-90.70, 63.34), (-86.23, 66.52),
                                    (-83.17, 64.14)],
                       "qikiqtaaluk": [(-79.23, 56.54), (-82.90, 76.42), (-62.35, 82.50), (-77.96, 72.70),
                                       (-94.83, 74.70), (-81.80, 69.38), (-76.54, 64.23)]}
        # Where each split's borders lie (lon, lat ranges).
        extent = {"kanto": ((122, 154), (20, 46)), "chubu": ((122, 154), (20, 46)),
                  "nunavut": ((-125, -55), (50, 87))}
        self.assertEqual(set(extent), set(wc.BORDER_SPLITS))
        areas, files = {}, []
        for key, split in wc.BORDER_SPLITS.items():
            (w, e), (s, n) = extent[key]
            for name, display, iso, rel in split["parts"]:
                pid = wc.subsplit_id(split["region"], name)
                files.append(pid)
                with open(wc.border_path(wc.BORDERS_DIR, pid), encoding="utf-8") as f:
                    text = f.read()
                self.assertEqual(text.splitlines()[0], wc.border_name(pid, display, iso, rel))
                rings = wc.poly_rings(text)
                self.assertTrue(any(not hole for hole, _pts in rings), pid)
                lons, lats = wc.poly_points(text)
                self.assertTrue(w < min(lons) and max(lons) < e and s < min(lats) and max(lats) < n, pid)
                areas[name] = wc.Area(rings)
        self.assertEqual(sorted(f[:-5] for f in os.listdir(wc.BORDERS_DIR) if f.endswith(".poly")), sorted(files))
        self.assertEqual(len(files), len(self.KANTO) + len(self.CHUBU) + 3)
        for name, (x, y) in capitals.items():
            self.assertEqual([k for k, a in areas.items() if a.inside(x, y)], [name], name)
        for name, places in communities.items():
            for x, y in places:
                self.assertEqual([k for k, a in areas.items() if a.inside(x, y)], [name], (name, x, y))
        self.assertTrue(areas["tokyo"].inside(142.19, 27.09))   # Chichijima (Ogasawara)
        self.assertTrue(areas["tokyo"].inside(139.39, 34.08))   # Miyakejima (Izu)
        self.assertTrue(areas["niigata"].inside(138.4, 38.05))  # Sado

    def build(self, borders=wc.BORDERS_DIR, index=FIXTURE):
        out = os.path.join(self.tmp.name, "catalog")
        rc, err = run("build", "--index", index, "--polys", POLYS, "--reserved", os.path.join(INFRA, "regions"),
                      "--out-dir", out, "--borders", borders)
        self.assertEqual(rc, 0, err)
        with open(os.path.join(out, "catalog.json"), encoding="utf-8") as f:
            return out, {r["id"]: r for r in json.load(f)["regions"]}, err

    def test_build_splits_kanto(self):
        out, by_id, err = self.build()
        self.assertNotIn("japan-kanto", by_id)
        self.assertNotIn("japan-kanto: not split", err)
        self.assertEqual(sorted(r for r in by_id if r.startswith("japan-kanto-")),
                         ["japan-kanto-" + p for p in self.KANTO])
        self.assertIn("japan-hokkaido", by_id, "regions not in the table stay as they are")
        tk = by_id["japan-kanto-tokyo"]
        url = "https://download.geofabrik.de/asia/japan/kanto-latest.osm.pbf"
        self.assertEqual((tk["name"], tk["parent"], tk["path"], tk["country"], tk["driving_side"], tk["release"]),
                         ("Tokyo", "japan-kanto", ["Japan", "Kanto"], "JP", "left", "packs-asia-japan"))
        self.assertEqual((tk["source"]["provider"], tk["source"]["url"], tk["source"]["relation"],
                          tk["source"]["iso3166_2"], tk["source"]["border"], tk["clip"], tk["bbox_from"]),
                         ("geofabrik", url, 1543125, "JP-13", "borders/japan-kanto-tokyo.poly", True, "border"))
        self.assertNotIn("_rings", tk)
        # Its box: of all of Tokyo's islands (Ogasawara reaches 26.3° N).
        self.assertLess(tk["bbox"][1], 26.5)
        self.assertEqual(tk["fallback"]["candidates"], [["asia/japan/kanto"], ["asia/japan"]])
        self.assertEqual(tk["fallback"]["poly"], "polys/japan-kanto-tokyo.poly")
        # The profile cuts the part out of Kanto's extract along its border.
        prof = wc.read_profile(os.path.join(out, "regions", "japan-kanto-tokyo.env"))
        self.assertEqual((prof["OSM_EXTRACT_URL"], prof["CLIP"], prof["OSM_CLIP_POLY"], prof["REGION_PARENT"],
                          prof["OSM_FALLBACK"], prof["OSMFR_CANDIDATES"], prof["COUNTRY"], prof["DRIVING_SIDE"]),
                         (url, "1", "../polys/japan-kanto-tokyo.poly", "japan-kanto", "parent osmfr",
                          "asia/japan/kanto|asia/japan", "JP", "left"))
        self.assertEqual(prof["BBOX"], ",".join(f"{v:g}" for v in tk["bbox"]))
        with open(os.path.join(out, "polys", "japan-kanto-tokyo.poly"), encoding="utf-8") as f:
            clip = wc.poly_rings(f.read())
        with open(wc.border_path(wc.BORDERS_DIR, "japan-kanto-tokyo"), encoding="utf-8") as f:
            border = wc.poly_rings(f.read())
        self.assertEqual(clip, border)
        # Whole regions keep CLIP="0".
        self.assertEqual(wc.read_profile(os.path.join(out, "regions", "japan-hokkaido.env"))["CLIP"], "0")
        # bash reads the profile as clip-region.sh does: CLIP=1 and the polygon.
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "REGION": "japan-kanto-tokyo",
               "CATALOG_DIR": out, "DATA_DIR": os.path.join(self.tmp.name, "data")}
        script = 'source "$1"; printf "%s\\n" "$CLIP" "$OSM_CLIP_POLY" "$REGION_PROFILE"'
        lines = subprocess.run(["bash", "-c", script, "_", os.path.join(HERE, "config.sh")],
                               capture_output=True, text=True, check=True, env=env).stdout.splitlines()
        self.assertEqual(lines[0], "1")
        self.assertEqual(os.path.realpath(lines[1]),
                         os.path.realpath(os.path.join(out, "polys", "japan-kanto-tokyo.poly")))
        self.assertEqual(lines[2], os.path.join(out, "regions", "japan-kanto-tokyo.env"))
        # The old id and the Geofabrik path select the parts; their jobs share
        # the download cache (one extract) but not the artifact name.
        cat = os.path.join(out, "catalog.json")
        sizes = os.path.join(self.tmp.name, "sizes.json")
        with open(sizes, "w", encoding="utf-8") as f:
            json.dump({url: 600_000_000}, f)
        plan = os.path.join(self.tmp.name, "plan.json")
        for scope in ("japan-kanto", "catalog:asia/japan/kanto"):
            rc, perr = run("plan", "--scope", scope, "--catalog", cat, "--profiles", os.path.join(INFRA, "regions"),
                           "--sizes", sizes, "--out", plan)
            self.assertEqual(rc, 0, perr)
            with open(plan, encoding="utf-8") as f:
                p = json.load(f)
            self.assertEqual(p["regions"], ["japan-kanto-" + n for n in self.KANTO])
            self.assertEqual(len({b["key"] for b in p["batches"]}), 1)
            self.assertEqual(len({b["artifact"] for b in p["batches"]}), 7)
            self.assertEqual(p["source_bytes"], 600_000_000)  # one extract, counted once
        rc, perr = run("plan", "--scope", "catalog:asia/japan/kanto/tokyo", "--catalog", cat, "--out", plan)
        self.assertEqual(rc, 0, perr)
        with open(plan, encoding="utf-8") as f:
            self.assertEqual(json.load(f)["regions"], ["japan-kanto-tokyo"])

    def test_build_splits_nunavut(self):
        # Nunavut's map alone was over GitHub's 2 GiB asset limit: published
        # as its three regions, cut out of Nunavut's Geofabrik extract.
        out, by_id, err = self.build()
        self.assertNotIn("canada-nunavut", by_id)
        parts = ["canada-nunavut-kitikmeot", "canada-nunavut-kivalliq", "canada-nunavut-qikiqtaaluk"]
        self.assertEqual(sorted(r for r in by_id if r.startswith("canada-nunavut")), parts)
        url = "https://download.geofabrik.de/north-america/canada/nunavut-latest.osm.pbf"
        for pid in parts:
            r = by_id[pid]
            self.assertEqual((r["parent"], r["path"], r["country"], r["driving_side"], r["release"], r["clip"],
                              r["source"]["url"], r["source"]["border"]),
                             ("canada-nunavut", ["Canada", "Nunavut"], "CA", "right", "packs-north-america-canada",
                              True, url, f"borders/{pid}.poly"))
            self.assertNotIn("iso3166_2", r["source"])
            prof = wc.read_profile(os.path.join(out, "regions", pid + ".env"))
            self.assertEqual((prof["OSM_EXTRACT_URL"], prof["CLIP"], prof["OSM_CLIP_POLY"], prof["REGION_PARENT"]),
                             (url, "1", f"../polys/{pid}.poly", "canada-nunavut"))
        q = by_id["canada-nunavut-qikiqtaaluk"]
        self.assertEqual((q["name"], q["source"]["relation"], q["source"]["wikidata"]),
                         ("Qikiqtaaluk", 9493166, "Q1421013"))
        # Its box: from the islands in James Bay to Ellesmere Island.
        self.assertLess(q["bbox"][1], 52.5)
        self.assertGreater(q["bbox"][3], 83)
        self.assertEqual(by_id["japan-kanto-tokyo"]["source"]["iso3166_2"], "JP-13")
        # The old id selects the parts, which share one download.
        plan = os.path.join(self.tmp.name, "plan.json")
        rc, perr = run("plan", "--scope", "canada-nunavut", "--catalog", os.path.join(out, "catalog.json"),
                       "--profiles", os.path.join(INFRA, "regions"), "--out", plan)
        self.assertEqual(rc, 0, perr)
        with open(plan, encoding="utf-8") as f:
            p = json.load(f)
        self.assertEqual(p["regions"], parts)
        self.assertEqual(len({b["key"] for b in p["batches"]}), 1)

    def test_one_border_missing_keeps_the_region_whole(self):
        borders = os.path.join(self.tmp.name, "borders")
        os.makedirs(borders)
        for f in os.listdir(wc.BORDERS_DIR):
            if f != "japan-kanto-gunma.poly":
                with open(os.path.join(wc.BORDERS_DIR, f), encoding="utf-8") as src, \
                        open(os.path.join(borders, f), "w", encoding="utf-8") as dst:
                    dst.write(src.read())
        _out, by_id, err = self.build(borders)
        self.assertIn("japan-kanto", by_id)
        self.assertFalse([r for r in by_id if r.startswith("japan-kanto-")])
        self.assertIn("japan-kanto: not split into its 7 parts, no border for japan-kanto-gunma", err)
        self.assertIsNone(by_id["japan-kanto"].get("clip"))

    def test_rest_of_the_region_goes_to_the_rest_part(self):
        # Kanto's polygon with a box around a remote island no border reaches
        # (Minami-Torishima): the box goes to Tokyo, Tokyo's bbox grows.
        with open(FIXTURE, encoding="utf-8") as f:
            data = json.load(f)
        island = [[153.7, 24.0], [154.3, 24.0], [154.3, 24.6], [153.7, 24.6], [153.7, 24.0]]
        for feat in data["features"]:
            if feat["properties"]["id"] == "kanto":
                feat["geometry"]["coordinates"].append([island])
        index = os.path.join(self.tmp.name, "index.json")
        with open(index, "w", encoding="utf-8") as f:
            json.dump(data, f)
        out, by_id, err = self.build(index=index)
        self.assertIn("japan-kanto: 1 ring(s) of its polygon reached by no border, given to japan-kanto-tokyo", err)
        self.assertEqual(by_id["japan-kanto-tokyo"]["bbox"][2], 154.3)
        self.assertLess(by_id["japan-kanto-chiba"]["bbox"][2], 141.5)
        with open(os.path.join(out, "polys", "japan-kanto-tokyo.poly"), encoding="utf-8") as f:
            self.assertTrue(wc.Area(wc.poly_rings(f.read())).inside(154.0, 24.3))
        # Without a "rest" part it is reported.
        rings = [(False, [tuple(p) for p in island[:-1]])]
        r = {"id": "japan-kanto", "parent": "japan", "path": ["Japan"], "name": "Kanto", "release": "packs-asia-japan",
             "source": {"path": "asia/japan/kanto", "url": "u"}}
        no_rest = {k: v for k, v in wc.BORDER_SPLITS["kanto"].items() if k != "rest"}
        with unittest.mock.patch.dict(wc.BORDER_SPLITS, {"kanto": no_rest}):
            parts, notes = wc.border_regions(r, "kanto", wc.BORDERS_DIR, rings)
        self.assertEqual(len(parts), 7)
        self.assertIn("reached by no border and no \"rest\" part", notes[0])
        # outlying_rings: a ring with a part's point inside, or inside a part, is reached.
        part = [(False, [(0, 0), (2, 0), (2, 2), (0, 2)])]
        self.assertEqual(wc.outlying_rings([(False, [(1, 1), (5, 1), (5, 5), (1, 5)])], [part]), [])
        self.assertEqual(wc.outlying_rings([(False, [(0.5, 0.5), (1, 0.5), (1, 1)])], [part]), [])
        far = (False, [(10, 10), (11, 10), (11, 11)])
        self.assertEqual(wc.outlying_rings([far, (True, [(10, 10), (11, 10), (11, 11)])], [part]), [far])

    def test_table_region_must_match(self):
        r = {"id": "japan-chubu-x", "source": {}}
        with self.assertRaises(ValueError):
            wc.border_regions(r, "chubu", wc.BORDERS_DIR)


if __name__ == "__main__":
    unittest.main(verbosity=2)
