#!/usr/bin/env python3
"""Tests for the Overture Maps places in the search index: overture_places.py
(categories, names, details, the region filter, the release) and its merge in
build_search_index.py (de-duplication against OSM, ranks, the row limit,
attribution, the OSM-only fallback), and build-search-index.sh's switch and
fallback with stand-in osmium and Overture fetch on PATH. No network.

The fetch test reads a GeoParquet file from a local stand-in for Overture's
bucket and needs pyarrow (requirements-overture.txt); it is skipped without it.
Everything else is standard library only.

    python3 -I infra/scripts/test_overture_places.py
"""
import http.server
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
OVERTURE = os.path.join(HERE, "overture_places.py")
BUILDER = os.path.join(HERE, "build_search_index.py")
SHELL = os.path.join(HERE, "build-search-index.sh")


def load(path, name):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


O = load(OVERTURE, "overture_places")
B = load(BUILDER, "build_search_index")
TR = B.load_transliterator()

try:
    import pyarrow  # noqa: F401
    HAVE_PYARROW = True
except ImportError:
    HAVE_PYARROW = False


def tax(*hierarchy):
    return {"primary": hierarchy[-1], "hierarchy": list(hierarchy)}


def place(name, lon, lat, conf=0.95, taxonomy=None, **extra):
    """An Overture place as pyarrow's to_pylist gives it (the columns overture_places reads)."""
    r = {"id": name, "names": {"primary": name}, "confidence": conf, "bbox": {"xmin": lon, "ymin": lat,
         "xmax": lon, "ymax": lat}, "taxonomy": taxonomy, "basic_category": None, "websites": None,
         "phones": None, "brand": None, "addresses": None, "operating_status": "open",
         "sources": [{"dataset": "meta", "property": "", "license": "CDLA-Permissive-2.0"}]}
    r.update(extra)
    return r


def point(lon, lat, **props):
    return {"type": "Feature", "geometry": {"type": "Point", "coordinates": [lon, lat]}, "properties": props}


def rec(name, kind, lon, lat, conf=0.95, tags=(), d=None, brand=None, bw=None, src=("meta",)):
    """A candidate row as overture_places.py writes it."""
    r = {"n": name, "k": kind, "r": O.RANK[kind], "x": lon, "y": lat, "t": list(tags), "c": conf, "s": list(src)}
    if d:
        r["d"] = d
    if brand:
        r["b"] = brand
    if bw:
        r["bw"] = bw
    return r


def east(lon, lat, metres):
    """lon of a point `metres` east of (lon, lat)."""
    import math
    return round(lon + metres / (111320.0 * math.cos(math.radians(lat))), 6)


class CategoryTest(unittest.TestCase):
    def test_tags_and_kinds_are_the_index_ones(self):
        for node, hit in O.CATEGORY.items():
            if hit is O.DROP:
                continue
            kind, tag = hit
            self.assertIn(kind, O.RANK, node)
            if tag:
                self.assertIn(tag, B.CATEGORY_TAGS, node)
        self.assertEqual(set(O.RANK), set(B.RANK_OF_KIND))
        for kind, rank in O.RANK.items():
            self.assertLess(rank, B.RANK_OF_KIND[kind], kind)

    def test_mapping(self):
        cases = [
            (tax("food_and_drink", "restaurant", "indian_restaurant"), ("food", "amenity=restaurant")),
            (tax("food_and_drink", "cafe"), ("food", "amenity=cafe")),
            (tax("food_and_drink", "fast_food_restaurant", "burger_restaurant"), ("food", "amenity=fast_food")),
            (tax("health_care", "pharmacy"), ("amenity", "amenity=pharmacy")),
            (tax("health_care", "hospital", "childrens_hospital"), ("hospital", "amenity=hospital")),
            (tax("travel_and_transportation", "fueling_station", "gas_station"), ("fuel", "amenity=fuel")),
            (tax("shopping", "food_and_beverage_store", "supermarket"), ("shop", "shop=supermarket")),
            (tax("shopping", "shopping_mall"), ("mall", None)),
            (tax("services_and_business", "financial_service", "atm"), ("amenity", "amenity=atm")),
            # an office the Coworking chip lists
            (tax("services_and_business", "business_service", "coworking_space"), ("office", "amenity=coworking_space")),
            (tax("shopping", "fashion_and_apparel_store", "clothing_store"), ("shop", None)),
            (tax("some_new_root", "something"), ("amenity", None)),
            (None, O.UNCATEGORISED),
        ]
        for taxonomy, want in cases:
            self.assertEqual(O.categorise(taxonomy), want, taxonomy)

    def test_dropped_anywhere_in_the_hierarchy(self):
        for taxonomy in (tax("services_and_business", "home_service", "electrician"),
                         tax("lodging", "holiday_rental_home"),
                         tax("services_and_business", "real_estate", "real_estate_agent"),
                         tax("travel_and_transportation", "airport"),
                         tax("geographic_entities", "mountain"),
                         tax("lifestyle_services", "spiritual_advising", "astrologer")):
            self.assertIsNone(O.categorise(taxonomy), taxonomy)

    def test_basic_category_when_no_taxonomy(self):
        self.assertEqual(O.categorise(None, "restaurant"), ("food", "amenity=restaurant"))


