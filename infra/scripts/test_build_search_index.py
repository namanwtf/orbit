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
import shlex
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "build_search_index.py")
SHELL = os.path.join(HERE, "build-search-index.sh")
SOCIETIES = os.path.join(HERE, "fixtures", "societies.osm")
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
        # apps/web and .github/workflows/search.yml read the first five elements; v3 may add details
        self.assertEqual(self.index["v"], 3)
        for r in self.items:
            self.assertIn(len(r), (5, 6, 7), r)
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


ADDRESS_FEATURES = [
    # an address point, India style: housenumber + a sector as the street
    point(77.0600, 28.4400, **{"addr:housenumber": "H-34", "addr:street": "Sector 29", "addr:city": "Gurgaon",
                               "addr:postcode": "122001"}),
    # the same address mapped again on its building 20 m away: one entry
    point(77.0601, 28.4401, building="yes", **{"addr:housenumber": "H-34", "addr:street": "Sector 29",
                                                "addr:city": "Gurgaon"}),
    # another number on the same street
    point(77.0610, 28.4410, **{"addr:housenumber": "H-35", "addr:street": "Sector 29", "addr:city": "Gurgaon"}),
    point(-0.1585, 51.5237, **{"addr:housenumber": "221B", "addr:street": "Baker Street", "addr:city": "London"}),
    # addr:place and addr:suburb instead of a street
    point(77.3000, 28.5800, **{"addr:housenumber": "12", "addr:place": "Gaur City", "addr:suburb": "Greater Noida"}),
    # a bare number says nothing about where: dropped
    point(77.3100, 28.5900, **{"addr:housenumber": "7"}),
    # a business with an address and every detail
    point(77.0620, 28.4420, name="Spice Garden", amenity="restaurant", cuisine="north_indian;mughlai",
          phone="+91 124 400 0000;+91 98100 00000", opening_hours="Mo-Su 11:00-23:00",
          website="https://www.spicegarden.example/", wheelchair="limited",
          **{"addr:housenumber": "H-36", "addr:street": "Sector 29", "addr:city": "Gurgaon",
             "addr:postcode": "122001", "alt_name": "Spice Garden Restaurant"}),
    point(77.0630, 28.4430, name="Chemist Plus", amenity="pharmacy", **{"contact:phone": "+91 11 2222 3333",
                                                                         "contact:website": "http://chemist.example"}),
    point(77.0640, 28.4440, name="Plain Cafe", amenity="cafe"),
    # a landmark with an OSM description and Wikidata/Wikipedia links
    point(77.2410, 28.6562, name="Red Fort", historic="monument", tourism="attraction",
          wikidata="Q3659", wikipedia="en:Red Fort",
          description="A 17th-century Mughal fort in Old Delhi."),
]


class AddressAndDetailsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        src = os.path.join(cls.tmp.name, "addr.geojsonseq")
        with open(src, "w", encoding="utf-8") as f:
            for feat in ADDRESS_FEATURES:
                f.write("\x1e" + json.dumps(feat) + "\n")
        out = os.path.join(cls.tmp.name, "addr.json")
        p = subprocess.run([sys.executable, "-I", SCRIPT, src, out, "test"], capture_output=True, text=True)
        if p.returncode != 0:
            raise AssertionError(p.stderr)
        with open(out, encoding="utf-8") as f:
            cls.index = json.load(f)
        cls.items = cls.index["items"]

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def row_of(self, name):
        return next((r for r in self.items if r[0] == name), None)

    def addresses(self):
        return sorted(r[0] for r in self.items if r[1] == "address")

    def test_version_and_locality_table(self):
        self.assertEqual(self.index["v"], 3)
        self.assertIsInstance(self.index["loc"], list)
        self.assertEqual(len(self.index["loc"]), len(set(self.index["loc"])))

    def test_address_entries(self):
        # one entry per address string per ~100 m (the point and its building), the bare number is dropped
        self.assertEqual(self.addresses(), [
            "12, Gaur City, Greater Noida", "221B, Baker Street, London",
            "H-34, Sector 29, Gurgaon", "H-35, Sector 29, Gurgaon", "H-36, Sector 29, Gurgaon"])
        r = self.row_of("H-34, Sector 29, Gurgaon")
        self.assertEqual(r[1], "address")
        self.assertEqual(r[4], load_builder().ADDRESS_RANK)
        self.assertEqual(len(r), 5)  # no details on an address entry

    def test_addresses_rank_below_places(self):
        ranks = {r[0]: r[4] for r in self.items}
        self.assertLess(ranks["H-35, Sector 29, Gurgaon"], ranks["Plain Cafe"])

    def test_details_of_a_business(self):
        r = self.row_of("Spice Garden")
        d = r[-1]
        self.assertIsInstance(d, dict)
        self.assertEqual(d["p"], "+91 124 400 0000")  # first of the list
        self.assertEqual(d["h"], "Mo-Su 11:00-23:00")
        self.assertEqual(d["w"], "www.spicegarden.example")  # no scheme, no trailing slash
        self.assertEqual(d["c"], "north_indian;mughlai")
        self.assertEqual(d["wc"], "l")
        self.assertEqual(d["a"], "H-36, Sector 29")
        self.assertEqual(self.index["loc"][d["l"]], "Gurgaon 122001")

    def test_contact_prefixed_tags_and_omitted_empties(self):
        d = self.row_of("Chemist Plus")[-1]
        self.assertEqual(d, {"p": "+91 11 2222 3333", "w": "http://chemist.example"})
        plain = self.row_of("Plain Cafe")
        self.assertEqual(len(plain), 5)  # nothing to say: the row stays as it was

    def test_description_and_wiki_links(self):
        d = self.row_of("Red Fort")[-1]
        self.assertEqual(d["d"], "A 17th-century Mughal fort in Old Delhi.")
        self.assertEqual(d["wd"], "Q3659")
        self.assertEqual(d["wk"], "en:Red Fort")

    def test_variants_carry_no_details(self):
        v = self.row_of("Spice Garden Restaurant")
        self.assertIsNotNone(v)
        self.assertEqual(len(v), 5)

    def test_row_shape_with_latin_and_details(self):
        # Latin form (a string) comes before the details (an object)
        b = load_builder()
        tr = b.load_transliterator()
        r = b.row("दिल्ली", "city", 77.2, 28.6, 100, tr, {"p": "1"})
        self.assertIsInstance(r[5], str)
        self.assertEqual(r[6], {"p": "1"})
        r2 = b.row("Delhi", "city", 77.2, 28.6, 100, tr, {"p": "1"})
        self.assertEqual(r2[5], {"p": "1"})

    def test_growth_is_reasonable(self):
        # Details add a few short keys to a row; an address entry is one short row.
        # Measured against the same features without addresses and details.
        b = load_builder()
        full = json.dumps(self.index, ensure_ascii=False, separators=(",", ":"))
        slim = json.dumps({"v": 2, "items": [r[:5] for r in self.items if r[1] != "address"]},
                          ensure_ascii=False, separators=(",", ":"))
        bytes_per_address = (len(full) - len(slim)) / max(1, len(self.addresses()))
        self.assertLess(bytes_per_address, 400)


class AddressNameTest(unittest.TestCase):
    def setUp(self):
        self.name = load_builder().address_name

    def test_names(self):
        self.assertEqual(self.name({"addr:housenumber": "34", "addr:street": "MG Road", "addr:city": "Pune"}),
                         "34, MG Road, Pune")
        self.assertEqual(self.name({"addr:housenumber": "34", "addr:suburb": "Sector 29"}), "34, Sector 29")
        # the postcode stands in for a missing city
        self.assertEqual(self.name({"addr:housenumber": "12", "addr:street": "Baker Street",
                                    "addr:postcode": "NW1 6XE"}), "12, Baker Street, NW1 6XE")
        # repeated words are written once
        self.assertEqual(self.name({"addr:housenumber": "5", "addr:street": "Sector 29",
                                    "addr:suburb": "sector 29"}), "5, Sector 29")

    def test_dropped(self):
        self.assertIsNone(self.name({"addr:street": "MG Road"}))
        self.assertIsNone(self.name({"addr:housenumber": "34"}))
        self.assertIsNone(self.name({"addr:housenumber": "34", "addr:city": "Pune"}))
        self.assertIsNone(self.name({"addr:housenumber": "1", "addr:street": "x" * 100}))


