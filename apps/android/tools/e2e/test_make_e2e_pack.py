#!/usr/bin/env python3
"""Tests for make_e2e_pack.py: a region published under content-addressed
asset names (the packs workflow) is found and assembled.

    python3 -I apps/android/tools/e2e/test_make_e2e_pack.py
"""
import contextlib
import gzip
import hashlib
import io
import json
import lzma
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import make_e2e_pack  # noqa: E402

BASE = "https://github.com/o/r/releases/download/packs-latest/"


class MakeE2EPackTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def manifest(self, content_names, search_index=False, legacy_index=False):
        files = {}
        rel = os.path.join(self.d, "release")
        os.makedirs(rel, exist_ok=True)
        kinds = [("map", "amsterdam.pmtiles"), ("search", "amsterdam-search.json"),
                 ("features", "amsterdam-features.json"), ("routing", "amsterdam-valhalla.tar")]
        if search_index:
            kinds.append(("search-index-v2", "amsterdam-search-v2.bin"))
        if legacy_index:
            kinds.append(("search-index", "amsterdam-search.bin"))
        for kind, name in kinds:
            data = b"PMTiles\x03" + bytes(10) if kind == "map" else kind.encode()
            digest = hashlib.sha256(data).hexdigest()
            stem, dot, ext = name.partition(".")
            asset = f"{stem}-{digest[:12]}{dot}{ext}" if content_names else name
            with open(os.path.join(rel, asset), "wb") as f:
                f.write(data)
            files[kind] = {"name": name, "bytes": len(data), "sha256": digest, "url": BASE + asset}
        path = os.path.join(rel, "packs.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "regions": [{"id": "amsterdam", "name": "Amsterdam", "bbox": [4.7, 52.2, 5.1, 52.5],
                                            "center": [4.9, 52.35], "version": "20261201", "files": files}]}, f)
        return path, files

    def run_main(self, *argv):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            sys.argv = ["make_e2e_pack.py", *argv]
            rc = make_e2e_pack.main()
        return rc, out.getvalue()

    def test_content_addressed_assets(self):
        for content_names in (True, False):
            with self.subTest(content_names=content_names):
                path, files = self.manifest(content_names)
                rc, out = self.run_main("names", "--manifest", path, "--region", "amsterdam")
                self.assertEqual(rc, 0)
                self.assertEqual(out.split(), [f["url"].rsplit("/", 1)[1] for f in files.values()])
                pack = os.path.join(self.d, f"pack-{content_names}")
                rc, _ = self.run_main("from-manifest", "--manifest", path, "--region", "amsterdam",
                                      "--files-dir", os.path.join(self.d, "release"), "--out", pack)
                self.assertEqual(rc, 0)
                # The test pack stores the files under the names the app uses, with no urls.
                with open(os.path.join(pack, "packs.json"), encoding="utf-8") as f:
                    region = json.load(f)["regions"][0]
                self.assertEqual(region["files"]["map"], {k: files["map"][k] for k in ("name", "bytes", "sha256")})
                self.assertTrue(os.path.isfile(os.path.join(pack, "amsterdam.pmtiles")))
                # Search, features and routing get a gzip copy, as published; the map does not.
                for kind in ("search", "features", "routing"):
                    f = region["files"][kind]
                    copy = f["gzip"]
                    self.assertEqual(copy["name"], f["name"] + ".gz")
                    path = os.path.join(pack, copy["name"])
                    with open(path, "rb") as gz:
                        data = gz.read()
                    self.assertEqual((len(data), hashlib.sha256(data).hexdigest()), (copy["bytes"], copy["sha256"]))
                    self.assertEqual(gzip.decompress(data), kind.encode())
                    self.assertEqual(data[4:8], bytes(4), "no time in the header")
                self.assertNotIn("gzip", region["files"]["map"])

    def test_binary_search_index_when_published(self):
        path, files = self.manifest(True, search_index=True)
        rc, out = self.run_main("names", "--manifest", path, "--region", "amsterdam")
        self.assertEqual(rc, 0)
        self.assertEqual(len(out.split()), 5)
        self.assertIn(files["search-index-v2"]["url"].rsplit("/", 1)[1], out.split())
        pack = os.path.join(self.d, "pack")
        rc, _ = self.run_main("from-manifest", "--manifest", path, "--region", "amsterdam",
                              "--files-dir", os.path.join(self.d, "release"), "--out", pack)
        self.assertEqual(rc, 0)
        with open(os.path.join(pack, "packs.json"), encoding="utf-8") as f:
            region = json.load(f)["regions"][0]
        f = region["files"]["search-index-v2"]
        self.assertEqual(f["name"], "amsterdam-search-v2.bin")
        self.assertEqual(f["gzip"]["name"], "amsterdam-search-v2.bin.gz")
        with open(os.path.join(pack, f["gzip"]["name"]), "rb") as gz:
            self.assertEqual(gzip.decompress(gz.read()), b"search-index-v2")
        # and an xz copy, which the app downloads first; so do features and routing, the search file gets none
        copy = f["xz"]
        self.assertEqual(copy["name"], "amsterdam-search-v2.bin.xz")
        with open(os.path.join(pack, copy["name"]), "rb") as xz:
            data = xz.read()
        self.assertEqual((len(data), hashlib.sha256(data).hexdigest()), (copy["bytes"], copy["sha256"]))
        self.assertEqual(lzma.LZMADecompressor(memlimit=16 << 20).decompress(data), b"search-index-v2")
        self.assertEqual(sorted(k for k, v in region["files"].items() if "xz" in v), ["features", "routing", "search-index-v2"])
        for kind in ("features", "routing"):
            copy = region["files"][kind]["xz"]
            self.assertEqual(copy["name"], region["files"][kind]["name"] + ".xz")
            with open(os.path.join(pack, copy["name"]), "rb") as xz:
                data = xz.read()
            self.assertEqual((len(data), hashlib.sha256(data).hexdigest()), (copy["bytes"], copy["sha256"]))
            self.assertEqual(lzma.LZMADecompressor(memlimit=16 << 20).decompress(data), kind.encode())
        # the search file stays listed, as in the published manifest, for apps that do not read the binary index
        self.assertIn("search", region["files"])
        # a pack published before the binary index, or with only its first layout: the test pack has none
        for legacy in (False, True):
            self.tmp.cleanup()
            self.tmp = tempfile.TemporaryDirectory()
            self.d = self.tmp.name
            path, _ = self.manifest(True, legacy_index=legacy)
            rc, out = self.run_main("names", "--manifest", path, "--region", "amsterdam")
            self.assertEqual(len(out.split()), 4)
            self.assertFalse([n for n in out.split() if n.endswith(".bin")])

    def test_asset_name(self):
        self.assertEqual(make_e2e_pack.asset_name({"name": "a.pmtiles"}), "a.pmtiles")
        self.assertEqual(make_e2e_pack.asset_name({"name": "a.pmtiles", "url": BASE + "a-0123456789ab.pmtiles"}),
                         "a-0123456789ab.pmtiles")
        # A url that does not end in a plain file name: the name.
        self.assertEqual(make_e2e_pack.asset_name({"name": "a.pmtiles", "url": BASE}), "a.pmtiles")
        self.assertEqual(make_e2e_pack.asset_name({"name": "a.pmtiles", "url": BASE + "..x"}), "a.pmtiles")


if __name__ == "__main__":
    unittest.main(verbosity=2)
