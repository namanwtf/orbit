#!/usr/bin/env python3
"""Tests for slim_tiles.py: style rules, the filter evaluator, the MVT and
PMTiles rewriting, on tiles and styles written by this test. Standard library
only.

    python3 -I infra/scripts/test_slim_tiles.py
"""
import gzip
import importlib.util
import json
import os
import random
import struct
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "slim_tiles.py")
REPO = os.path.dirname(os.path.dirname(HERE))

spec = importlib.util.spec_from_file_location("slim_tiles", SCRIPT)
st = importlib.util.module_from_spec(spec)
sys.modules["slim_tiles"] = st  # the worker processes look its functions up by module name
spec.loader.exec_module(st)

U = st.U


# --- a small MVT writer and reader for the fixtures ---------------------------

def zz(v):
    return (v << 1) ^ (v >> 63)


def value_bytes(v):
    out = bytearray()
    if isinstance(v, bool):
        out += bytes([7 << 3]) + bytes([1 if v else 0])
    elif isinstance(v, int):
        st.put_varint(out, (6 << 3))
        st.put_varint(out, zz(v))
    elif isinstance(v, float):
        out.append((3 << 3) | 1)
        out += struct.pack("<d", v)
    else:
        st.put_bytes(out, 1, str(v).encode())
    return bytes(out)


def geometry(kind, pts):
    """Commands for a point (one or more points), a line or a polygon ring."""
    out, x, y = [], 0, 0
    if kind == 1:
        out.append(1 | (len(pts) << 3))
        for px, py in pts:
            out += [zz(px - x), zz(py - y)]
            x, y = px, py
    else:
        out += [1 | (1 << 3), zz(pts[0][0]), zz(pts[0][1])]
        x, y = pts[0]
        out.append(2 | ((len(pts) - 1) << 3))
        for px, py in pts[1:]:
            out += [zz(px - x), zz(py - y)]
            x, y = px, py
        if kind == 3:
            out.append(7 | (1 << 3))
    b = bytearray()
    for v in out:
        st.put_varint(b, v)
    return bytes(b)


def layer_bytes(name, features, extent=4096):
    """features: [(type, props, points, id or None)]"""
    keys, vals = [], []
    out = bytearray()
    st.put_varint(out, 15 << 3)
    st.put_varint(out, 2)
    st.put_bytes(out, 1, name.encode())
    for kind, props, pts, fid in features:
        tags = []
        for k, v in props.items():
            if k not in keys:
                keys.append(k)
            vb = value_bytes(v)
            if vb not in vals:
                vals.append(vb)
            tags += [keys.index(k), vals.index(vb)]
        f = bytearray()
        if fid is not None:
            st.put_varint(f, 1 << 3)
            st.put_varint(f, fid)
        t = bytearray()
        for x in tags:
            st.put_varint(t, x)
        st.put_bytes(f, 2, t)
        st.put_varint(f, 3 << 3)
        st.put_varint(f, kind)
        st.put_bytes(f, 4, geometry(kind, pts))
        st.put_bytes(out, 2, f)
    for k in keys:
        st.put_bytes(out, 3, k.encode())
    for v in vals:
        st.put_bytes(out, 4, v)
    st.put_varint(out, 5 << 3)
    st.put_varint(out, extent)
    return bytes(out)


def tile_bytes(layers):
    out = bytearray()
    for name, feats in layers.items():
        st.put_bytes(out, 3, layer_bytes(name, feats))
    return bytes(out)


def read_tile(raw):
    """{layer: {"extent": n, "features": [(type, props, geometry bytes, id)]}}"""
    out = {}
    for fn, _wt, lv in st.fields(raw):
        if fn != 3:
            continue
        name, extent, keys, vals, feats = None, None, [], [], []
        for lfn, _lwt, v in st.fields(lv):
            if lfn == 1:
                name = bytes(v).decode()
            elif lfn == 2:
                feats.append(v)
            elif lfn == 3:
                keys.append(bytes(v).decode())
            elif lfn == 4:
                vals.append(st.mvt_value(v))
            elif lfn == 5:
                extent = v
        fs = []
        for f in feats:
            fid, tags, kind, geom = None, [], 0, b""
            for ffn, _fwt, v in st.fields(f):
                if ffn == 1:
                    fid = v
                elif ffn == 2:
                    tags = st.packed(v)
                elif ffn == 3:
                    kind = v
                elif ffn == 4:
                    geom = bytes(v)
            fs.append((kind, {keys[tags[i]]: vals[tags[i + 1]] for i in range(0, len(tags), 2)}, geom, fid))
        out[name] = {"extent": extent, "features": fs}
    return out