class NormKeyMarksTest(unittest.TestCase):
    """norm_key (the de-duplication key) drops accents but keeps the marks of other scripts, as the app does."""

    def setUp(self):
        b = load_builder()
        self.tr = b.load_transliterator()
        self.key = lambda s: b.norm_key(s, self.tr)

    def test_accents_fold(self):
        self.assertEqual(self.key("Café"), "cafe")
        self.assertEqual(self.key("Straße"), "strasse")
        self.assertEqual(self.key("São Paulo"), "sao paulo")
        self.assertEqual(self.key("Champs-Élysées"), "champs elysees")
        self.assertEqual(self.key("مُحَمَّد"), self.key("محمد"))

    def test_kept_scripts_unchanged_where_nothing_was_dropped(self):
        # transliterated scripts give the same key as before
        if self.tr:
            self.assertEqual(self.key("नई दिल्ली"), "nai dilli")
            self.assertEqual(self.key("Красная площадь"), "krasnaya ploshchad")
        self.assertEqual(self.key("東京駅"), "東京駅")

    def test_marks_tell_words_apart(self):
        keys = [self.key(s) for s in ("パン", "バン", "ハン")]
        self.assertEqual(keys, ["パン", "バン", "ハン"])
        self.assertEqual(self.key("ﾊﾟﾝ"), "パン")
        self.assertNotEqual(self.key("ป่า"), self.key("ปา"))
        self.assertNotEqual(self.key("কাল"), self.key("কল"))
        self.assertNotEqual(self.key("பாலம்"), self.key("பலம்"))
        self.assertEqual(self.key("சென்னை சென்ட்ரல்"), "சென்னை சென்ட்ரல்")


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

    def test_housing_societies(self):
        # a named residential area, apartment complex or gated community
        for tags in ({"landuse": "residential"}, {"landuse": "residential", "residential": "apartments"},
                     {"residential": "gated"}, {"building": "apartments"}, {"building": "residential"}):
            self.assertEqual(self.classify(dict(tags, name="X"))[0], "residential", tags)
        # a building whose name says it is housing; one family's home or a nursing home is not
        self.assertEqual(self.classify({"building": "yes", "name": "Aditya Celebrity Homes"})[0], "residential")
        self.assertEqual(self.classify({"building": "yes", "name": "Mangalam Apartment"})[0], "residential")
        self.assertEqual(self.classify({"building": "yes", "name": "Sharma Home"})[0], "building")
        self.assertEqual(self.classify({"building": "yes", "name": "Sarvodaya Nursing Home"})[0], "building")
        # what a place more specifically is still wins
        self.assertEqual(self.classify({"landuse": "residential", "place": "suburb", "name": "X"})[0], "area")
        self.assertEqual(self.classify({"building": "apartments", "shop": "supermarket", "name": "X"})[0], "shop")
        self.assertEqual(self.classify({"building": "apartments", "amenity": "cafe", "name": "X"})[0], "food")
        self.assertEqual(self.classify({"landuse": "commercial", "name": "X"})[0], "office")

    def test_societies_rank_between_buildings_and_areas(self):
        society = self.classify({"landuse": "residential", "name": "X"})[1]
        self.assertGreater(society, self.classify({"building": "yes", "name": "X"})[1])
        self.assertLess(society, self.classify({"place": "suburb", "name": "X"})[1])
        self.assertLess(society, self.classify({"leisure": "park", "name": "X"})[1])

    def test_ranks_keep_important_places_ahead_of_buildings(self):
        building_rank = self.classify({"building": "yes", "name": "X"})[1]
        for tags in ({"place": "city"}, {"railway": "station"}, {"aeroway": "aerodrome"},
                     {"tourism": "museum"}, {"man_made": "tower"}):
            self.assertGreater(self.classify(dict(tags, name="X"))[1], building_rank)

    def test_everyday_places(self):
        c = self.classify
        b = load_builder()
        # a named junction or roundabout node ("Ek Murti Chowk"); a road through a roundabout stays a road
        self.assertEqual(c({"highway": "mini_roundabout", "junction": "roundabout", "name": "X"}), ("landmark", b.JUNCTION_RANK))
        self.assertEqual(c({"junction": "yes", "name": "X"})[0], "landmark")
        self.assertEqual(c({"highway": "traffic_signals", "name": "X"})[0], "landmark")
        self.assertEqual(c({"highway": "primary", "junction": "roundabout", "name": "X"})[0], "road")
        # a market is shopping like a mall, below one; commercial land is still an office area
        self.assertEqual(c({"amenity": "marketplace", "name": "X"}), ("mall", b.MARKET_RANK))
        self.assertEqual(c({"landuse": "retail", "name": "X"}), ("mall", b.MARKET_RANK))
        self.assertLess(b.MARKET_RANK, c({"shop": "mall", "name": "X"})[1])
        # campus grounds, gyms, nature reserves and named grounds, hostels, galleries
        self.assertEqual(c({"landuse": "education", "name": "X"})[0], "education")
        self.assertEqual(c({"leisure": "fitness_centre", "name": "X"})[0], "amenity")
        self.assertEqual(c({"leisure": "sports_centre", "name": "X"})[0], "amenity")
        self.assertEqual(c({"leisure": "nature_reserve", "name": "X"})[0], "park")
        self.assertEqual(c({"landuse": "recreation_ground", "name": "X"})[0], "park")
        self.assertEqual(c({"tourism": "hostel", "name": "X"})[0], "hotel")
        self.assertEqual(c({"tourism": "gallery", "name": "X"})[0], "landmark")
        # named service roads, pedestrian streets and links are roads, below the roads they serve
        self.assertEqual(c({"highway": "service", "name": "X"}), ("road", 30))
        self.assertEqual(c({"highway": "pedestrian", "name": "X"})[0], "road")
        self.assertEqual(c({"highway": "primary_link", "name": "X"})[0], "road")
        self.assertLess(c({"highway": "primary_link", "name": "X"})[1], c({"highway": "primary", "name": "X"})[1])
        # a bus stop is still a stop
        self.assertEqual(c({"highway": "bus_stop", "name": "X"})[0], "stop")

    def test_area_outline(self):
        """osmium export writes a closed way as a line and as a polygon: the line is skipped."""
        outline = load_builder().area_outline
        ring = [[77.0, 28.0], [77.001, 28.0], [77.001, 28.001], [77.0, 28.0]]

        def line(coords, **props):
            return {"type": "Feature", "geometry": {"type": "LineString", "coordinates": coords}, "properties": props}
        self.assertTrue(outline(line(ring, landuse="retail", name="Atta Market")))
        self.assertFalse(outline(line(ring, highway="residential", name="Ring Road")))  # a road, even closed
        self.assertFalse(outline(line(ring, amenity="school", area="no", name="X")))  # no polygon written
        self.assertFalse(outline(line(ring[:3], landuse="retail", name="X")))  # not closed
        self.assertFalse(outline(point(77.0, 28.0, name="X")))

    def test_postcode_of(self):
        postcode_of = load_builder().postcode_of
        self.assertEqual(postcode_of({"addr:postcode": "201318"}), "201318")
        self.assertEqual(postcode_of({"addr:postcode": "201 318"}), "201318")
        self.assertEqual(postcode_of({"addr:postcode": "1012 AB"}), "")  # a street, not an area
        self.assertEqual(postcode_of({"addr:postcode": "12"}), "")
        self.assertEqual(postcode_of({}), "")

    def test_sector_of(self):
        sector_of = load_builder().sector_of
        self.assertEqual(sector_of({"addr:street": "Sector 63"}), "Sector 63")
        self.assertEqual(sector_of({"addr:suburb": "sector-63"}), "Sector 63")
        self.assertEqual(sector_of({"addr:place": "Sector 4 a"}), "Sector 4A")
        self.assertEqual(sector_of({"addr:city": "Sector 063"}), "Sector 63")
        self.assertEqual(sector_of({"addr:street": "Sector 63 Road"}), "")  # a road, not the sector
        self.assertEqual(sector_of({"addr:street": "Main Road", "addr:suburb": "Sector 18"}), "Sector 18")
        self.assertEqual(sector_of({"name": "Sector 63"}), "")  # a name is the place's own, not an address
        self.assertEqual(sector_of({}), "")

    def test_sector_mentioned(self):
        mentioned = load_builder().sector_mentioned
        self.assertEqual(mentioned("Mustard Madras - Sector 104 Noida"), "Sector 104")
        self.assertEqual(mentioned("Apollo Pharmacy", "Shop 15, Jarawa Market, Sec-104"), "Sector 104")
        self.assertEqual(mentioned("myHQ Coworking Sec63"), "Sector 63")
        self.assertEqual(mentioned("Sec. 18 Market"), "Sector 18")
        self.assertEqual(mentioned("Shop 2, Sector 63A"), "Sector 63A")
        self.assertEqual(mentioned("C-56, Sector 62 B Block"), "Sector 62")  # the block, not "Sector 62B"
        self.assertEqual(mentioned("Sector 18", "Near Sector-18 Metro"), "Sector 18")
        self.assertEqual(mentioned("Sector 18 to Sector 62 Shuttle"), "")  # two sectors: neither
        self.assertEqual(mentioned("Secretariat", "Section 8 Office", "Sector Road"), "")
        self.assertEqual(mentioned(None, 7, ""), "")

    def test_a_sector_area_needs_the_points_around_to_agree(self):
        b = load_builder()
        tr = b.load_transliterator()
        sector18 = [(77.322 + i * 0.001, 28.571) for i in range(5)]
        # three listings that say Sector 62 but sit in Sector 18 (geocoded to the middle of town)
        misplaced = [(77.3225 + i * 0.001, 28.5712) for i in range(3)]
        sector62 = [(77.365 + i * 0.001, 28.62) for i in range(3)]
        items = []
        added = b.add_sector_areas(items, {"Sector 18": sector18, "Sector 62": misplaced + sector62}, tr)
        self.assertEqual(added, 2)
        self.assertEqual(sorted(r[:4] for r, _ in items), [["Sector 18", "area", 77.324, 28.571],
                                                           ["Sector 62", "area", 77.366, 28.62]])

    def test_residential_sectors_are_areas(self):
        b = load_builder()
        tr = b.load_transliterator()
        items = [(b.row("Sector 12", "residential", 77.35, 28.59, 40, tr), None),
                 (b.row("सेक्टर 12", "residential", 77.35, 28.59, 40, tr), None),  # its Hindi name
                 (b.row("Sector 12A", "residential", 77.36, 28.6, 65, tr), None),
                 (b.row("Sector 12 Market", "residential", 77.351, 28.591, 40, tr), None),
                 (b.row("Amrapali Zodiac", "residential", 77.4554, 28.5949, 40, tr), None),
                 (b.row("Sector 18", "area", 77.3229, 28.5705, 70, tr), None)]
        self.assertEqual(b.residential_sectors_as_areas(items), 2)
        self.assertEqual([(r[0], r[1], r[4]) for r, _ in items], [
            ("Sector 12", "area", b.SECTOR_RANK), ("सेक्टर 12", "area", b.SECTOR_RANK), ("Sector 12A", "area", 65),
            ("Sector 12 Market", "residential", 40), ("Amrapali Zodiac", "residential", 40),
            ("Sector 18", "area", 70)])

    def test_sector_areas_from_addresses(self):
        b = load_builder()
        tr = b.load_transliterator()
        near = [(77.379 + i * 0.002, 28.623) for i in range(4)]  # four buildings ~200 m apart
        far = [(77.08 + i * 0.002, 28.39) for i in range(3)]  # Gurugram's Sector 63, 30 km away
        stray = [(77.5, 28.7)]  # one wrong address
        items = [(b.row("Sector 18", "area", 77.3229, 28.5705, 70, tr), None)]
        added = b.add_sector_areas(items, {"Sector 63": near + far + stray,
                                           "Sector 18": [(77.322 + i * 0.001, 28.571) for i in range(5)],
                                           "Sector 99": [(77.4, 28.5), (77.401, 28.5)]}, tr)
        self.assertEqual(added, 2)
        rows = sorted(r[:5] for r, _ in items[1:])
        # one per group of three or more, at the group's median; Sector 18 is mapped already; two
        # addresses are not enough
        self.assertEqual(rows, [["Sector 63", "area", 77.082, 28.39, b.SECTOR_RANK],
                                ["Sector 63", "area", 77.382, 28.623, b.SECTOR_RANK]])


