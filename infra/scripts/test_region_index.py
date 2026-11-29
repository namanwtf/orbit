#!/usr/bin/env python3
"""Tests for packs_manifest.py's offline region index (`index` command) and the
bundled region-index.json shipped in the Android app.

    python3 -I infra/scripts/test_region_index.py
"""
import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "packs_manifest.py")
INDEX_ASSET = os.path.normpath(
    os.path.join(HERE, "..", "..", "apps", "android", "app", "src", "main", "assets", "world", "region-index.json"))
_spec = importlib.util.spec_from_file_location("packs_manifest", SCRIPT)
pm = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(pm)


def run(*args):
    p = subprocess.run([sys.executable, "-I", SCRIPT, *args], capture_output=True, text=True)
    return p.returncode, p.stderr


def read_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def read_text(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def region(rid, **extra):
    def f(suffix, **more):
        return {"name": rid + suffix, "bytes": 100, "sha256": "a" * 64, **more}

    r = {
        "id": rid,
        "name": rid.replace("-", " ").title(),
        "bbox": [1.234567, 2.0, 3.0, 4.98765],
        "center": [2.117, 3.49],
        "version": "20261129",
        "files": {
            "map": f(".pmtiles"),
            "search": f("-search.json"),
            "features": f("-features.json"),
            "routing": f("-valhalla.tar"),
        },
    }
    r.update(extra)
    return r


def manifest(*regions):
    return {"v": 2, "generated": "2026-11-29T18:01:55Z", "regions": list(regions)}


class DownloadBytesDefault(unittest.TestCase):
    def test_sums_required_kinds_prefers_gzip_and_skips_transit(self):
        r = region("amsterdam")
        # A gzip copy of routing is what an app downloads for that kind.
        r["files"]["routing"]["gzip"] = {"name": "amsterdam-valhalla.tar.gz", "bytes": 30, "sha256": "b" * 64}
        # The optional transit pack is not part of the default download.
        r["files"]["transit"] = {"name": "amsterdam-transit.bin", "bytes": 500, "sha256": "c" * 64}
        self.assertEqual(pm.download_bytes_default(r), 100 + 100 + 100 + 30)


class IndexEntry(unittest.TestCase):
    def test_carries_tree_fields_under_short_keys_and_rounds(self):
        e = pm.index_entry(region(
            "brazil-nordeste-bahia", country="BR", continent="south-america", parent="brazil",
            path=["Brazil"], superseded_by=[]))
        self.assertEqual(e["id"], "brazil-nordeste-bahia")
        self.assertEqual(e["bbox"], [1.2346, 2.0, 3.0, 4.9877])
        self.assertEqual(e["center"], [2.117, 3.49])
        self.assertEqual(e["dl"], 400)
        self.assertEqual(e["c"], "BR")
        self.assertEqual(e["k"], "south-america")
        self.assertEqual(e["p"], "brazil")
        self.assertEqual(e["path"], ["Brazil"])
        # Empty lists / missing fields are left out to keep it small.
        self.assertNotIn("sup", e)
        self.assertNotIn("cc", e)

    def test_keeps_superseded_and_countries(self):
        e = pm.index_entry(region("netherlands", countries=["NL"], superseded_by=["netherlands-drenthe"]))
        self.assertEqual(e["cc"], ["NL"])
        self.assertEqual(e["sup"], ["netherlands-drenthe"])


class IndexCommand(unittest.TestCase):
    def test_writes_compact_index(self):
        with tempfile.TemporaryDirectory() as d:
            src = os.path.join(d, "packs.json")
            out = os.path.join(d, "region-index.json")
            pm.write_manifest(src, manifest(region("amsterdam", country="NL"),
                                            region("berlin", country="DE", continent="europe")))
            code, err = run("index", "--manifest", src, "--out", out)
            self.assertEqual(code, 0, err)
            idx = read_json(out)
            self.assertEqual(idx["v"], pm.INDEX_VERSION)
            self.assertEqual([r["id"] for r in idx["regions"]], ["amsterdam", "berlin"])
            # No pack-file detail leaks into the index.
            self.assertNotIn("files", idx["regions"][0])
            # One region per line, like the manifest.
            self.assertGreaterEqual(read_text(out).count("\n"), len(idx["regions"]))

    def test_rejects_a_bad_manifest(self):
        with tempfile.TemporaryDirectory() as d:
            src = os.path.join(d, "packs.json")
            out = os.path.join(d, "region-index.json")
            with open(src, "w", encoding="utf-8") as f:
                json.dump({"v": 2, "generated": "nope", "regions": "oops"}, f)
            code, err = run("index", "--manifest", src, "--out", out)
            self.assertNotEqual(code, 0)
            self.assertFalse(os.path.exists(out))


class BundledAsset(unittest.TestCase):
    """The region-index.json actually shipped in the APK stays valid and tiny."""

    def test_asset_is_valid_and_small(self):
        self.assertTrue(os.path.isfile(INDEX_ASSET), f"missing {INDEX_ASSET}")
        self.assertLess(os.path.getsize(INDEX_ASSET), 200_000, "bundled index should stay tiny")
        idx = read_json(INDEX_ASSET)
        self.assertEqual(idx["v"], pm.INDEX_VERSION)
        self.assertGreater(len(idx["regions"]), 100)
        ids = set()
        for r in idx["regions"]:
            for key in ("id", "name", "bbox", "center", "dl"):
                self.assertIn(key, r)
            self.assertEqual(len(r["bbox"]), 4)
            self.assertEqual(len(r["center"]), 2)
            self.assertIsInstance(r["dl"], int)
            self.assertGreater(r["dl"], 0)
            self.assertNotIn(r["id"], ids, "duplicate id in bundled index")
            ids.add(r["id"])


if __name__ == "__main__":
    unittest.main()
