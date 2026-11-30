#!/usr/bin/env python3
"""Tests for build_search_index.py's "tags" section, unnamed category places and
de-duplication (standard library only, no data needed). Also checks that the
builder's CATEGORY_TAGS are exactly the tags of the app's category chips
(SearchCategory.kt).

    python3 -I infra/scripts/test_build_search_index.py
"""
import importlib.util
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "build_search_index.py")
APP_CATEGORIES = os.path.join(HERE, "..", "..", "apps", "android", "app", "src", "main", "java", "org", "orbitmaps",
                              "app", "search", "categories", "SearchCategory.kt")


def load_builder():
    spec = importlib.util.spec_from_file_location("build_search_index", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def app_category_tags():
    """The OSM tags in the app's SearchCategory enum ("amenity=cafe", ...)."""
    with open(APP_CATEGORIES, encoding="utf-8") as f:
        src = f.read()
    body = src[src.index("enum class SearchCategory"):]
    body = body[:body.index("companion object")]
    # the tags are the only string literals with "=" (labels, feature and legacy kinds have none)
    return set(re.findall(r'"([a-z_]+=[a-z_]+)"', body))


def point(lon, lat, **props):
    return {"type": "Feature", "geometry": {"type": "Point", "coordinates": [lon, lat]}, "properties": props}


FEATURES = [
    point(4.8800, 52.3600, name="Koffie Huis", amenity="cafe", **{"name:nl": "Koffiehuis", "alt_name": "De Koffie"}),
    point(4.8810, 52.3610, name="Albert Heijn", shop="supermarket"),
    # the same chain 500 m away is another place; the same shop mapped twice 10 m apart is one
    point(4.8880, 52.3610, name="Albert Heijn", shop="supermarket"),
    point(4.8881, 52.3610, name="Albert Heijn", shop="supermarket"),
    point(4.8820, 52.3620, name="Spar", shop="supermarket;convenience"),
    point(4.8825, 52.3625, name="Hema", shop="variety_store", tourism="information", leisure="playground"),
    point(4.8830, 52.3630, name="Rabobank", amenity="bank", atm="yes"),
    point(4.8840, 52.3640, name="Apotheek Centrum", amenity="pharmacy", healthcare="pharmacy"),
    point(4.8850, 52.3650, name="Apotheek Zuid", shop="chemist", healthcare="pharmacy"),
    # unnamed: two toilets in the same ~1 km cell both stay; a private one does not
    point(4.8900, 52.3700, amenity="toilets"),
    point(4.8905, 52.3702, amenity="toilets"),
    point(4.8910, 52.3704, amenity="toilets", access="private"),
    point(4.8920, 52.3710, amenity="atm", operator="ING"),
    point(4.8930, 52.3720, amenity="atm"),
    # unnamed and not a category worth an entry
    point(4.8940, 52.3730, amenity="bench"),
    point(4.8950, 52.3740, name="Dam", place="square"),
    point(4.8960, 52.3750, name="Damrak", highway="primary"),
    # a station's platforms and stop positions share its name: one stop entry per ~1 km cell
    point(4.9000, 52.3780, name="Centraal Station", public_transport="platform", railway="tram_stop"),
    point(4.9010, 52.3782, name="Centraal Station", public_transport="stop_position"),
    point(4.9022, 52.3790, name="Centraal Station", highway="bus_stop"),
    point(4.9008, 52.3786, name="Amsterdam Centraal", railway="station"),
    point(4.9016, 52.3789, name="Amsterdam Centraal", public_transport="station"),
    # two branches of a chain 300 m apart in the same ~1 km cell are two places
    point(4.8701, 52.3501, name="Febo", amenity="fast_food"),
    point(4.8740, 52.3510, name="Febo", amenity="fast_food"),
]

# Named commercial / office / institutional features and named areas, often mapped
# as areas (ways/relations): business/tech/industrial parks, company HQs, named
# buildings, towers, clinics and workshops. The widened tags-filter extracts them
# and classify() now gives each a sensible kind (kept in its own fixture so the
# feature count does not shift the local-language share the cases above rely on).
NAMED_FEATURES = [
    point(77.3800, 28.5000, name="Advant Navis Business Park", landuse="commercial"),
    point(77.3300, 28.5700, name="Tech Park One", office="company"),
    point(77.0890, 28.4949, name="DLF Cyber Hub", building="commercial"),
    point(77.1000, 28.5000, name="World Trade Tower", building="yes"),
    point(77.2200, 28.6300, name="Pitampura TV Tower", **{"man_made": "tower"}),
    point(77.2300, 28.6400, name="Max Clinic", healthcare="clinic"),
    point(77.2400, 28.6500, name="Rajesh Tailor", craft="tailor"),
    # an unnamed building is dropped by the name gate (no flood from building=*)
    point(77.2500, 28.6600, building="yes"),
]


class TagsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        src = os.path.join(cls.tmp.name, "in.geojsonseq")
        with open(src, "w", encoding="utf-8") as f:
            for feat in FEATURES:
                f.write("\x1e" + json.dumps(feat) + "\n")
        cls.out = os.path.join(cls.tmp.name, "out.json")
        p = subprocess.run([sys.executable, "-I", SCRIPT, src, cls.out, "test"], capture_output=True, text=True)
        if p.returncode != 0:
            raise AssertionError(p.stderr)
        with open(cls.out, encoding="utf-8") as f:
            cls.raw = f.read()
        cls.index = json.loads(cls.raw)
        cls.items = cls.index["items"]
        cls.tags = cls.index["tags"]

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def names(self, tag):
        return sorted(self.items[i][0] for i in self.tags.get(tag, []))

    def test_rows_are_unchanged(self):
        # apps/web and .github/workflows/search.yml read rows of 5 or 6 elements
        self.assertEqual(self.index["v"], 2)
        for r in self.items:
            self.assertIn(len(r), (5, 6), r)
            self.assertIsInstance(r[0], str)
            self.assertIsInstance(r[1], str)

    def test_tags_come_before_items(self):
        # a streaming reader knows the tags of an entry when it reaches it
        self.assertLess(self.raw.index('"tags"'), self.raw.index('"items"'))

    def test_tags_point_at_main_entries(self):
        self.assertEqual(self.names("amenity=cafe"), ["Koffie Huis"])
        self.assertEqual(self.names("shop=supermarket"), ["Albert Heijn", "Albert Heijn", "Spar"])
        # name variants share the place's position but are never tagged
        variants = [r for r in self.items if r[0] in ("Koffiehuis", "De Koffie")]
        self.assertEqual(len(variants), 2)
        tagged = {i for ids in self.tags.values() for i in ids}
        for i, r in enumerate(self.items):
            if r[0] in ("Koffiehuis", "De Koffie"):
                self.assertNotIn(i, tagged)

    def test_only_category_tags_are_written(self):
        # a tag no category chip uses only makes the file bigger
        builder = load_builder()
        self.assertTrue(set(self.tags) <= set(builder.CATEGORY_TAGS), sorted(self.tags))
        for tag in ("shop=convenience", "amenity=bank", "shop=chemist", "shop=variety_store",
                    "tourism=information", "leisure=playground"):
            self.assertNotIn(tag, self.tags)
        self.assertIn("Hema", [r[0] for r in self.items])  # still found by name

    def test_secondary_tags(self):
        self.assertEqual(self.names("atm=yes"), ["Rabobank"])
        # healthcare=* is kept only where no amenity=* says the same
        self.assertEqual(self.names("amenity=pharmacy"), ["Apotheek Centrum"])
        self.assertEqual(self.names("healthcare=pharmacy"), ["Apotheek Zuid"])

    def test_unnamed_category_places(self):
        self.assertEqual(self.names("amenity=toilets"), ["Toilets", "Toilets"])
        self.assertEqual(self.names("amenity=atm"), ["ATM", "ING ATM"])
        names = [r[0] for r in self.items]
        self.assertNotIn("Bench", names)
        # low rank: named places stay ahead of them in text search
        for i in self.tags["amenity=toilets"]:
            self.assertLessEqual(self.items[i][4], 20)
        ranks = [r[4] for r in self.items]
        self.assertEqual(ranks, sorted(ranks, reverse=True))

    def test_untagged_places_still_indexed(self):
        names = [r[0] for r in self.items]
        self.assertIn("Dam", names)
        self.assertIn("Damrak", names)
        self.assertEqual(names.count("Albert Heijn"), 2)
        tagged = {i for ids in self.tags.values() for i in ids}
        self.assertNotIn(names.index("Damrak"), tagged)

    def test_transit_stops_collapse_but_chain_branches_do_not(self):
        rows = [(r[0], r[1]) for r in self.items]
        self.assertEqual(rows.count(("Centraal Station", "stop")), 1)
        self.assertEqual(rows.count(("Amsterdam Centraal", "station")), 1)
        self.assertEqual(rows.count(("Febo", "food")), 2)
        self.assertEqual(self.names("amenity=fast_food"), ["Febo", "Febo"])


class NamedCommercialTest(unittest.TestCase):
    """Named commercial/office/institutional features and areas (the fix for
    offline search missing businesses, offices, business parks and buildings)."""

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        src = os.path.join(cls.tmp.name, "named.geojsonseq")
        with open(src, "w", encoding="utf-8") as f:
            for feat in NAMED_FEATURES:
                f.write("\x1e" + json.dumps(feat) + "\n")
        out = os.path.join(cls.tmp.name, "named.json")
        p = subprocess.run([sys.executable, "-I", SCRIPT, src, out, "test"], capture_output=True, text=True)
        if p.returncode != 0:
            raise AssertionError(p.stderr)
        with open(out, encoding="utf-8") as f:
            cls.items = json.load(f)["items"]

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def row_of(self, name):
        return next((r for r in self.items if r[0] == name), None)

    def test_named_commercial_and_building_features_are_indexed(self):
        # a named business/tech/industrial park (mapped as a commercial area) and a
        # bare office area are offices; they used to be dropped by the builder
        self.assertEqual(self.row_of("Advant Navis Business Park")[1], "office")
        self.assertEqual(self.row_of("Tech Park One")[1], "office")
        # named buildings, towers, clinics and workshops get a sensible kind
        self.assertEqual(self.row_of("DLF Cyber Hub")[1], "office")  # building=commercial
        self.assertEqual(self.row_of("World Trade Tower")[1], "building")  # building=yes
        self.assertEqual(self.row_of("Pitampura TV Tower")[1], "landmark")  # man_made
        self.assertEqual(self.row_of("Max Clinic")[1], "hospital")  # healthcare=clinic
        self.assertEqual(self.row_of("Rajesh Tailor")[1], "shop")  # craft
        # a generic building ranks well below cities / stations / landmarks
        self.assertLess(self.row_of("World Trade Tower")[4], 60)

    def test_unnamed_building_is_dropped(self):
        # building=* is extracted wholesale by the tags-filter; the name gate keeps
        # the index from flooding with unnamed buildings
        self.assertEqual(sum(1 for r in self.items if r[1] == "building"), 1)


class ClassifyTest(unittest.TestCase):
    """classify() gives newly-admitted named features a sensible (kind, rank)."""

    def setUp(self):
        self.classify = load_builder().classify

    def test_business_and_office_areas(self):
        self.assertEqual(self.classify({"landuse": "commercial", "name": "X"})[0], "office")
        self.assertEqual(self.classify({"landuse": "industrial", "name": "X"})[0], "office")
        self.assertEqual(self.classify({"office": "company", "name": "X"})[0], "office")

    def test_building_man_made_healthcare_craft(self):
        self.assertEqual(self.classify({"building": "yes", "name": "X"})[0], "building")
        self.assertEqual(self.classify({"building": "commercial", "name": "X"})[0], "office")
        self.assertEqual(self.classify({"building": "retail", "name": "X"})[0], "mall")
        self.assertEqual(self.classify({"man_made": "tower", "name": "X"})[0], "landmark")
        self.assertEqual(self.classify({"healthcare": "hospital", "name": "X"})[0], "hospital")
        self.assertEqual(self.classify({"healthcare": "pharmacy", "name": "X"})[0], "amenity")
        self.assertEqual(self.classify({"craft": "tailor", "name": "X"})[0], "shop")

    def test_ranks_keep_important_places_ahead_of_buildings(self):
        building_rank = self.classify({"building": "yes", "name": "X"})[1]
        for tags in ({"place": "city"}, {"railway": "station"}, {"aeroway": "aerodrome"},
                     {"tourism": "museum"}, {"man_made": "tower"}):
            self.assertGreater(self.classify(dict(tags, name="X"))[1], building_rank)


class CategoryTagsAgreementTest(unittest.TestCase):
    """The builder writes exactly the tags the app's category chips read."""

    def test_builder_and_app_agree(self):
        builder = load_builder()
        app = app_category_tags()
        self.assertGreaterEqual(len(app), 10, app)
        self.assertEqual(set(builder.CATEGORY_TAGS), app,
                         "CATEGORY_TAGS in build_search_index.py and SearchCategory.kt differ")
        self.assertEqual(len(builder.CATEGORY_TAGS), len(set(builder.CATEGORY_TAGS)))

    def test_unnamed_labels_are_category_tags(self):
        builder = load_builder()
        self.assertTrue(set(builder.UNNAMED) <= set(builder.CATEGORY_TAGS))


if __name__ == "__main__":
    unittest.main()