def tile_id(z, x, y):
    """PMTiles tile id (Hilbert order within the zoom)."""
    acc = sum(1 << (2 * i) for i in range(z))
    n = 1 << z
    rx = ry = 0
    d = 0
    s = n // 2
    while s > 0:
        rx = 1 if x & s else 0
        ry = 1 if y & s else 0
        d += s * s * ((3 * rx) ^ ry)
        if ry == 0:
            if rx == 1:
                x, y = s - 1 - x, s - 1 - y
            x, y = y, x
        s //= 2
    return acc + d


def write_pmtiles(path, tiles, meta=None, min_zoom=0, max_zoom=14):
    """tiles: {tile_id: raw mvt bytes}; written with the module's writer."""
    data = bytearray()
    entries = []
    for tid in sorted(tiles):
        comp = gzip.compress(tiles[tid], 6, mtime=0)
        entries.append((tid, 1, len(comp), len(data)))
        data += comp
    dpath = path + ".data"
    with open(dpath, "wb") as f:
        f.write(data)
    h = {"tile_type": 1, "min_zoom": min_zoom, "max_zoom": max_zoom,
         "bounds": (48000000, 521000000, 51000000, 524000000), "center_zoom": 10,
         "center": (49000000, 523000000)}
    st.write_archive(path, h, meta or {"name": "test", "vector_layers": []}, entries, dpath, len(data), len(entries))
    os.unlink(dpath)


# --- the style fixture --------------------------------------------------------

def style(**over):
    s = {
        "version": 8,
        "sources": {"omt": {"type": "vector", "url": "pmtiles://x"}, "geo": {"type": "geojson", "data": {}}},
        "layers": [
            {"id": "bg", "type": "background", "paint": {"background-color": "#fff"}},
            {"id": "building", "type": "fill-extrusion", "source": "omt", "source-layer": "building",
             "minzoom": 15, "paint": {"fill-extrusion-height": ["get", "render_height"],
                                      "fill-extrusion-color": "#ddd"}},
            {"id": "road", "type": "line", "source": "omt", "source-layer": "transportation",
             "filter": ["in", "class", "primary", "secondary"], "paint": {"line-color": "#f00"}},
            {"id": "poi-a", "type": "symbol", "source": "omt", "source-layer": "poi",
             "filter": ["match", ["get", "subclass"], ["cafe", "bar"], True, ["fuel"], False,
                        ["in", ["get", "class"], ["literal", ["shop"]]]],
             "layout": {"text-field": ["coalesce", ["get", "name:en"], ["get", "name"]],
                        "icon-image": "{subclass}-icon"}},
            {"id": "poi-b", "type": "symbol", "source": "omt", "source-layer": "poi",
             "filter": ["match", ["get", "subclass"], ["fuel"], True, ["boolean", False]]},
            {"id": "place", "type": "symbol", "source": "omt", "source-layer": "place",
             "filter": ["all", ["in", ["get", "class"], ["literal", ["city", "town"]]],
                        [">=", ["zoom"], 4]],
             "layout": {"text-field": ["get", "name"]}},
            {"id": "water", "type": "fill", "source": "omt", "source-layer": "water"},
            {"id": "route", "type": "line", "source": "geo", "paint": {"line-color": ["get", "colour"]}},
        ],
    }
    s.update(over)
    return s


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def p(self, *parts):
        return os.path.join(self.dir, *parts)

    def write_style(self, name="day.json", **over):
        path = self.p(name)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(style(**over), f)
        return path

    def rules(self, *paths):
        return st.build_rules(list(paths) or [self.write_style()])


