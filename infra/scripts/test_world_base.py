#!/usr/bin/env python3
"""Tests for world_base.py on a tiny Natural Earth-like fixture: shapefiles
with Natural Earth's layer and field names, written by this test (a few
countries, states, cities and border lines), plus the Geofabrik index fixture
of test_world_catalog.py for the catalogue borders. Standard library only;
the map schema test also uses PyYAML when it is installed.

    python3 -I infra/scripts/test_world_base.py
"""
import gzip
import importlib.util
import json
import os
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "world_base.py")
INFRA = os.path.dirname(HERE)
REPO = os.path.dirname(INFRA)
SCHEMA = os.path.join(INFRA, "world-base", "world-base.yml")
SPEC = os.path.join(INFRA, "world-base", "world-base.spec.yml")
GEOFABRIK = os.path.join(HERE, "fixtures", "geofabrik-index-v1.json")
POLYS = os.path.join(HERE, "fixtures", "polys")

spec = importlib.util.spec_from_file_location("world_base", SCRIPT)
wb = importlib.util.module_from_spec(spec)
spec.loader.exec_module(wb)


def run(*args):
    p = subprocess.run([sys.executable, "-I", SCRIPT, *args], capture_output=True, text=True)
    return p.returncode, p.stdout, p.stderr


# --------------------------------------------------------------------------
# A minimal shapefile writer (points, polylines, polygons) for the fixture
# --------------------------------------------------------------------------
def shp_bytes(shape_type, shapes):
    records = []
    for i, geom in enumerate(shapes, 1):
        if geom is None:
            content = struct.pack("<i", 0)
        elif shape_type == 1:
            content = struct.pack("<idd", 1, *geom)
        else:
            parts = geom
            pts = [p for part in parts for p in part]
            xs, ys = [p[0] for p in pts], [p[1] for p in pts]
            content = struct.pack("<i4d2i", shape_type, min(xs), min(ys), max(xs), max(ys), len(parts), len(pts))
            off = 0
            for part in parts:
                content += struct.pack("<i", off)
                off += len(part)
            for x, y in pts:
                content += struct.pack("<2d", x, y)
        records.append(struct.pack(">2i", i, len(content) // 2) + content)
    body = b"".join(records)
    header = struct.pack(">7i", 9994, 0, 0, 0, 0, 0, (100 + len(body)) // 2) + struct.pack("<2i", 1000, shape_type)
    header += struct.pack("<8d", -180, -90, 180, 90, 0, 0, 0, 0)
    return header + body


def dbf_bytes(fields, rows):
    """fields: [(name, type 'C'|'N', length)]; rows: dicts. Text is padded with
    NUL bytes as some Natural Earth files are."""
    hlen = 32 + 32 * len(fields) + 1
    rlen = 1 + sum(f[2] for f in fields)
    out = struct.pack("<BBBBIHH20x", 3, 126, 1, 1, len(rows), hlen, rlen)
    for name, ftype, flen in fields:
        out += name.encode("ascii").ljust(11, b"\0") + ftype.encode("ascii") + b"\0" * 4 + bytes([flen, 0]) + b"\0" * 14
    out += b"\x0d"
    for row in rows:
        rec = b" "
        for name, ftype, flen in fields:
            v = row.get(name)
            if ftype == "N":
                rec += ("" if v is None else str(v)).rjust(flen).encode("ascii")[:flen]
            else:
                rec += ("" if v is None else str(v)).encode("utf-8")[:flen].ljust(flen, b"\0")
        out += rec
    return out + b"\x1a"


def fields_of(rows, numeric=()):
    names = []
    for r in rows:
        for k in r:
            if k not in names:
                names.append(k)
    return [(n, "N" if n in numeric else "C", 20 if n in numeric else 120) for n in names]


def add_layer(z, layer, shape_type, rows, shapes, numeric=()):
    z.writestr(f"10m_cultural/{layer}.shp", shp_bytes(shape_type, shapes))
    z.writestr(f"10m_cultural/{layer}.dbf", dbf_bytes(fields_of(rows, numeric), rows))
    z.writestr(f"10m_cultural/{layer}.cpg", "UTF-8")


def box(w, s, e, n):
    return [[(w, s), (w, n), (e, n), (e, s), (w, s)]]


def build_fixture(path):
    """A Natural Earth-like zip in the full package's nested layout."""
    with zipfile.ZipFile(path, "w") as z:
        add_layer(z, "ne_10m_admin_0_boundary_lines_land", 3, [
            {"FEATURECLA": "International boundary (verify)", "NAME": "Netherlands-Germany", "FCLASS_IN": "", "FCLASS_CN": ""},
            {"FEATURECLA": "Line of control (please verify)", "NAME": "LoC", "FCLASS_IN": "Unrecognized", "FCLASS_CN": ""},
            {"FEATURECLA": "International boundary (verify)", "NAME": "seen as disputed by one country",
             "FCLASS_IN": "Unrecognized", "FCLASS_CN": ""},
            {"FEATURECLA": "International boundary (verify)", "NAME": "the same on every map",
             "FCLASS_IN": "International boundary (verify)", "FCLASS_CN": ""},
            {"FEATURECLA": "Disputed (please verify)", "NAME": "drawn by India's map, not China's",
             "FCLASS_IN": "International boundary (verify)", "FCLASS_CN": "Unrecognized"},
        ], [[[(6.0, 51.0), (6.1, 52.0)]], [[(74.0, 34.0), (75.0, 33.0)]], [[(78.0, 35.0), (79.0, 35.0)]],
            [[(10.0, 50.0), (11.0, 50.0)]], [[(92.0, 28.0), (93.0, 28.0)]]])
        add_layer(z, "ne_10m_admin_0_boundary_lines_disputed_areas", 3, [
            {"FEATURECLA": "Claim boundary", "NOTE": "Indian claim", "FCLASS_IN": "International boundary (verify)",
             "FCLASS_CN": "Unrecognized"},
            {"FEATURECLA": "Claim boundary", "NOTE": "Chinese claim", "FCLASS_IN": "Unrecognized",
             "FCLASS_CN": "International boundary (verify)"},
            {"FEATURECLA": "Reference line", "NOTE": "no map draws it", "FCLASS_IN": "", "FCLASS_CN": ""},
        ], [[[(78.0, 36.0), (79.0, 36.0)], [(79.0, 36.0), (80.0, 35.5)]], [[(92.0, 27.0), (93.0, 27.0)]],
            [[(60.0, 30.0), (61.0, 30.0)]]])
        add_layer(z, "ne_10m_admin_1_states_provinces_lines", 3, [
            {"FEATURECLA": "Admin-1 boundary", "MIN_ZOOM": 4.6, "FCLASS_IN": ""},
            {"FEATURECLA": "Admin-1 statistical boundary", "MIN_ZOOM": 6.0, "FCLASS_IN": ""},
            {"FEATURECLA": "Admin-1 boundary", "MIN_ZOOM": 10.0, "FCLASS_PK": "Unrecognized"},
            {"FEATURECLA": "Admin-1 boundary", "MIN_ZOOM": 10.0, "FCLASS_IN": ""},
        ], [[[(4.5, 52.0), (5.0, 52.5)]], [[(5.0, 52.0), (5.5, 52.5)]], [[(74.5, 35.5), (75.0, 35.9)]],
            [[(77.0, 28.5), (77.2, 28.9)]]], numeric=("MIN_ZOOM",))
        add_layer(z, "ne_10m_admin_0_countries", 5, [
            {"TYPE": "Sovereign country", "NAME": "Netherlands", "NAME_EN": "Netherlands", "NAME_LONG": "Netherlands",
             "FORMAL_EN": "Kingdom of the Netherlands", "NAME_NL": "Nederland", "ISO_A2": "NL", "ISO_A2_EH": "NL",
             "ADM0_A3": "NLD", "LABEL_X": 5.6, "LABEL_Y": 52.2, "MIN_LABEL": 4.0, "LABELRANK": 5, "POP_EST": 17000000},
            {"TYPE": "Sovereign country", "NAME": "India", "NAME_EN": "India", "NAME_LONG": "Republic of India",
             "NAME_HI": "भारत", "ISO_A2": "IN", "ISO_A2_EH": "IN", "ADM0_A3": "IND", "LABEL_X": 79.4, "LABEL_Y": 22.7,
             "MIN_LABEL": 1.7, "LABELRANK": 2, "POP_EST": 1366417754},
            {"TYPE": "Sovereign country", "NAME": "France", "NAME_EN": "France", "ISO_A2": "-99", "ISO_A2_EH": "FR",
             "ADM0_A3": "FRA", "LABEL_X": 2.5, "LABEL_Y": 46.7, "MIN_LABEL": 1.7, "LABELRANK": 2, "POP_EST": 67000000},
            {"TYPE": "Indeterminate", "NAME": "Siachen Glacier", "ISO_A2": "-99", "ISO_A2_EH": "-99", "ADM0_A3": "KAS",
             "LABEL_X": 77.2, "LABEL_Y": 35.4, "MIN_LABEL": 5.0, "LABELRANK": 5, "POP_EST": 6000},
        ], [box(3.3, 50.7, 7.2, 53.6), box(68.1, 6.7, 97.4, 35.5), box(-5.0, 42.3, 8.2, 51.1), box(76.8, 35.1, 77.8, 35.7)],
            numeric=("LABEL_X", "LABEL_Y", "MIN_LABEL", "LABELRANK", "POP_EST"))
        add_layer(z, "ne_10m_admin_1_states_provinces", 5, [
            {"name": "Noord-Holland", "name_en": "North Holland", "name_nl": "Noord-Holland", "name_alt": "Holland|NH",
             "iso_a2": "NL", "adm1_code": "NLD-1", "admin": "Netherlands", "adm0_a3": "NLD", "longitude": 4.87,
             "latitude": 52.6, "min_label": 6.6, "labelrank": 6},
            {"name": "Delhi", "name_en": "Delhi", "name_hi": "दिल्ली", "iso_a2": "IN", "adm1_code": "IND-2",
             "admin": "India", "adm0_a3": "IND", "longitude": 77.09, "latitude": 28.69, "min_label": 6.0, "labelrank": 3},
            {"name": "Tiny", "iso_a2": "IN", "adm1_code": "IND-9", "admin": "India", "adm0_a3": "IND",
             "longitude": 80.0, "latitude": 20.0, "min_label": 11.0, "labelrank": 9},
        ], [box(4.5, 52.2, 5.3, 53.2), box(76.8, 28.4, 77.35, 28.9), box(79.9, 19.9, 80.1, 20.1)],
            numeric=("longitude", "latitude", "min_label", "labelrank"))
        add_layer(z, "ne_10m_populated_places", 1, [
            {"FEATURECLA": "Admin-0 capital", "NAME": "Amsterdam", "NAME_EN": "Amsterdam", "NAMEASCII": "Amsterdam",
             "NAMEALT": "", "NAME_NL": "Amsterdam", "ISO_A2": "NL", "ADM0NAME": "Netherlands", "ADM1NAME": "Noord-Holland",
             "ADM0CAP": 1, "POP_MAX": 1031000, "SCALERANK": 1, "MIN_ZOOM": 3.7, "LONGITUDE": 4.914694, "LATITUDE": 52.351915},
            {"FEATURECLA": "Populated place", "NAME": "Gurgaon", "NAME_EN": "Gurugram", "NAMEASCII": "Gurgaon",
             "NAME_HI": "गुड़गांव", "ISO_A2": "IN", "ADM0NAME": "India", "ADM1NAME": "Haryana", "ADM0CAP": 0,
             "POP_MAX": 197340, "SCALERANK": 8, "MIN_ZOOM": 7.0, "LONGITUDE": 77.019991, "LATITUDE": 28.450006},
            {"FEATURECLA": "Populated place", "NAME": "Mumbai", "NAME_EN": "Mumbai", "NAMEASCII": "Mumbai",
             "NAMEALT": "Bombay", "ISO_A2": "IN", "ADM0NAME": "India", "ADM1NAME": "Maharashtra", "ADM0CAP": 0,
             "POP_MAX": 18978000, "SCALERANK": 1, "MIN_ZOOM": 2.7, "LONGITUDE": 72.855043, "LATITUDE": 19.018936},
            {"FEATURECLA": "Populated place", "NAME": "Zandvoort", "NAME_EN": "", "NAMEASCII": "Zandvoort",
             "ISO_A2": "NL", "ADM0NAME": "Netherlands", "ADM1NAME": "Noord-Holland", "ADM0CAP": 0, "POP_MAX": 17000,
             "SCALERANK": 10, "MIN_ZOOM": 9.0, "LONGITUDE": 4.53, "LATITUDE": 52.37},
            {"FEATURECLA": "Scientific station", "NAME": "McMurdo Station", "ISO_A2": "AQ", "POP_MAX": 1000,
             "SCALERANK": 6, "MIN_ZOOM": 6.0, "LONGITUDE": 166.67, "LATITUDE": -77.85},
        ], [(4.914694, 52.351915), (77.019991, 28.450006), (72.855043, 19.018936), (4.53, 52.37), (166.67, -77.85)],
            numeric=("ADM0CAP", "POP_MAX", "SCALERANK", "MIN_ZOOM", "LONGITUDE", "LATITUDE"))
        for layer in wb.PHYSICAL_LAYERS:
            add_layer(z, layer, 5, [{"featurecla": "x", "scalerank": 1}], [box(0, 0, 1, 1)], numeric=("scalerank",))


class WorldBaseTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.ne = os.path.join(cls.tmp.name, "natural_earth_vector.zip")
        build_fixture(cls.ne)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def path(self, name):
        return os.path.join(self.tmp.name, name)

    # --- reader --------------------------------------------------------------
    def test_reader_strips_padding_and_parses_numbers(self):
        ne = wb.NaturalEarth(self.ne)
        rows = list(ne.records("ne_10m_populated_places"))
        self.assertEqual(len(rows), 5)
        a, geom = rows[0]
        self.assertEqual(a["NAME"], "Amsterdam")  # NUL padding gone
        self.assertEqual(a["POP_MAX"], 1031000)
        self.assertAlmostEqual(a["MIN_ZOOM"], 3.7)
        self.assertEqual(geom, ("Point", (4.914694, 52.351915)))
        a, geom = next(ne.records("ne_10m_admin_0_countries"))
        self.assertEqual(geom[0], "Polygon")
        self.assertEqual(len(geom[1][0]), 5)

    def test_extract_copies_the_schema_shapefiles(self):
        out = self.path("ne")
        rc, _, err = run("extract", "--natural-earth", self.ne, "--out", out)
        self.assertEqual(rc, 0, err)
        for layer in wb.PHYSICAL_LAYERS:
            for ext in (".shp", ".dbf"):
                self.assertTrue(os.path.isfile(os.path.join(out, layer + ext)), layer + ext)

    def test_schema_reads_exactly_the_extracted_shapefiles(self):
        with open(SCHEMA, encoding="utf-8") as f:
            text = f.read()
        import re
        named = set(re.findall(r'"/(ne_[a-z0-9_]+)\.shp"', text))
        self.assertEqual(named, set(wb.PHYSICAL_LAYERS))

    # --- map: borders and places ---------------------------------------------
    def prepared(self):
        out = self.path("political.geojson")
        if not os.path.isfile(out):
            rc, _, err = run("prepare", "--natural-earth", self.ne, "--out", out)
            self.assertEqual(rc, 0, err)
        with open(out, encoding="utf-8") as f:
            return [ft for ft in json.load(f)["features"]]

    def test_only_undisputed_borders_are_in_the_map(self):
        lines = [f for f in self.prepared() if f["properties"]["layer"] == "boundary"]
        country = [f for f in lines if f["properties"]["admin_level"] == 2]
        state = [f for f in lines if f["properties"]["admin_level"] == 4]
        # The plain border and the one every map agrees on; not the line of
        # control, nor the line one country's map does not recognise.
        self.assertEqual(sorted(f["geometry"]["coordinates"][0][0] for f in country), [6.0, 10.0])
        # State lines: plain ones only (not statistical ones, not one a country's map rejects).
        self.assertEqual(len(state), 2)
        for f in lines:
            self.assertEqual((f["properties"]["disputed"], f["properties"]["maritime"]), (0, 0))
        self.assertEqual({f["properties"]["minzoom"] for f in state}, {4, 7})
        self.assertEqual({f["properties"]["minzoom"] for f in country}, {0})

    def test_india_view_adds_the_lines_its_map_draws(self):
        feats = self.prepared()
        view = [f for f in feats if f["properties"]["layer"] == "boundary_view"]
        # The disputed land line India's map draws and India's claim line (two
        # parts); not the lines it does not recognise, not China's claim, not
        # a reference line, and not the undisputed lines (already in "boundary").
        firsts = sorted(f["geometry"]["coordinates"][0][0] if f["geometry"]["type"] == "LineString"
                        else f["geometry"]["coordinates"][0][0][0] for f in view)
        self.assertEqual(firsts, [78.0, 92.0])
        claim = next(f for f in view if f["geometry"]["type"] == "MultiLineString")
        self.assertEqual(claim["geometry"]["coordinates"], [[[78.0, 36.0], [79.0, 36.0]], [[79.0, 36.0], [80.0, 35.5]]])
        for f in view:
            self.assertEqual(f["properties"], {"layer": "boundary_view", "view": "IN", "admin_level": 2, "minzoom": 0})
        # Together with the undisputed lines: India's map of the borders.
        undisputed = [f for f in feats if f["properties"]["layer"] == "boundary" and f["properties"]["admin_level"] == 2]
        self.assertEqual(len(undisputed) + len(view), 4)

    def test_view_class(self):
        self.assertEqual(wb.view_class({"FEATURECLA": "Claim boundary", "FCLASS_IN": ""}, "FCLASS_IN"), "Claim boundary")
        self.assertEqual(wb.view_class({"FEATURECLA": "Disputed (please verify)", "FCLASS_IN": wb.COUNTRY_LINE},
                                       "FCLASS_IN"), wb.COUNTRY_LINE)
        self.assertEqual(wb.view_class({"FEATURECLA": wb.COUNTRY_LINE}, "FCLASS_IN"), wb.COUNTRY_LINE)
        self.assertEqual(wb.VIEWS, {"IN": "FCLASS_IN"})

    def test_places(self):
        places = {f["properties"]["name"]: f for f in self.prepared() if f["properties"]["layer"] == "place"}
        self.assertNotIn("Siachen Glacier", places)  # an indeterminate unit gets no label
        self.assertNotIn("McMurdo Station", places)
        nl = places["Netherlands"]["properties"]
        self.assertEqual((nl["class"], nl["iso_a2"], nl["minzoom"], nl["rank"]), ("country", "NL", 4, 5))
        self.assertEqual(places["France"]["properties"]["iso_a2"], "FR")  # ISO_A2 -99, ISO_A2_EH FR
        ams = places["Amsterdam"]["properties"]
        self.assertEqual((ams["class"], ams["capital"], ams["minzoom"], ams["rank"]), ("city", 2, 3, 2))
        self.assertEqual(places["Amsterdam"]["geometry"]["coordinates"], [4.914694, 52.351915])
        gur = places["Gurgaon"]["properties"]
        self.assertEqual((gur["class"], gur["name_en"], gur["name_latin"], gur["minzoom"]), ("city", "Gurugram", "Gurgaon", 7))
        self.assertNotIn("capital", gur)
        self.assertEqual(places["Zandvoort"]["properties"]["class"], "town")
        self.assertEqual(places["Zandvoort"]["properties"]["minzoom"], 7)  # NE 9.0: at the last zoom
        nh = places["Noord-Holland"]["properties"]
        self.assertEqual((nh["class"], nh["name_en"], nh["minzoom"]), ("state", "North Holland", 6))
        self.assertNotIn("Tiny", places)  # min_label 11: would only crowd the last zoom

    def test_prepare_respects_a_lower_max_zoom(self):
        out = self.path("political5.geojson")
        rc, _, err = run("prepare", "--natural-earth", self.ne, "--maxzoom", "5", "--out", out)
        self.assertEqual(rc, 0, err)
        with open(out, encoding="utf-8") as f:
            feats = json.load(f)["features"]
        self.assertLessEqual(max(f["properties"]["minzoom"] for f in feats), 5)

    # --- search index --------------------------------------------------------
    def index(self):
        out = self.path("world-search.json")
        if not os.path.isfile(out):
            rc, _, err = run("index", "--natural-earth", self.ne, "--out", out)
            self.assertEqual(rc, 0, err)
        with open(out, encoding="utf-8") as f:
            return json.load(f)

    def test_index_format(self):
        doc = self.index()
        self.assertEqual((doc["v"], doc["region"]), (2, "world"))
        self.assertIn("Natural Earth", doc["attribution"])
        for item in doc["items"]:
            self.assertEqual(len(item), 8, item)
            name, kind, lon, lat, rank, latin, detail, cc = item
            self.assertIsInstance(name, str)
            self.assertIn(kind, ("country", "region", "city"))
            self.assertTrue(-180 <= lon <= 180 and -90 <= lat <= 90)
            self.assertIsInstance(rank, int)
            self.assertTrue(latin is None or isinstance(latin, str))
            self.assertIsInstance(detail, str)
            self.assertTrue(cc == "" or len(cc) == 2)
        ranks = [i[4] for i in doc["items"]]
        self.assertEqual(ranks, sorted(ranks, reverse=True))

    def test_index_places_and_their_other_names(self):
        items = self.index()["items"]
        by_name = {}
        for i in items:
            by_name.setdefault(i[0], []).append(i)
        # Gurugram: the English name first, the old and local names follow with the same place.
        gur = by_name["Gurugram"][0]
        self.assertEqual((gur[1], gur[6], gur[7]), ("city", "Haryana, India", "IN"))
        pos = items.index(gur)
        self.assertEqual(items[pos + 1][0], "Gurgaon")
        hindi = by_name["गुड़गांव"][0]
        self.assertEqual((hindi[2], hindi[3], hindi[5]), (gur[2], gur[3], "Gurugram"))
        self.assertIn("Bombay", by_name)  # NAMEALT
        self.assertEqual(by_name["India"][0][1], "country")
        self.assertIn("भारत", by_name)
        self.assertEqual(by_name["France"][0][7], "FR")
        # A unit Natural Earth calls indeterminate is findable, as a region.
        self.assertEqual(by_name["Siachen Glacier"][0][1], "region")
        nh = by_name["North Holland"][0]
        self.assertEqual((nh[1], nh[6]), ("region", "Netherlands"))
        self.assertIn("Holland", by_name)
        self.assertNotIn("McMurdo Station", by_name)
        # Importance: a megacity above a town; countries above both.
        self.assertGreater(by_name["Mumbai"][0][4], by_name["Zandvoort"][0][4])
        self.assertGreater(by_name["India"][0][4], by_name["Mumbai"][0][4])

    # --- borders --------------------------------------------------------------
    def test_borders_from_natural_earth(self):
        out = self.path("borders-ne.json")
        rc, _, err = run("borders", "--natural-earth", self.ne, "--out", out)
        self.assertEqual(rc, 0, err)
        with open(out, encoding="utf-8") as f:
            doc = json.load(f)
        self.assertEqual((doc["v"], doc["source"], doc["precision"]), (1, "natural-earth", 4))
        ids = {r["id"]: r for r in doc["regions"]}
        self.assertIn("country-nl", ids)
        self.assertIn("country-fr", ids)
        # States only for countries the catalogue splits (India), not the Netherlands.
        self.assertIn("state-ind-2", ids)
        self.assertNotIn("state-nld-1", ids)
        delhi = ids["state-ind-2"]
        self.assertEqual((delhi["country"], delhi["parent"], delhi["level"]), ("IN", "country-in", 1))
        rings = [wb.decode_polyline(r) for r in delhi["rings"]]
        self.assertTrue(wb.point_in_rings(77.2, 28.6, rings))
        self.assertFalse(wb.point_in_rings(78.0, 28.6, rings))
        self.assertEqual(delhi["bbox"], [76.8, 28.4, 77.35, 28.9])

    def test_borders_from_the_world_catalogue(self):
        cat_dir = self.path("catalog")
        p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "world_catalog.py"), "build", "--index", GEOFABRIK,
                            "--polys", POLYS, "--reserved", os.path.join(INFRA, "regions"), "--out-dir", cat_dir],
                           capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        out = self.path("borders-catalog.json")
        rc, _, err = run("borders", "--catalog", os.path.join(cat_dir, "catalog.json"), "--geofabrik-index", GEOFABRIK,
                         "--polys", POLYS, "--natural-earth", self.ne, "--out", out)
        self.assertEqual(rc, 0, err)
        with open(out, encoding="utf-8") as f:
            doc = json.load(f)
        self.assertEqual(doc["source"], "catalog")
        with open(os.path.join(cat_dir, "catalog.json"), encoding="utf-8") as f:
            catalog = json.load(f)
        ids = {r["id"]: r for r in doc["regions"]}
        self.assertEqual(set(ids), {r["id"] for r in catalog["regions"]})
        nl = ids["netherlands-noord-holland"]
        self.assertEqual((nl["country"], nl["continent"]), ("NL", "europe"))
        self.assertNotIn("approx", nl)
        self.assertTrue(wb.point_in_rings(4.9, 52.37, [wb.decode_polyline(r) for r in nl["rings"]]))
        bayern = ids["germany-bayern-oberbayern"]
        self.assertEqual(bayern["parent"], "germany-bayern")
        self.assertEqual(bayern["path"], ["Germany", "Bayern"])
        # Berlin's boundary comes from its .poly file (no geometry in the index).
        self.assertNotIn("approx", ids["germany-berlin"])
        # Chinese provinces have no polygon in this fixture: their box stands in.
        gd = ids["china-guangdong"]
        self.assertTrue(gd["approx"])
        self.assertTrue(wb.point_in_rings(114.06, 22.54, [wb.decode_polyline(r) for r in gd["rings"]]))
        self.assertIn("box stands in", err)

    # --- geometry helpers -------------------------------------------------------
    def test_polyline_round_trip(self):
        pts = [(4.9147, 52.3519), (-122.4194, 37.7749), (179.9999, -85.0), (0.0, 0.0)]
        back = wb.decode_polyline(wb.encode_polyline(pts))
        for (x, y), (bx, by) in zip(pts, back):
            self.assertAlmostEqual(x, bx, places=4)
            self.assertAlmostEqual(y, by, places=4)
        # Google's reference example at precision 5.
        self.assertEqual(wb.encode_polyline([(-120.2, 38.5), (-120.95, 40.7), (-126.453, 43.252)], 5),
                         "_p~iF~ps|U_ulLnnqC_mqNvxq`@")

    def test_simplify(self):
        line = [(0, 0), (1, 0.001), (2, 0), (3, 5), (4, 0)]
        self.assertEqual(wb.simplify(line, 0.01), [(0, 0), (2, 0), (3, 5), (4, 0)])
        self.assertIsNone(wb.simplify_ring([(0, 0), (0.001, 0), (0, 0.001), (0, 0)], 0.01))
        ring = wb.simplify_ring([(0, 0), (0, 1), (0.5, 1.0001), (1, 1), (1, 0), (0, 0)], 0.01)
        self.assertEqual(ring, [(0, 0), (0, 1), (1, 1), (1, 0), (0, 0)])

    # --- manifest, lock, budget ---------------------------------------------------
    def files_dir(self):
        d = self.path("out")
        if not os.path.isdir(d):
            os.makedirs(d)
            with open(os.path.join(d, "world.pmtiles"), "wb") as f:
                f.write(b"PMTiles\x03" + b"\0" * 1000)
            docs = {"world-search.json": {"v": 2, "region": "world", "items": [["Amsterdam", "city", 4.9, 52.4, 100]] * 200},
                    "world-borders.json": {"v": 1, "source": "natural-earth", "regions": [{"id": "x"}] * 200}}
            for n, doc in docs.items():
                with open(os.path.join(d, n), "w", encoding="utf-8") as f:
                    json.dump(doc, f)
            rc, _, err = run("gzip", os.path.join(d, "world-search.json"), os.path.join(d, "world-borders.json"))
            self.assertEqual(rc, 0, err)
        return d

    def test_gzip_is_deterministic(self):
        d = self.files_dir()
        gz = os.path.join(d, "world-search.json.gz")
        with open(gz, "rb") as f:
            first = f.read()
        run("gzip", os.path.join(d, "world-search.json"))
        with open(gz, "rb") as f:
            self.assertEqual(f.read(), first)
        with gzip.open(gz, "rt", encoding="utf-8") as f, open(os.path.join(d, "world-search.json"), encoding="utf-8") as g:
            self.assertEqual(f.read(), g.read())

    def test_manifest_lock_and_budget(self):
        d = self.files_dir()
        manifest = self.path("world-base.json")
        base = "https://github.com/o/r/releases/download/world-base-latest"
        rc, _, err = run("manifest", "--files-dir", d, "--out", manifest, "--url-base", base, "--maxzoom", "7",
                         "--built-at", "2026-11-29T00:00:00Z")
        self.assertEqual(rc, 0, err)
        with open(manifest, encoding="utf-8") as f:
            doc = json.load(f)
        self.assertEqual((doc["name"], doc["built_at"], doc["version"], doc["maxzoom"]),
                         ("world-base", "2026-11-29T00:00:00Z", "20261129", 7))
        self.assertEqual([f["name"] for f in doc["files"]], ["world.pmtiles", "world-search.json", "world-borders.json"])
        pm = doc["files"][0]
        self.assertEqual((pm["kind"], pm["bytes"], pm["url"]), ("map", 1008, base + "/world.pmtiles"))
        self.assertNotIn("gzip", pm)
        search = doc["files"][1]
        self.assertEqual(search["gzip"]["url"], base + "/world-search.json.gz")
        self.assertEqual(doc["download_bytes"], 1008 + search["gzip"]["bytes"] + doc["files"][2]["gzip"]["bytes"])
        self.assertEqual(wb.validate_manifest(doc), [])

        lock = self.path("world-base.lock")
        rc, _, err = run("lock", "--manifest", manifest, "--out", lock)
        self.assertEqual(rc, 0, err)
        with open(lock, encoding="utf-8") as f:
            lk = json.load(f)
        self.assertEqual((lk["v"], lk["version"], lk["maxzoom"]), (1, "20261129", 7))
        self.assertEqual(lk["files"][0], {"kind": "map", "name": "world.pmtiles", "url": base + "/world.pmtiles",
                                          "bytes": 1008, "sha256": pm["sha256"]})

        rc, out, _ = run("budget", "--manifest", manifest, "--max-mb", "15", "--markdown")
        self.assertEqual(rc, 0)
        self.assertIn("| `world.pmtiles` | 1,008 |", out)
        self.assertIn("**Total**", out)
        rc, _, err = run("budget", "--manifest", manifest, "--max-mb", "0.001")
        self.assertEqual(rc, 3)
        self.assertIn("over budget", err)

    def test_manifest_checks_the_files(self):
        d = self.path("bad")
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, "world.pmtiles"), "wb") as f:
            f.write(b"not a tile archive" * 10)
        for n in ("world-search.json", "world-borders.json"):
            with open(os.path.join(d, n), "w", encoding="utf-8") as f:
                f.write("{}")
        rc, _, err = run("manifest", "--files-dir", d, "--out", self.path("bad.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("PMTiles", err)

    def test_lock_needs_urls(self):
        d = self.files_dir()
        manifest = self.path("world-base-local.json")
        rc, _, err = run("manifest", "--files-dir", d, "--out", manifest)
        self.assertEqual(rc, 0, err)
        rc, _, err = run("lock", "--manifest", manifest, "--out", self.path("x.lock"))
        self.assertNotEqual(rc, 0)
        self.assertIn("url", err)

    def test_committed_lock_file_is_valid(self):
        """infra/world-base/world-base.lock: empty until the first published
        build (infra/README.md, "World base"), then url + bytes + sha256 per file."""
        path = os.path.join(INFRA, "world-base", "world-base.lock")
        with open(path, encoding="utf-8") as f:
            lk = json.load(f)
        self.assertEqual(lk["v"], 1)
        for e in lk["files"]:
            self.assertIn(e["kind"], ("map", "search", "borders"))
            self.assertTrue(e["url"].startswith("https://") and e["url"].endswith("/" + e["name"]))
            self.assertRegex(e["sha256"], r"^[0-9a-f]{64}$")
            self.assertGreater(e["bytes"], 0)


class SchemaTest(unittest.TestCase):
    """world-base.yml and its examples parse, and use the OpenMapTiles layer
    names the app styles draw. (planetiler verify runs the examples themselves:
    build-world-base.sh and .github/workflows/world-base.yml.)"""

    @classmethod
    def setUpClass(cls):
        try:
            import yaml  # noqa: F401
        except ImportError:
            raise unittest.SkipTest("PyYAML not installed (pip install pyyaml); planetiler verify still checks the schema")
        import yaml
        with open(SCHEMA, encoding="utf-8") as f:
            cls.schema = yaml.safe_load(f)
        with open(SPEC, encoding="utf-8") as f:
            cls.spec = yaml.safe_load(f)

    def test_sources_and_layers(self):
        sources = set(self.schema["sources"])
        used = {s for layer in self.schema["layers"] for ft in layer["features"]
                for s in ([ft["source"]] if isinstance(ft["source"], str) else ft["source"])}
        self.assertEqual(used, sources)
        ids = [layer["id"] for layer in self.schema["layers"]]
        self.assertEqual(sorted(ids), sorted(["water", "water_name", "waterway", "landcover", "landuse",
                                              "transportation", "boundary", "boundary_view", "place"]))
        self.assertEqual(self.schema["args"]["maxzoom"], 7)

    def test_layers_the_app_style_draws_at_low_zoom_exist(self):
        style = os.path.join(REPO, "apps", "android", "app", "src", "main", "assets", "styles", "orbit-day.json")
        if not os.path.isfile(style):
            self.skipTest("no Android style in this checkout")
        with open(style, encoding="utf-8") as f:
            layers = json.load(f)["layers"]
        ids = {layer["id"] for layer in self.schema["layers"]}
        for want in ("water", "boundary", "boundary_view", "place", "transportation", "landuse", "landcover", "waterway",
                     "water_name"):
            self.assertTrue(any(l.get("source-layer") == want for l in layers), want)
            self.assertIn(want, ids)

    def test_examples_name_declared_sources(self):
        sources = set(self.schema["sources"])
        self.assertGreaterEqual(len(self.spec["examples"]), 20)
        for ex in self.spec["examples"]:
            self.assertIn(ex["input"]["source"], sources, ex["name"])


if __name__ == "__main__":
    unittest.main()