class NameAndDetailsTest(unittest.TestCase):
    def test_clean_name(self):
        self.assertEqual(O.clean_name("𝐃𝐋𝐅 Cyber City"), "DLF Cyber City")
        self.assertEqual(O.clean_name("Awfis  Sector 44 | Coworking Space in Gurgaon"), "Awfis Sector 44")
        for bad in ("Home", "PG", "Best Dentist Near Me", "LIC Agent: Ramesh", "OYO Home 1234", "123", "", None):
            self.assertIsNone(O.clean_name(bad), bad)

    def test_clean_website(self):
        self.assertEqual(O.clean_website("https://www.wework.com/in-en/?utm_source=gmb&utm_medium=x"),
                         "www.wework.com/in-en")
        self.assertEqual(O.clean_website("http://example.in/"), "http://example.in")
        long = "https://branch.axisbank.com/axis-bank-atm-nuh-P5DEL553000/Home"
        self.assertEqual(O.clean_website(long), "branch.axisbank.com")
        self.assertEqual(O.clean_website("https://www.instagram.com/reel/Dc6Okt5JGna/?stkn=MWVleGF3NHZj"), "")
        self.assertEqual(O.clean_website("https://instagram.com/blue.tokai"), "instagram.com/blue.tokai")
        for bad in ("mailto:x@example.com", "ftp://example.com", "not a url", "", None):
            self.assertEqual(O.clean_website(bad), "", bad)
        self.assertTrue(all(len(O.clean_website(u)) <= O.MAX_WEBSITE for u in (long, "https://a.com/" + "x" * 200)))

    def test_address(self):
        a = [{"freeform": "Tower B, 3rd Floor, Unitech Cyber Park, Sector 39, Gurugram, 122002",
              "locality": "Gurugram", "postcode": "122002", "country": "IN"}]
        # cut at a comma to MAX_ADDRESS (48) characters; the locality is not repeated
        self.assertEqual(O.address_parts(a), ("Tower B, 3rd Floor, Unitech Cyber Park", "Gurugram 122002"))
        line, _ = O.address_parts([{"freeform": "Windsor Chocolatier, 745, Sector 37"}], "Windsor Chocolatier")
        self.assertEqual(line, "745, Sector 37")
        line, _ = O.address_parts([{"freeform": ", ".join(["Block %d" % i for i in range(20)])}])
        self.assertLessEqual(len(line), O.MAX_ADDRESS)
        self.assertTrue(line.startswith("Block 0, Block 1"))

    def test_to_record(self):
        r = O.to_record(place("Awfis Sector 44", 77.075, 28.447, 0.85, tax("services_and_business", "real_estate"),
                              phones=["+91 1860 258 6633"], websites=["https://www.awfis.com/?gclid=1"],
                              addresses=[{"freeform": "Plot No. 7, Sector 44", "locality": "Gurugram",
                                          "postcode": "122003"}],
                              brand={"names": {"primary": "Awfis"}, "wikidata": "Q123"},
                              sources=[{"dataset": "Microsoft", "property": "", "license": "CDLA-Permissive-2.0"},
                                       {"dataset": "meta", "property": "/properties/confidence"}]))
        self.assertIsNotNone(r)
        self.assertEqual((r["k"], r["t"]), ("office", []))  # a coworking name filed as real estate
        self.assertEqual(r["d"], {"p": "+91 1860 258 6633", "w": "www.awfis.com", "a": "Plot No. 7, Sector 44",
                                  "lc": "Gurugram 122003"})
        self.assertEqual((r["b"], r["bw"], r["s"]), ("Awfis", "Q123", ["Microsoft"]))
        atm = O.to_record(place("PNB ATM", 77.1, 28.5, 0.9, tax("services_and_business", "bank_or_credit_union")))
        self.assertEqual(atm["t"], ["amenity=atm"])
        self.assertIsNone(O.to_record(place("Low", 77.1, 28.5, 0.79, tax("food_and_drink", "cafe"))))
        self.assertIsNone(O.to_record(place("Shut", 77.1, 28.5, 0.99, tax("food_and_drink", "cafe"),
                                            operating_status="permanently_closed")))
        self.assertIsNone(O.to_record(place("Sharma Electricals", 77.1, 28.5, 0.99,
                                            tax("services_and_business", "home_service", "electrician"))))

    def test_coworking_names(self):
        def kind_and_tags(name, taxonomy=tax("services_and_business", "real_estate")):
            r = O.to_record(place(name, 77.1, 28.5, 0.9, taxonomy))
            return r["k"], r["t"]
        # filed as real estate, an event venue or nothing: an office, and the chip lists it when the name says so
        self.assertEqual(kind_and_tags("Hive Coworking Space"), ("office", ["amenity=coworking_space"]))
        self.assertEqual(kind_and_tags("Step One Workspaces", tax("arts_and_entertainment", "event_venue")),
                         ("office", ["amenity=coworking_space"]))
        self.assertEqual(kind_and_tags("Desk Co-Work Hub", None), ("office", ["amenity=coworking_space"]))
        # "business centre" (also a mall's or a tower's name) and a lone "Workspace" stay plain offices
        self.assertEqual(kind_and_tags("Apex Business Centre"), ("office", []))
        self.assertEqual(kind_and_tags("Cloud Workspace Reseller"), ("office", []))
        # a cafe with a coworking corner keeps its own chip
        self.assertEqual(kind_and_tags("Brew Room - Coworking Cafe", tax("food_and_drink", "cafe")),
                         ("food", ["amenity=cafe"]))

    def test_convert_counts(self):
        rows = [place("Cafe One", 77.1, 28.5, 0.9, tax("food_and_drink", "cafe")),
                place("Cafe Two", 77.1, 28.5, 0.5, tax("food_and_drink", "cafe")),
                place("Home", 77.1, 28.5, 0.9, tax("food_and_drink", "cafe")),
                place("Gone", 77.1, 28.5, 0.9, tax("food_and_drink", "cafe"), operating_status="closed")]
        records, datasets, dropped = O.convert(rows)
        self.assertEqual([r["n"] for r in records], ["Cafe One"])
        self.assertEqual(datasets, {"meta": "CDLA-Permissive-2.0"})
        self.assertEqual(dropped, {"confidence": 1, "category_or_name": 1, "closed": 1})


class RegionTest(unittest.TestCase):
    def test_bbox(self):
        self.assertEqual(O.parse_bbox("-0.51,51.28,0.33,51.70"), (-0.51, 51.28, 0.33, 51.70))
        with self.assertRaises(ValueError):
            O.parse_bbox("1,1,0,0")
        box, inside = O.region_filter((76.8, 28.3, 77.6, 28.9))
        self.assertEqual(box, (76.8, 28.3, 77.6, 28.9))
        self.assertTrue(inside(77.0, 28.5))
        self.assertFalse(inside(77.7, 28.5))
        self.assertFalse(inside(77.0, 28.95))

    def test_polygon(self):
        with tempfile.TemporaryDirectory() as tmp:
            poly = os.path.join(tmp, "r.poly")
            with open(poly, "w") as f:
                # a triangle with its corner at the top left: (77.5, 28.8) lies in the box, not in it
                f.write("r\n1\n   77.0 28.4\n   77.4 28.4\n   77.0 28.8\n   77.0 28.4\nEND\nEND\n")
            box, inside = O.region_filter((76.8, 28.3, 77.6, 28.9), poly)
            self.assertEqual(box, (77.0, 28.4, 77.4, 28.8))
            self.assertTrue(inside(77.1, 28.5))
            self.assertFalse(inside(77.35, 28.75))

    def test_row_groups(self):
        box = (76.8, 28.3, 77.6, 28.9)
        self.assertTrue(O.row_group_overlaps((77.0, 77.2, 28.0, 28.4), box))
        self.assertFalse(O.row_group_overlaps((77.7, 78.0, 28.0, 29.0), box))
        self.assertFalse(O.row_group_overlaps((76.0, 77.0, 29.0, 29.5), box))
        self.assertTrue(O.row_group_overlaps(None, box))
        self.assertTrue(O.row_group_overlaps((None, None, 28.0, 28.5), box))


