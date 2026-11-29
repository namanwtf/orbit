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

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "world_catalog.py")
FIXTURE = os.path.join(HERE, "fixtures", "geofabrik-index-v1.json")
POLYS = os.path.join(HERE, "fixtures", "polys")
INFRA = os.path.dirname(HERE)

spec = importlib.util.spec_from_file_location("world_catalog", SCRIPT)
wc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(wc)


def run(*args):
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
        # Whole countries, even with sub-regions in the index (the Netherlands).
        for rid in ("netherlands", "austria", "switzerland", "kenya", "taiwan", "malta", "new-zealand"):
            self.assertIn(rid, ids)
        self.assertNotIn("netherlands-noord-holland", ids)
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

    def test_driving_side(self):
        left = ("great-britain-scotland", "india-northern-zone", "japan-kanto", "kenya", "australia", "fiji",
                "malta", "isle-of-man", "sri-lanka", "new-zealand", "us-us-virgin-islands", "hong-kong")
        right = ("netherlands", "germany-berlin", "us-georgia", "china-beijing", "taiwan", "somalia",
                 "russia-central-fed-district", "canada-ontario", "france-ile-de-france", "georgia")
        for rid in left:
            self.assertEqual(self.by_id[rid]["driving_side"], "left", rid)
        for rid in right:
            self.assertEqual(self.by_id[rid]["driving_side"], "right", rid)
        self.assertEqual(self.by_id["antarctica"]["driving_side"], "")
        # A territory with its own ISO code inside a split country.
        vi = self.by_id["us-us-virgin-islands"]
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
        regions, _problems, fatal = wc.build_catalog(index, POLYS)
        self.assertEqual(fatal, [])
        self.assertEqual([r["id"] for r in regions], [r["id"] for r in self.catalog["regions"]])

    def test_parent_and_path(self):
        ob = self.by_id["germany-bayern-oberbayern"]
        self.assertEqual((ob["parent"], ob["path"], ob["country_name"]), ("germany-bayern", ["Germany", "Bayern"], "Germany"))
        kent = self.by_id["great-britain-england-kent"]
        self.assertEqual((kent["parent"], kent["path"]), ("great-britain-england", ["United Kingdom", "England"]))
        self.assertEqual(self.by_id["us-georgia"]["path"], ["United States"])
        self.assertEqual(self.by_id["netherlands"]["parent"], None)
        self.assertEqual(self.by_id["netherlands"]["path"], [])

    def test_bboxes(self):
        for r in self.catalog["regions"]:
            w, s, e, n = r["bbox"]
            self.assertTrue(-180 <= w < e <= 180 and -90 <= s < n <= 90, r["id"])
        self.assertEqual(self.by_id["netherlands"]["bbox"], [3.07, 50.73, 7.24, 53.75])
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
        self.assertEqual(self.by_id["us-us-virgin-islands"]["release"], "packs-north-america-us")
        # Too many regions for one release is an error, not a silent overflow.
        with open(FIXTURE, encoding="utf-8") as f:
            index = wc.Index(json.load(f))
        orig = wc.MAX_REGIONS_PER_RELEASE
        try:
            wc.MAX_REGIONS_PER_RELEASE = 30  # packs-asia-china has 31
            _r, _problems, fatal = wc.build_catalog(index, POLYS)
        finally:
            wc.MAX_REGIONS_PER_RELEASE = orig
        self.assertEqual(len(fatal), 1)
        self.assertIn("release packs-asia-china: 31 regions", fatal[0])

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
            self.assertNotIn("CHECK_ROUTING", f.read())
        # A hand-written profile keeps working, and wins over the catalog.
        env["REGION"] = "amsterdam"
        out = subprocess.run(["bash", "-c", script, "_", os.path.join(HERE, "config.sh")],
                             capture_output=True, text=True, check=True, env=env).stdout.splitlines()
        self.assertEqual(out, [os.path.join(INFRA, "regions", "amsterdam.env"), "4.70,52.27,5.10,52.46", "1",
                               "NL", "Netherlands", "NL", "packs-latest"])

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

    def test_hand_made_regions_without_catalog(self):
        out = os.path.join(self.tmp.name, "plan2.json")
        rc, err = run("plan", "--scope", "amsterdam tokyo", "--profiles", self.profiles, "--out", out)
        self.assertEqual(rc, 0, err)
        rc, err = run("plan", "--scope", "catalog:asia", "--profiles", self.profiles, "--out", out)
        self.assertEqual(rc, 1)
        self.assertIn("catalog is not available", err)

    def test_rotation(self):
        manifest = os.path.join(self.tmp.name, "packs.json")
        ids = ["amsterdam", "delhi-ncr", "tokyo", "kenya", "netherlands", "germany-berlin", "china-guangdong",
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
        sizes = {"https://download.geofabrik.de/europe/netherlands-latest.osm.pbf": 1_300_000_000,
                 "https://download.geofabrik.de/asia/taiwan-latest.osm.pbf": 900_000_000}
        sf = os.path.join(self.tmp.name, "sizes.json")
        with open(sf, "w", encoding="utf-8") as f:
            json.dump(sizes, f)
        p, _ = self.plan("catalog:all", "--max-jobs", "10", "--sizes", sf)
        self.assertIn({"netherlands"}, [set(b["ids"].split()) for b in p["batches"]])
        self.assertIn({"taiwan"}, [set(b["ids"].split()) for b in p["batches"]])
        self.assertEqual(p["source_bytes"], 2_200_000_000)
        # One region per job when the matrix has room; the cache key is the URL's.
        p, _ = self.plan("kenya amsterdam")
        self.assertEqual([b["ids"] for b in p["batches"]], ["kenya", "amsterdam"])
        self.assertNotEqual(p["batches"][0]["key"], p["batches"][1]["key"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