class RulesTest(Base):
    def test_keys_filters_and_layer_kinds(self):
        r = self.rules()
        L = r["layers"]
        self.assertEqual(sorted(L), ["building", "place", "poi", "transportation", "water"])
        self.assertEqual(L["building"]["keys"], ["render_height"])
        self.assertIsNone(L["building"]["filters"])
        self.assertEqual(L["transportation"]["keys"], ["class"], "legacy filter key")
        self.assertEqual(L["poi"]["keys"], ["class", "name", "name:en", "subclass"], "get, coalesce and {token}")
        self.assertEqual(len(L["poi"]["filters"]), 2)
        self.assertTrue(L["poi"]["symbols_only"])
        self.assertFalse(L["transportation"]["symbols_only"])
        self.assertIsNone(L["water"]["filters"])
        self.assertNotIn("colour", json.dumps(L), "a geojson source's layer is not a tile layer")
        self.assertFalse(r["ids"])

    def test_hash_ignores_colours_but_not_filters(self):
        a = st.rules_hash(self.rules())
        recoloured = style()
        recoloured["layers"][2]["paint"]["line-color"] = "#00f"
        p = self.p("b.json")
        with open(p, "w", encoding="utf-8") as f:
            json.dump(recoloured, f)
        self.assertEqual(st.rules_hash(st.build_rules([p])), a)
        refiltered = style()
        refiltered["layers"][2]["filter"] = ["in", "class", "primary", "secondary", "tertiary"]
        with open(p, "w", encoding="utf-8") as f:
            json.dump(refiltered, f)
        self.assertNotEqual(st.rules_hash(st.build_rules([p])), a)

    def test_unfiltered_layer_wins_and_id_use(self):
        s = style()
        s["layers"].append({"id": "poi-all", "type": "circle", "source": "omt", "source-layer": "poi",
                            "paint": {"circle-radius": ["case", ["==", ["id"], 3], 4, 2]}})
        p = self.p("c.json")
        with open(p, "w", encoding="utf-8") as f:
            json.dump(s, f)
        r = st.build_rules([p])
        self.assertIsNone(r["layers"]["poi"]["filters"])
        self.assertFalse(r["layers"]["poi"]["symbols_only"])
        self.assertTrue(r["ids"])

    def test_cli_hash_without_styles(self):
        out = subprocess.run([sys.executable, "-I", SCRIPT, "rules", "--hash", "--styles", self.p("none/*.json")],
                             capture_output=True, text=True)
        self.assertEqual(out.returncode, 0, out.stderr)
        self.assertEqual(out.stdout.strip(), "none")

    def test_app_styles_have_rules(self):
        """The Android styles in this checkout give every layer they draw a rule."""
        r = st.build_rules(st.style_files(st.DEFAULT_STYLES))
        if not r["layers"]:
            self.skipTest("no app styles in this checkout")
        self.assertIn("building", r["layers"])
        self.assertIn("render_height", r["layers"]["building"]["keys"])
        self.assertIn("name", r["layers"]["place"]["keys"])


class FilterTest(unittest.TestCase):
    def ev(self, f, props):
        return st.may_draw([f], props)

    def test_expressions(self):
        f = ["match", ["get", "subclass"], ["cafe", "bar"], True, ["fuel"], False,
             ["in", ["get", "class"], ["literal", ["shop"]]]]
        self.assertTrue(self.ev(f, {"subclass": "cafe"}))
        self.assertFalse(self.ev(f, {"subclass": "fuel", "class": "shop"}))
        self.assertTrue(self.ev(f, {"subclass": "x", "class": "shop"}))
        self.assertFalse(self.ev(f, {"subclass": "x", "class": "garden"}))
        self.assertFalse(self.ev(["boolean", False], {}))
        self.assertTrue(self.ev(["all", ["==", ["get", "a"], 4], ["!=", ["get", "d"], 1]], {"a": 4}))
        self.assertFalse(self.ev(["!=", ["get", "hide_3d"], True], {"hide_3d": True}))
        self.assertTrue(self.ev(["!=", ["get", "hide_3d"], True], {"hide_3d": 1}), "true is not 1")
        self.assertFalse(self.ev(["has", "name"], {}))
        self.assertTrue(self.ev(["<=", ["coalesce", ["get", "ref_length"], 99], 6], {"ref_length": 3}))
        self.assertFalse(self.ev(["<=", ["coalesce", ["get", "ref_length"], 99], 6], {}))
        self.assertFalse(self.ev(["case", ["==", ["get", "c"], "a"], True, False], {"c": "b"}))

    def test_unknown_means_may_draw(self):
        self.assertTrue(self.ev([">=", ["zoom"], 14], {}))
        self.assertTrue(self.ev(["all", ["==", ["geometry-type"], "LineString"], ["==", ["get", "c"], "x"]], {"c": "x"}))
        self.assertFalse(self.ev(["all", ["==", ["geometry-type"], "LineString"], ["==", ["get", "c"], "x"]], {"c": "y"}),
                         "certainly false whatever the geometry")
        self.assertTrue(self.ev(["within", {}], {}))
        self.assertTrue(st.may_draw(None, {}))

    def test_legacy_filters(self):
        self.assertTrue(st.is_legacy(["in", "class", "a", "b"]))
        self.assertFalse(st.is_legacy(["in", ["get", "class"], ["literal", ["a"]]]))
        self.assertTrue(self.ev(["in", "class", "a", "b"], {"class": "b"}))
        self.assertFalse(self.ev(["!in", "class", "a", "b"], {"class": "b"}))
        self.assertTrue(self.ev(["all", ["==", "admin_level", 4], ["!has", "x"]], {"admin_level": 4}))
        self.assertFalse(self.ev(["==", "admin_level", 4], {"admin_level": 2}))
        self.assertTrue(self.ev(["==", "$type", "Point"], {}))
        self.assertFalse(self.ev(["none", ["==", "c", "a"]], {"c": "a"}))