class ReleaseTest(unittest.TestCase):
    def test_newest(self):
        prefixes = ["release/2026-09-17.0/", "release/2026-11-18.0/", "release/2026-11-18.1/", "release/latest/",
                    "release/2025-12-31.3/"]
        self.assertEqual(O.newest_release(prefixes), "2026-11-18.1")
        self.assertIsNone(O.newest_release(["release/x/"]))

    def test_override(self):
        self.assertEqual(O.pick_release("http://127.0.0.1:9/", "2026-10-15.0"), "2026-10-15.0")
        with self.assertRaises(ValueError):
            O.pick_release("http://127.0.0.1:9/", "latest")


# --------------------------------------------------------------------------
# The merge (build_search_index.py --overture)
# --------------------------------------------------------------------------
LON, LAT = 77.08, 28.46
OSM = [
    point(LON, LAT, name="Blue Tokai Coffee", amenity="cafe"),
    point(LON + 0.01, LAT, name="Cyber Hub Tower", office="company"),
    point(LON + 0.02, LAT, name="Unitech Cyber Park", building="commercial"),
    point(LON + 0.03, LAT, name="HDFC Bank", amenity="bank", brand="HDFC Bank"),
    point(LON + 0.04, LAT, name="Defence Colony", place="suburb"),
    point(LON + 0.05, LAT, name="Galaxy Book Store", shop="books", phone="+91 11 1111 1111"),
    point(LON + 0.06, LAT, name="Zara", shop="clothes"),
]


