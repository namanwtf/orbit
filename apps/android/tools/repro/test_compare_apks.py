#!/usr/bin/env python3
"""Tests for compare_apks.py on small synthetic APKs (no Android SDK needed).

    python3 -I apps/android/tools/repro/test_compare_apks.py
"""
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "privacy"))
import compare_apks as ca  # noqa: E402
from test_privacy_check import make_dex  # noqa: E402

FIXED = (1981, 1, 1, 1, 1, 2)  # AGP's fixed entry timestamp
DEX = make_dex(["hello"], ["Lorg/example/Main;", "Lorg/example/Other;"])


class CompareApksTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def apk(self, name, files, time=FIXED, sub=""):
        """files: [(name, bytes)] or [(name, bytes, compress_type)], written in that order."""
        folder = os.path.join(self.dir, sub)
        os.makedirs(folder, exist_ok=True)
        path = os.path.join(folder, name)
        with zipfile.ZipFile(path, "w") as z:
            for f in files:
                info = zipfile.ZipInfo(f[0], date_time=time)
                info.compress_type = f[2] if len(f) > 2 else zipfile.ZIP_DEFLATED
                z.writestr(info, f[1])
        return path

    def base(self):
        return [("AndroidManifest.xml", b"<manifest/>"), ("classes.dex", DEX),
                ("assets/licenses/dependencies.json", b'{"commit": "1a2b3c4"}'),
                ("lib/arm64-v8a/libdemo.so", b"\x7fELF" + bytes(64), zipfile.ZIP_STORED)]

    def test_identical_builds_match(self):
        a = self.apk("a.apk", self.base())
        b = self.apk("b.apk", self.base())
        self.assertEqual(ca.compare(a, b), [])

    def test_v1_signature_files_are_ignored(self):
        a = self.apk("a.apk", self.base())
        signed = self.base() + [("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\n"),
                                ("META-INF/CERT.SF", b"x"), ("META-INF/CERT.RSA", b"y")]
        b = self.apk("b.apk", signed)
        self.assertEqual(ca.compare(a, b), [])
        self.assertTrue(ca.is_signed(b))
        self.assertFalse(ca.is_signed(a))

    def test_other_meta_inf_files_are_compared(self):
        a = self.apk("a.apk", self.base())
        b = self.apk("b.apk", self.base() + [("META-INF/version-control-info.textproto", b"revision: abc")])
        self.assertEqual(ca.compare(a, b), ["only in the second: META-INF/version-control-info.textproto"])

    def test_v2_signing_block_is_detected(self):
        a = self.apk("a.apk", self.base())
        with open(a, "rb") as f:
            data = f.read()
        with zipfile.ZipFile(a) as z:
            start = z.start_dir
        # A fake signing block before the central directory, with the offset in the
        # end-of-central-directory record moved past it, like apksigner does.
        block = b"\0" * 24 + ca.APK_SIG_BLOCK_MAGIC
        eocd = data.rindex(b"PK\x05\x06")
        tail = bytearray(data[eocd:])
        tail[16:20] = (start + len(block)).to_bytes(4, "little")
        signed = os.path.join(self.dir, "signed.apk")
        with open(signed, "wb") as f:
            f.write(data[:start] + block + data[start:eocd] + bytes(tail))
        self.assertTrue(ca.is_signed(signed))
        self.assertEqual(ca.compare(a, signed), [])

    def test_content_difference_is_reported(self):
        a = self.apk("a.apk", self.base())
        files = self.base()
        files[2] = ("assets/licenses/dependencies.json", b'{"commit": "9f8e7d6"}')
        b = self.apk("b.apk", files)
        diffs = ca.compare(a, b)
        self.assertEqual(len(diffs), 1)
        self.assertTrue(diffs[0].startswith("content differs: assets/licenses/dependencies.json"))

    def test_dex_difference_names_the_classes(self):
        a = self.apk("a.apk", self.base())
        files = self.base()
        files[1] = ("classes.dex", make_dex(["hello"], ["Lorg/example/Main;", "Lorg/example/Third;"]))
        b = self.apk("b.apk", files)
        (d,) = ca.compare(a, b)
        self.assertIn("1 classes only in the first, e.g. org.example.Other", d)
        self.assertIn("1 classes only in the second, e.g. org.example.Third", d)
        files[1] = ("classes.dex", make_dex(["hello", "world"], ["Lorg/example/Main;", "Lorg/example/Other;"]))
        (d,) = ca.compare(a, self.apk("c.apk", files))
        self.assertIn("same 2 classes, different bytes", d)

    def test_timestamps_order_and_compression_are_reported(self):
        a = self.apk("a.apk", self.base())
        b = self.apk("b.apk", self.base(), time=(2026, 12, 9, 10, 0, 0))
        diffs = ca.compare(a, b)
        self.assertEqual(len(diffs), 4)
        self.assertTrue(all(d.startswith("zip metadata differs:") and "time" in d for d in diffs))

        files = self.base()
        files[0], files[1] = files[1], files[0]
        diffs = ca.compare(a, self.apk("c.apk", files))
        self.assertEqual(diffs, ["entry order differs from entry 0: AndroidManifest.xml / classes.dex"])

        files = self.base()
        files[3] = ("lib/arm64-v8a/libdemo.so", files[3][1], zipfile.ZIP_DEFLATED)
        (d,) = ca.compare(a, self.apk("d.apk", files))
        self.assertTrue(d.startswith("zip metadata differs: lib/arm64-v8a/libdemo.so (method 0 / 8"))

    def test_unsigned_files_must_match_outside_the_entries(self):
        a = self.apk("a.apk", self.base())
        b = os.path.join(self.dir, "b.apk")
        with zipfile.ZipFile(a) as za, zipfile.ZipFile(b, "w") as zb:
            for info in za.infolist():
                zb.writestr(info, za.read(info))
            zb.comment = b"built on my laptop"
        self.assertEqual(ca.compare(a, b),
                         ["both unsigned, same entries, but the files differ outside them (central directory or zip comment)"])

    def test_directories_pair_unsigned_with_signed(self):
        for sub in ("one", "two"):
            for abi in ("arm64-v8a", "x86_64"):
                suffix = "-unsigned" if sub == "one" else ""
                self.apk(f"app-{abi}-release{suffix}.apk", self.base(), sub=sub)
        self.apk("app-armeabi-v7a-release-unsigned.apk", self.base(), sub="one")
        pairs, unpaired = ca.pair_apks(os.path.join(self.dir, "one"), os.path.join(self.dir, "two"))
        self.assertEqual([ca.pair_key(a) for a, _ in pairs], ["app-arm64-v8a-release", "app-x86_64-release"])
        self.assertEqual([os.path.basename(p) for p in unpaired], ["app-armeabi-v7a-release-unsigned.apk"])

    def test_command_line_exit_status_and_summary(self):
        script = os.path.join(HERE, "compare_apks.py")
        a = self.apk("app-arm64-v8a-release-unsigned.apk", self.base(), sub="one")
        self.apk("app-arm64-v8a-release-unsigned.apk", self.base(), sub="two")
        summary = os.path.join(self.dir, "summary.md")
        run = subprocess.run([sys.executable, "-I", script, os.path.dirname(a), os.path.join(self.dir, "two"),
                              "--summary", summary], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("app-arm64-v8a-release: ok", run.stdout)
        with open(summary) as f:
            self.assertIn("| app-arm64-v8a-release | 4 | identical | ok |", f.read())

        files = self.base()
        files[0] = ("AndroidManifest.xml", b"<manifest debuggable/>")
        self.apk("app-arm64-v8a-release-unsigned.apk", files, sub="three")
        run = subprocess.run([sys.executable, "-I", script, os.path.dirname(a), os.path.join(self.dir, "three")],
                             capture_output=True, text=True)
        self.assertEqual(run.returncode, 1)
        self.assertIn("content differs: AndroidManifest.xml", run.stdout)

        os.makedirs(os.path.join(self.dir, "empty"))
        run = subprocess.run([sys.executable, "-I", script, os.path.dirname(a), os.path.join(self.dir, "empty")],
                             capture_output=True, text=True)
        self.assertEqual(run.returncode, 1)
        self.assertIn("has no partner in the other build", run.stdout)
        run = subprocess.run([sys.executable, "-I", script, os.path.dirname(a), os.path.join(self.dir, "missing")],
                             capture_output=True, text=True)
        self.assertEqual(run.returncode, 2)


if __name__ == "__main__":
    unittest.main()
