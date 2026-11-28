#!/usr/bin/env python3
"""Tests for packs_manifest.py (standard library only, no data needed).

    python3 -I infra/scripts/test_packs_manifest.py
"""
import hashlib
import io
import json
import os
import struct
import subprocess
import sys
import tarfile
import tempfile
import unittest
import zlib

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "packs_manifest.py")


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


def ortp(region, magic=b"ORTP"):
    """A minimal Orbit transit pack (ORTP v1): META names the region, other sections empty."""
    meta = [("format", "orbit-transit"), ("region", region), ("attribution", "Fixture Transit")]
    payload = _varint(len(meta)) + b"".join(_varint(len(x.encode())) + x.encode() for kv in meta for x in kv)
    sections = [(b"META", zlib.compress(payload), payload, 1)]
    sections += [(tag, b"", b"", 0) for tag in (b"STRS", b"CAL ", b"STOP", b"AGCY", b"ROUT", b"PATT", b"XFER")]
    head = struct.pack("<4sHHI", magic, 1, 1, len(sections))
    offset = len(head) + 24 * len(sections)
    entries, blobs = b"", b""
    for tag, stored, raw, codec in sections:
        entries += struct.pack("<4sIIIIB3x", tag, offset, len(stored), len(raw), zlib.crc32(raw), codec)
        blobs += stored
        offset += len(stored)
    return head + entries + blobs


def write_pack(d, rid, *, search_v=1, transit=False):
    """Smallest files that pass the format checks for region `rid`."""
    with open(os.path.join(d, f"{rid}.pmtiles"), "wb") as f:
        f.write(b"PMTiles\x03" + bytes(119))
    items = [["Centraal", "station", 4.9, 52.37, 90]]
    if search_v == 2:
        items = [["東京駅", "station", 139.76, 35.68, 90, "Tokyo Station"]]
    with open(os.path.join(d, f"{rid}-search.json"), "w", encoding="utf-8") as f:
        json.dump({"v": search_v, "region": rid, "attribution": "© OpenStreetMap contributors (ODbL)",
                   "items": items}, f, ensure_ascii=False)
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

    def test_transit_flag_needs_the_file(self):
        write_pack(self.d, "amsterdam")
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--transit", "--packs-dir", self.d, "--out", self.p("a.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("amsterdam-transit.bin", err)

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

    def test_search_v2_with_transliteration(self):
        tok = self.entry("tokyo", "139.56,35.53,139.92,35.82", search_v=2)
        self.assertEqual(run("merge", "--out", self.p("packs.json"), tok)[0], 0)
        rc, err = run("validate", self.p("packs.json"), "--files-dir", self.d)
        self.assertEqual(rc, 0, err)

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

    def test_missing_pack_file(self):
        write_pack(self.d, "amsterdam")
        os.remove(self.p("amsterdam-valhalla.tar"))
        rc, err = run("entry", "--id", "amsterdam", "--name", "Amsterdam", "--bbox=4.7,52.27,5.1,52.46",
                      "--version", "20261127", "--packs-dir", self.d, "--out", self.p("a.json"))
        self.assertNotEqual(rc, 0)
        self.assertIn("amsterdam-valhalla.tar", err)


if __name__ == "__main__":
    unittest.main(verbosity=2)