class MergeTest(unittest.TestCase):
    def build(self, records, header=None, **kw):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "named.geojsonseq")
            with open(src, "w", encoding="utf-8") as f:
                for feat in OSM:
                    f.write("\x1e" + json.dumps(feat) + "\n")
            head = header or {"release": "2026-11-18.0", "datasets": {"meta": "CDLA-Permissive-2.0"}}
            return B.build(src, "test", TR, (head, records), **kw)

    @staticmethod
    def rows(index, overture=None):
        out = {}
        for r in index["items"]:
            src = r[-1].get("s") if isinstance(r[-1], dict) else None
            if overture is None or (src == "o") == overture:
                out.setdefault(r[0], []).append(r)
        return out

    def test_same_name_nearby_fills_details(self):
        index = self.build([rec("Blue Tokai Coffee", "food", east(LON, LAT, 60), LAT, tags=["amenity=cafe"],
                                d={"p": "+91 99999 00000", "w": "bluetokaicoffee.com", "a": "Shop 3, DLF Phase 2",
                                   "lc": "Gurugram 122002"})])
        self.assertNotIn("Blue Tokai Coffee", self.rows(index, overture=True))
        osm = self.rows(index)["Blue Tokai Coffee"][0]
        self.assertEqual(osm[-1]["p"], "+91 99999 00000")
        self.assertEqual(osm[-1]["w"], "bluetokaicoffee.com")
        self.assertEqual(index["loc"][osm[-1]["l"]], "Gurugram 122002")
        self.assertNotIn("s", osm[-1])
        self.assertEqual(index["overture"], "2026-11-18.0")  # details came from Overture: credited

    def test_existing_osm_details_are_kept(self):
        index = self.build([rec("Galaxy Book Store", "shop", east(LON + 0.05, LAT, 30), LAT,
                                d={"p": "+91 22 2222 2222", "w": "galaxy.example"})])
        osm = self.rows(index)["Galaxy Book Store"][0]
        self.assertEqual((osm[-1]["p"], osm[-1]["w"]), ("+91 11 1111 1111", "galaxy.example"))

    def test_radius_small_and_big(self):
        index = self.build([
            # a shop 180 m away is another branch; an office tower 180 m away is the same tower
            rec("Zara", "shop", east(LON + 0.06, LAT, 180), LAT),
            rec("Cyber Hub Tower", "office", east(LON + 0.01, LAT, 180), LAT),
        ])
        added = self.rows(index, overture=True)
        self.assertIn("Zara", added)
        self.assertNotIn("Cyber Hub Tower", added)
        index = self.build([rec("Zara", "shop", east(LON + 0.06, LAT, 80), LAT)])
        self.assertNotIn("Zara", self.rows(index, overture=True))

    def test_unique_name_further_out(self):
        index = self.build([rec("Unitech Cyber Park", "office", east(LON + 0.02, LAT, 700), LAT)])
        self.assertNotIn("Unitech Cyber Park", self.rows(index, overture=True))
        # a name three Overture places carry is a chain: its branches 700 m away stay
        index = self.build([rec("Unitech Cyber Park", "office", east(LON + 0.02, LAT, 700 + i * 300), LAT)
                            for i in range(3)])
        self.assertEqual(len(self.rows(index, overture=True)["Unitech Cyber Park"]), 3)

    def test_brand_and_atm(self):
        index = self.build([
            rec("HDFC Bank Sector 29", "amenity", east(LON + 0.03, LAT, 40), LAT, brand="HDFC Bank"),
            rec("HDFC Bank ATM", "amenity", east(LON + 0.03, LAT, 20), LAT, tags=["amenity=atm"],
                brand="HDFC Bank"),
        ])
        added = self.rows(index, overture=True)
        self.assertNotIn("HDFC Bank Sector 29", added)  # the same brand nearby: OSM's bank
        self.assertIn("HDFC Bank ATM", added)  # an ATM is not the bank
        atm = added["HDFC Bank ATM"][0]
        self.assertIn(index["items"].index(atm), index["tags"]["amenity=atm"])

    def test_area_name(self):
        index = self.build([rec("Defence Colony", "office", east(LON + 0.04, LAT, 2000), LAT)])
        self.assertNotIn("Defence Colony", self.rows(index, overture=True))
        osm = self.rows(index)["Defence Colony"][0]
        self.assertNotIsInstance(osm[-1], dict)  # a neighbourhood takes no business's phone

    def test_duplicates_of_each_other(self):
        far = LON + 0.5
        index = self.build([
            rec("Awfis Sector 44", "office", far, LAT, conf=0.85, d={"p": "+91 1"}),
            rec("Awfis Sector 44", "office", east(far, LAT, 30), LAT, conf=0.99, d={"p": "+91 2"}),
        ])
        added = self.rows(index, overture=True)["Awfis Sector 44"]
        self.assertEqual(len(added), 1)
        self.assertEqual(added[0][-1]["p"], "+91 2")  # the more confident one

    def test_rows(self):
        far = LON + 0.5
        index = self.build([rec("Awfis Sector 44", "office", far, LAT, d={"p": "+91 1", "a": "Plot 7", "lc": "Gurugram"}),
                            rec("Nameless Corner Cafe", "food", far, LAT + 0.01, tags=["amenity=cafe", "bogus=tag"])])
        office = self.rows(index, overture=True)["Awfis Sector 44"][0]
        self.assertEqual(office[:5], ["Awfis Sector 44", "office", far, LAT, B.RANK_OF_KIND["office"] - 1])
        self.assertEqual(office[-1], {"p": "+91 1", "a": "Plot 7", "l": index["loc"].index("Gurugram"), "s": "o"})
        cafe = self.rows(index, overture=True)["Nameless Corner Cafe"][0]
        i = index["items"].index(cafe)
        self.assertIn(i, index["tags"]["amenity=cafe"])
        self.assertNotIn("bogus=tag", index["tags"])
        # same quality: the OSM row ranks above
        self.assertLess(cafe[4], B.RANK_OF_KIND["food"])
        self.assertEqual(index["attribution"],
                         "© OpenStreetMap contributors (ODbL); Overture Maps Foundation, overturemaps.org: places "
                         "2026-11-18.0 with data from Meta (CDLA-Permissive-2.0)")
        self.assertEqual(list(index)[:4], ["v", "region", "attribution", "overture"])

    def test_listings_that_name_their_sector_place_it(self):
        far = LON + 0.5
        records = [rec("Mustard Madras - Sector 104 Noida", "food", far, LAT),
                   rec("Jarawa Store", "shop", east(far, LAT, 150), LAT, d={"a": "Shop 15, Jarawa Market, Sec-104"}),
                   rec("Kumar Dental", "hospital", east(far, LAT, 300), LAT, d={"a": "B-12, Sector 104"})]
        # only one listing is added to the index: all three still say where Sector 104 is
        index = self.build(records, overture_max=1)
        (sector,) = self.rows(index)["Sector 104"]
        self.assertEqual(sector[:5], ["Sector 104", "area", round(east(far, LAT, 150), 5), LAT, B.SECTOR_RANK])
        self.assertEqual(len(self.rows(index, overture=True)), 1)
        # two listings are not enough
        self.assertNotIn("Sector 104", self.rows(self.build(records[:2], overture_max=1)))

    def test_limit_keeps_the_best(self):
        far = LON + 0.5
        records = [rec(f"Shop {i:03d}", "shop", far + i * 0.01, LAT, conf=0.8 + i * 0.01) for i in range(9)]
        records.append(rec("Awfis A", "office", far, LAT + 0.1, conf=0.85, d={"w": "www.awfis.com"}, src=("Microsoft",)))
        records.append(rec("Awfis B", "office", far, LAT + 0.2, conf=0.85, d={"w": "awfis.com/b"}, src=("Microsoft",)))
        records.append(rec("Awfis C", "office", far, LAT + 0.3, conf=0.85, d={"w": "http://www.awfis.com"},
                           src=("Microsoft",)))
        index = self.build(records, overture_max=5)
        added = sorted(self.rows(index, overture=True))
        # a chain of three (one website) scores 0.85 + 0.05 = 0.9: above every shop (0.80 to 0.88)
        self.assertEqual(added, ["Awfis A", "Awfis B", "Awfis C", "Shop 007", "Shop 008"])
        self.assertEqual(len(self.build(records, overture_max=0)["items"]) - len(OSM), 12)

    def test_limit_spreads_over_the_region(self):
        far = LON + 0.5
        # one busy block of six shops, and two quiet blocks a few km away, all equally confident
        records = [rec(f"Block Shop {i}", "shop", east(far, LAT, 20 * i), LAT, conf=0.9) for i in range(6)]
        records += [rec("Quiet Shop East", "shop", far + 0.05, LAT, conf=0.9),
                    rec("Quiet Shop North", "shop", far, LAT + 0.05, conf=0.9),
                    rec("Sure Shop", "shop", east(far, LAT, 130), LAT, conf=0.95)]
        added = sorted(self.rows(self.build(records, overture_max=4), overture=True))
        # a more confident place still comes first; then each block's best before a block's second
        self.assertEqual(added, ["Block Shop 0", "Quiet Shop East", "Quiet Shop North", "Sure Shop"])
        # the rows are written best first, as before (similar names together compress better)
        index = self.build(records, overture_max=0)
        names = [r[0] for r in index["items"] if isinstance(r[-1], dict) and r[-1].get("s") == "o"]
        self.assertEqual(names[0], "Sure Shop")
        self.assertEqual(names[1:7], [f"Block Shop {i}" for i in range(6)])

    def test_blanket_confidence(self):
        records = [rec(f"M{i}", "shop", 0, 0, conf=0.85, src=("Microsoft",)) for i in range(400)]
        records += [rec(f"M{i}", "shop", 0, 0, conf=0.9 + (i % 9) / 100, src=("Microsoft",)) for i in range(200)]
        records += [rec(f"F{i}", "shop", 0, 0, conf=0.8 + (i % 20) / 100, src=("meta",)) for i in range(600)]
        self.assertEqual(B.blanket_confidences(records), {("Microsoft", 0.85)})
        c = {"rec": rec("x", "shop", 0, 0, conf=0.85, src=("Microsoft",)), "chain": False}
        self.assertEqual(B.overture_score(c, {("Microsoft", 0.85)}), B.BLANKET_SCORE)
        c["chain"] = True
        self.assertEqual(B.overture_score(c, {("Microsoft", 0.85)}), round(B.BLANKET_SCORE + B.CHAIN_BONUS, 2))
        c = {"rec": rec("x", "shop", 0, 0, conf=0.85, src=("meta",)), "chain": False}
        self.assertEqual(B.overture_score(c, {("Microsoft", 0.85)}), 0.85)

    def test_attribution_licences(self):
        text = B.overture_attribution("2026-11-18.0", {"meta", "Foursquare", "AllThePlaces", "Microsoft"},
                                      {"meta": "CDLA-Permissive-2.0", "Foursquare": "Apache-2.0",
                                       "AllThePlaces": "CC0-1.0", "Microsoft": "CDLA-Permissive-2.0"})
        self.assertEqual(text, "© OpenStreetMap contributors (ODbL); Overture Maps Foundation, overturemaps.org: "
                               "places 2026-11-18.0 with data from AllThePlaces, Foursquare, Meta, Microsoft "
                               "(CDLA-Permissive-2.0, Apache-2.0 (Foursquare; see NOTICE), CC0-1.0 (AllThePlaces))")

    def test_nothing_added_is_osm_only(self):
        index = self.build([rec("Cyber Hub Tower", "office", LON + 0.01, LAT)])
        self.assertEqual(index["attribution"], B.ATTRIBUTION)
        self.assertNotIn("overture", index)