def point(lon, lat, **props):
    return {"type": "Feature", "geometry": {"type": "Point", "coordinates": [lon, lat]}, "properties": props}


class WellKnownTest(unittest.TestCase):
    """A famous temple or mosque ranks above the metro station or bus stop named after it."""

    FEATURES = [
        point(77.2773, 28.6127, name="Akshardham", amenity="place_of_worship", tourism="attraction",
              wikidata="Q1", wikipedia="en:Akshardham (Delhi)"),
        point(77.2793, 28.6182, name="Akshardham", railway="station", station="subway",
              wikidata="Q2", wikipedia="en:Akshardham metro station"),
        point(77.2333, 28.6507, name="Jama Masjid", amenity="place_of_worship", historic="mosque", wikidata="Q3"),
        # a chain's link on branches far apart says nothing about one of them
        point(77.10, 28.50, name="City Hospital", amenity="hospital", wikidata="Q9", wikipedia="en:City Hospital"),
        point(77.20, 28.50, name="City Hospital", amenity="hospital", wikidata="Q9", wikipedia="en:City Hospital"),
        point(77.30, 28.50, name="Fuel Point", amenity="fuel", brand="Fuel Point", wikidata="Q8",
              **{"brand:wikidata": "Q8"}),
        point(77.31, 28.55, name="Mayur Vihar", place="suburb"),
        point(77.32, 28.56, name="Desk Hub", office="coworking"),
        point(77.33, 28.57, name="Hive Space", amenity="coworking_space"),
    ]

    @classmethod
    def setUpClass(cls):
        cls.b = load_builder()
        cls.tmp = tempfile.TemporaryDirectory()
        cls.src = os.path.join(cls.tmp.name, "named.geojsonseq")
        with open(cls.src, "w", encoding="utf-8") as f:
            for feat in cls.FEATURES:
                f.write("\x1e" + json.dumps(feat) + "\n")
        out = os.path.join(cls.tmp.name, "out.json")
        p = subprocess.run([sys.executable, "-I", SCRIPT, cls.src, out, "test"], capture_output=True, text=True)
        if p.returncode != 0:
            raise AssertionError(p.stderr)
        with open(out, encoding="utf-8") as f:
            cls.index = json.load(f)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def rank(self, name, kind):
        return [r[4] for r in self.index["items"] if r[0] == name and r[1] == kind]

    def test_rank(self):
        wk = self.b.well_known_rank
        both = {"wikidata": "Q1", "wikipedia": "en:X"}
        self.assertEqual(wk(both, "worship", 45), self.b.WELL_KNOWN_RANK)
        self.assertEqual(wk({"wikidata": "Q1"}, "worship", 45), 55)
        # each sign adds a step, up to WELL_KNOWN_PARTIAL, below a place with both links
        self.assertEqual(wk({"wikidata": "Q1", "heritage": "2", "tourism": "attraction"}, "landmark", 75),
                         self.b.WELL_KNOWN_PARTIAL)
        self.assertEqual(wk({}, "worship", 45), 45)
        # never lowers a rank; stations, stops and shops are left alone
        self.assertEqual(wk(both, "metro", 85), 85)
        self.assertEqual(wk(both, "stop", 20), 20)
        self.assertEqual(wk(both, "shop", 25), 25)
        # a brand's or operator's item, or a link that places far apart share, is not this place's
        self.assertEqual(wk({"wikidata": "Q5", "brand:wikidata": "Q5"}, "hospital", 60), 60)
        self.assertEqual(wk({"wikidata": "Q5", "operator:wikidata": "Q5", "wikipedia": "en:Y"}, "hospital", 60), 70)
        self.assertEqual(wk(both, "hospital", 60, {("wikidata", "Q1")}), 70)

    def test_classify_sights(self):
        classify = self.b.classify
        self.assertEqual(classify({"amenity": "place_of_worship", "tourism": "attraction", "name": "X"}), ("worship", 75))
        self.assertEqual(classify({"amenity": "place_of_worship", "historic": "mosque", "name": "X"}), ("worship", 75))
        self.assertEqual(classify({"amenity": "place_of_worship", "name": "X"}), ("worship", 45))
        self.assertEqual(classify({"historic": "monument", "name": "X"}), ("landmark", 75))

    def test_survey(self):
        langs, shared, localities = self.b.survey(self.src, self.b.load_transliterator())
        self.assertEqual(shared, {("wikidata", "Q9"), ("wikipedia", "en:City Hospital")})
        self.assertEqual(localities, {"mayur vihar"})

    def test_famous_place_above_the_station_named_after_it(self):
        self.assertEqual(self.rank("Akshardham", "worship"), [self.b.WELL_KNOWN_RANK])
        self.assertEqual(self.rank("Akshardham", "metro"), [85])
        self.assertGreater(self.rank("Akshardham", "worship")[0], self.rank("Akshardham", "metro")[0])
        self.assertEqual(self.rank("Jama Masjid", "worship"), [self.b.WELL_KNOWN_PARTIAL])
        self.assertEqual(self.rank("City Hospital", "hospital"), [60, 60])
        self.assertEqual(self.rank("Fuel Point", "fuel"), [45])

    def test_every_chip_tag_is_listed(self):
        # [] where the region has none: the app tells "none here" from "built before this chip"
        tags = self.index["tags"]
        self.assertEqual(sorted(tags), sorted(self.b.CATEGORY_TAGS))
        names = lambda tag: [self.index["items"][i][0] for i in tags[tag]]  # noqa: E731
        self.assertEqual(names("office=coworking"), ["Desk Hub"])
        self.assertEqual(names("amenity=coworking_space"), ["Hive Space"])
        self.assertEqual(tags["amenity=toilets"], [])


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


