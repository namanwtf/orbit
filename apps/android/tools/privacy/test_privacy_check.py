#!/usr/bin/env python3
"""Tests for privacy_check.py on synthetic APKs (no Android SDK needed).

    python3 -I apps/android/tools/privacy/test_privacy_check.py
"""
import os
import stat
import struct
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import privacy_check as pc  # noqa: E402


def uleb(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def make_dex(strings, defined):
    """A DEX file with just enough structure for the reader: strings, type ids
    (every string that is a type descriptor) and class defs."""
    strings = sorted(set(strings) | set(defined))
    descriptors = [s for s in strings if s.startswith("L") and s.endswith(";")]
    header = 0x70
    string_ids_off = header
    type_ids_off = string_ids_off + 4 * len(strings)
    class_defs_off = type_ids_off + 4 * len(descriptors)
    data_off = class_defs_off + 32 * len(defined)
    data = bytearray()
    offsets = []
    for s in strings:
        offsets.append(data_off + len(data))
        raw = s.encode("utf-8")
        data += uleb(len(s)) + raw + b"\0"
    buf = bytearray(header)
    buf[0:8] = b"dex\n035\0"
    struct.pack_into("<4I", buf, 0x38, len(strings), string_ids_off, len(descriptors), type_ids_off)
    struct.pack_into("<2I", buf, 0x60, len(defined), class_defs_off)
    for o in offsets:
        buf += struct.pack("<I", o)
    for d in descriptors:
        buf += struct.pack("<I", strings.index(d))
    for d in defined:
        buf += struct.pack("<I", descriptors.index(d)) + bytes(28)
    buf += data
    return bytes(buf)


class PrivacyCheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name
        self.trackers = pc.load_trackers(os.path.join(pc.HERE, "trackers.txt"))

    def tearDown(self):
        self.tmp.cleanup()

    def script(self, name, body):
        path = os.path.join(self.dir, name)
        with open(path, "w") as f:
            f.write("#!/bin/sh\n" + body)
        os.chmod(path, os.stat(path).st_mode | stat.S_IEXEC)
        return path

    def apk(self, dex, so=b"", size_pad=0, abi="arm64-v8a"):
        path = os.path.join(self.dir, "app.apk")
        with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as z:
            z.writestr("classes.dex", dex)
            z.writestr(f"lib/{abi}/libdemo.so", so)
            if size_pad:
                z.writestr("assets/pad.bin", b"\0" * size_pad)
        return path

    def args(self, perms, classes=(), package="org.example.app"):
        lines = "".join(f"echo \"uses-permission: name='{p}'\"\n" for p in perms)
        aapt2 = self.script("aapt2", f"echo 'package: {package}'\n" + lines)
        listing = "".join(f"echo \"  Class descriptor  : '{c}'\"\n" for c in classes)
        dexdump = self.script("dexdump", listing)

        class A:
            pass

        a = A()
        a.aapt2, a.dexdump, a.strict, a.max_arm64_mb = aapt2, dexdump, False, 40.0
        a.permissions = os.path.join(pc.HERE, "permissions.txt")
        return a

    def test_dex_reader(self):
        dex = make_dex(["Ljava/lang/Object;", "hello"], ["Lorg/example/Main;", "Lorg/example/Main$Inner;"])
        defined, referenced, strings = pc.read_dex(dex)
        self.assertEqual(sorted(defined), ["org.example.Main", "org.example.Main$Inner"])
        self.assertIn("java.lang.Object", referenced)
        self.assertIn("hello", strings)

    def test_clean_apk_passes(self):
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex(["https://tiles.example.org/{z}"], classes))
        errors, warnings, info = pc.check_apk(apk, self.trackers, self.args(["android.permission.INTERNET"], classes))
        self.assertEqual(errors, [])
        self.assertEqual(info["trackers"], [])

    def test_tracker_classes_fail(self):
        classes = ["Lorg/example/Main;", "Lio/sentry/Sentry;", "Lcom/google/firebase/FirebaseApp;"]
        apk = self.apk(make_dex([], classes))
        errors, _, info = pc.check_apk(apk, self.trackers, self.args([], classes))
        self.assertIn("Sentry", info["trackers"])
        self.assertIn("Google Firebase", info["trackers"])
        self.assertTrue(any(e.startswith("Sentry:") for e in errors))

    def test_reference_only_warns(self):
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex(["Lcom/google/android/gms/location/LocationServices;"], classes))
        errors, warnings, _ = pc.check_apk(apk, self.trackers, self.args([], classes))
        self.assertEqual(errors, [])
        self.assertTrue(any("Google Play Services" in w for w in warnings))

    def test_tracker_hosts_fail_in_dex_and_native(self):
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex(["https://o123.ingest.sentry.io/api/1/store/"], classes), so=b"\0https://api.mixpanel.com/track\0")
        errors, _, info = pc.check_apk(apk, self.trackers, self.args([], classes))
        self.assertIn("Sentry", info["trackers"])
        self.assertIn("Mixpanel", info["trackers"])

    def test_host_needs_word_boundary(self):
        text_re, _ = pc.host_regex(self.trackers)
        self.assertIsNone(text_re.search("notsentry.io.example"))
        self.assertIsNone(text_re.search("readjust.com"))
        self.assertIsNotNone(text_re.search("https://app.adjust.com/x"))

    def test_permissions(self):
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex([], classes))
        args = self.args(["android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
                          "android.permission.READ_CONTACTS", "org.example.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"], classes)
        errors, warnings, _ = pc.check_apk(apk, self.trackers, args)
        self.assertEqual(errors, ["permission android.permission.READ_CONTACTS is not in the allowlist (permissions.txt)"])
        self.assertEqual(warnings, [])

    def test_wifi_state_fails(self):
        """ACCESS_WIFI_STATE (merged in from MapLibre Native's library manifest) is
        removed with tools:node="remove": an APK that declares it again must fail."""
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex([], classes))
        args = self.args(["android.permission.INTERNET", "android.permission.ACCESS_WIFI_STATE"], classes)
        errors, warnings, _ = pc.check_apk(apk, self.trackers, args)
        self.assertEqual(errors, ["permission android.permission.ACCESS_WIFI_STATE is not in the allowlist (permissions.txt)"])
        self.assertEqual(warnings, [])

    def test_tolerate_warns_unless_strict(self):
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex([], classes))
        args = self.args(["android.permission.INTERNET", "android.permission.VIBRATE"], classes)
        args.permissions = os.path.join(self.dir, "permissions.txt")
        with open(args.permissions, "w") as f:
            f.write("allow android.permission.INTERNET\ntolerate android.permission.VIBRATE\n")
        errors, warnings, _ = pc.check_apk(apk, self.trackers, args)
        self.assertEqual(errors, [])
        self.assertTrue(any("VIBRATE" in w for w in warnings))
        args.strict = True
        errors, _, _ = pc.check_apk(apk, self.trackers, args)
        self.assertEqual(len(errors), 1)

    def test_install_permission_allowed_in_every_build(self):
        """REQUEST_INSTALL_PACKAGES (the in-app updater) is now allowed in every build,
        the official org.orbitmaps.app and the .beta test build alike (permissions.txt)."""
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex([], classes))
        perm = "android.permission.REQUEST_INSTALL_PACKAGES"
        for package in ("org.orbitmaps.app", "org.orbitmaps.app.beta", "org.orbitmaps.app.debug"):
            errors, warnings, _ = pc.check_apk(apk, self.trackers, self.args([perm], classes, package=package))
            self.assertEqual(errors, [])
            self.assertEqual(warnings, [])

    def test_allow_test_build_restricts_to_beta(self):
        """The allow-test-build mechanism: a permission so marked is allowed in the .beta
        test build and an error in any other APK (debug, a real release, a store build)."""
        classes = ["Lorg/example/Main;"]
        apk = self.apk(make_dex([], classes))
        perm = "android.permission.REQUEST_INSTALL_PACKAGES"
        args = self.args([perm], classes, package="org.orbitmaps.app.beta")
        args.permissions = os.path.join(self.dir, "permissions.txt")
        with open(args.permissions, "w") as f:
            f.write(f"allow-test-build {perm}\n")
        errors, warnings, _ = pc.check_apk(apk, self.trackers, args)
        self.assertEqual(errors, [])
        self.assertEqual(warnings, [])
        for package in ("org.orbitmaps.app", "org.orbitmaps.app.debug", "org.orbitmaps.app.betamax"):
            args = self.args([perm], classes, package=package)
            args.permissions = os.path.join(self.dir, "permissions.txt")
            errors, _, _ = pc.check_apk(apk, self.trackers, args)
            self.assertEqual(errors, [f"permission {perm} is allowed only in test builds (.beta application id), not in {package}"])

    def test_size_limit_arm64_only(self):
        classes = ["Lorg/example/Main;"]
        dex = make_dex([], classes)
        args = self.args([], classes)
        args.max_arm64_mb = 0.5
        errors, _, _ = pc.check_apk(self.apk(dex, size_pad=600_000), self.trackers, args)
        self.assertTrue(any("over the 0.5 MB limit" in e for e in errors))
        errors, _, _ = pc.check_apk(self.apk(dex, size_pad=600_000, abi="x86_64"), self.trackers, args)
        self.assertEqual(errors, [])

    def test_dexdump_disagreement_fails(self):
        apk = self.apk(make_dex([], ["Lorg/example/Main;"]))
        errors, _, _ = pc.check_apk(apk, self.trackers, self.args([], ["Lorg/example/Main;", "Lorg/example/Other;"]))
        self.assertTrue(any("dexdump lists 2 classes" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