LON2, LAT2 = 77.32, 28.57
OSM2 = [
    point(LON2, LAT2, name="Smartwork Corporate Park", office="company"),
    point(LON2 + 0.01, LAT2, name="Sector 18", highway="bus_stop"),
    point(LON2 + 0.02, LAT2, name="Noida", place="city"),
    point(LON2 + 0.03, LAT2, name="Apex Hospital", amenity="hospital"),
    point(LON2 + 0.04, LAT2, name="Vikaspuri", place="suburb"),
    point(LON2 + 0.05, LAT2, name="New Delhi", place="city"),
    point(LON2 + 0.06, LAT2, name="New Delhi - Mansarovar Garden", office="company"),
]


class NearIdenticalTest(unittest.TestCase):
    """De-duplication of near-identical names (loose_key) and of one listing at two spots."""

    def build(self, records, osm=OSM2):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "named.geojsonseq")
            with open(src, "w", encoding="utf-8") as f:
                for feat in osm:
                    f.write("\x1e" + json.dumps(feat) + "\n")
            head = {"release": "2026-11-18.0", "datasets": {"meta": "CDLA-Permissive-2.0"}}
            return B.build(src, "test", TR, (head, records))

    def test_loose_key(self):
        k = lambda name: B.loose_key(name, TR)  # noqa: E731
        # plural or singular, spacing, punctuation, company suffixes, coworking words
        self.assertEqual(k("Smartworks Corporate Park"), k("Smartwork Corporate Park"))
        self.assertEqual(k("Indian Oil"), k("IndianOil"))
        self.assertEqual(k("Max Super Speciality Hospital"), k("Max Superspeciality Hospital"))
        self.assertEqual(k("Kailash Hospital Pvt. Ltd."), k("Kailash Hospital"))
        self.assertEqual(k("Kailash Hospital's Limited"), k("Kailash Hospital"))
        self.assertEqual(k("Hive Coworking Space"), k("Hive"))
        self.assertEqual(k("Saket Glass House"), "saketglasshouse")  # "-ss" is not a plural
        self.assertNotEqual(k("Hive"), k("Hives Tower"))
        self.assertEqual(k("The Co"), "")  # too little left to match on

    def test_loose_keys_drop_a_town_at_the_end(self):
        towns = {"noida", "new delhi", "vikaspuri", "mansarovar garden"}
        self.assertIn(B.loose_key("Apex Hospital", TR), B.loose_keys("Apex Hospitals, Noida", TR, towns))
        # "Sec63" is "Sector 63"
        self.assertIn(B.loose_key("myHQ Coworking Sec63", TR), B.loose_keys("myHQ Coworking Sector 63 Noida", TR, towns))
        self.assertEqual(B.loose_key("DLF Ph-2 Market", TR), B.loose_key("DLF Phase 2 Market", TR))
        # a remainder that is itself a place name is not a business
        self.assertEqual(B.loose_keys("New Delhi - Vikaspuri", TR, towns), {B.loose_key("New Delhi - Vikaspuri", TR)})

    def test_same_address_key(self):
        self.assertTrue(B.same_address_key({"a": "Plot 7, Sector 44", "lc": "Gurugram"}, TR))
        self.assertEqual(B.same_address_key({"a": "1", "lc": "Gurugram"}, TR), "")  # too short
        self.assertEqual(B.same_address_key({"a": "Main Market Road"}, TR), "")  # no number

    def test_near_identical_name_is_the_osm_place(self):
        index = self.build([
            rec("Smartworks Corporate Park", "office", east(LON2, LAT2, 50), LAT2, tags=["amenity=coworking_space"],
                d={"p": "+91 3", "w": "example.com/park"}),
            rec("Apex Hospitals, Noida", "hospital", east(LON2 + 0.03, LAT2, 40), LAT2, d={"p": "+91 5"}),
        ])
        self.assertEqual(self.rows(index, overture=True), {})
        osm = self.rows(index)["Smartwork Corporate Park"][0]
        self.assertEqual((osm[-1]["p"], osm[-1]["w"]), ("+91 3", "example.com/park"))
        self.assertEqual(self.rows(index)["Apex Hospital"][0][-1]["p"], "+91 5")
        # the other spelling stays findable, as a name variant at the same spot, without details
        variant = self.rows(index)["Smartworks Corporate Park"][0]
        self.assertEqual(variant[:5], ["Smartworks Corporate Park"] + osm[1:5])
        self.assertNotIsInstance(variant[-1], dict)
        # Overture's coworking category puts OSM's plain office under the Coworking chip
        self.assertEqual(index["tags"]["amenity=coworking_space"], [index["items"].index(osm)])
        self.assertEqual(index["overture"], "2026-11-18.0")

    def test_near_identical_but_not_the_same(self):
        index = self.build([
            # a business beside a bus stop of almost its name is not the stop
            rec("Sector 18 Office", "office", east(LON2 + 0.01, LAT2, 30), LAT2),
            # too far for a loose match
            rec("Smartworks Corporate Park", "office", east(LON2, LAT2, 400), LAT2),
            # "New Delhi - Vikaspuri" is not "New Delhi - Mansarovar Garden"
            rec("New Delhi - Vikaspuri", "office", east(LON2 + 0.06, LAT2, 20), LAT2),
        ])
        self.assertEqual(sorted(self.rows(index, overture=True)),
                         ["New Delhi - Vikaspuri", "Sector 18 Office", "Smartworks Corporate Park"])
        self.assertEqual(index["tags"]["amenity=coworking_space"], [])

    def test_one_listing_at_two_spots(self):
        far = LON2 + 0.3
        addr = {"a": "Plot 7, Sector 44", "lc": "Gurugram"}
        index = self.build([
            rec("Desk Hub Tower", "office", far, LAT2, conf=0.99, d=dict(addr)),
            rec("Desk Hub Tower", "office", east(far, LAT2, 2000), LAT2, conf=0.85, d=dict(addr, p="+91 4")),
            # "1" says nothing about where: two places
            rec("Brew Room", "food", far, LAT2 + 0.1, d={"a": "1", "lc": "Noida"}),
            rec("Brew Room", "food", east(far, LAT2 + 0.1, 2000), LAT2 + 0.1, d={"a": "1", "lc": "Noida"}),
        ])
        added = self.rows(index, overture=True)
        self.assertEqual(len(added["Desk Hub Tower"]), 1)
        kept = added["Desk Hub Tower"][0]
        self.assertAlmostEqual(kept[2], far, places=5)  # the more confident one, with the other's phone
        self.assertEqual(kept[-1]["p"], "+91 4")
        self.assertEqual(len(added["Brew Room"]), 2)

    rows = staticmethod(MergeTest.rows)