RESIDENTIAL_FEATURES = [
    # one society drawn as two polygons on either side of a ~1 km cell edge: one entry
    point(77.4554, 28.5949, name="Amrapali Zodiac", landuse="residential"),
    point(77.4554, 28.5951, name="Amrapali Zodiac", landuse="residential"),
    # another society of the same name 5 km away is another place
    point(77.5050, 28.5950, name="Amrapali Zodiac", landuse="residential"),
    # a place mapped as a suburb and again as a residential area: the area entry finds it
    point(77.3720, 28.5720, name="Sector 50", place="suburb"),
    point(77.3730, 28.5710, name="Sector 50", landuse="residential"),
    # the same name 20 km away is not that suburb: it is the Sector 50 of another town, an area too
    point(77.5800, 28.4500, name="Sector 50", landuse="residential"),
    # unnamed residential areas (the bulk of landuse=residential) make no entry
    point(77.4000, 28.5800, landuse="residential"),
    point(77.4010, 28.5810, residential="urban", landuse="residential"),
]


class ResidentialTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        src = os.path.join(cls.tmp.name, "res.geojsonseq")
        with open(src, "w", encoding="utf-8") as f:
            for feat in RESIDENTIAL_FEATURES:
                f.write("\x1e" + json.dumps(feat) + "\n")
        out = os.path.join(cls.tmp.name, "res.json")
        p = subprocess.run([sys.executable, "-I", SCRIPT, src, out, "test"], capture_output=True, text=True)
        if p.returncode != 0:
            raise AssertionError(p.stderr)
        with open(out, encoding="utf-8") as f:
            cls.items = json.load(f)["items"]

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_one_entry_per_society(self):
        zodiac = sorted(r[2] for r in self.items if r[0] == "Amrapali Zodiac")
        self.assertEqual(zodiac, [77.4554, 77.505])
        self.assertTrue(all(r[1] == "residential" for r in self.items if r[0] == "Amrapali Zodiac"))

    def test_residential_area_named_like_a_place_nearby_is_left_out(self):
        sector = sorted((r[1], r[2], r[4]) for r in self.items if r[0] == "Sector 50")
        rank = load_builder().SECTOR_RANK
        self.assertEqual([s[:2] for s in sector], [("area", 77.372), ("area", 77.58)])
        self.assertGreaterEqual(sector[1][2], rank)  # a sector mapped as a residential area is that sector

    def test_unnamed_residential_areas_make_no_entry(self):
        self.assertEqual(len(self.items), 4, self.items)


