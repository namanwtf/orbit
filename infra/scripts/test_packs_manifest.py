#!/usr/bin/env python3
"""Tests for packs_manifest.py (standard library only, no data needed).

    python3 -I infra/scripts/test_packs_manifest.py
"""
import datetime as dt
import gzip
import hashlib
import importlib.util
import io
import json
import lzma
import os
import struct
import subprocess
import sys
import tarfile
import tempfile
import unittest
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "packs_manifest.py")
_spec = importlib.util.spec_from_file_location("packs_manifest", SCRIPT)
pm = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(pm)

if HERE not in sys.path:
    sys.path.insert(0, HERE)
import slim_tiles as st  # noqa: E402 — for the synthetic PMTiles maps the delta tests diff


def tile_id(z, x, y):
    """A PMTiles tile id on the Hilbert curve (mirrors test_pmtiles_delta.py)."""
    acc = sum(1 << (2 * i) for i in range(z))
    n = 1 << z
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


def body(seed, n=400):
    """Deterministic, compressible pseudo-bytes (mirrors test_pmtiles_delta.py): distinct seeds give
    distinct tile bodies, so a shared id -> identical gzip body that the delta copies from OLD."""
    import random
    r = random.Random(seed)
    return bytes(r.randrange(8) for _ in range(n))


def write_pmtiles(path, tiles, level=6):
    """A synthetic PMTiles v3 archive whose tile bodies are stored exactly as the pipeline stores
    them (gzip level, mtime 0, deduped by content), so pmtiles_delta can diff two of them. Mirrors
    test_pmtiles_delta.py's writer; kept local because that module imports pytest (not in all CI)."""
    data = bytearray()
    entries = []
    by_body = {}
    for tid in sorted(tiles):
        comp = gzip.compress(tiles[tid], level, mtime=0)
        if comp in by_body:
            off = by_body[comp]
        else:
            off = len(data)
            by_body[comp] = off
            data += comp
        entries.append((tid, 1, len(comp), off))
    merged = []
    for e in entries:
        if merged and merged[-1][3] == e[3] and merged[-1][0] + merged[-1][1] == e[0]:
            last = merged[-1]
            merged[-1] = (last[0], last[1] + e[1], last[2], last[3])
        else:
            merged.append(e)
    dpath = path + ".data"
    with open(dpath, "wb") as f:
        f.write(data)
    h = {"tile_type": 1, "min_zoom": 0, "max_zoom": 14,
         "bounds": (48000000, 521000000, 51000000, 524000000), "center_zoom": 10,
         "center": (49000000, 523000000)}
    st.write_archive(path, h, {"name": "t", "vector_layers": []}, merged, dpath, len(data), len(by_body))
    os.unlink(dpath)


def write_map_meta(path, meta):
    """A minimal PMTiles v3 map (one empty tile) carrying `meta` as its archive metadata, so a map's
    recorded fields (e.g. "orbit_flyover_decks") can be read back by the manifest builder."""
    dpath = path + ".data"
    body = gzip.compress(b"x", 6, mtime=0)
    with open(dpath, "wb") as f:
        f.write(body)
    h = {"tile_type": 1, "min_zoom": 0, "max_zoom": 14,
         "bounds": (48000000, 521000000, 51000000, 524000000), "center_zoom": 10,
         "center": (49000000, 523000000)}
    st.write_archive(path, h, meta, [(0, 1, len(body), 0)], dpath, len(body), 1)
    os.unlink(dpath)


def run(*args):
    p = subprocess.run([sys.executable, "-I", SCRIPT, *args], capture_output=True, text=True)
    return p.returncode, p.stderr


def read_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def _varint(n):
    out = bytearray()
    while n >= 0x80:
        out.append((n & 0x7F) | 0x80)
        n >>= 7
    out.append(n)
    return bytes(out)


def _strings(items):
    return _varint(len(items)) + b"".join(_varint(len(x.encode())) + x.encode() for x in items)


def ortp(region, magic=b"ORTP", meta=(), zones=()):
    """A minimal Orbit transit pack (ORTP v1): META names the region (plus `meta` pairs),
    AGCY lists one agency per time zone in `zones`, other sections empty."""
    meta = [("format", "orbit-transit"), ("region", region), ("attribution", "Fixture Transit"), *meta]
    payload = _varint(len(meta)) + b"".join(_varint(len(x.encode())) + x.encode() for kv in meta for x in kv)
    sections = [(b"META", zlib.compress(payload), payload, 1)]
    strs = agcy = b""
    if zones:
        strings = ["", *sorted(set(zones))]
        strs = _strings(strings)
        agcy = _varint(len(zones)) + b"".join(_varint(0) + _varint(0) + _varint(strings.index(z)) + _varint(0) for z in zones)
    sections += [(b"STRS", strs, strs, 0), (b"AGCY", agcy, agcy, 0)]
    sections += [(tag, b"", b"", 0) for tag in (b"CAL ", b"STOP", b"ROUT", b"PATT", b"XFER")]
    head = struct.pack("<4sHHI", magic, 1, 1, len(sections))
    offset = len(head) + 24 * len(sections)
    entries, blobs = b"", b""
    for tag, stored, raw, codec in sections:
        entries += struct.pack("<4sIIIIB3x", tag, offset, len(stored), len(raw), zlib.crc32(raw), codec)
        blobs += stored
        offset += len(stored)
    return head + entries + blobs


OVERTURE_ATTRIBUTION = ("© OpenStreetMap contributors (ODbL); Overture Maps Foundation, overturemaps.org: places "
                        "2026-11-18.0 with data from AllThePlaces, Foursquare, Meta, Microsoft (CDLA-Permissive-2.0, "
                        "Apache-2.0 (Foursquare; see NOTICE), CC0-1.0 (AllThePlaces))")


def write_pack(d, rid, *, search_v=1, transit=False, overture=False):
    """Smallest files that pass the format checks for region `rid`."""
    with open(os.path.join(d, f"{rid}.pmtiles"), "wb") as f:
        f.write(b"PMTiles\x03" + bytes(119))
    items = [["Centraal", "station", 4.9, 52.37, 90]]
    extra = {}
    if search_v == 2:
        items = [["東京駅", "station", 139.76, 35.68, 90, "Tokyo Station"]]
    if search_v == 3:
        # The shapes build_search_index.py writes: plain, with a Latin form, with details, with both.
        items = [["Centraal", "station", 4.9, 52.37, 90],
                 ["दिल्ली", "city", 77.2, 28.6, 95, "Dilli"],
                 ["Cafe", "cafe", 77.1, 28.5, 40, {"p": "+91 11 0000", "l": 0}],
                 ["कैफ़े", "cafe", 77.1, 28.5, 40, "Kaife", {"h": "Mo-Su 09:00-21:00"}],
                 ["H-34, Sector 29, Gurgaon", "address", 77.06, 28.47, 10]]
        extra = {"tags": {"amenity=cafe": [2, 3]}, "loc": ["Sector 29, Gurgaon 122001"]}
    attribution = "© OpenStreetMap contributors (ODbL)"
    if overture:
        # build_search_index.py --overture: the release as a top-level key, Overture rows marked "s":"o"
        attribution = OVERTURE_ATTRIBUTION
        extra = {"overture": "2026-11-18.0", **extra}
        items.append(["Awfis Sector 44", "office", 77.07504, 28.44712, 34,
                      {"p": "+9118602586633", "w": "www.awfis.com", "a": "Plot No. 7, Sector 44", "l": 0, "s": "o"}])
    with open(os.path.join(d, f"{rid}-search.json"), "w", encoding="utf-8") as f:
        json.dump({"v": search_v, "region": rid, "attribution": attribution,
                   **extra, "items": items}, f, ensure_ascii=False)
    with open(os.path.join(d, f"{rid}-features.json"), "w") as f:
        json.dump({"v": 1, "items": [["camera", 4.9, 52.37, "", "50"], ["fuel", 4.91, 52.36, "Shell", ""]]}, f)
    with tarfile.open(os.path.join(d, f"{rid}-valhalla.tar"), "w") as t:
        for name, data in (("index.bin", bytes(24)), ("2/000/820/098.gph", b"tile")):
            info = tarfile.TarInfo(name)
            info.size = len(data)
            t.addfile(info, io.BytesIO(data))
    if transit:
        with open(os.path.join(d, f"{rid}-transit.bin"), "wb") as f:
            f.write(ortp(rid))


class PacksManifestTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def p(self, name):
        return os.path.join(self.d, name)

    def entry(self, rid, bbox, version="20261127", country=None, transit=False, **kw):
        write_pack(self.d, rid, transit=transit, **kw)
        extra = (["--country", country] if country is not None else []) + (["--transit"] if transit else [])
        rc, err = run("entry", "--id", rid, "--name", rid.title(), f"--bbox={bbox}", "--version", version,
                      "--packs-dir", self.d, "--out", self.p(f"{rid}.region.json"), *extra)
        self.assertEqual(rc, 0, err)
        return self.p(f"{rid}.region.json")

    def load(self, name="packs.json"):
        with open(self.p(name), encoding="utf-8") as f:
            return json.load(f)

    def test_entry_merge_validate(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46")
        # Western hemisphere: a negative first number must not be read as a flag.
        mex = self.entry("mexico-city", "-99.36,19.18,-98.94,19.59")
        rc, err = run("merge", "--out", self.p("packs.json"), ams, mex)
        self.assertEqual(rc, 0, err)
        m = self.load()
        self.assertEqual(m["v"], 2)
        self.assertRegex(m["generated"], r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$")
        self.assertEqual([r["id"] for r in m["regions"]], ["amsterdam", "mexico-city"])
        r = m["regions"][1]
        self.assertEqual(r["bbox"], [-99.36, 19.18, -98.94, 19.59])
        self.assertEqual(r["center"], [-99.15, 19.385])
        self.assertEqual(sorted(r["files"]), ["features", "map", "routing", "search"])
        self.assertEqual(r["files"]["routing"]["name"], "mexico-city-valhalla.tar")
        self.assertEqual(r["files"]["map"]["bytes"], os.path.getsize(self.p("mexico-city.pmtiles")))
        self.assertRegex(r["files"]["search"]["sha256"], r"^[0-9a-f]{64}$")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertIn("8 files checked", err)

    def build_entry(self, rid, bbox, version="20261127"):
        """An entry built against the pack files already on disk (unlike self.entry, which rewrites
        the map first): used after write_map_meta has put metadata into the map."""
        rc, err = run("entry", "--id", rid, "--name", rid.title(), f"--bbox={bbox}", "--version", version,
                      "--packs-dir", self.d, "--out", self.p(f"{rid}.region.json"))
        self.assertEqual(rc, 0, err)
        return self.p(f"{rid}.region.json")

    def test_deck_ramp_units_from_the_map(self):
        # A map whose flyover tiles record a ramp-unit scale: the entry carries "deck_ramp_units"; the
        # apps read this pack's ramps at that scale. map_deck_ramp_units reads it straight off the map.
        write_pack(self.d, "delhi-ncr")  # the pack's other files
        write_map_meta(self.p("delhi-ncr.pmtiles"), {"name": "t", "vector_layers": [],
                                                     "orbit_flyover_decks": {"version": 5, "ramp_units": 100}})
        self.assertEqual(pm.map_deck_ramp_units(self.p("delhi-ncr.pmtiles")), 100)
        region = self.build_entry("delhi-ncr", "76.8,28.3,77.6,28.9")
        self.assertEqual(read_json(region)["deck_ramp_units"], 100)
        rc, err = run("merge", "--out", self.p("packs.json"), region)
        self.assertEqual(rc, 0, err)
        self.assertEqual(self.load()["regions"][0]["deck_ramp_units"], 100)
        rc, err = run("validate", self.p("packs.json"))
        self.assertEqual(rc, 0, err)

    def test_no_deck_ramp_units_when_the_map_records_none(self):
        # A map with no deck metadata (an older pack, or one without flyovers): no field, so the apps
        # fall back to the older-pack scale. map_deck_ramp_units returns None; the entry omits the field.
        write_pack(self.d, "delhi-ncr")
        write_map_meta(self.p("delhi-ncr.pmtiles"), {"name": "t", "vector_layers": []})
        self.assertIsNone(pm.map_deck_ramp_units(self.p("delhi-ncr.pmtiles")))
        region = self.build_entry("delhi-ncr", "76.8,28.3,77.6,28.9")
        self.assertNotIn("deck_ramp_units", read_json(region))
        # The minimal map write_pack makes (an empty header) and a missing file both read as none, never an error.
        write_pack(self.d, "amsterdam")
        self.assertIsNone(pm.map_deck_ramp_units(self.p("amsterdam.pmtiles")))
        self.assertIsNone(pm.map_deck_ramp_units(self.p("nonexistent.pmtiles")))

    def test_validate_rejects_a_bad_deck_ramp_units(self):
        region = self.entry("delhi-ncr", "76.8,28.3,77.6,28.9")
        rc, err = run("merge", "--out", self.p("packs.json"), region)
        self.assertEqual(rc, 0, err)
        m = self.load()
        for bad in (0, -5, "100", 1.5, True, 20000):
            m["regions"][0]["deck_ramp_units"] = bad
            with open(self.p("packs.json"), "w", encoding="utf-8") as f:
                json.dump(m, f)
            rc, err = run("validate", self.p("packs.json"))
            self.assertEqual(rc, 1, f"{bad!r} should be rejected")
            self.assertIn("deck_ramp_units", err)

    def test_country_and_optional_transit(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL", transit=True)
        # Delhi NCR: no open timetables, so no transit file, and the build does not need one.
        del_ = self.entry("delhi-ncr", "76.8,28.3,77.6,28.9", country="IN")
        rc, err = run("merge", "--out", self.p("packs.json"), ams, del_)
        self.assertEqual(rc, 0, err)
        a, d = self.load()["regions"]
        self.assertEqual((a["country"], d["country"]), ("NL", "IN"))
        self.assertEqual(sorted(a["files"]), ["features", "map", "routing", "search", "transit"])
        self.assertEqual(sorted(d["files"]), ["features", "map", "routing", "search"])
        t = a["files"]["transit"]
        self.assertEqual(t["name"], "amsterdam-transit.bin")
        self.assertEqual(t["bytes"], os.path.getsize(self.p("amsterdam-transit.bin")))
        self.assertRegex(t["sha256"], r"^[0-9a-f]{64}$")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertIn("9 files checked", err)
        # A cross-border region leaves COUNTRY empty: no field.
        x = read_json(self.entry("nairobi", "36.66,-1.45,37.10,-1.16", country=""))
        self.assertNotIn("country", x)

    def test_optional_terrain_parts(self):
        write_pack(self.d, "delhi-ncr")
        for kind in ("terrain", "contours"):
            with open(self.p(f"delhi-ncr-{kind}.pmtiles"), "wb") as f:
                f.write(b"PMTiles\x03" + bytes(119) + b"t" * 1000)
        out = self.p("delhi.region.json")
        rc, err = run("entry", "--id", "delhi-ncr", "--name", "Delhi NCR", "--bbox=76.84,28.40,77.35,28.88",
                      "--version", "20261202", "--terrain", "--packs-dir", self.d, "--out", out)
        self.assertEqual(rc, 0, err)
        e = read_json(out)
        self.assertEqual(sorted(e["files"]), ["contours", "features", "map", "routing", "search", "terrain"])
        self.assertEqual(e["files"]["terrain"]["name"], "delhi-ncr-terrain.pmtiles")
        self.assertEqual(e["files"]["contours"]["bytes"], 1127)
        # The default download size the apps show leaves the optional parts out.
        self.assertEqual(pm.download_bytes_default(e), sum(e["files"][k]["bytes"] for k in ("map", "search", "features", "routing")))
        rc, err = run("merge", "--out", self.p("packs.json"), out)
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # A terrain file that is not a PMTiles archive fails the content check.
        with open(self.p("delhi-ncr-terrain.pmtiles"), "wb") as f:
            f.write(b"not an archive")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertNotEqual(rc, 0)

    def test_terrain_flag_needs_both_files(self):
        write_pack(self.d, "delhi-ncr")
        rc, err = run("entry", "--id", "delhi-ncr", "--name", "Delhi", "--bbox=76.84,28.40,77.35,28.88",
                      "--version", "20261202", "--terrain", "--packs-dir", self.d, "--out", self.p("x.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("delhi-ncr-terrain.pmtiles", err)

    def test_optional_satellite_part(self):
        write_pack(self.d, "delhi-ncr")
        with open(self.p("delhi-ncr-satellite.pmtiles"), "wb") as f:
            f.write(b"PMTiles\x03" + bytes(119) + b"s" * 1000)
        out = self.p("delhi.region.json")
        rc, err = run("entry", "--id", "delhi-ncr", "--name", "Delhi NCR", "--bbox=76.84,28.40,77.35,28.88",
                      "--version", "20261202", "--satellite", "--packs-dir", self.d, "--out", out)
        self.assertEqual(rc, 0, err)
        e = read_json(out)
        self.assertEqual(sorted(e["files"]), ["features", "map", "routing", "satellite", "search"])
        self.assertEqual(e["files"]["satellite"]["name"], "delhi-ncr-satellite.pmtiles")
        # Satellite is never in the default download size the apps show.
        self.assertEqual(pm.download_bytes_default(e),
                         sum(e["files"][k]["bytes"] for k in ("map", "search", "features", "routing")))
        rc, err = run("merge", "--out", self.p("packs.json"), out)
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # A satellite file that is not a PMTiles archive fails the content check.
        with open(self.p("delhi-ncr-satellite.pmtiles"), "wb") as f:
            f.write(b"not an archive")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertNotEqual(rc, 0)

    def test_satellite_flag_needs_the_file(self):
        write_pack(self.d, "delhi-ncr")
        rc, err = run("entry", "--id", "delhi-ncr", "--name", "Delhi", "--bbox=76.84,28.40,77.35,28.88",
                      "--version", "20261202", "--satellite", "--packs-dir", self.d, "--out", self.p("x.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("delhi-ncr-satellite.pmtiles", err)

    def test_transit_flag_needs_the_file(self):
        write_pack(self.d, "amsterdam")
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--transit", "--packs-dir", self.d, "--out", self.p("a.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("amsterdam-transit.bin", err)

    def search_index(self, rid, version=2, length=None, name="{id}-search-v2.bin"):
        """A binary search index file: just its header (packages/search-core/FORMAT.md) and some data."""
        body = bytearray(b"ORBSIDX\n" + version.to_bytes(4, "little") + bytes(52) + bytes(100))
        body[16:24] = (length if length is not None else len(body)).to_bytes(8, "little")
        with open(self.p(name.format(id=rid)), "wb") as f:
            f.write(body)

    def test_optional_search_index(self):
        write_pack(self.d, "amsterdam")
        self.search_index("amsterdam")
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.70,52.27,5.10,52.46",
                      "--version", "20261127", "--search-index", "--packs-dir", self.d, "--out", self.p("a.json"))
        self.assertEqual(rc, 0, err)
        e = read_json(self.p("a.json"))
        self.assertEqual(e["files"]["search-index-v2"]["name"], "amsterdam-search-v2.bin")
        self.assertNotIn("search-index", e["files"])
        # the search file stays listed for apps that do not know the binary index
        self.assertIn("search", e["files"])
        # apps that know it download it instead of the search file: that is the download size
        self.assertEqual(pm.download_bytes_default(e),
                         sum(f["bytes"] for k, f in e["files"].items() if k != "search"))
        rc, err = run("merge", "--out", self.p("packs.json"), self.p("a.json"))
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # a cut-short file or one of the first layout fails validation
        for version, length, why in ((2, 9999, "records 9999 bytes"), (1, None, "version 1")):
            self.search_index("amsterdam", version, length)
            m = self.load()
            data = open(self.p("amsterdam-search-v2.bin"), "rb").read()
            m["regions"][0]["files"]["search-index-v2"].update(bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
            with open(self.p("packs.json"), "w", encoding="utf-8") as f:
                json.dump(m, f)
            rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
            self.assertNotEqual(rc, 0)
            self.assertIn(why, err)
        # without the flag there is none, and the file is not needed
        os.remove(self.p("amsterdam-search-v2.bin"))
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.70,52.27,5.10,52.46",
                      "--version", "20261127", "--packs-dir", self.d, "--out", self.p("b.json"))
        self.assertEqual(rc, 0, err)
        b = read_json(self.p("b.json"))
        self.assertNotIn("search-index-v2", b["files"])
        self.assertEqual(pm.download_bytes_default(b), sum(f["bytes"] for f in b["files"].values()))

    def test_search_index_of_the_first_layout_still_validates(self):
        # A region published before version 2 and not rebuilt since lists "search-index" (<id>-search.bin, v1).
        write_pack(self.d, "amsterdam")
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.70,52.27,5.10,52.46",
                      "--version", "20261127", "--packs-dir", self.d, "--out", self.p("a.json"))
        self.assertEqual(rc, 0, err)
        rc, err = run("merge", "--out", self.p("packs.json"), self.p("a.json"))
        self.assertEqual(rc, 0, err)
        self.search_index("amsterdam", version=1, name="{id}-search.bin")
        data = open(self.p("amsterdam-search.bin"), "rb").read()
        m = self.load()
        m["regions"][0]["files"]["search-index"] = {"name": "amsterdam-search.bin", "bytes": len(data),
                                                    "sha256": hashlib.sha256(data).hexdigest()}
        with open(self.p("packs.json"), "w", encoding="utf-8") as f:
            json.dump(m, f)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # not counted in the download size: apps that read version 2 do not take it, and it has no replacement
        self.assertEqual(pm.download_bytes_default(m["regions"][0]),
                         sum(f["bytes"] for k, f in m["regions"][0]["files"].items() if k != "search-index"))

    def test_manifest_from_before_country_and_transit_still_merges(self):
        # The published packs.json of earlier builds: no country, four files.
        old = read_json(self.entry("nairobi", "36.66,-1.45,37.10,-1.16"))
        self.assertNotIn("country", old)
        with open(self.p("base.json"), "w") as f:
            json.dump({"v": 2, "generated": "2026-11-20T00:00:00Z", "regions": [old]}, f)
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL", transit=True)
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), ams)
        self.assertEqual(rc, 0, err)
        self.assertNotIn("dropping", err)
        regions = {r["id"]: r for r in self.load()["regions"]}
        self.assertEqual(sorted(regions), ["amsterdam", "nairobi"])
        self.assertEqual(regions["nairobi"], old)
        self.assertEqual(regions["amsterdam"]["country"], "NL")

    def test_validate_checks_transit_packs(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL", transit=True)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), ams)[0], 0)
        m = self.load()

        def check(data):
            with open(self.p("amsterdam-transit.bin"), "wb") as f:
                f.write(data)
            m["regions"][0]["files"]["transit"].update(bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
            with open(self.p("packs.json"), "w") as f:
                json.dump(m, f)
            return run("validate", self.p("packs.json"), "--files-dir", self.d)

        self.assertEqual(check(ortp("amsterdam"))[0], 0)
        rc, err = check(ortp("tokyo"))
        self.assertEqual(rc, 1)
        self.assertIn("transit pack is for region 'tokyo', not 'amsterdam'", err)
        rc, err = check(ortp("amsterdam", magic=b"GTFS"))
        self.assertEqual(rc, 1)
        self.assertIn("not an Orbit transit pack", err)
        rc, err = check(ortp("amsterdam")[:40])
        self.assertEqual(rc, 1)
        self.assertIn("truncated", err)

    def test_transit_feeds_need_a_licence_and_times_in_the_pack_zone(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL", transit=True)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), ams)[0], 0)
        m = self.load()

        def check(data):
            with open(self.p("amsterdam-transit.bin"), "wb") as f:
                f.write(data)
            m["regions"][0]["files"]["transit"].update(bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
            with open(self.p("packs.json"), "w") as f:
                json.dump(m, f)
            return run("validate", self.p("packs.json"), "--files-dir", self.d)

        feeds = [("timezone", "Europe/Amsterdam"), ("feeds", "2"), ("feed.0.id", "nl-OpenOV"), ("feed.0.license", "CC0-1.0"),
                 ("feed.1.id", "nl-flixbus"), ("feed.1.license", "CC-BY-4.0")]
        self.assertEqual(check(ortp("amsterdam", meta=feeds, zones=["Europe/Amsterdam"] * 3))[0], 0)
        # A feed without a licence (as FlixBus was redistributed) may not be published.
        rc, err = check(ortp("amsterdam", meta=feeds[:-1] + [("feed.1.license", "")], zones=["Europe/Amsterdam"]))
        self.assertEqual(rc, 1)
        self.assertIn("transit pack has feeds without a licence: nl-flixbus", err)
        # Delhi NCR as published: META says UTC (FlixBus India's zone), Indian Railways is in Asia/Kolkata.
        delhi = [("timezone", "UTC"), ("feeds", "1"), ("feed.0.id", "in-rail"), ("feed.0.license", "CC-BY-4.0")]
        rc, err = check(ortp("amsterdam", meta=delhi, zones=["UTC", "Asia/Kolkata"]))
        self.assertEqual(rc, 1)
        self.assertIn("agencies whose times are in 'Asia/Kolkata', not in its timezone 'UTC' (not converted)", err)

    def test_search_v2_with_transliteration(self):
        tok = self.entry("tokyo", "139.56,35.53,139.92,35.82", search_v=2)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), tok)[0], 0)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

    def test_search_v3_with_details_tags_and_addresses(self):
        # What build_search_index.py writes today; a v3 index used to fail validation and stop
        # every region from publishing.
        ncr = self.entry("delhi-ncr", "76.8,28.3,77.6,28.9", search_v=3)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), ncr)[0], 0)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

    def test_search_v3_with_overture_places(self):
        ncr = self.entry("delhi-ncr", "76.8,28.3,77.6,28.9", search_v=3, overture=True)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), ncr)[0], 0)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertEqual(pm.check_content("search", self.p("delhi-ncr-search.json"), "delhi-ncr"), [])

    def test_search_rows_by_version(self):
        ok = pm.search_row_ok
        self.assertTrue(ok(["a", "k", 1, 2, 3], 1))
        self.assertTrue(ok(["a", "k", 1, 2, 3, "A"], 2))
        self.assertTrue(ok(["a", "k", 1, 2, 3, {"p": "1"}], 3))
        self.assertTrue(ok(["a", "k", 1, 2, 3, "A", {"p": "1"}], 3))
        self.assertFalse(ok(["a", "k", 1, 2, 3, {"p": "1"}], 2))  # details are v3 only
        self.assertFalse(ok(["a", "k", 1, 2, 3, "A"], 1))  # Latin form is v2+
        self.assertFalse(ok(["a", "k", 1, 2, 3, {"p": "1"}, "A"], 3))  # details come last
        self.assertFalse(ok(["a", "k", 1, 2, 3, 7], 3))
        self.assertFalse(ok(["a", "k", "1", 2, 3], 3))
        self.assertFalse(ok(["a", "k", 1, 2], 3))

    def test_merge_keeps_base_regions_and_replaces_rebuilt_ones(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", version="20261101")
        nbo = self.entry("nairobi", "36.66,-1.45,37.10,-1.16")
        self.assertEqual(run("merge", "--out", self.p("base.json"), ams, nbo)[0], 0)
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", version="20261127")
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), ams)
        self.assertEqual(rc, 0, err)
        self.assertEqual([(r["id"], r["version"]) for r in self.load()["regions"]],
                         [("amsterdam", "20261127"), ("nairobi", "20261127")])
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs.json"), "--drop", "nairobi")
        self.assertEqual(rc, 0, err)
        self.assertEqual([r["id"] for r in self.load()["regions"]], ["amsterdam"])

    def built_entry(self, rid, built_at, version="20261201", write=True):
        if write:
            write_pack(self.d, rid)
        rc, err = run("entry", "--id", rid, "--name", rid.title(), "--bbox=76.8,28.3,77.6,28.9", "--version", version,
                      "--built-at", built_at, "--packs-dir", self.d, "--out", self.p(f"{rid}.region.json"))
        self.assertEqual(rc, 0, err)
        return self.p(f"{rid}.region.json")

    def test_built_at_tells_rebuilds_of_the_same_data_apart(self):
        # Without --built-at: the time the entry is written, in UTC.
        before = dt.datetime.now(dt.timezone.utc).replace(microsecond=0)
        ams = read_json(self.entry("amsterdam", "4.70,52.27,5.10,52.46"))
        self.assertRegex(ams["built_at"], r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$")
        built = dt.datetime.strptime(ams["built_at"], "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=dt.timezone.utc)
        self.assertTrue(before <= built <= dt.datetime.now(dt.timezone.utc), ams["built_at"])
        # Delhi NCR rebuilt from the same OSM data (same version) with new search data: a new built_at, while
        # a region kept from the base keeps its own.
        first = self.built_entry("delhi-ncr", "2026-12-01T06:00:00Z")
        first_search = read_json(first)["files"]["search"]["sha256"]
        nbo = self.built_entry("nairobi", "2026-12-02T06:00:00Z")
        self.assertEqual(run("merge", "--out", self.p("base.json"), first, nbo)[0], 0)
        with open(self.p("delhi-ncr-search.json"), "a", encoding="utf-8") as f:
            f.write("\n")
        again = self.built_entry("delhi-ncr", "2026-12-06T09:14:00Z", write=False)
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), again)
        self.assertEqual(rc, 0, err)
        regions = {r["id"]: r for r in self.load()["regions"]}
        self.assertEqual(regions["delhi-ncr"]["version"], "20261201")
        self.assertNotEqual(regions["delhi-ncr"]["files"]["search"]["sha256"], first_search)
        self.assertEqual(regions["delhi-ncr"]["built_at"], "2026-12-06T09:14:00Z")
        self.assertEqual(regions["nairobi"]["built_at"], "2026-12-02T06:00:00Z")
        self.assertEqual(run("validate", self.p("packs.json"))[0], 0)

    def test_regions_without_built_at_still_merge(self):
        # A manifest written before the field: its regions are kept as they are, and validate.
        old = read_json(self.entry("amsterdam", "4.70,52.27,5.10,52.46"))
        del old["built_at"]
        with open(self.p("base.json"), "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-11-27T00:00:00Z", "regions": [old]}, f)
        nbo = self.built_entry("nairobi", "2026-12-02T06:00:00Z")
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), nbo)
        self.assertEqual(rc, 0, err)
        self.assertNotIn("warning", err)
        regions = {r["id"]: r for r in self.load()["regions"]}
        self.assertNotIn("built_at", regions["amsterdam"])
        self.assertEqual(run("validate", self.p("packs.json"))[0], 0)

    def test_built_at_contract(self):
        ams = read_json(self.entry("amsterdam", "4.70,52.27,5.10,52.46"))
        for bad in ["2026-12-06", "2026-13-06T00:00:00Z", "2026-12-06T09:14:00+05:30", "20261206", "", 5, None]:
            with self.subTest(bad):
                with open(self.p("bad.region.json"), "w") as f:
                    json.dump(dict(ams, built_at=bad), f)
                rc, err = run("merge", "--out", self.p("packs.json"), self.p("bad.region.json"))
                self.assertEqual(rc, 1, err)
                self.assertIn("built_at", err)
        write_pack(self.d, "goa")
        rc, err = run("entry", "--id", "goa", "--name", "Goa", "--bbox=73.6,14.9,74.3,15.8", "--version", "20261201",
                      "--built-at", "yesterday", "--packs-dir", self.d, "--out", self.p("goa.region.json"))
        self.assertEqual(rc, 1, err)
        self.assertIn("built_at", err)

    def test_split_region_is_superseded_once_all_parts_are_published(self):
        nl = self.entry("netherlands", "2.93,50.74,7.24,54.02", version="20261101", country="NL")
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")
        self.assertEqual(run("merge", "--out", self.p("base.json"), nl, ams)[0], 0)
        catalog = self.p("catalog.json")
        parts = ["netherlands-noord-holland", "netherlands-utrecht", "netherlands-zuid-holland"]
        with open(catalog, "w", encoding="utf-8") as f:
            json.dump({"v": 1, "regions": [{"id": p, "parent": "netherlands"} for p in parts]
                       + [{"id": "kenya", "parent": None}, {"id": "germany-bayern-oberbayern", "parent": "germany-bayern"},
                          {"id": "germany-berlin", "parent": "germany"}]}, f)
        # Two of the three provinces built: not marked yet.
        first = [self.entry(p, "4.5,52.0,5.4,53.2", country="NL") for p in parts[:2]]
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), "--catalog", catalog, *first)
        self.assertEqual(rc, 0, err)
        self.assertIn("2 published so far", err)
        regions = {r["id"]: r for r in self.load()["regions"]}
        self.assertNotIn("superseded_by", regions["netherlands"])
        # The last one: the whole country is superseded, its files kept.
        last = self.entry(parts[2], "3.8,51.6,5.0,52.4", country="NL")
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs.json"), "--catalog", catalog, last)
        self.assertEqual(rc, 0, err)
        regions = {r["id"]: r for r in self.load()["regions"]}
        self.assertEqual(regions["netherlands"]["superseded_by"], parts)
        self.assertEqual(regions["netherlands"]["files"], read_json(nl)["files"])
        self.assertNotIn("superseded_by", regions["amsterdam"])
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # Later merges keep the mark, also without the catalog.
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs.json"), ams)
        self.assertEqual(rc, 0, err)
        self.assertEqual({r["id"]: r for r in self.load()["regions"]}["netherlands"]["superseded_by"], parts)
        # Dropping a replacement takes the mark off (it would name a missing region).
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs.json"), "--drop", parts[0])
        self.assertEqual(rc, 0, err)
        self.assertIn("mark removed", err)
        self.assertNotIn("superseded_by", {r["id"]: r for r in self.load()["regions"]}["netherlands"])
        # Groups inside groups list every region below them.
        groups = pm.split_groups(read_json(catalog))
        self.assertEqual(groups["germany"], ["germany-bayern-oberbayern", "germany-berlin"])
        self.assertEqual(groups["germany-bayern"], ["germany-bayern-oberbayern"])
        self.assertNotIn("kenya", groups)

    def test_superseded_by_contract(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46")
        self.assertEqual(run("merge", "--out", self.p("packs.json"), ams)[0], 0)
        m = self.load()
        for bad, why in (([], "superseded_by must be a list"), (["amsterdam"], "superseded_by must be a list"),
                         (["Not An Id"], "superseded_by must be a list"), (["tokyo"], "not in the manifest")):
            m["regions"][0]["superseded_by"] = bad
            with open(self.p("bad.json"), "w") as f:
                json.dump(m, f)
            rc, err = run("validate", self.p("bad.json"))
            self.assertEqual(rc, 1, bad)
            self.assertIn(why, err)

    def test_damaged_base_does_not_block_publishing(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46")
        good = read_json(ams)
        bad = dict(good, id="tokyo")  # file names still say amsterdam
        with open(self.p("base.json"), "w") as f:
            json.dump({"v": 2, "generated": "2026-01-01T00:00:00Z", "regions": [bad]}, f)
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), ams)
        self.assertEqual(rc, 0, err)
        self.assertIn("dropping invalid region", err)
        self.assertEqual([r["id"] for r in self.load()["regions"]], ["amsterdam"])
        with open(self.p("base.json"), "w") as f:
            f.write("{not json")
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), ams)
        self.assertEqual(rc, 0, err)
        self.assertIn("warning: ignoring", err)

    def test_feature_kinds_cover_the_features_builder(self):
        # A kind the builder writes but the validator rejects fails every pack build.
        import importlib.util
        here = os.path.dirname(os.path.abspath(__file__))

        def load(name):
            spec = importlib.util.spec_from_file_location(name, os.path.join(here, name + ".py"))
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            return mod

        missing = set(load("build_features_index").KINDS) - load("packs_manifest").FEATURE_KINDS
        self.assertEqual(missing, set())

    def test_validate_catches_changed_and_malformed_files(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46")
        self.assertEqual(run("merge", "--out", self.p("packs.json"), ams)[0], 0)
        with open(self.p("amsterdam-features.json"), "w") as f:
            json.dump({"v": 1, "items": [["speed_trap", 4.9, 52.37, "", ""]]}, f)
        with open(self.p("amsterdam.pmtiles"), "wb") as f:
            f.write(b"PMTiles\x02")
        with tarfile.open(self.p("amsterdam-valhalla.tar"), "w:gz") as t:
            t.add(self.p("amsterdam-search.json"), arcname="index.bin")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-features.json: sha256 differs", err)
        self.assertIn("malformed feature items", err)
        self.assertIn("not a PMTiles v3 archive", err)
        self.assertIn("amsterdam-valhalla.tar: unreadable routing file", err)

    def test_contract_violations(self):
        ams = read_json(self.entry("amsterdam", "4.70,52.27,5.10,52.46"))
        cases = {
            "version": dict(ams, version="2026-11-27"),
            "center": dict(ams, center=[0, 0]),
            "bbox": dict(ams, bbox=[5.1, 52.27, 4.7, 52.46]),
            "id": dict(ams, id="Amsterdam"),
            "files": dict(ams, files={k: v for k, v in ams["files"].items() if k != "routing"}),
            # unknown file kinds are a builder bug (apps would ignore them)
            "files ": dict(ams, files=dict(ams["files"], tiles3d=ams["files"]["map"])),
            "transit.name": dict(ams, files=dict(ams["files"], transit=dict(ams["files"]["map"]))),
            "country": dict(ams, country="nl"),
            "country ": dict(ams, country="NLD"),
        }
        for what, region in cases.items():
            with self.subTest(what):
                with open(self.p("bad.region.json"), "w") as f:
                    json.dump(region, f)
                rc, err = run("merge", "--out", self.p("packs.json"), self.p("bad.region.json"))
                self.assertEqual(rc, 1, err)
                self.assertIn(what.strip(), err)

    def gzip_copy(self, name, data=None):
        """Write <name>.gz: a gzip copy of the pack file (or of `data`)."""
        if data is None:
            with open(self.p(name), "rb") as f:
                data = f.read()
        with open(self.p(name + ".gz"), "wb") as f:
            f.write(gzip.compress(data, compresslevel=9, mtime=0))
        return self.p(name + ".gz")

    def gzip_entry(self, rid="amsterdam", kinds=("routing", "search", "features")):
        write_pack(self.d, rid)
        names = {"routing": f"{rid}-valhalla.tar", "search": f"{rid}-search.json", "features": f"{rid}-features.json",
                 "map": f"{rid}.pmtiles"}
        args = []
        for k in kinds:
            self.gzip_copy(names[k])
            args += ["--gzip", k]
        rc, err = run("entry", "--id", rid, "--name", rid.title(), "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--country", "NL", "--packs-dir", self.d,
                      "--out", self.p(f"{rid}.region.json"), *args)
        self.assertEqual(rc, 0, err)
        self.assertIn("MB to download", err)
        return self.p(f"{rid}.region.json")

    def test_gzip_copies(self):
        e = read_json(self.gzip_entry())
        f = e["files"]
        # The file's own fields still describe the plain file: what old apps
        # download and what every app stores and verifies.
        tar = self.p("amsterdam-valhalla.tar")
        self.assertEqual(f["routing"]["bytes"], os.path.getsize(tar))
        with open(tar, "rb") as fh:
            self.assertEqual(f["routing"]["sha256"], hashlib.sha256(fh.read()).hexdigest())
        g = f["routing"]["gzip"]
        self.assertEqual(g["name"], "amsterdam-valhalla.tar.gz")
        self.assertEqual(g["bytes"], os.path.getsize(self.p("amsterdam-valhalla.tar.gz")))
        self.assertRegex(g["sha256"], r"^[0-9a-f]{64}$")
        self.assertEqual(sorted(k for k, v in f.items() if "gzip" in v), ["features", "routing", "search"])
        self.assertNotIn("gzip", f["map"])
        rc, err = run("merge", "--out", self.p("packs.json"), self.p("amsterdam.region.json"))
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertIn("7 files checked", err)
        # Merging keeps the copies of regions that are not rebuilt.
        nbo = self.entry("nairobi", "36.66,-1.45,37.10,-1.16")
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs2.json"), nbo)
        self.assertEqual(rc, 0, err)
        self.assertNotIn("dropping", err)
        regions = {r["id"]: r for r in self.load("packs2.json")["regions"]}
        self.assertEqual(regions["amsterdam"]["files"]["routing"]["gzip"], g)
        # Without the .gz files (validate only checks what it finds) it is still valid.
        for k in ("routing", "search", "features"):
            os.remove(self.p(f[k]["gzip"]["name"]))
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertIn("4 files checked", err)

    def test_gzip_flag_needs_the_file(self):
        write_pack(self.d, "amsterdam")
        base = ["entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                "--version", "20261127", "--packs-dir", self.d, "--out", self.p("a.json")]
        rc, err = run(*base, "--gzip", "routing")
        self.assertNotEqual(rc, 0)
        self.assertIn("amsterdam-valhalla.tar.gz", err)
        rc, err = run(*base, "--gzip", "transit")
        self.assertNotEqual(rc, 0)
        self.assertIn("no transit file", err)
        rc, err = run(*base, "--gzip", "tiles3d")
        self.assertNotEqual(rc, 0)

    def test_validate_checks_gzip_copies(self):
        self.gzip_entry(kinds=("routing",))
        self.assertEqual(run("merge", "--out", self.p("packs.json"), self.p("amsterdam.region.json"))[0], 0)
        m = self.load()

        def check(data, raw=False):
            path = self.p("amsterdam-valhalla.tar.gz")
            if raw:
                with open(path, "wb") as f:
                    f.write(data)
            else:
                self.gzip_copy("amsterdam-valhalla.tar", data)
            with open(path, "rb") as f:
                body = f.read()
            m["regions"][0]["files"]["routing"]["gzip"].update(bytes=len(body), sha256=hashlib.sha256(body).hexdigest())
            with open(self.p("packs.json"), "w") as f:
                json.dump(m, f)
            return run("validate", self.p("packs.json"), "--files-dir", self.d)

        with open(self.p("amsterdam-valhalla.tar"), "rb") as f:
            tar = f.read()
        self.assertEqual(check(tar)[0], 0)
        # A copy of another (older) file, or a cut-off one, is caught.
        rc, err = check(tar[:-512])
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-valhalla.tar.gz: does not decompress to amsterdam-valhalla.tar", err)
        rc, err = check(tar + b"\0" * 512)
        self.assertEqual(rc, 1)
        self.assertIn("does not decompress", err)
        rc, err = check(b"not gzip at all", raw=True)
        self.assertEqual(rc, 1)
        self.assertIn("not a readable gzip file", err)
        # The manifest's own size and checksum of the copy are checked too.
        self.gzip_copy("amsterdam-valhalla.tar")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-valhalla.tar.gz: sha256 differs from manifest", err)

    def test_gzip_contract_violations(self):
        e = read_json(self.gzip_entry(kinds=("routing",)))
        r = e["files"]["routing"]
        cases = {
            "files.routing.gzip.name": dict(r, gzip=dict(r["gzip"], name="amsterdam-valhalla.tar.zst")),
            "files.routing.gzip.bytes": dict(r, gzip=dict(r["gzip"], bytes=0)),
            "files.routing.gzip.sha256": dict(r, gzip=dict(r["gzip"], sha256="ABC")),
            "files.routing.gzip is not an object": dict(r, gzip="amsterdam-valhalla.tar.gz"),
        }
        for what, routing in cases.items():
            with self.subTest(what):
                with open(self.p("bad.region.json"), "w") as f:
                    json.dump(dict(e, files=dict(e["files"], routing=routing)), f)
                rc, err = run("merge", "--out", self.p("packs.json"), self.p("bad.region.json"))
                self.assertEqual(rc, 1, err)
                self.assertIn(what, err)

    def xz_copy(self, name, data=None, dict_size=8 << 20):
        """Write <name>.xz: an xz copy of the pack file (or of `data`), as package-region.sh makes it."""
        if data is None:
            with open(self.p(name), "rb") as f:
                data = f.read()
        filters = [{"id": lzma.FILTER_LZMA2, "preset": 9 | lzma.PRESET_EXTREME, "dict_size": dict_size}]
        with open(self.p(name + ".xz"), "wb") as f:
            f.write(lzma.compress(data, format=lzma.FORMAT_XZ, filters=filters))
        return self.p(name + ".xz")

    def xz_entry(self, rid="amsterdam"):
        """A region whose binary search index has a gzip and an xz copy."""
        write_pack(self.d, rid)
        self.search_index(rid)
        self.gzip_copy(f"{rid}-search-v2.bin")
        self.xz_copy(f"{rid}-search-v2.bin")
        rc, err = run("entry", "--id", rid, "--name", rid.title(), "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--search-index", "--packs-dir", self.d,
                      "--out", self.p(f"{rid}.region.json"), "--gzip", "search-index-v2", "--xz", "search-index-v2")
        self.assertEqual(rc, 0, err)
        return self.p(f"{rid}.region.json")

    def test_xz_copies(self):
        e = read_json(self.xz_entry())
        f = e["files"]["search-index-v2"]
        # The file's own fields still describe the plain file the apps store; both copies are listed.
        self.assertEqual(f["bytes"], os.path.getsize(self.p("amsterdam-search-v2.bin")))
        x = f["xz"]
        self.assertEqual(x["name"], "amsterdam-search-v2.bin.xz")
        self.assertEqual(x["bytes"], os.path.getsize(self.p("amsterdam-search-v2.bin.xz")))
        self.assertEqual(x["sha256"], pm.sha256(self.p("amsterdam-search-v2.bin.xz")))
        self.assertEqual(f["gzip"]["name"], "amsterdam-search-v2.bin.gz")
        self.assertEqual([k for k, v in e["files"].items() if "xz" in v], ["search-index-v2"])
        # Apps that know "xz" download it instead of the gzip copy.
        self.assertEqual(pm.transfer(f), x)
        self.assertEqual(pm.transfer(e["files"]["map"]), e["files"]["map"])
        self.assertEqual(pm.download_bytes_default(e),
                         sum(v["bytes"] for k, v in e["files"].items() if k not in ("search", "search-index-v2"))
                         + x["bytes"])
        rc, err = run("merge", "--out", self.p("packs.json"), self.p("amsterdam.region.json"))
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertIn("7 files checked", err)
        # Merging keeps the copy of a region that is not rebuilt; the offline index counts it.
        nbo = self.entry("nairobi", "36.66,-1.45,37.10,-1.16")
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs2.json"), nbo)
        self.assertEqual(rc, 0, err)
        regions = {r["id"]: r for r in self.load("packs2.json")["regions"]}
        self.assertEqual(regions["amsterdam"]["files"]["search-index-v2"]["xz"], x)
        rc, err = run("index", "--manifest", self.p("packs2.json"), "--out", self.p("index.json"))
        self.assertEqual(rc, 0, err)
        dl = {r["id"]: r["dl"] for r in read_json(self.p("index.json"))["regions"]}
        self.assertEqual(dl["amsterdam"], pm.download_bytes_default(e))

    def test_xz_flag_needs_the_file_and_a_kind_that_takes_one(self):
        write_pack(self.d, "amsterdam")
        self.search_index("amsterdam")
        base = ["entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                "--version", "20261127", "--packs-dir", self.d, "--out", self.p("a.json")]
        rc, err = run(*base, "--search-index", "--xz", "search-index-v2")
        self.assertNotEqual(rc, 0)
        self.assertIn("amsterdam-search-v2.bin.xz", err)
        rc, err = run(*base, "--xz", "search-index-v2")
        self.assertNotEqual(rc, 0)
        self.assertIn("no search-index-v2 file", err)
        # The search file (replaced by the binary index where there is one) gets none.
        self.xz_copy("amsterdam-search.json")
        rc, err = run(*base, "--xz", "search")
        self.assertNotEqual(rc, 0)
        self.assertIn("invalid choice", err)

    def test_xz_copies_of_features_and_routing(self):
        # As package-region.sh publishes them: gzip and xz copies of both (apps keep what the gzip copy gives).
        write_pack(self.d, "amsterdam")
        for name in ("amsterdam-features.json", "amsterdam-valhalla.tar"):
            self.gzip_copy(name)
            self.xz_copy(name)
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--packs-dir", self.d, "--out", self.p("amsterdam.region.json"),
                      "--gzip", "features", "--gzip", "routing", "--xz", "features", "--xz", "routing")
        self.assertEqual(rc, 0, err)
        e = read_json(self.p("amsterdam.region.json"))
        self.assertEqual(sorted(k for k, v in e["files"].items() if "xz" in v), ["features", "routing"])
        for kind, name in (("features", "amsterdam-features.json"), ("routing", "amsterdam-valhalla.tar")):
            f = e["files"][kind]
            self.assertEqual(f["xz"]["name"], name + ".xz")
            self.assertEqual(f["xz"]["sha256"], pm.sha256(self.p(name + ".xz")))
            self.assertEqual(f["gzip"]["name"], name + ".gz")
            self.assertEqual(pm.transfer(f), f["xz"])
        rc, err = run("merge", "--out", self.p("packs.json"), self.p("amsterdam.region.json"))
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        self.assertIn("8 files checked", err)
        # A routing copy that does not decompress to the tar is caught.
        self.xz_copy("amsterdam-valhalla.tar", b"not the tar")
        m = self.load()
        with open(self.p("amsterdam-valhalla.tar.xz"), "rb") as f:
            body = f.read()
        m["regions"][0]["files"]["routing"]["xz"].update(bytes=len(body), sha256=hashlib.sha256(body).hexdigest())
        with open(self.p("packs.json"), "w") as f:
            json.dump(m, f)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-valhalla.tar.xz: does not decompress to amsterdam-valhalla.tar", err)

    def test_validate_checks_xz_copies(self):
        self.xz_entry()
        self.assertEqual(run("merge", "--out", self.p("packs.json"), self.p("amsterdam.region.json"))[0], 0)
        m = self.load()
        name = "amsterdam-search-v2.bin"

        def check(data=None, raw=None, dict_size=8 << 20):
            path = self.p(name + ".xz")
            if raw is not None:
                with open(path, "wb") as f:
                    f.write(raw)
            else:
                self.xz_copy(name, data, dict_size)
            with open(path, "rb") as f:
                body = f.read()
            m["regions"][0]["files"]["search-index-v2"]["xz"].update(bytes=len(body), sha256=hashlib.sha256(body).hexdigest())
            with open(self.p("packs.json"), "w") as f:
                json.dump(m, f)
            return run("validate", self.p("packs.json"), "--files-dir", self.d)

        with open(self.p(name), "rb") as f:
            index = f.read()
        self.assertEqual(check(index)[0], 0)
        # A copy of another file, or a cut-off one, is caught.
        rc, err = check(index[:-10])
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-search-v2.bin.xz: does not decompress to amsterdam-search-v2.bin", err)
        rc, err = check(index + b"\0")
        self.assertEqual(rc, 1)
        self.assertIn("does not decompress", err)
        whole = lzma.compress(index, format=lzma.FORMAT_XZ)
        rc, err = check(raw=whole[:len(whole) // 2])
        self.assertEqual(rc, 1)
        self.assertIn("not a complete xz file", err)
        rc, err = check(raw=whole + b"junk")
        self.assertEqual(rc, 1)
        self.assertIn("does not decompress", err)
        rc, err = check(raw=gzip.compress(index))
        self.assertEqual(rc, 1)
        self.assertIn("not a readable xz file", err)
        # A dictionary the apps would need too much memory for (xz -9's 64 MiB) is refused.
        rc, err = check(index, dict_size=64 << 20)
        self.assertEqual(rc, 1)
        self.assertIn("16 MiB", err)
        # The manifest's own size and checksum of the copy are checked too.
        self.xz_copy(name, index, 4 << 20)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-search-v2.bin.xz: sha256 differs from manifest", err)

    def test_xz_contract_violations(self):
        e = read_json(self.xz_entry())
        s = e["files"]["search-index-v2"]
        x = s["xz"]
        r = e["files"]["search"]
        cases = {
            "files.search-index-v2.xz.name": dict(e["files"], **{"search-index-v2": dict(s, xz=dict(x, name="amsterdam-search-v2.bin.gz"))}),
            "files.search-index-v2.xz.bytes": dict(e["files"], **{"search-index-v2": dict(s, xz=dict(x, bytes=0))}),
            "files.search-index-v2.xz.sha256": dict(e["files"], **{"search-index-v2": dict(s, xz=dict(x, sha256="ABC"))}),
            "files.search-index-v2.xz is not an object": dict(e["files"], **{"search-index-v2": dict(s, xz="x.xz")}),
            "files.search.xz: only": dict(e["files"], search=dict(r, xz=dict(x, name="amsterdam-search.json.xz"))),
        }
        for what, files in cases.items():
            with self.subTest(what):
                with open(self.p("bad.region.json"), "w") as f:
                    json.dump(dict(e, files=files), f)
                rc, err = run("merge", "--out", self.p("packs.json"), self.p("bad.region.json"))
                self.assertEqual(rc, 1, err)
                self.assertIn(what, err)
        # What the apps need to read a region also covers the copy.
        bad = json.loads(json.dumps(e))
        bad["files"]["search-index-v2"]["xz"]["name"] = "other.xz"
        self.assertTrue(pm.readable_errors(bad))
        self.assertEqual(pm.readable_errors(e), [])

    def test_assets_upload_xz_copies(self):
        ams = self.xz_entry()
        rc, err = run("assets", "--files-dir", self.d, "--default-release", "packs-latest", "--verify",
                      "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt"),
                      "--content-names", "--download-base", self.BASE, "--entries-out-dir", self.p("out"), ams)
        self.assertEqual(rc, 0, err)
        with open(self.p("assets.tsv"), encoding="utf-8") as f:
            rows = [line.rstrip("\n").split("\t") for line in f]
        self.assertEqual(len(rows), 5 + 2)  # 5 files, the index's gzip and xz copies
        x = read_json(self.p("out/amsterdam.region.json"))["files"]["search-index-v2"]["xz"]
        self.assertEqual(x["url"], self.BASE + "packs-latest/" + pm.content_name(x["name"], x["sha256"]))
        self.assertIn(["packs-latest", self.p(x["name"]), pm.content_name(x["name"], x["sha256"]), x["sha256"]], rows)
        # --verify leaves out a region whose xz copy differs from its entry.
        self.xz_copy("amsterdam-search-v2.bin", b"something else")
        rc, err = run("assets", "--files-dir", self.d, "--default-release", "packs-latest", "--verify",
                      "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt"), ams)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam-search-v2.bin.xz", err)

    def test_missing_pack_file(self):
        write_pack(self.d, "amsterdam")
        os.remove(self.p("amsterdam-valhalla.tar"))
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--packs-dir", self.d, "--out", self.p("a.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("amsterdam-valhalla.tar", err)

    # --- world catalog: absolute file URLs and catalog fields -----------------

    BASE = "https://github.com/namanwtf/orbit/releases/download/"

    def catalog_entry(self, rid, bbox, release, *extra, gzip_kinds=("routing",)):
        write_pack(self.d, rid)
        args = []
        for kind in gzip_kinds:
            name = {"routing": f"{rid}-valhalla.tar", "search": f"{rid}-search.json"}[kind]
            with open(self.p(name), "rb") as src, gzip.open(self.p(name + ".gz"), "wb") as dst:
                dst.write(src.read())
            args += ["--gzip", kind]
        rc, err = run("entry", "--id", rid, "--name", rid.title(), f"--bbox={bbox}", "--version", "20261128",
                      "--base-url", self.BASE + release, *args, *extra,
                      "--packs-dir", self.d, "--out", self.p(f"{rid}.region.json"))
        self.assertEqual(rc, 0, err)
        return self.p(f"{rid}.region.json")

    def test_urls_and_catalog_fields(self):
        bay = self.catalog_entry("germany-bayern-oberbayern", "10.71,47.38,13.12,49.11", "packs-europe-germany",
                                 "--country", "DE", "--continent", "europe", "--parent", "germany-bayern",
                                 "--path", "Germany|Bayern")
        msb = self.catalog_entry("malaysia-singapore-brunei", "99.6,0.85,119.3,7.4", "packs-asia",
                                 "--continent", "asia", "--countries", "MY SG BN")
        rc, err = run("merge", "--out", self.p("packs.json"), bay, msb)
        self.assertEqual(rc, 0, err)
        b, m = self.load()["regions"]
        self.assertEqual((b["continent"], b["parent"], b["path"]), ("europe", "germany-bayern", ["Germany", "Bayern"]))
        self.assertEqual(b["country"], "DE")
        self.assertNotIn("countries", b)
        self.assertNotIn("country", m)
        self.assertEqual(m["countries"], ["MY", "SG", "BN"])
        self.assertNotIn("parent", m)
        routing = b["files"]["routing"]
        # "name" stays the bare file name (what the app stores); "url" is where it is.
        self.assertEqual(routing["name"], "germany-bayern-oberbayern-valhalla.tar")
        self.assertEqual(routing["url"], self.BASE + "packs-europe-germany/germany-bayern-oberbayern-valhalla.tar")
        self.assertEqual(routing["gzip"]["url"], routing["url"] + ".gz")
        self.assertEqual(m["files"]["map"]["url"], self.BASE + "packs-asia/malaysia-singapore-brunei.pmtiles")
        for f in b["files"].values():
            self.assertTrue(f["url"].endswith("/" + f["name"]))
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

    def test_merge_keeps_regions_and_their_urls_when_others_are_rebuilt(self):
        # The published manifest: a hand-made city without urls (packs-latest)
        # and a catalog region with urls in its continent release.
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE",
                                 "--continent", "africa")
        rc, err = run("merge", "--out", self.p("old.json"), ams, ken)
        self.assertEqual(rc, 0, err)
        old_kenya = self.load("old.json")["regions"][1]
        # This run rebuilt only Amsterdam (Kenya's build failed or was not in the scope).
        ams2 = self.entry("amsterdam", "4.70,52.27,5.10,52.46", version="20261205", country="NL")
        rc, err = run("merge", "--base", self.p("old.json"), "--out", self.p("packs.json"), ams2)
        self.assertEqual(rc, 0, err)
        a, k = self.load()["regions"]
        self.assertEqual(a["version"], "20261205")
        self.assertNotIn("url", a["files"]["map"])
        self.assertEqual(k, old_kenya)  # untouched, urls included

    def test_url_contract_violations(self):
        good = self.load_entry(self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE"))
        cases = {
            "relative url": ("map", "url", "packs-africa/kenya.pmtiles", "absolute http(s) URL"),
            "wrong file": ("map", "url", self.BASE + "packs-africa/other.pmtiles", "must end with /kenya.pmtiles"),
            "not a string": ("search", "url", 7, "absolute http(s) URL"),
            "ftp": ("search", "url", "ftp://example.org/kenya-search.json", "absolute http(s) URL"),
        }
        for label, (kind, key, value, message) in cases.items():
            with self.subTest(label):
                r = json.loads(json.dumps(good))
                r["files"][kind][key] = value
                self.assertIn(message, self.errors_of(r))
        for label, (key, value) in {
            "continent": ("continent", "Europe"), "parent": ("parent", "germany/bayern"),
            "path": ("path", ["Germany", ""]), "countries": ("countries", ["MY", "sg"]),
            "empty countries": ("countries", []),
        }.items():
            with self.subTest(label):
                r = json.loads(json.dumps(good))
                r[key] = value
                self.assertIn(key, self.errors_of(r))
        r = json.loads(json.dumps(good))
        r["files"]["routing"]["gzip"]["url"] = self.BASE + "packs-africa/kenya-valhalla.tar"
        self.assertIn("must end with /kenya-valhalla.tar.gz", self.errors_of(r))

    def test_source_of_the_osm_data(self):
        # Built from the openstreetmap.fr fallback, cut along the region's
        # polygon: recorded as "source"; id, file names and URLs unchanged.
        osmfr = "https://download.openstreetmap.fr/extracts/asia/japan.osm.pbf"
        jp = self.load_entry(self.catalog_entry(
            "japan-chugoku", "130.7,33.7,134.5,35.8", "packs-asia-japan", "--country", "JP",
            "--source-url", osmfr, "--source-clip", "polygon", "--source-fallback"))
        self.assertEqual(jp["source"], {"provider": "openstreetmap.fr", "urls": [osmfr], "clip": "polygon",
                                        "fallback": True})
        self.assertEqual(jp["id"], "japan-chugoku")
        self.assertEqual(jp["files"]["map"]["name"], "japan-chugoku.pmtiles")
        self.assertEqual(jp["files"]["map"]["url"], self.BASE + "packs-asia-japan/japan-chugoku.pmtiles")
        gf = "https://download.geofabrik.de/africa/kenya-latest.osm.pbf"
        ke = self.load_entry(self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE",
                                                "--source-url", gf, "--source-clip", "none"))
        self.assertEqual(ke["source"], {"provider": "geofabrik", "urls": [gf], "clip": "none", "fallback": False})
        # Without --source-url: no "source" (older builds), still valid.
        plain = self.load_entry(self.catalog_entry("malta", "14.1,35.7,14.7,36.1", "packs-europe", "--country", "MT"))
        self.assertNotIn("source", plain)
        for label, (key, value) in {
            "urls": ("urls", []), "url scheme": ("urls", ["ftp://x/y.osm.pbf"]), "clip": ("clip", "circle"),
            "fallback": ("fallback", "yes"), "provider": ("provider", ""),
        }.items():
            with self.subTest(label):
                r = json.loads(json.dumps(jp))
                r["source"][key] = value
                self.assertIn("source." + key, self.errors_of(r))

    def load_entry(self, path):
        with open(path, encoding="utf-8") as f:
            return json.load(f)

    def errors_of(self, region):
        path = self.p("case.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-11-28T00:00:00Z", "regions": [region]}, f)
        rc, err = run("validate", path)
        self.assertNotEqual(rc, 0)
        return err

    def test_assets_groups_files_by_release(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")
        bay = self.catalog_entry("germany-bayern-oberbayern", "10.71,47.38,13.12,49.11", "packs-europe-germany",
                                 gzip_kinds=("routing", "search"))
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa")
        rc, err = run("assets", "--files-dir", self.d, "--default-release", "packs-latest",
                      "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt"), ams, bay, ken)
        self.assertEqual(rc, 0, err)
        with open(self.p("assets.tsv"), encoding="utf-8") as f:
            rows = [line.rstrip("\n").split("\t") for line in f]
        by_release = {}
        for rel, path, asset, digest in rows:
            by_release.setdefault(rel, []).append(os.path.basename(path))
            # Without --content-names: uploaded under the file's own name.
            self.assertEqual(asset, os.path.basename(path))
            self.assertEqual(digest, pm.sha256(path))
        self.assertEqual(sorted(by_release), ["packs-africa", "packs-europe-germany", "packs-latest"])
        self.assertEqual(len(by_release["packs-latest"]), 4)  # no url: next to the manifest
        self.assertEqual(len(by_release["packs-europe-germany"]), 6)  # 4 files + 2 gzip copies
        self.assertIn("kenya-valhalla.tar.gz", by_release["packs-africa"])
        with open(self.p("ok.txt"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), [ams, bay, ken])

    def test_assets_leaves_out_oversized_and_incomplete_regions(self):
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa")
        os.remove(self.p("kenya-valhalla.tar.gz"))
        biggest = max(os.path.getsize(self.p(f"amsterdam{s}")) for s in
                      (".pmtiles", "-search.json", "-features.json", "-valhalla.tar"))
        rc, err = run("assets", "--files-dir", self.d, "--default-release", "packs-latest",
                      "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt"),
                      "--max-bytes", str(biggest - 1), ams, ken)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam: left out", err)
        self.assertIn("2 GiB asset limit", err)
        # It names every way to make a region smaller, not only SPLIT (which
        # needs Geofabrik sub-regions).
        for table in ("SPLIT", "OSMFR_SUBSPLITS", "BORDER_SPLITS", "GROUPINGS"):
            self.assertIn(table, err)
        self.assertIn("kenya: left out", err)
        self.assertIn("kenya-valhalla.tar.gz", err)
        with open(self.p("ok.txt"), encoding="utf-8") as f:
            self.assertEqual(f.read(), "")

    def test_assets_verify_leaves_out_regions_whose_files_differ(self):
        """--verify (the publish job checks each downloaded batch before it uploads and deletes it):
        a region whose file or gzip copy differs from its entry is left out; the others are kept."""
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa")
        bay = self.catalog_entry("germany-bayern-oberbayern", "10.71,47.38,13.12,49.11", "packs-europe-germany")
        args = ["assets", "--files-dir", self.d, "--default-release", "packs-latest",
                "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt")]
        rc, err = run(*args, "--verify", ams, ken, bay)
        self.assertEqual(rc, 0, err)
        # Same size, different bytes: only the sha256 shows it.
        with open(self.p("amsterdam-features.json"), "r+b") as f:
            f.write(b" ")
        # A gzip copy that no longer decompresses to the file.
        with gzip.open(self.p("kenya-valhalla.tar.gz"), "wb") as f:
            f.write(b"not the tar")
        rc, err = run(*args, ams, ken, bay)
        self.assertEqual(rc, 0, err)  # without --verify nothing is read
        rc, err = run(*args, "--verify", ams, ken, bay)
        self.assertEqual(rc, 1)
        self.assertIn("amsterdam: left out", err)
        self.assertIn("amsterdam-features.json: sha256 differs from manifest", err)
        self.assertIn("kenya: left out", err)
        self.assertIn("kenya-valhalla.tar.gz", err)
        self.assertNotIn("germany-bayern-oberbayern: left out", err)
        with open(self.p("ok.txt"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), [bay])
        with open(self.p("assets.tsv"), encoding="utf-8") as f:
            self.assertEqual({line.split("\t")[0] for line in f}, {"packs-europe-germany"})

    def test_content_name(self):
        sha = "3fa2b1c4d5e6f708" + "0" * 48
        self.assertEqual(pm.content_name("amsterdam.pmtiles", sha), "amsterdam-3fa2b1c4d5e6.pmtiles")
        self.assertEqual(pm.content_name("amsterdam-valhalla.tar.gz", sha), "amsterdam-valhalla-3fa2b1c4d5e6.tar.gz")
        self.assertEqual(pm.content_name("delhi-ncr-search.json", sha), "delhi-ncr-search-3fa2b1c4d5e6.json")

    def test_assets_content_names(self):
        """--content-names: every file and copy goes up under a name of its own content, and the
        rewritten entry (in --entries-out-dir) points its urls there; "name" stays what the app stores."""
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")  # no url: packs-latest
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa")
        args = ["assets", "--files-dir", self.d, "--default-release", "packs-latest", "--verify",
                "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt")]
        rc, err = run(*args, "--content-names", ams)
        self.assertEqual(rc, 1)
        self.assertIn("--download-base", err)
        rc, err = run(*args, "--content-names", "--download-base", self.BASE, "--entries-out-dir", self.p("out"),
                      ams, ken)
        self.assertEqual(rc, 0, err)
        with open(self.p("ok.txt"), encoding="utf-8") as f:
            listed = f.read().split()
        self.assertEqual(listed, [self.p("out/amsterdam.region.json"), self.p("out/kenya.region.json")])
        with open(self.p("assets.tsv"), encoding="utf-8") as f:
            rows = [line.rstrip("\n").split("\t") for line in f]
        self.assertEqual(len(rows), 4 + 5)
        urls = {}
        for path in listed:
            r = read_json(path)
            for f in r["files"].values():
                for d in (f, f.get("gzip")):
                    if d:
                        urls[d["name"]] = d["url"]
                        self.assertEqual(d["url"].rsplit("/", 1)[1], pm.content_name(d["name"], d["sha256"]))
        for rel, path, asset, digest in rows:
            name = os.path.basename(path)
            self.assertEqual(digest, pm.sha256(path))
            self.assertEqual(asset, pm.content_name(name, digest))
            self.assertRegex(asset, r"-[0-9a-f]{12}\.")
            self.assertEqual(urls[name], f"{self.BASE}{rel}/{asset}")
        self.assertEqual(read_json(self.p("out/amsterdam.region.json"))["files"]["map"]["name"], "amsterdam.pmtiles")
        self.assertTrue(urls["kenya-valhalla.tar.gz"].startswith(self.BASE + "packs-africa/kenya-valhalla-"))
        # The input entries are left as they were.
        self.assertNotIn("url", read_json(ams)["files"]["map"])
        # The rewritten entries are valid and merge into a valid manifest.
        rc, err = run("merge", "--out", self.p("packs.json"), *listed)
        self.assertEqual(rc, 0, err)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

    def test_url_may_name_the_content_addressed_asset(self):
        ken = self.load_entry(self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa"))
        m = ken["files"]["map"]
        r = json.loads(json.dumps(ken))
        r["files"]["map"]["url"] = self.BASE + "packs-africa/" + pm.content_name(m["name"], m["sha256"])
        self.assertEqual(pm.check_region(r), [])
        # Another file's checksum in the name is not this file.
        r["files"]["map"]["url"] = self.BASE + "packs-africa/" + pm.content_name(m["name"], "ab" * 32)
        self.assertIn("must end with /kenya.pmtiles or /kenya-", self.errors_of(r))
        g = ken["files"]["routing"]["gzip"]
        r = json.loads(json.dumps(ken))
        r["files"]["routing"]["gzip"]["url"] = self.BASE + "packs-africa/" + pm.content_name(g["name"], g["sha256"])
        self.assertEqual(pm.check_region(r), [])

    def test_older_build_does_not_replace_a_newer_published_one(self):
        """publish_run of an older run, or overlapping scopes: the newer entry (version, then built_at) stays."""
        new = self.built_entry("delhi-ncr", "2026-12-06T09:14:00Z", version="20261205")
        rc, err = run("merge", "--out", self.p("base.json"), new)
        self.assertEqual(rc, 0, err)
        published = read_json(self.p("base.json"))["regions"][0]
        nbo = self.built_entry("nairobi", "2026-12-01T06:00:00Z")
        cases = {"older built_at, same data": ("2026-12-01T06:00:00Z", "20261205"),
                 "older data, built later": ("2026-12-07T06:00:00Z", "20261130")}
        for label, (built, version) in cases.items():
            with self.subTest(label):
                old = self.built_entry("delhi-ncr", built, version=version)
                rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"),
                              "--applied-out", self.p("applied.txt"), old, nbo)
                self.assertEqual(rc, 0, err)
                self.assertIn("delhi-ncr: skipped", err)
                self.assertIn("the published entry is newer (version 20261205, built 2026-12-06T09:14:00Z)", err)
                regions = {r["id"]: r for r in self.load()["regions"]}
                self.assertEqual(regions["delhi-ncr"], published)
                with open(self.p("applied.txt"), encoding="utf-8") as f:
                    self.assertEqual(f.read().split(), ["nairobi"])
                # assets --published skips it too (nothing to upload), without an error.
                rc, err = run("assets", "--files-dir", self.d, "--default-release", "packs-latest",
                              "--published", self.p("base.json"), "--out-tsv", self.p("assets.tsv"),
                              "--out-entries", self.p("ok.txt"), old, nbo)
                self.assertEqual(rc, 0, err)
                self.assertIn("delhi-ncr: skipped", err)
                with open(self.p("ok.txt"), encoding="utf-8") as f:
                    self.assertEqual(f.read().split(), [nbo])
        # A newer build (or a rebuild of the same one) goes in.
        for built in ("2026-12-06T09:14:00Z", "2026-12-07T06:00:00Z"):
            again = self.built_entry("delhi-ncr", built, version="20261205")
            rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"),
                          "--applied-out", self.p("applied.txt"), again)
            self.assertEqual(rc, 0, err)
            self.assertNotIn("skipped", err)
            self.assertEqual(self.load()["regions"][0]["built_at"], built)
            with open(self.p("applied.txt"), encoding="utf-8") as f:
                self.assertEqual(f.read().split(), ["delhi-ncr"])
        # A published entry without built_at (older manifests) is replaced by a build of the same data.
        base = read_json(self.p("base.json"))
        del base["regions"][0]["built_at"]
        with open(self.p("base.json"), "w", encoding="utf-8") as f:
            json.dump(base, f)
        again = self.built_entry("delhi-ncr", "2026-12-01T06:00:00Z", version="20261205")
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), again)
        self.assertEqual(rc, 0, err)
        self.assertNotIn("skipped", err)

    def test_published_region_failing_a_newer_check_is_kept(self):
        """A check added after a region was published must not drop it from the manifest: it is
        kept as it is, with a warning, as long as the apps can read it."""
        ams = self.entry("amsterdam", "4.70,52.27,5.10,52.46", country="NL")
        nbo = self.entry("nairobi", "36.66,-1.45,37.10,-1.16")
        good = read_json(ams)
        # Stand-in for a check that did not exist when it was published: a field that fails today's contract.
        old = dict(good, country="nl", source={"provider": "x"})
        self.assertTrue(pm.check_region(old))
        self.assertEqual(pm.readable_errors(old), [])
        with open(self.p("base.json"), "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-11-27T00:00:00Z", "regions": [old]}, f)
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), nbo)
        self.assertEqual(rc, 0, err)
        self.assertIn("keeping published region amsterdam", err)
        self.assertIn("::warning title=amsterdam::", err)
        self.assertEqual({r["id"]: r for r in self.load()["regions"]}["amsterdam"], old)
        # validate fails it (it does fail the contract) unless told that published regions may.
        rc, err = run("validate", self.p("packs.json"))
        self.assertEqual(rc, 1, err)
        rc, err = run("validate", self.p("packs.json"), "--lenient")
        self.assertEqual(rc, 0, err)
        self.assertIn("warning: region amsterdam fails the contract", err)
        # Once rebuilt, the new entry replaces it and the warning goes away.
        rc, err = run("merge", "--base", self.p("packs.json"), "--out", self.p("packs.json"), ams)
        self.assertEqual(rc, 0, err)
        self.assertEqual(run("validate", self.p("packs.json"))[0], 0)
        # Entries of this run are always checked in full; regions the apps cannot read are dropped.
        bad = dict(good, files=dict(good["files"], search=dict(good["files"]["search"], sha256="xyz")))
        self.assertTrue(pm.readable_errors(bad))
        with open(self.p("base.json"), "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-11-27T00:00:00Z", "regions": [bad]}, f)
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), nbo)
        self.assertEqual(rc, 0, err)
        self.assertIn("dropping invalid region", err)
        self.assertEqual([r["id"] for r in self.load()["regions"]], ["nairobi"])
        with open(self.p("bad.region.json"), "w", encoding="utf-8") as f:
            json.dump(old, f)
        rc, err = run("merge", "--out", self.p("packs.json"), self.p("bad.region.json"))
        self.assertEqual(rc, 1, err)

    def test_readable_errors_ignore_new_kinds_and_optional_fields(self):
        r = self.load_entry(self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa"))
        self.assertEqual(pm.readable_errors(r), [])
        self.assertEqual(pm.readable_errors(dict(r, built_at="yesterday", parent="X Y", path=[""])), [])
        newer = json.loads(json.dumps(r))
        newer["files"]["future"] = {"whatever": True}
        self.assertEqual(pm.readable_errors(newer), [])
        for label, change in {
            "id": lambda x: x.update(id="Kenya"),
            "bbox": lambda x: x.update(bbox=[1, 2, 3]),
            "no map": lambda x: x["files"].pop("map"),
            "file of another region": lambda x: x["files"]["map"].update(name="tokyo.pmtiles"),
            "bytes": lambda x: x["files"]["search"].update(bytes=0),
            "gzip sha": lambda x: x["files"]["routing"]["gzip"].update(sha256="0"),
            "relative url": lambda x: x["files"]["map"].update(url="kenya.pmtiles"),
        }.items():
            with self.subTest(label):
                bad = json.loads(json.dumps(r))
                change(bad)
                self.assertTrue(pm.readable_errors(bad))


    # --- transit kept as published (entry --keep-published, "carried_over") -----------

    def published_with_transit(self, rid="delhi-ncr", bbox="76.8,28.3,77.6,28.9", xz=False):
        """A published packs.json whose region `rid` has transit at plain-named urls in packs-latest (as
        Delhi NCR is published), from files in a folder of its own. Returns (manifest path, its region)."""
        pub = self.p("published")
        os.makedirs(pub)
        write_pack(pub, rid, transit=True)
        extra = []
        if xz:
            with open(os.path.join(pub, f"{rid}-transit.bin"), "rb") as src, \
                    open(os.path.join(pub, f"{rid}-transit.bin.xz"), "wb") as dst:
                dst.write(lzma.compress(src.read(), format=lzma.FORMAT_XZ))
            extra = ["--xz", "transit"]
        rc, err = run("entry", "--id", rid, "--name", "Delhi NCR", f"--bbox={bbox}", "--version", "20261207",
                      "--built-at", "2026-12-07T03:02:03Z", "--transit", *extra, "--base-url",
                      self.BASE + "packs-latest", "--packs-dir", pub, "--out", os.path.join(pub, "r.json"))
        self.assertEqual(rc, 0, err)
        region = self.load_entry(os.path.join(pub, "r.json"))
        path = self.p("published.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-12-11T07:51:26Z", "regions": [region]}, f)
        return path, region

    def kept_entry(self, published, rid="delhi-ncr", *extra):
        """A new build of `rid` (no transit file on disk) that keeps the published transit."""
        write_pack(self.d, rid)
        with open(self.p(f"{rid}-search.json"), "a", encoding="utf-8") as f:
            f.write("  ")  # this build's search file differs from the published one
        out = self.p(f"{rid}.region.json")
        rc, err = run("entry", "--id", rid, "--name", "Delhi NCR", "--bbox=76.8,28.3,77.6,28.9", "--version",
                      "20261211", "--built-at", "2026-12-11T10:00:00Z", "--base-url", self.BASE + "packs-latest",
                      "--keep-published", "transit", "--published", published, *extra,
                      "--packs-dir", self.d, "--out", out)
        return rc, err, out

    def test_entry_keeps_the_published_transit_as_it_is(self):
        published, old = self.published_with_transit(xz=True)
        self.assertFalse(os.path.exists(self.p("delhi-ncr-transit.bin")))
        rc, err, out = self.kept_entry(published)
        self.assertEqual(rc, 0, err)
        self.assertIn("transit kept as published: delhi-ncr-transit.bin", err)
        e = self.load_entry(out)
        self.assertEqual(e["carried_over"], ["transit"])
        # Byte for byte the published entry: same file, same (plain-named) url, same xz copy.
        self.assertEqual(e["files"]["transit"], old["files"]["transit"])
        self.assertEqual(e["files"]["transit"]["url"], self.BASE + "packs-latest/delhi-ncr-transit.bin")
        self.assertIn("xz", e["files"]["transit"])
        # The other files are this build's.
        self.assertNotEqual(e["files"]["search"]["sha256"], old["files"]["search"]["sha256"])
        self.assertEqual(e["version"], "20261211")
        # merge drops the build note; the merged manifest is valid and has the published transit.
        rc, err = run("merge", "--base", published, "--out", self.p("packs.json"), out)
        self.assertEqual(rc, 0, err)
        merged = self.load()["regions"][0]
        self.assertNotIn("carried_over", merged)
        self.assertEqual(merged["files"]["transit"], old["files"]["transit"])
        self.assertEqual(merged["files"]["search"], e["files"]["search"])
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # A manifest never lists the note.
        self.assertIn("carried_over is a build note", self.errors_of(e))

    def test_kept_transit_with_xz_copies_of_this_builds_routing_and_features(self):
        # Built now with gzip and xz copies of routing and features; transit kept with its own published copy.
        published, old = self.published_with_transit(xz=True)
        write_pack(self.d, "delhi-ncr")
        copies = []
        for kind, name in (("features", "delhi-ncr-features.json"), ("routing", "delhi-ncr-valhalla.tar")):
            self.gzip_copy(name)
            self.xz_copy(name)
            copies += ["--gzip", kind, "--xz", kind]
        rc, err, out = self.kept_entry(published, "delhi-ncr", *copies)
        self.assertEqual(rc, 0, err)
        e = self.load_entry(out)
        self.assertEqual(e["carried_over"], ["transit"])
        self.assertEqual(e["files"]["transit"], old["files"]["transit"])
        for kind in ("features", "routing"):
            x = e["files"][kind]["xz"]
            self.assertEqual(x["sha256"], pm.sha256(self.p(e["files"][kind]["name"] + ".xz")))
            self.assertEqual(x["url"], self.BASE + "packs-latest/" + x["name"])
        rc, err = run("merge", "--base", published, "--out", self.p("packs.json"), out)
        self.assertEqual(rc, 0, err)
        merged = self.load()["regions"][0]
        self.assertEqual(merged["files"]["transit"], old["files"]["transit"])
        self.assertEqual(merged["files"]["routing"]["xz"], e["files"]["routing"]["xz"])
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

    def test_keep_published_fails_without_a_published_transit(self):
        published, old = self.published_with_transit()
        # The published region has no transit file: nothing to keep.
        no_transit = json.loads(json.dumps(old))
        del no_transit["files"]["transit"]
        with open(published, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-12-11T07:51:26Z", "regions": [no_transit]}, f)
        rc, err, out = self.kept_entry(published)
        self.assertNotEqual(rc, 0)
        self.assertIn("has no transit file for delhi-ncr, so there is none to keep", err)
        self.assertFalse(os.path.exists(out))
        # Not published at all.
        with open(published, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-12-11T07:51:26Z", "regions": []}, f)
        rc, err, out = self.kept_entry(published)
        self.assertNotEqual(rc, 0)
        self.assertIn("there is none to keep", err)
        # No published manifest, or an unreadable one.
        rc, err, out = self.kept_entry(self.p("missing.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("cannot read the published manifest", err)
        write_pack(self.d, "delhi-ncr")
        rc, err = run("entry", "--id", "delhi-ncr", "--name", "Delhi NCR", "--bbox=76.8,28.3,77.6,28.9",
                      "--version", "20261211", "--keep-published", "transit", "--packs-dir", self.d,
                      "--out", self.p("x.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("--keep-published needs --published", err)

    def test_keep_published_is_only_for_transit_and_not_with_a_built_one(self):
        published, _ = self.published_with_transit()
        # Only transit can be kept.
        rc, err, _ = self.kept_entry(published, "delhi-ncr", "--keep-published", "map")
        self.assertNotEqual(rc, 0)
        self.assertIn("invalid choice: 'map'", err)
        # A transit file built now and the published one: one or the other.
        write_pack(self.d, "delhi-ncr", transit=True)
        rc, err, _ = self.kept_entry(published, "delhi-ncr", "--transit")
        self.assertNotEqual(rc, 0)
        self.assertIn("the transit file is also built now", err)
        # The kept file has no local copy to compress.
        os.remove(self.p("delhi-ncr-transit.bin"))
        rc, err, _ = self.kept_entry(published, "delhi-ncr", "--xz", "transit")
        self.assertNotEqual(rc, 0)
        self.assertIn("--xz transit: the region has no transit file", err)

    def test_carried_over_contract(self):
        published, _ = self.published_with_transit()
        rc, err, out = self.kept_entry(published)
        self.assertEqual(rc, 0, err)
        e = self.load_entry(out)
        self.assertEqual(pm.check_region(e), [])
        for bad in ([], ["map"], ["transit", "transit"], "transit", ["terrain"]):
            with self.subTest(bad=bad):
                self.assertTrue(pm.check_region(dict(e, carried_over=bad)))
        no_transit = json.loads(json.dumps(e))
        del no_transit["files"]["transit"]
        self.assertTrue(pm.check_region(no_transit))

    def test_assets_neither_checks_nor_uploads_a_kept_transit(self):
        published, old = self.published_with_transit()
        rc, err, out = self.kept_entry(published)
        self.assertEqual(rc, 0, err)
        args = ["assets", "--files-dir", self.d, "--default-release", "packs-latest", "--verify",
                "--content-names", "--download-base", self.BASE, "--entries-out-dir", self.p("out"),
                "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt")]
        rc, err = run(*args, "--published", published, out)
        self.assertEqual(rc, 0, err)
        self.assertIn("transit kept as published (delhi-ncr-transit.bin", err)
        with open(self.p("assets.tsv"), encoding="utf-8") as f:
            rows = [line.rstrip("\n").split("\t") for line in f]
        # This build's map, search, features and routing go up; the transit file does not.
        self.assertEqual(sorted(os.path.basename(r[1]) for r in rows),
                         ["delhi-ncr-features.json", "delhi-ncr-search.json", "delhi-ncr-valhalla.tar",
                          "delhi-ncr.pmtiles"])
        written = self.load_entry(self.p("out/delhi-ncr.region.json"))
        self.assertNotIn("carried_over", written)
        self.assertEqual(written["files"]["transit"], old["files"]["transit"])  # its url is not rewritten
        self.assertRegex(written["files"]["map"]["url"], r"/packs-latest/delhi-ncr-[0-9a-f]{12}\.pmtiles$")
        # Without a published manifest to compare with (the manifest step checks the release asset).
        rc, err = run(*args, out)
        self.assertEqual(rc, 0, err)

    def test_assets_leaves_out_a_kept_transit_that_is_not_the_published_one(self):
        published, old = self.published_with_transit()
        rc, err, out = self.kept_entry(published)
        self.assertEqual(rc, 0, err)
        args = ["assets", "--files-dir", self.d, "--default-release", "packs-latest", "--verify",
                "--content-names", "--download-base", self.BASE, "--entries-out-dir", self.p("out"),
                "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt")]
        for label, change in {
            "another transit published since": lambda r: r["files"]["transit"].update(sha256="ab" * 32),
            "transit gone from the published entry": lambda r: r["files"].pop("transit"),
        }.items():
            with self.subTest(label):
                now = json.loads(json.dumps(old))
                change(now)
                with open(self.p("now.json"), "w", encoding="utf-8") as f:
                    json.dump({"v": 2, "generated": "2026-12-11T09:00:00Z", "regions": [now]}, f)
                rc, err = run(*args, "--published", self.p("now.json"), out)
                self.assertEqual(rc, 1, err)
                self.assertIn("delhi-ncr: left out, keeps its published files", err)
                self.assertIn("transit is kept as published, but", err)
                with open(self.p("ok.txt"), encoding="utf-8") as f:
                    self.assertEqual(f.read(), "")
        with open(self.p("now.json"), "w", encoding="utf-8") as f:
            f.write("{")
        rc, err = run(*args, "--published", self.p("now.json"), out)
        self.assertEqual(rc, 1, err)
        self.assertIn("could not be read to check it", err)

    # --- map delta kept smaller re-downloads (entry --delta-base, "delta") -----------

    def delta_build(self, rid, old_tiles, new_tiles, *extra, version="20261211"):
        """This build's pack files with a REAL new map (new_tiles) as <rid>.pmtiles and the PREVIOUS
        published map (old_tiles) at its own path, run through entry --delta-base against it. Returns
        (rc, err, entry path, previous-map path)."""
        write_pack(self.d, rid)                               # search/features/routing + a placeholder map
        write_pmtiles(self.p(f"{rid}.pmtiles"), new_tiles)    # the real new map the entry describes
        base = self.p(f"{rid}-prev.pmtiles")
        write_pmtiles(base, old_tiles)
        out = self.p(f"{rid}.region.json")
        rc, err = run("entry", "--id", rid, "--name", rid.title(), "--bbox=76.8,28.3,77.6,28.9",
                      "--version", version, "--delta-base", base, *extra,
                      "--packs-dir", self.d, "--out", out)
        return rc, err, out, base

    def test_entry_adds_a_map_delta_when_it_is_small(self):
        # 28 of 30 tile bodies unchanged between the published map and this build: a tiny delta.
        old = {tile_id(14, 100 + i, 200): body(i) for i in range(30)}
        new = dict(old)
        new[tile_id(14, 100, 200)] = body(9001)
        new[tile_id(14, 101, 200)] = body(9002)
        rc, err, out, base = self.delta_build("delhi-ncr", old, new)
        self.assertEqual(rc, 0, err)
        self.assertIn("map delta", err)
        e = read_json(out)
        d = e["files"]["map"]["delta"]
        self.assertEqual(d["name"], "delhi-ncr.pmtiles.pmd")
        self.assertTrue(os.path.isfile(self.p(d["name"])))
        self.assertEqual(d["bytes"], os.path.getsize(self.p(d["name"])))
        self.assertEqual(d["sha256"], pm.sha256(self.p(d["name"])))
        self.assertEqual(d["base"], pm.sha256(base))
        self.assertLess(d["bytes"], 0.70 * e["files"]["map"]["bytes"])
        # The map's own fields still describe the whole new map, and only the map carries a delta.
        self.assertEqual(e["files"]["map"]["sha256"], pm.sha256(self.p("delhi-ncr.pmtiles")))
        self.assertNotIn("delta", e["files"]["search"])
        # The on-device path: applying the delta to the base rebuilds the new map byte for byte.
        spec = importlib.util.spec_from_file_location("pmtiles_delta", os.path.join(HERE, "pmtiles_delta.py"))
        pmd = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(pmd)
        rebuilt = self.p("rebuilt.pmtiles")
        with open(self.p(d["name"]), "rb") as f:
            pmd.apply(base, f.read(), rebuilt)
        self.assertEqual(open(rebuilt, "rb").read(), open(self.p("delhi-ncr.pmtiles"), "rb").read())
        # It merges and validates with the files on disk.
        self.assertEqual(run("merge", "--out", self.p("packs.json"), out)[0], 0)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # validate --files-dir checks the .pmd's own size and sha256 (not a full apply).
        with open(self.p(d["name"]), "ab") as f:
            f.write(b"x")
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 1)
        self.assertIn("delhi-ncr.pmtiles.pmd", err)

    def test_entry_skips_the_delta_when_it_is_not_worthwhile_or_the_base_is_bad(self):
        # Fully disjoint maps (a schema/style change): the delta would be ~= the whole map, so none.
        old = {tile_id(14, 100 + i, 200): body(i) for i in range(20)}
        new = {tile_id(14, 300 + i, 200): body(5000 + i) for i in range(20)}
        rc, err, out, base = self.delta_build("delhi-ncr", old, new)
        self.assertEqual(rc, 0, err)
        self.assertIn("not worthwhile", err)
        self.assertNotIn("delta", read_json(out)["files"]["map"])
        self.assertFalse(os.path.isfile(self.p("delhi-ncr.pmtiles.pmd")))
        # A --delta-base that does not exist: a note, no delta, exit 0 (never fail the build).
        write_pack(self.d, "nairobi")
        write_pmtiles(self.p("nairobi.pmtiles"), old)
        rc, err = run("entry", "--id", "nairobi", "--name", "Nairobi", "--bbox=36.66,-1.45,37.10,-1.16",
                      "--version", "20261211", "--delta-base", self.p("missing.pmtiles"),
                      "--packs-dir", self.d, "--out", self.p("nairobi.region.json"))
        self.assertEqual(rc, 0, err)
        self.assertIn("does not exist", err)
        self.assertNotIn("delta", read_json(self.p("nairobi.region.json"))["files"]["map"])
        # A base that is not a readable PMTiles archive: diff fails, a note, no delta, exit 0.
        with open(self.p("junk.pmtiles"), "wb") as f:
            f.write(b"not a pmtiles archive")
        write_pack(self.d, "goa")
        write_pmtiles(self.p("goa.pmtiles"), old)
        rc, err = run("entry", "--id", "goa", "--name", "Goa", "--bbox=73.6,14.9,74.3,15.8",
                      "--version", "20261211", "--delta-base", self.p("junk.pmtiles"),
                      "--packs-dir", self.d, "--out", self.p("goa.region.json"))
        self.assertEqual(rc, 0, err)
        self.assertIn("failed", err)
        self.assertNotIn("delta", read_json(self.p("goa.region.json"))["files"]["map"])

    def test_validate_rejects_a_delta_on_a_non_map_kind_and_a_bad_base(self):
        old = {tile_id(14, 100 + i, 200): body(i) for i in range(24)}
        new = dict(old)
        new[tile_id(14, 100, 200)] = body(9001)
        rc, err, out, base = self.delta_build("delhi-ncr", old, new)
        self.assertEqual(rc, 0, err)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), out)[0], 0)
        good = self.load()["regions"][0]
        self.assertEqual(run("validate", self.p("packs.json"))[0], 0)  # the well-formed delta is accepted
        delta = good["files"]["map"]["delta"]
        # A delta on any non-map kind is rejected.
        r = json.loads(json.dumps(good))
        r["files"]["search"]["delta"] = dict(delta, name="delhi-ncr-search.json.pmd")
        self.assertIn("only the map may have a delta", self.errors_of(r))
        # A malformed base is rejected.
        for bad in ("ab", "z" * 64, "AB" * 32, 7, None):
            with self.subTest(bad=bad):
                r = json.loads(json.dumps(good))
                r["files"]["map"]["delta"]["base"] = bad
                self.assertIn("base must be 64 lowercase hex digits", self.errors_of(r))
        # name, bytes and sha256 of the delta blob are checked like a transport copy.
        for key, val, msg in (("name", "delhi-ncr.pmd", "files.map.delta.name must be"),
                              ("bytes", 0, "files.map.delta.bytes"), ("sha256", "zz", "files.map.delta.sha256")):
            with self.subTest(key=key):
                r = json.loads(json.dumps(good))
                r["files"]["map"]["delta"][key] = val
                self.assertIn(msg, self.errors_of(r))

    def test_assets_gives_the_delta_a_content_name_and_url(self):
        old = {tile_id(14, 100 + i, 200): body(i) for i in range(24)}
        new = dict(old)
        new[tile_id(14, 100, 200)] = body(9001)
        rc, err, out, base = self.delta_build("delhi-ncr", old, new)
        self.assertEqual(rc, 0, err)
        os.remove(base)  # the previous map is not part of this build's uploads
        args = ["assets", "--files-dir", self.d, "--default-release", "packs-latest", "--verify",
                "--content-names", "--download-base", self.BASE, "--entries-out-dir", self.p("out"),
                "--out-tsv", self.p("assets.tsv"), "--out-entries", self.p("ok.txt")]
        rc, err = run(*args, out)
        self.assertEqual(rc, 0, err)
        with open(self.p("assets.tsv"), encoding="utf-8") as f:
            rows = [line.rstrip("\n").split("\t") for line in f]
        self.assertEqual(len(rows), 5)  # map, search, features, routing + the map's .pmd
        written = read_json(self.p("out/delhi-ncr.region.json"))
        dl = written["files"]["map"]["delta"]
        asset = pm.content_name(dl["name"], dl["sha256"])
        self.assertRegex(asset, r"^delhi-ncr-[0-9a-f]{12}\.pmtiles\.pmd$")
        self.assertEqual(dl["url"], self.BASE + "packs-latest/" + asset)
        self.assertIn(["packs-latest", self.p(dl["name"]), asset, dl["sha256"]], rows)
        # "name" stays what the app stores; "base" (the previous map's sha) is untouched by the rename.
        self.assertEqual(dl["name"], "delhi-ncr.pmtiles.pmd")
        self.assertEqual(dl["base"], read_json(out)["files"]["map"]["delta"]["base"])
        # The rewritten entry merges and validates.
        self.assertEqual(run("merge", "--out", self.p("packs.json"), self.p("out/delhi-ncr.region.json"))[0], 0)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

    def test_merge_carries_a_map_delta_through_untouched(self):
        old = {tile_id(14, 100 + i, 200): body(i) for i in range(24)}
        new = dict(old)
        new[tile_id(14, 100, 200)] = body(9001)
        rc, err, out, base = self.delta_build("delhi-ncr", old, new)
        self.assertEqual(rc, 0, err)
        delta = read_json(out)["files"]["map"]["delta"]
        self.assertEqual(run("merge", "--out", self.p("base.json"), out)[0], 0)
        self.assertEqual(self.load("base.json")["regions"][0]["files"]["map"]["delta"], delta)
        # A later run rebuilds only another region; the delhi-ncr delta is carried through untouched.
        nbo = self.entry("nairobi", "36.66,-1.45,37.10,-1.16")
        rc, err = run("merge", "--base", self.p("base.json"), "--out", self.p("packs.json"), nbo)
        self.assertEqual(rc, 0, err)
        self.assertNotIn("dropping", err)
        regions = {r["id"]: r for r in self.load()["regions"]}
        self.assertEqual(regions["delhi-ncr"]["files"]["map"]["delta"], delta)

    # --- self-hostable mirrors ("origin" + "mirrors", merge --origin/--mirror) -------

    MIRROR_A = "https://packs.example.org/orbit/"
    MIRROR_B = "https://mirror.example.net/orbit-packs/"

    def run_out(self, *args):
        """Like run(), but returns (returncode, stdout, stderr) — the mirrors subcommand prints to stdout."""
        p = subprocess.run([sys.executable, "-I", SCRIPT, *args], capture_output=True, text=True)
        return p.returncode, p.stdout, p.stderr

    def manifest_errors(self, manifest):
        """The validate errors of a whole hand-crafted manifest dict (asserts it is rejected)."""
        path = self.p("m.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump(manifest, f)
        rc, err = run("validate", path)
        self.assertNotEqual(rc, 0)
        return err

    def test_merge_writes_origin_and_mirrors(self):
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE",
                                 "--continent", "africa")
        bay = self.catalog_entry("germany-bayern-oberbayern", "10.71,47.38,13.12,49.11", "packs-europe-germany",
                                 "--continent", "europe", "--parent", "germany-bayern", "--path", "Germany|Bayern")
        rc, err = run("merge", "--out", self.p("packs.json"), "--origin", self.BASE,
                      "--mirror", f"Example CDN={self.MIRROR_A}", "--mirror", f"Backup={self.MIRROR_B}", ken, bay)
        self.assertEqual(rc, 0, err)
        m = self.load()
        self.assertEqual(m["v"], 2)  # still v2: "origin"/"mirrors" are additive, older apps ignore them
        self.assertEqual(m["origin"], self.BASE)
        self.assertEqual(m["mirrors"], [{"name": "Example CDN", "base_url": self.MIRROR_A},
                                        {"name": "Backup", "base_url": self.MIRROR_B}])
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)
        # Every file url is under origin, and mirror_url rebases it onto a mirror, preserving the path.
        seen = 0
        for r in m["regions"]:
            for u in pm.region_urls(r):
                seen += 1
                self.assertTrue(u.startswith(self.BASE))
                self.assertEqual(pm.mirror_url(u, m["origin"], self.MIRROR_A), self.MIRROR_A + u[len(self.BASE):])
        self.assertGreater(seen, 0)
        # A url that is not under origin cannot be served from a mirror.
        self.assertIsNone(pm.mirror_url("https://other.example/x.pmtiles", self.BASE, self.MIRROR_A))

    def test_manifest_without_origin_or_mirrors_stays_valid(self):
        # A plain merge writes neither field; the manifest is exactly what older apps already read.
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE")
        rc, err = run("merge", "--out", self.p("packs.json"), ken)
        self.assertEqual(rc, 0, err)
        m = self.load()
        self.assertNotIn("origin", m)
        self.assertNotIn("mirrors", m)
        self.assertEqual(run("validate", self.p("packs.json"), "--files-dir", self.d)[0], 0)

    def test_merge_drops_origin_when_a_file_url_is_outside_it(self):
        # An origin the region's urls (under self.BASE) are not beneath: merge warns and writes
        # neither field rather than fail the publish — the manifest works as it did before.
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE")
        rc, err = run("merge", "--out", self.p("packs.json"), "--origin", "https://cdn.example.org/packs/",
                      "--mirror", f"M={self.MIRROR_A}", ken)
        self.assertEqual(rc, 0, err)
        self.assertIn("dropped", err)
        m = self.load()
        self.assertNotIn("origin", m)
        self.assertNotIn("mirrors", m)
        self.assertEqual(run("validate", self.p("packs.json"))[0], 0)

    def test_mirror_without_origin_and_bad_mirror_specs_fail(self):
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE")
        rc, err = run("merge", "--out", self.p("packs.json"), "--mirror", f"M={self.MIRROR_A}", ken)
        self.assertNotEqual(rc, 0)
        self.assertIn("--mirror needs --origin", err)
        for spec, msg in ((f"={self.MIRROR_A}", "NAME=BASE_URL"), ("NoEquals", "NAME=BASE_URL"),
                          ("Bad=ftp://x/", "base URL must be absolute"),
                          ("Bad=https://x.example.org/packs", "ending in '/'")):
            with self.subTest(spec=spec):
                rc, err = run("merge", "--out", self.p("packs.json"), "--origin", self.BASE, "--mirror", spec, ken)
                self.assertNotEqual(rc, 0)
                self.assertIn(msg, err)
        rc, err = run("merge", "--out", self.p("packs.json"), "--origin", self.BASE,
                      "--mirror", f"Dup={self.MIRROR_A}", "--mirror", f"Dup={self.MIRROR_B}", ken)
        self.assertNotEqual(rc, 0)
        self.assertIn("duplicate mirror name", err)

    def test_origin_and_mirror_contract_violations(self):
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE")
        rc, err = run("merge", "--out", self.p("packs.json"), "--origin", self.BASE,
                      "--mirror", f"CDN={self.MIRROR_A}", ken)
        self.assertEqual(rc, 0, err)
        good = self.load()
        self.assertEqual(run("validate", self.p("packs.json"))[0], 0)  # the well-formed manifest is accepted
        cases = [
            ("bad origin scheme", lambda m: m.update(origin="ftp://x/"), "origin must be an absolute"),
            ("origin without slash", lambda m: m.update(origin="https://x.example.org/packs"),
             "origin must be an absolute"),
            ("mirrors not a list", lambda m: m.update(mirrors={"name": "x"}), "mirrors must be a list"),
            ("mirror missing base_url", lambda m: m.update(mirrors=[{"name": "X"}]), "base_url must be an absolute"),
            ("mirror empty name", lambda m: m.update(mirrors=[{"name": "  ", "base_url": self.MIRROR_A}]),
             "name must be a non-empty"),
            ("duplicate mirror names", lambda m: m.update(mirrors=[{"name": "A", "base_url": self.MIRROR_A},
                                                                   {"name": "A", "base_url": self.MIRROR_B}]),
             "unique"),
            ("mirrors without origin", lambda m: (m.pop("origin"),
                                                  m.update(mirrors=[{"name": "A", "base_url": self.MIRROR_A}])),
             'need a valid top-level "origin"'),
            ("file url outside origin",
             lambda m: m["regions"][0]["files"]["map"].update(url="https://other.example/packs-africa/kenya.pmtiles"),
             "not under it"),
        ]
        for label, mutate, msg in cases:
            with self.subTest(label):
                m = json.loads(json.dumps(good))
                mutate(m)
                self.assertIn(msg, self.manifest_errors(m))

    def test_mirrors_subcommand_lists_what_a_mirror_serves(self):
        ken = self.catalog_entry("kenya", "33.9,-4.7,41.9,5.0", "packs-africa", "--country", "KE",
                                 gzip_kinds=("routing",))
        rc, err = run("merge", "--out", self.p("packs.json"), "--origin", self.BASE,
                      "--mirror", f"CDN={self.MIRROR_A}", ken)
        self.assertEqual(rc, 0, err)
        rc, out, err = self.run_out("mirrors", "--manifest", self.p("packs.json"))
        self.assertEqual(rc, 0, err)
        paths = out.split()
        self.assertIn("packs-africa/kenya.pmtiles", paths)
        self.assertIn("packs-africa/kenya-valhalla.tar", paths)
        self.assertIn("packs-africa/kenya-valhalla.tar.gz", paths)  # the routing gzip copy is mirrored too
        m = self.load()
        self.assertEqual(sorted(paths), sorted(u[len(self.BASE):] for r in m["regions"] for u in pm.region_urls(r)))
        self.assertIn("GB", err)   # a storage estimate on stderr
        self.assertIn("CDN", err)  # the configured mirror is listed
        # With --base-url, each line is the full URL on that mirror.
        rc, out, err = self.run_out("mirrors", "--manifest", self.p("packs.json"), "--base-url", self.MIRROR_A)
        self.assertEqual(rc, 0, err)
        self.assertIn(self.MIRROR_A + "packs-africa/kenya.pmtiles", out.split())
        # A manifest with no "origin" cannot be mirrored.
        self.assertEqual(run("merge", "--out", self.p("plain.json"), ken)[0], 0)
        rc, out, err = self.run_out("mirrors", "--manifest", self.p("plain.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("no usable top-level", err)


if __name__ == "__main__":
    unittest.main(verbosity=2)