LON3, LAT3 = 77.32, 28.646
HOSPITAL = (77.336, 28.597)
OSM3 = [
    point(LON3, LAT3, name="Pacific Mall", shop="mall", **{"addr:postcode": "201010"}),
    point(LON3 + 0.002, LAT3, name="Kapoor Sweets", shop="confectionery", **{"addr:postcode": "201010"}),
    point(LON3, LAT3 + 0.002, name="Sahibabad Clinic", amenity="clinic", **{"addr:postcode": "201010"}),
    point(LON3 + 0.05, LAT3 + 0.05, name="Ghaziabad", place="city"),
    point(*HOSPITAL, name="Metro Multispeciality Hospital", amenity="hospital", **{"addr:postcode": "201301"}),
    point(HOSPITAL[0] + 0.002, HOSPITAL[1], name="Gupta Chemist", amenity="pharmacy", **{"addr:postcode": "201301"}),
    point(HOSPITAL[0], HOSPITAL[1] + 0.002, name="Sharma Dairy", shop="dairy", **{"addr:postcode": "201301"}),
]


class SiteTest(unittest.TestCase):
    """A listing of a mall or a hospital put kilometres away, in another part of the city, is the
    place another listing with the same name or phone and postcode is (SITE_KINDS)."""

    def build(self, records, osm=OSM3):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "named.geojsonseq")
            with open(src, "w", encoding="utf-8") as f:
                for feat in osm:
                    f.write("\x1e" + json.dumps(feat) + "\n")
            head = {"release": "2026-11-18.0", "datasets": {"meta": "CDLA-Permissive-2.0"}}
            return B.build(src, "test", TR, (head, records))

    MALL = rec("Pacific Mall", "mall", east(LON3, LAT3, 40), LAT3, d={"lc": "Ghaziabad 201010"})
    FAR_MALL = rec("Pacific Mall, Ghaziabad", "mall", east(LON3, LAT3, 12000), LAT3,
                   d={"lc": "Ghaziabad 201010", "a": "Site 4"})

    def test_same_name_and_postcode_far_away(self):
        added = MergeTest.rows(self.build([self.MALL, self.FAR_MALL]), overture=True)
        self.assertNotIn("Pacific Mall, Ghaziabad", added)
        self.assertNotIn("Pacific Mall", added)

    def test_point_near_its_postcode_is_another_place(self):
        # a place that carries the postcode lies near the far listing: its point is not doubtful
        osm = OSM3 + [point(east(LON3, LAT3, 12300), LAT3, name="Shiv Mandir", amenity="place_of_worship",
                            **{"addr:postcode": "201010"})]
        added = MergeTest.rows(self.build([self.MALL, self.FAR_MALL], osm=osm), overture=True)
        self.assertIn("Pacific Mall, Ghaziabad", added)

    def test_other_postcode_or_too_far(self):
        other = dict(self.FAR_MALL, d={"lc": "Ghaziabad 201014"})
        too_far = dict(self.FAR_MALL, x=east(LON3, LAT3, B.SITE_MAX_M + 2000))
        for far in (other, too_far):
            self.assertIn("Pacific Mall, Ghaziabad", MergeTest.rows(self.build([self.MALL, far]), overture=True))

    def test_not_for_shops(self):
        shop = rec("Kapoor Sweets", "shop", east(LON3 + 0.002, LAT3, 30), LAT3, d={"lc": "Ghaziabad 201010"})
        far = rec("Kapoor Sweets", "shop", east(LON3, LAT3, 9000), LAT3, d={"lc": "Ghaziabad 201010"})
        self.assertIn("Kapoor Sweets", MergeTest.rows(self.build([shop, far]), overture=True))  # another branch

    def test_same_phone_and_first_word(self):
        d = {"p": "+91 84476 66333", "lc": "Noida 201301"}
        near = rec("Metro Multispeciality Hospital", "hospital", east(*HOSPITAL, 30), HOSPITAL[1], d=d)
        far = rec("Metro Hospital, Noida MRI & Diagnostic Centre", "hospital", east(*HOSPITAL, 9000), HOSPITAL[1],
                  d={"p": "+918447666333", "lc": "Noida 201301"})
        other = rec("Kailash Diagnostics", "hospital", east(*HOSPITAL, 8000), HOSPITAL[1], d=d)
        added = MergeTest.rows(self.build([near, far, other]), overture=True)
        self.assertNotIn("Metro Hospital, Noida MRI & Diagnostic Centre", added)
        self.assertIn("Kailash Diagnostics", added)  # one number, another name: not that hospital