def named_filter_expressions():
    """The tags-filter expressions of the step writing /data/tmp/named.osm.pbf in build-search-index.sh."""
    with open(SHELL, encoding="utf-8") as f:
        src = f.read()
    m = re.search(r'osmium tags-filter[^\n]*/named\.osm\.pbf"[^\n]*\\\n((?:[^\n]*\\\n)*[^\n]*)\n', src)
    if not m:
        raise AssertionError("named tags-filter not found in build-search-index.sh")
    return shlex.split(m.group(1).replace("\\\n", " "))


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class SocietiesOsmiumTest(unittest.TestCase):
    """fixtures/societies.osm through the real tags-filter of build-search-index.sh, osmium export
    and the builder: housing societies mapped as an area or as a single node are found by name."""

    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            pbf, seq = os.path.join(tmp, "named.osm.pbf"), os.path.join(tmp, "named.geojsonseq")
            subprocess.run(["osmium", "tags-filter", "--overwrite", "-o", pbf, SOCIETIES, *named_filter_expressions()],
                           check=True, capture_output=True)
            subprocess.run(["osmium", "export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf],
                           check=True, capture_output=True)
            out = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, out, "test"], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(out, encoding="utf-8") as f:
                cls.items = json.load(f)["items"]

    def rows(self, name):
        return [r for r in self.items if r[0] == name]

    def test_filter_keeps_point_buildings_and_residential_areas(self):
        exprs = named_filter_expressions()
        self.assertIn("nwr/building", exprs)
        self.assertIn("wr/residential", exprs)
        self.assertTrue(any(e.startswith("wr/landuse=") and "residential" in e.split("=", 1)[1].split(",")
                            for e in exprs), exprs)

    def test_society_mapped_as_a_residential_area(self):
        (r,) = self.rows("Galaxy Vega")
        self.assertEqual(r[1], "residential")
        self.assertEqual(r[4], load_builder().RESIDENTIAL_RANK)
        # a point of its outline
        self.assertTrue(77.4553 <= r[2] <= 77.4572 and 28.5914 <= r[3] <= 28.5934, r)

    def test_society_mapped_as_one_building_node(self):
        (r,) = self.rows("Aditya Celebrity Homes")
        self.assertEqual(r[1:4], ["residential", 77.38395, 28.57072])
        self.assertEqual(r[-1], {"a": "Sector 76"})
        # the road inside it, named after it, is still a road
        self.assertEqual([x[1] for x in self.rows("Aditya Celebrity Inner Road")], ["road"])

    def test_apartment_block_and_gated_community(self):
        self.assertEqual([r[1] for r in self.rows("Mahagun Moderne")], ["residential"])
        self.assertEqual([r[1] for r in self.rows("Jaypee Greens")], ["residential"])

    def test_other_named_building_node_stays_a_building(self):
        self.assertEqual([r[1] for r in self.rows("World Trade Tower")], ["building"])

    def test_place_mapped_again_as_residential_area_is_one_entry(self):
        self.assertEqual([r[1] for r in self.rows("Sector 50")], ["area"])

    def test_nothing_unnamed(self):
        self.assertEqual(sorted(r[0] for r in self.items), [
            "Aditya Celebrity Homes", "Aditya Celebrity Inner Road", "Galaxy Vega", "Jaypee Greens",
            "Mahagun Moderne", "Sector 50", "World Trade Tower"])


