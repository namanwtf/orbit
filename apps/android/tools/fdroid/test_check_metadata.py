#!/usr/bin/env python3
"""Tests for check_metadata.py on a small synthetic fastlane tree, and on the real one.

    python3 -I apps/android/tools/fdroid/test_check_metadata.py
"""
import os
import struct
import sys
import tempfile
import unittest
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import check_metadata as cm  # noqa: E402


def png(w, h):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    raw = b"".join(b"\0" + b"\0" * w for _ in range(h))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 0, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def jpeg(w, h):
    """SOI, an APP0 segment, a DQT segment, then a baseline frame header: enough for the size reader."""
    app0 = b"\xff\xe0" + struct.pack(">H", 16) + b"JFIF\0\x01\x01\0\0\x01\0\x01\0\0"
    dqt = b"\xff\xdb" + struct.pack(">H", 67) + bytes(65)
    sof = b"\xff\xc0" + struct.pack(">HBHHB", 11, 8, h, w, 1) + b"\x01\x11\x00"
    return b"\xff\xd8" + app0 + dqt + sof + b"\xff\xd9"


class CheckMetadataTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = self.tmp.name
        self.en = os.path.join(self.root, "fastlane", "metadata", "android", "en-US")
        self.gradle = os.path.join(self.root, "build.gradle.kts")
        with open(self.gradle, "w") as f:
            f.write("android {\n    defaultConfig {\n        versionCode = 55\n        versionName = \"1.1.44\"\n    }\n}\n")
        self.write("title.txt", "Orbit\n")
        self.write("short_description.txt", "Offline maps.\n")
        self.write("full_description.txt", "Offline maps, search and navigation.\n")
        self.write("changelogs/55.txt", "Fixes.\n")
        self.write("images/icon.png", png(512, 512))
        self.write("images/featureGraphic.jpg", jpeg(1024, 500))
        self.write("images/phoneScreenshots/01_map.jpg", jpeg(360, 800))
        self.write("images/phoneScreenshots/02_nav.png", png(360, 800))

    def tearDown(self):
        self.tmp.cleanup()

    def write(self, rel, content, folder=None):
        path = os.path.join(folder or self.en, rel)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(content if isinstance(content, bytes) else content.encode("utf-8"))
        return path

    def check(self):
        return cm.check(self.root, self.gradle)

    def test_complete_listing_passes(self):
        self.assertEqual(self.check(), ([], []))

    def test_image_sizes_are_read(self):
        self.assertEqual(cm.image_size(self.write("x.png", png(3, 2))), ("png", 3, 2))
        self.assertEqual(cm.image_size(self.write("x.jpg", jpeg(1024, 500))), ("jpeg", 1024, 500))
        with self.assertRaises(ValueError):
            cm.image_size(self.write("x.gif", b"GIF89a"))

    def test_text_limits(self):
        self.write("short_description.txt", "x" * 81)
        self.write("title.txt", "")
        problems, _ = self.check()
        self.assertEqual(sorted(problems), sorted([
            os.path.join(self.en, "short_description.txt") + ": 81 characters, the limit is 80",
            os.path.join(self.en, "title.txt") + ": empty",
        ]))

    def test_current_changelog_is_required_and_limited(self):
        os.remove(os.path.join(self.en, "changelogs", "55.txt"))
        problems, _ = self.check()
        self.assertEqual(problems, [os.path.join(self.en, "changelogs") + ": no 55.txt for versionCode 55 in app/build.gradle.kts"])
        self.write("changelogs/55.txt", "y" * 501)
        self.write("changelogs/11.txt", "z" * 700)
        problems, warnings = self.check()
        self.assertEqual(problems, [os.path.join(self.en, "changelogs", "55.txt") + ": 501 characters, the limit is 500"])
        self.assertEqual(warnings, [os.path.join(self.en, "changelogs", "11.txt") + ": 700 characters, the limit is 500"])

    def test_images(self):
        self.write("images/icon.png", png(256, 256))
        self.write("images/featureGraphic.jpg", jpeg(1280, 640))
        os.remove(os.path.join(self.en, "images", "phoneScreenshots", "02_nav.png"))
        problems, _ = self.check()
        self.assertEqual(sorted(problems), sorted([
            os.path.join(self.en, "images", "icon.png") + ": 256 x 256 pixels, expected 512 x 512",
            os.path.join(self.en, "images", "featureGraphic.jpg") + ": 1280 x 640 pixels, expected 1024 x 500",
            os.path.join(self.en, "images", "phoneScreenshots") + ": 1 screenshots, at least 2 expected",
        ]))
        self.write("images/icon.png", jpeg(512, 512))
        self.write("images/phoneScreenshots/03_tiny.jpg", jpeg(100, 200))
        problems, _ = self.check()
        self.assertIn(os.path.join(self.en, "images", "icon.png") + ": a JPEG file, expected PNG", problems)
        self.assertIn(os.path.join(self.en, "images", "phoneScreenshots", "03_tiny.jpg") + ": 100 x 200 pixels, each side must be 320 to 3840", problems)

    def test_other_locales_fall_back_to_en_us(self):
        de = os.path.join(os.path.dirname(self.en), "de-DE")
        self.write("short_description.txt", "Offline-Karten.\n", folder=de)
        self.assertEqual(self.check(), ([], []))
        self.write("title.txt", "t" * 51, folder=de)
        problems, _ = self.check()
        self.assertEqual(problems, [os.path.join(de, "title.txt") + ": 51 characters, the limit is 50"])

    def test_the_repository_listing_passes(self):
        problems, _ = cm.check(cm.ROOT, os.path.join(cm.ROOT, "apps", "android", "app", "build.gradle.kts"))
        self.assertEqual(problems, [])


if __name__ == "__main__":
    unittest.main()