class SlimTest(Base):
    def build(self):
        poi = [
            (1, {"subclass": "cafe", "class": "cafe", "name": "Koffie", "name_de": "Kaffee", "rank": 3}, [(100, 100)], 11),
            (1, {"subclass": "bollard", "class": "barrier", "name": "x"}, [(200, 200)], 12),
            (1, {"subclass": "bar", "class": "bar", "name": "Outside"}, [(-40, 100)], 13),
            (1, {"subclass": "fuel", "class": "fuel"}, [(300, 300)], 14),
            (1, {"subclass": "fuel", "class": "fuel"}, [(-5, -5), (10, 10)], 15),  # one of two points inside
        ]
        building = [(3, {"render_height": 12, "colour": "#abc"}, [(0, 0), (50, 0), (50, 50), (0, 50)], 21)]
        roads = [(2, {"class": "primary", "surface": "paved"}, [(0, 0), (4096, 4096)], None),
                 (2, {"class": "path", "surface": "dirt"}, [(0, 10), (400, 400)], None)]
        place = [(1, {"class": "city", "name": "A", "name_int": "A"}, [(500, 500)], None),
                 (1, {"class": "hamlet", "name": "B"}, [(600, 600)], None)]
        z14 = tile_id(14, 8410, 5384)
        tiles = {
            z14: tile_bytes({"poi": poi, "building": building, "transportation": roads, "place": place,
                             "aeroway": [(3, {"class": "runway"}, [(0, 0), (9, 0), (9, 9)], None)]}),
            # Two tiles that differ only in what is dropped: stored once afterwards.
            z14 + 1: tile_bytes({"water": [(3, {"id": 1, "class": "lake"}, [(0, 0), (9, 0), (9, 9)], None)]}),
            z14 + 2: tile_bytes({"water": [(3, {"id": 2, "class": "lake"}, [(0, 0), (9, 0), (9, 9)], None)]}),
            # Only features no style draws: the tile is left out.
            z14 + 5: tile_bytes({"aeroway": [(3, {"class": "runway"}, [(0, 0), (9, 0), (9, 9)], None)]}),
        }
        meta = {"name": "OpenMapTiles", "vector_layers": [
            {"id": "poi", "fields": {"name": "String", "name_de": "String", "class": "String", "subclass": "String"}},
            {"id": "aeroway", "fields": {"class": "String"}}]}
        src = self.p("in.pmtiles")
        write_pmtiles(src, tiles, meta)
        return src, tiles, z14

    def slim(self, mode="features", keep=()):
        src, tiles, z14 = self.build()
        dst = self.p("out.pmtiles")
        rules = self.rules()
        st.slim(src, dst, rules, mode, keep, jobs=2, log=lambda m: None)
        h, meta, entries = st.read_archive(dst)
        out = {}
        with open(dst, "rb") as f:
            for tid, rl, ln, off in entries:
                f.seek(off)
                raw = gzip.decompress(f.read(ln))
                for k in range(rl):
                    out[tid + k] = (read_tile(raw), off)
        return src, tiles, z14, h, meta, entries, out

    def test_features_mode(self):
        src, tiles, z14, h, meta, entries, out = self.slim()
        t = out[z14][0]
        self.assertNotIn("aeroway", t, "a layer no style draws")
        poi = t["poi"]["features"]
        self.assertEqual([p.get("subclass") for _k, p, _g, _i in poi], ["cafe", "fuel", "fuel"],
                         "bollard: no filter accepts it; bar: anchor outside the tile; a multipoint with a point inside stays")
        self.assertEqual(poi[0][1], {"subclass": "cafe", "class": "cafe", "name": "Koffie"}, "unread attributes dropped")
        self.assertTrue(all(fid is None for *_r, fid in poi), "feature ids dropped")
        orig = read_tile(tiles[z14])
        self.assertEqual(t["building"]["features"][0][2], orig["building"]["features"][0][2], "geometry byte for byte")
        self.assertEqual(t["building"]["features"][0][1], {"render_height": 12})
        self.assertEqual(t["building"]["extent"], 4096)
        self.assertEqual([p["class"] for _k, p, _g, _i in t["transportation"]["features"]], ["primary"])
        self.assertEqual([p["class"] for _k, p, _g, _i in t["place"]["features"]], ["city"],
                         "the zoom part of the filter is unknown, the class part decides")
        # Water: same content after slimming, stored once; the aeroway-only tile is gone.
        self.assertEqual(out[z14 + 1][1], out[z14 + 2][1])
        self.assertEqual(out[z14 + 1][0], {"water": {"extent": 4096, "features": [
            (3, {}, geometry(3, [(0, 0), (9, 0), (9, 9)]), None)]}})
        self.assertNotIn(z14 + 5, out)
        self.assertEqual(sum(rl for _t, rl, _l, _o in entries), 3)
        self.assertEqual([e[1] for e in entries], [1, 2], "consecutive identical tiles share one run")
        # Header and metadata.
        with open(src, "rb") as f:
            hin = st.read_header(f)
        for k in ("bounds", "center", "center_zoom", "min_zoom", "max_zoom", "tile_type", "tile_comp"):
            self.assertEqual(h[k], hin[k], k)
        self.assertEqual(h["n_contents"], 2)
        self.assertEqual(meta["vector_layers"], [{"id": "poi", "fields": {"name": "String", "class": "String",
                                                                          "subclass": "String"}}])
        self.assertEqual(meta["orbit_slim"]["mode"], "features")
        self.assertEqual(meta["orbit_slim"]["rules"], st.rules_hash(self.rules()))

    def test_attributes_mode_keeps_features(self):
        *_x, z14, _h, _meta, _entries, out = self.slim(mode="attributes", keep=("rank",))
        poi = out[z14][0]["poi"]["features"]
        self.assertEqual([p.get("subclass") for _k, p, _g, _i in poi], ["cafe", "bollard", "fuel", "fuel"],
                         "only the point outside its tile goes")
        self.assertEqual(poi[0][1]["rank"], 3, "--keep-keys")
        self.assertEqual(len(out[z14][0]["transportation"]["features"]), 2)

    def test_cli_and_stats(self):
        src, _tiles, _z = self.build()
        stylep = self.write_style()
        dst = self.p("cli.pmtiles")
        r = subprocess.run([sys.executable, "-I", SCRIPT, "slim", src, dst, "--styles", stylep, "--jobs", "1"],
                           capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("smaller", r.stderr)
        s = st.stats(dst, jobs=1)
        self.assertEqual(s["entries"], 2)
        self.assertEqual(set(s["zooms"]), {"14"})
        self.assertIn("poi|14", s["layers"])
        bad = subprocess.run([sys.executable, "-I", SCRIPT, "slim", src, dst, "--styles", self.p("no/*.json")],
                             capture_output=True, text=True)
        self.assertNotEqual(bad.returncode, 0)
        self.assertIn("no style layers", bad.stderr)


class DirectoryTest(unittest.TestCase):
    def test_leaf_directories_round_trip(self):
        rng = random.Random(3)
        entries, off, tid = [], 0, 0
        for _ in range(60000):
            tid += rng.randint(1, 40)
            ln = rng.randint(20, 90000)
            entries.append((tid, rng.choice([1, 1, 1, 3]), ln, off))
            off += ln if rng.random() < 0.8 else 0
        root, leaves = st.build_dirs(entries)
        self.assertLessEqual(len(root), st.ROOT_MAX)
        self.assertTrue(leaves, "too many entries for the root alone")
        back = []
        for t, rl, ln, o in st.parse_dir(gzip.decompress(root)):
            self.assertEqual(rl, 0)
            back += st.parse_dir(gzip.decompress(leaves[o:o + ln]))
        self.assertEqual(back, entries)

    def test_small_directory_in_root(self):
        entries = [(i, 1, 10, i * 10) for i in range(100)]
        root, leaves = st.build_dirs(entries)
        self.assertEqual(leaves, b"")
        self.assertEqual(st.parse_dir(gzip.decompress(root)), entries)


if __name__ == "__main__":
    unittest.main()