EVERYDAY = os.path.join(HERE, "fixtures", "everyday.osm")


@unittest.skipUnless(shutil.which("osmium"), "osmium-tool not installed")
class EverydayPlacesOsmiumTest(unittest.TestCase):
    """fixtures/everyday.osm through the real tags-filter of build-search-index.sh, osmium export and
    the builder: junctions, markets, campus grounds, flyovers and PIN codes are found by name."""

    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as tmp:
            pbf, seq = os.path.join(tmp, "named.osm.pbf"), os.path.join(tmp, "named.geojsonseq")
            subprocess.run(["osmium", "tags-filter", "--overwrite", "-o", pbf, EVERYDAY, *named_filter_expressions()],
                           check=True, capture_output=True)
            subprocess.run(["osmium", "export", "--overwrite", "-f", "geojsonseq", "-o", seq, pbf],
                           check=True, capture_output=True)
            out = os.path.join(tmp, "out.json")
            p = subprocess.run([sys.executable, "-I", SCRIPT, seq, out, "test"], capture_output=True, text=True)
            if p.returncode != 0:
                raise AssertionError(p.stderr)
            with open(out, encoding="utf-8") as f:
                cls.items = json.load(f)["items"]

    def kinds(self, name):
        return [r[1] for r in self.items if r[0] == name]

    def test_junctions(self):
        self.assertEqual(self.kinds("Ek Murti Chowk"), ["landmark"])
        self.assertEqual(self.kinds("IFFCO Chowk"), ["landmark"])

    def test_market_campus_grounds_and_gym(self):
        self.assertEqual(self.kinds("Atta Market"), ["mall"])
        self.assertEqual(self.kinds("All India Institute of Medical Sciences"), ["education"])
        self.assertEqual(self.kinds("Kingdom of Dreams"), ["park"])
        self.assertEqual(self.kinds("Iron Gym"), ["amenity"])

    def test_links_and_pedestrian_streets(self):
        self.assertEqual(self.kinds("AIIMS Flyover"), ["road"])
        self.assertEqual(self.kinds("Meena Bazaar"), ["road"])

    def test_pin_code_carried_by_enough_places_is_an_area(self):
        (r,) = [r for r in self.items if r[0] == "201318"]
        self.assertEqual(r[1:5], ["area", 77.432, 28.604, load_builder().POSTCODE_RANK])
        self.assertEqual(self.kinds("122001"), [])

    def test_nothing_unnamed(self):
        self.assertEqual(sorted(r[0] for r in self.items if r[1] != "address"), [
            "201318", "AIIMS Flyover", "All India Institute of Medical Sciences", "Atta Market", "Cyber Cafe",
            "Ek Murti Chowk", "Gaur Medicos", "IFFCO Chowk", "Iron Gym", "Kingdom of Dreams", "Meena Bazaar"])