class CliTest(unittest.TestCase):
    def run_builder(self, *args):
        return subprocess.run([sys.executable, "-I", BUILDER, *args], capture_output=True, text=True)

    def test_fallback_and_options(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "named.geojsonseq")
            with open(src, "w", encoding="utf-8") as f:
                for feat in OSM:
                    f.write("\x1e" + json.dumps(feat) + "\n")
            good = os.path.join(tmp, "overture.jsonl")
            with open(good, "w", encoding="utf-8") as f:
                f.write(json.dumps({"release": "2026-11-18.0", "datasets": {"meta": "CDLA-Permissive-2.0"}}) + "\n")
                for i in range(3):
                    f.write(json.dumps(rec(f"Awfis {i}", "office", LON + 0.5 + i * 0.01, LAT)) + "\n")
            bad = os.path.join(tmp, "bad.jsonl")
            with open(bad, "w") as f:
                f.write("<html>Service Unavailable</html>\n")
            out = os.path.join(tmp, "out.json")

            p = self.run_builder(src, out, "test", "--overture", good, "--overture-max", "2")
            self.assertEqual(p.returncode, 0, p.stderr)
            with open(out, encoding="utf-8") as f:
                index = json.load(f)
            self.assertEqual(sum(1 for r in index["items"] if isinstance(r[-1], dict) and r[-1].get("s") == "o"), 2)
            self.assertIn("1 over the limit of 2", p.stderr)

            for missing in (bad, os.path.join(tmp, "none.jsonl")):
                p = self.run_builder(src, out, "test", "--overture", missing)
                self.assertEqual(p.returncode, 0, p.stderr)
                self.assertIn("built from OSM only", p.stderr)
                with open(out, encoding="utf-8") as f:
                    index = json.load(f)
                self.assertEqual(index["attribution"], B.ATTRIBUTION)
                self.assertEqual(len(index["items"]), len(OSM))

            self.assertEqual(self.run_builder(src, out, "test", "--overture-max", "many").returncode, 2)
            self.assertEqual(self.run_builder(src, out, "test", "--overture").returncode, 2)


# --------------------------------------------------------------------------
# Fetching from a stand-in for Overture's bucket (needs pyarrow)
# --------------------------------------------------------------------------
class Bucket(http.server.BaseHTTPRequestHandler):
    """S3's ListObjectsV2 (list-type=2) and range GETs over a directory."""
    root = ""

    def log_message(self, *args):
        pass

    def do_GET(self):
        url = urllib.parse.urlsplit(self.path)
        q = dict(urllib.parse.parse_qsl(url.query))
        if q.get("list-type") == "2":
            prefix = q.get("prefix", "")
            names = []
            for dirpath, _, files in os.walk(self.root):
                for name in files:
                    names.append(os.path.relpath(os.path.join(dirpath, name), self.root).replace(os.sep, "/"))
            keys, prefixes = [], set()
            for n in sorted(names):
                if n.startswith(prefix):
                    rest = n[len(prefix):]
                    if "/" in rest:
                        prefixes.add(prefix + rest.split("/", 1)[0] + "/")
                    else:
                        keys.append(n)
            body = ("<ListBucketResult><IsTruncated>false</IsTruncated>"
                    + "".join(f"<Contents><Key>{k}</Key></Contents>" for k in keys)
                    + "".join(f"<CommonPrefixes><Prefix>{p}</Prefix></CommonPrefixes>" for p in sorted(prefixes))
                    + "</ListBucketResult>").encode()
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        path = os.path.join(self.root, urllib.parse.unquote(url.path.lstrip("/")))
        if not os.path.isfile(path):
            self.send_error(404)
            return
        with open(path, "rb") as f:
            data = f.read()
        rng = self.headers.get("Range")
        if rng:
            start, end = rng.split("=", 1)[1].split("-")
            start, end = int(start), min(int(end), len(data) - 1)
            chunk = data[start:end + 1]
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
        else:
            chunk = data
            self.send_response(200)
        self.send_header("Content-Length", str(len(chunk)))
        self.end_headers()
        self.wfile.write(chunk)


@unittest.skipUnless(HAVE_PYARROW, "needs pyarrow (pip install -r infra/scripts/requirements-overture.txt)")
class FetchTest(unittest.TestCase):
    def setUp(self):
        import pyarrow as pa
        import pyarrow.parquet as pq
        self.tmp = tempfile.mkdtemp()
        d = os.path.join(self.tmp, "release", "2026-11-18.0", "theme=places", "type=place")
        os.makedirs(d)
        os.makedirs(os.path.join(self.tmp, "release", "2026-10-15.0", "theme=places", "type=place"))
        rows = [place("Awfis Sector 44", 77.075, 28.447, 0.85, tax("services_and_business", "real_estate"),
                      websites=["https://www.awfis.com"], phones=["+911860"]),
                place("Inside The Box Not The Polygon", 77.55, 28.85, 0.9, tax("food_and_drink", "cafe")),
                place("Far Away Cafe", 72.8, 19.0, 0.99, tax("food_and_drink", "cafe")),
                place("Unsure Cafe", 77.1, 28.5, 0.3, tax("food_and_drink", "cafe"))]
        # one row group per place: those outside the box are never read
        table = pa.Table.from_pylist(rows)
        pq.write_table(table, os.path.join(d, "part-00000.zstd.parquet"), row_group_size=1, compression="zstd")
        Bucket.root = self.tmp
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Bucket)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}/"

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        shutil.rmtree(self.tmp)

    def fetch(self, *args, env=None):
        out = os.path.join(self.tmp, "out.jsonl")
        e = dict(os.environ, OVERTURE_BASE_URL=self.base, **(env or {}))
        e.pop("OVERTURE_RELEASE", None) if not (env and "OVERTURE_RELEASE" in env) else None
        p = subprocess.run([sys.executable, "-I", OVERTURE, "fetch", *args, out], capture_output=True, text=True,
                           env=e)
        return p, out

    def test_box_and_polygon(self):
        p, out = self.fetch("--bbox=76.8,28.3,77.6,28.9")
        self.assertEqual(p.returncode, 0, p.stderr)
        head, records = O.read(out)
        self.assertEqual(head["release"], "2026-11-18.0")  # the newest
        self.assertEqual(sorted(r["n"] for r in records), ["Awfis Sector 44", "Inside The Box Not The Polygon"])
        self.assertIn("3 of 4 row groups overlap", p.stderr)  # not the one far away
        poly = os.path.join(self.tmp, "r.poly")
        with open(poly, "w") as f:
            f.write("r\n1\n   77.0 28.4\n   77.4 28.4\n   77.0 28.8\n   77.0 28.4\nEND\nEND\n")
        p, out = self.fetch("--bbox=76.8,28.3,77.6,28.9", "--poly", poly)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual([r["n"] for r in O.read(out)[1]], ["Awfis Sector 44"])

    def test_release_override(self):
        p, out = self.fetch("--bbox=76.8,28.3,77.6,28.9", env={"OVERTURE_RELEASE": "2026-10-15.0"})
        self.assertNotEqual(p.returncode, 0)  # that release has no places files here
        self.assertIn("no places files", p.stderr)
        p, out = self.fetch("--bbox=76.8,28.3,77.6,28.9", "--release", "2026-11-18.0")
        self.assertEqual(p.returncode, 0, p.stderr)

    def test_unreachable(self):
        self.base = self.base + "missing-bucket/"
        p, out = self.fetch("--bbox=76.8,28.3,77.6,28.9")
        self.assertEqual(p.returncode, 1)
        self.assertIn("overture: failed", p.stderr)
        self.assertFalse(os.path.exists(out))