class DescriptionsTest(unittest.TestCase):
    """place_details, _short, and a --descriptions file (no subprocess)."""

    def setUp(self):
        self.b = load_builder()

    def test_short_caps_at_a_word_boundary_with_an_ellipsis(self):
        short = self.b._short
        self.assertEqual(short("A short one.", 240), "A short one.")
        self.assertEqual(short("   spaced   ", 240), "spaced")
        self.assertEqual(short("", 240), "")
        long = "word " * 80  # 400 chars
        out = short(long, 60)
        self.assertLessEqual(len(out), 60)
        self.assertTrue(out.endswith("…"))
        self.assertFalse(out[:-1].endswith(" "))  # cut cleanly, no dangling space before the ellipsis

    def test_osm_description_fills_d_and_is_capped(self):
        p = {"name": "Old Fort", "historic": "monument", "description": "x" * 300}
        d = self.b.place_details(p, {})
        self.assertEqual(len(d["d"]), self.b.MAX_DESCRIPTION)  # "x"*239 + "…"

    def test_wikidata_must_look_like_a_q_id(self):
        d = self.b.place_details({"name": "A", "amenity": "cafe", "wikidata": "Q42", "wikipedia": "en:A"}, {})
        self.assertEqual(d["wd"], "Q42")
        self.assertEqual(d["wk"], "en:A")
        # a malformed id is dropped, not carried
        d2 = self.b.place_details({"name": "B", "amenity": "cafe", "wikidata": "banana"}, {})
        self.assertIsNone(d2)

    def test_descriptions_file_fills_d_when_osm_has_none(self):
        descriptions = {"Q9141": "A marble mausoleum commissioned in 1631."}
        p = {"name": "Taj Mahal", "historic": "monument", "wikidata": "Q9141"}
        d = self.b.place_details(p, {}, descriptions)
        self.assertEqual(d["d"], "A marble mausoleum commissioned in 1631.")
        # the OSM tag wins over the file when both are present
        p2 = dict(p, description="The OSM one.")
        self.assertEqual(self.b.place_details(p2, {}, descriptions)["d"], "The OSM one.")

    def test_load_descriptions_reads_json_object_and_jsonl(self):
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            obj = os.path.join(tmp, "obj.json")
            with open(obj, "w", encoding="utf-8") as f:
                json.dump({"Q1": "one", "bad": "x", "Q2": "  "}, f)  # bad id and blank text dropped
            self.assertEqual(self.b.load_descriptions(obj), {"Q1": "one"})
            jsonl = os.path.join(tmp, "d.jsonl")
            with open(jsonl, "w", encoding="utf-8") as f:
                f.write('{"wikidata":"Q3","text":"three"}\n\n{"id":"Q4","description":"four"}\n')
            self.assertEqual(self.b.load_descriptions(jsonl), {"Q3": "three", "Q4": "four"})
            # an unusable file is a warning and an empty map, never a crash
            self.assertEqual(self.b.load_descriptions(os.path.join(tmp, "nope.json")), {})


if __name__ == "__main__":
    unittest.main()