# --------------------------------------------------------------------------
# build-search-index.sh: the switch and the fallback
# --------------------------------------------------------------------------
OSMIUM = r"""#!/usr/bin/env bash
cmd="$1"; out=""
while [[ $# -gt 0 ]]; do
  if [[ "$1" == -o ]]; then out="$2"; shift 2; else shift; fi
done
case "$cmd" in
  export) case "$out" in *named.geojsonseq) cp "$STUB_DIR/named.geojsonseq" "$out" ;; *) : > "$out" ;; esac ;;
  cat) printf '<?xml version="1.0"?>\n<osm version="0.6"></osm>\n' > "$out" ;;
  *) : > "$out" ;;
esac
"""
# OVERTURE_PYTHON: has "pyarrow"; a fetch does what STUB_OVERTURE says (ok, fail or hang).
PYTHON = r"""#!/usr/bin/env bash
for a in "$@"; do [[ "$a" == -c ]] && exit 0; done
echo "$*" >> "$STUB_DIR/overture_calls"
out="${@: -1}"
case "${STUB_OVERTURE:-ok}" in
  ok) cp "$STUB_DIR/overture.jsonl" "$out" ;;
  fail) echo "overture: failed: URLError: stub" >&2; exit 1 ;;
  hang) exec sleep 30 ;;
esac
"""


@unittest.skipUnless(shutil.which("bash") and shutil.which("timeout"), "needs bash and timeout")
class ShellTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.stub = os.path.join(self.tmp, "stub")
        self.bin = os.path.join(self.tmp, "bin")
        os.makedirs(self.stub)
        os.makedirs(self.bin)
        for name, text in (("osmium", OSMIUM), ("python-overture", PYTHON)):
            path = os.path.join(self.bin, name)
            with open(path, "w") as f:
                f.write(text)
            os.chmod(path, 0o755)
        with open(os.path.join(self.stub, "named.geojsonseq"), "w", encoding="utf-8") as f:
            for feat in OSM:
                f.write("\x1e" + json.dumps(feat) + "\n")
        with open(os.path.join(self.stub, "overture.jsonl"), "w", encoding="utf-8") as f:
            f.write(json.dumps({"release": "2026-11-18.0", "datasets": {"meta": "CDLA-Permissive-2.0"}}) + "\n")
            f.write(json.dumps(rec("Awfis Sector 44", "office", LON + 0.5, LAT)) + "\n")
        self.data = os.path.join(self.tmp, "data")
        os.makedirs(os.path.join(self.data, "osm"))
        with open(os.path.join(self.data, "osm", "testregion.osm.pbf"), "w") as f:
            f.write("stub")

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def run_sh(self, **env):
        e = dict(os.environ, PATH=self.bin + os.pathsep + os.environ.get("PATH", ""), STUB_DIR=self.stub,
                 DATA_DIR=self.data, REGION="testregion", BBOX="77.0,28.4,77.7,28.6", OSM_EXTRACT_URL="stub",
                 OVERTURE_PYTHON=os.path.join(self.bin, "python-overture"))
        e.update(env)
        p = subprocess.run(["bash", SHELL], capture_output=True, text=True, env=e, timeout=120)
        self.assertEqual(p.returncode, 0, p.stderr)
        with open(os.path.join(self.data, "search", "testregion.json"), encoding="utf-8") as f:
            index = json.load(f)
        with open(os.path.join(self.data, "search", "testregion.json.options")) as f:
            options = f.read()
        self.assertFalse(os.path.exists(os.path.join(self.data, "tmp", "overture.jsonl")))
        return p.stderr, index, options

    def calls(self):
        path = os.path.join(self.stub, "overture_calls")
        if not os.path.exists(path):
            return []
        with open(path) as f:
            return f.read().splitlines()

    def test_on(self):
        log, index, options = self.run_sh()
        self.assertIn("Awfis Sector 44", [r[0] for r in index["items"]])
        self.assertIn("Overture Maps Foundation", index["attribution"])
        self.assertEqual(options, "overture=1 max_rows=30000 release=newest\n")
        (call,) = self.calls()
        self.assertIn("fetch --bbox=77.0,28.4,77.7,28.6 --poly  --release ", call)

    def test_off(self):
        log, index, options = self.run_sh(OVERTURE="0")
        self.assertEqual(self.calls(), [])
        self.assertEqual(index["attribution"], B.ATTRIBUTION)
        self.assertEqual(options, "overture=0\n")
        self.assertIn("OVERTURE=0: the search index is built from OSM only", log)

    def test_unreachable(self):
        log, index, _ = self.run_sh(STUB_OVERTURE="fail")
        self.assertIn("Overture places unavailable (exit 1); the search index is built from OSM only", log)
        self.assertEqual(index["attribution"], B.ATTRIBUTION)
        self.assertEqual(len(index["items"]), len(OSM))

    def test_timeout(self):
        log, index, _ = self.run_sh(STUB_OVERTURE="hang", OVERTURE_TIMEOUT="1")
        self.assertIn("no answer within 1 s", log)
        self.assertEqual(index["attribution"], B.ATTRIBUTION)

    def test_no_pyarrow(self):
        log, index, _ = self.run_sh(OVERTURE_PYTHON="false")
        self.assertIn("no Python with pyarrow", log)
        self.assertEqual(index["attribution"], B.ATTRIBUTION)


if __name__ == "__main__":
    unittest.main()
