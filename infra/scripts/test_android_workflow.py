#!/usr/bin/env python3
"""Checks of .github/workflows/android.yml's publish step, of release.yml's
update.json step (APK links under the release's tag, and the signer), and of
update_manifest.py, the update.json it writes for the app's in-app updater:
the file is valid, and it is uploaded after the APKs it names (the old one is
removed before the APKs are replaced). The publish step runs as written, with
a stand-in gh on PATH: no network. The workflow checks need PyYAML (skipped
without it); the update_manifest.py checks need only the standard library.

    python3 -I infra/scripts/test_android_workflow.py
"""
import hashlib
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
WORKFLOW = os.path.join(ROOT, ".github", "workflows", "android.yml")
RELEASE_WORKFLOW = os.path.join(ROOT, ".github", "workflows", "release.yml")
ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
URL_BASE = "https://github.com/namanwtf/orbit/releases/download/android-test-latest/"

spec = importlib.util.spec_from_file_location("update_manifest", os.path.join(HERE, "update_manifest.py"))
um = importlib.util.module_from_spec(spec)
spec.loader.exec_module(um)

try:
    import yaml
except ImportError:  # pragma: no cover
    yaml = None

# A stand-in for gh: logs each call; keeps the release's asset names in
# STUB_DIR/assets; on the upload of update.json, saves the file and the asset
# list as it was at that moment.
GH = r"""#!/usr/bin/env bash
printf '%s\n' "$*" >> "$STUB_DIR/calls"
assets="$STUB_DIR/assets"
touch "$assets"
case "$1 $2" in
  "release view")
    if [[ " $* " == *" --json assets "* ]]; then cat "$assets"; fi
    exit 0 ;;
  "release create" | "release edit") exit 0 ;;
  "release delete-asset")
    grep -vx -- "$4" "$assets" > "$assets.new" || true
    mv "$assets.new" "$assets" ;;
  "release upload")
    shift 3
    for f in "$@"; do
      [[ "$f" == --* ]] && continue
      b="$(basename "$f")"
      if [[ "$b" == update.json ]]; then
        cp "$f" "$STUB_DIR/published-update.json"
        cp "$assets" "$STUB_DIR/assets-when-manifest-uploaded"
      fi
      grep -qx -- "$b" "$assets" || echo "$b" >> "$assets"
      cp "$f" "$STUB_DIR/uploaded-$b"
    done ;;
  *) exit 9 ;;
esac
"""

CHANGELOG = """# Changelog

Intro text.

## Unreleased

### In progress
- Building packs, continent by continent.

### Added
- Test builds check for a newer test build once a day and install it from
  inside the app (Settings › Updates); off in Private mode. (2026-11-29)
- **Built-in world map**, so the map is never blank. 14 MB, built from
  [Natural Earth](https://naturalearthdata.com). (2026-11-29)

### Fixed
- `PackStore` resumes downloads. Second sentence here. (2026-11-28)

## 0.0.1

### Added
- Not in the notes.
"""


def sha256(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


def check_manifest(test, doc, dist=None):
    """update.json as the app reads it (UpdateManifest.kt)."""
    test.assertEqual(doc["v"], 1)
    test.assertEqual(doc["channel"], "beta")
    test.assertIsInstance(doc["versionCode"], int)
    test.assertGreaterEqual(doc["versionCode"], 1)
    test.assertRegex(doc["commit"], r"^[0-9a-f]{7}$")
    test.assertRegex(doc["published"], r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")
    test.assertIsInstance(doc["notes"], str)
    test.assertLessEqual(len(doc["notes"]), um.MAX_NOTES)
    test.assertNotIn("\n", doc["notes"])
    test.assertTrue(doc["apks"])
    for abi, a in doc["apks"].items():
        test.assertIn(abi, ABIS)
        test.assertEqual(a["name"], f"orbit-{abi}.apk")
        test.assertTrue(a["url"].startswith("https://"), a["url"])
        test.assertTrue(a["url"].endswith("/" + a["name"]), a["url"])
        test.assertRegex(a["sha256"], r"^[0-9a-f]{64}$")
        test.assertGreater(a["bytes"], 0)
        # Each APK's own versionCode: the base code * 10 + the ABI's digit.
        test.assertEqual(a["versionCode"], doc["versionCode"] * 10 + um.ABI_VERSION_DIGITS[abi])
        if dist:
            path = os.path.join(dist, a["name"])
            test.assertEqual(a["bytes"], os.path.getsize(path))
            test.assertEqual(a["sha256"], sha256(path))


class UpdateManifestScriptTest(unittest.TestCase):
    def test_notes_from_the_unreleased_section(self):
        notes = um.notes(CHANGELOG)
        self.assertEqual(
            notes,
            "Added: Test builds check for a newer test build once a day and install it from inside the app "
            "(Settings › Updates); off in Private mode. Built-in world map, so the map is never blank. "
            "Fixed: PackStore resumes downloads.",
        )
        self.assertNotIn("In progress", notes)
        self.assertNotIn("Not in the notes", notes)

    def test_notes_are_cut_at_a_whole_sentence(self):
        notes = um.notes(CHANGELOG, limit=150)
        self.assertEqual(notes, "Added: Test builds check for a newer test build once a day and install it from inside the app "
                                "(Settings › Updates); off in Private mode.")
        self.assertLessEqual(len(um.notes(CHANGELOG, limit=20)), 20)
        self.assertEqual(um.notes("# Changelog\n\n## 0.1.0\n- x\n"), "")

    def test_testing_lines_are_left_out_of_the_notes(self):
        changelog = CHANGELOG.replace(
            "### Added\n",
            "### Added\n- Testing: the automatic emulator test now checks the map labels. (2026-12-09)\n")
        self.assertIn("Testing:", changelog)
        # The same paragraph as without the internal line, for the beta channel too.
        self.assertEqual(um.notes(changelog), um.notes(CHANGELOG))
        # A section that has only internal lines is left out, label and all.
        only = "# Changelog\n\n## Unreleased\n\n### Added\n- testing: a new check.\n\n### Fixed\n- A fix.\n"
        self.assertEqual(um.notes(only), "Fixed: A fix.")
        # The 1.1.48 case: an internal line right after the first Added line no longer
        # takes the room of the fixes users notice.
        released = ("# Changelog\n\n## Unreleased\n\n### In progress\n- Packs.\n\n## 1.1.48 — 2026-12-09\n\n"
                    "### Added\n- Each phone type gets its own version number. (2026-12-09)\n"
                    "- Testing: the automatic emulator test now checks labels. (2026-12-09)\n\n"
                    "### Fixed\n- Speed cameras in mph show the right limit. (2026-12-09)\n")
        self.assertEqual(um.notes(released), "Added: Each phone type gets its own version number. "
                                             "Fixed: Speed cameras in mph show the right limit.")

    def test_notes_from_a_notes_file(self):
        text = ("- The satellite panel opens again during a trip\n"
                "- Battery: 90/120 Hz screens run at 60 Hz while navigating.\n"
                "\n"
                "- Speed cameras in mph show the right limit!\n"
                "- Electric car: nearest chargers stay listed\n"
                "  when charge is low\n")
        self.assertEqual(
            um.notes_from_file(text),
            "The satellite panel opens again during a trip. Battery: 90/120 Hz screens run at 60 Hz while navigating. "
            "Speed cameras in mph show the right limit! Electric car: nearest chargers stay listed when charge is low.")
        # Cut at a whole bullet.
        self.assertEqual(um.notes_from_file(text, limit=110),
                         "The satellite panel opens again during a trip. Battery: 90/120 Hz screens run at 60 Hz while "
                         "navigating.")
        for limit in (20, 60, 120, 200):
            self.assertLessEqual(len(um.notes_from_file(text, limit=limit)), limit)
        self.assertTrue(um.notes_from_file(text, limit=20).endswith("…"))
        self.assertEqual(um.notes_from_file("Plain text without a bullet"), "Plain text without a bullet.")
        self.assertEqual(um.notes_from_file("\n\n"), "")

    def test_notes_from_the_real_store_notes(self):
        folder = os.path.join(ROOT, "fastlane", "metadata", "android", "en-US", "changelogs")
        for name in sorted(os.listdir(folder)):
            with open(os.path.join(folder, name), encoding="utf-8") as f:
                notes = um.notes_from_file(f.read())
            self.assertTrue(notes, name)
            self.assertLessEqual(len(notes), um.MAX_NOTES, name)
            self.assertNotIn("\n", notes, name)
            self.assertFalse(notes.startswith("- "), name)

    def test_build_takes_the_notes_file_only_when_given(self):
        text = "- Speed cameras in mph show the right limit\n- Safer offline downloads.\n"
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "orbit-arm64-v8a.apk"), "wb") as f:
                f.write(os.urandom(1000))
            args = (d, 457, "0.1.0-1a2b3c4-test-signed", "1a2b3c4", CHANGELOG, URL_BASE, "2026-11-29T10:00:00Z")
            self.assertEqual(um.build(*args)["notes"], um.notes(CHANGELOG))
            doc = um.build(*args, notes_text=text)
            self.assertEqual(doc["notes"], "Speed cameras in mph show the right limit. Safer offline downloads.")
            check_manifest(self, doc, d)

    def test_command_line_notes_file(self):
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "orbit-arm64-v8a.apk"), "wb") as f:
                f.write(os.urandom(1000))
            changelog = os.path.join(d, "CHANGELOG.md")
            with open(changelog, "w", encoding="utf-8") as f:
                f.write(CHANGELOG)
            notes_file = os.path.join(d, "59.txt")
            with open(notes_file, "w", encoding="utf-8") as f:
                f.write("- One fix\n- Another fix.\n")
            out = os.path.join(d, "update.json")
            base = ["--dist", d, "--version-code", "59", "--version-name", "1.1.48", "--commit", "1a2b3c4",
                    "--changelog", changelog, "--url-base", URL_BASE, "--out", out, "--published", "2026-12-09T10:00:00Z"]

            def written(extra):
                self.assertEqual(um.main(base + extra), 0)
                with open(out, encoding="utf-8") as f:
                    return json.load(f)

            # Without --notes-file: the CHANGELOG paragraph, as before.
            without = written([])
            self.assertEqual(without["notes"], um.notes(CHANGELOG))
            with_file = written(["--notes-file", notes_file])
            self.assertEqual(with_file["notes"], "One fix. Another fix.")
            # Everything else is the same.
            self.assertEqual({k: v for k, v in with_file.items() if k != "notes"},
                             {k: v for k, v in without.items() if k != "notes"})
            with open(notes_file, "w", encoding="utf-8") as f:
                f.write("\n")
            with self.assertRaises(SystemExit):
                um.main(base + ["--notes-file", notes_file])
            with self.assertRaises(FileNotFoundError):
                um.main(base + ["--notes-file", os.path.join(d, "missing.txt")])

    def test_notes_of_the_real_changelog(self):
        with open(os.path.join(ROOT, "CHANGELOG.md"), encoding="utf-8") as f:
            notes = um.notes(f.read())
        self.assertTrue(notes)
        self.assertLessEqual(len(notes), um.MAX_NOTES)
        self.assertNotIn("**", notes)

    def test_build_writes_the_package_only_when_given(self):
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "orbit-arm64-v8a.apk"), "wb") as f:
                f.write(os.urandom(1000))
            args = (d, 457, "0.1.0-1a2b3c4-test-signed", "1a2b3c4", CHANGELOG, URL_BASE, "2026-11-29T10:00:00Z")
            self.assertNotIn("package", um.build(*args))
            doc = um.build(*args, package="org.orbitmaps.app.beta")
            self.assertEqual(doc["package"], "org.orbitmaps.app.beta")
            check_manifest(self, doc, d)
            with self.assertRaises(SystemExit):
                um.build(*args, package="not a package")

    def test_build_writes_the_signer_only_when_given(self):
        cert = "0123456789ABCDEF" * 4
        with tempfile.TemporaryDirectory() as d:
            with open(os.path.join(d, "orbit-1.2.0-arm64-v8a.apk"), "wb") as f:
                f.write(os.urandom(1000))
            base = "https://github.com/namanwtf/orbit/releases/download/v1.2.0/"
            args = (d, 40, "1.2.0", "1a2b3c4", CHANGELOG, base, "2026-11-29T10:00:00Z")
            kw = dict(channel="release", name_template="orbit-{version}-{abi}.apk", package="org.orbitmaps.app")
            self.assertNotIn("signer", um.build(*args, **kw))
            doc = um.build(*args, signer=cert, **kw)
            self.assertEqual(doc["signer"], cert.lower())
            self.assertEqual(doc["apks"]["arm64-v8a"]["url"], base + "orbit-1.2.0-arm64-v8a.apk")
            # The colon form apksigner can print, too.
            colons = ":".join(cert[i:i + 2] for i in range(0, 64, 2))
            self.assertEqual(um.build(*args, signer=colons, **kw)["signer"], cert.lower())
            for bad in ("", "abc", "g" * 64):
                with self.assertRaises(SystemExit):
                    um.build(*args, signer=bad, **kw)

    def test_build_lists_each_apk_with_size_and_sha256(self):
        with tempfile.TemporaryDirectory() as d:
            for i, abi in enumerate(("arm64-v8a", "x86_64")):
                with open(os.path.join(d, f"orbit-{abi}.apk"), "wb") as f:
                    f.write(os.urandom(1000 + i))
            doc = um.build(d, 457, "0.1.0-1a2b3c4-test-signed", "1A2B3C4D5E", CHANGELOG, URL_BASE.rstrip("/"),
                           "2026-11-29T10:00:00Z")
            check_manifest(self, doc, d)
            self.assertEqual(set(doc["apks"]), {"arm64-v8a", "x86_64"})  # no armeabi-v7a APK: not listed
            self.assertEqual(doc["apks"]["arm64-v8a"]["url"], URL_BASE + "orbit-arm64-v8a.apk")
            self.assertEqual(doc["commit"], "1a2b3c4")
            with self.assertRaises(SystemExit):
                um.build(d, 0, "x", "1a2b3c4", CHANGELOG, URL_BASE, "2026-11-29T10:00:00Z")
            with self.assertRaises(SystemExit):
                um.build(d, 1, "x", "not-a-sha", CHANGELOG, URL_BASE, "2026-11-29T10:00:00Z")
            with self.assertRaises(SystemExit):
                um.build(d, 1, "x", "1a2b3c4", CHANGELOG, "http://example.org/", "2026-11-29T10:00:00Z")
        with tempfile.TemporaryDirectory() as empty:
            with self.assertRaises(SystemExit):
                um.build(empty, 1, "x", "1a2b3c4", CHANGELOG, URL_BASE, "2026-11-29T10:00:00Z")


class AbiVersionCodeTest(unittest.TestCase):
    """One versionCode per ABI: base * 10 + digit, the same digits everywhere they are written."""

    def test_codes_from_the_base(self):
        self.assertEqual([um.abi_version_code(58, abi) for abi in ("armeabi-v7a", "arm64-v8a", "x86_64")], [581, 582, 583])
        self.assertEqual(um.abi_version_code(um.MAX_BASE_VERSION_CODE, "x86_64"), 2_099_999_993)
        self.assertLessEqual(um.MAX_BASE_VERSION_CODE * 10 + 9, 2_100_000_000)
        for bad in ((0, "arm64-v8a"), (um.MAX_BASE_VERSION_CODE + 1, "arm64-v8a"), (58, "mips")):
            with self.assertRaises(SystemExit):
                um.abi_version_code(*bad)

    def test_upgrades_stay_safe(self):
        # Every release up to 1.1.47 shipped one code for all ABIs, at most 58: every new code is above it.
        last_shared = 58
        for base in range(last_shared, last_shared + 100):
            codes = [um.abi_version_code(base, abi) for abi in um.ABIS]
            self.assertGreater(min(codes), last_shared)
            self.assertEqual(len(set(codes)), len(codes))
            # The next release's lowest code is above this release's highest.
            self.assertGreater(min(um.abi_version_code(base + 1, abi) for abi in um.ABIS), max(codes))
        # A phone that runs 32- and 64-bit ARM prefers the 64-bit APK (the higher code).
        self.assertGreater(um.ABI_VERSION_DIGITS["arm64-v8a"], um.ABI_VERSION_DIGITS["armeabi-v7a"])

    def test_the_build_script_and_the_app_use_the_same_digits(self):
        with open(os.path.join(ROOT, "apps", "android", "app", "build.gradle.kts"), encoding="utf-8") as f:
            gradle = f.read()
        m = re.search(r"val abiVersionDigits = mapOf\(([^)]*)\)", gradle)
        self.assertIsNotNone(m)
        self.assertEqual(dict((a, int(d)) for a, d in re.findall(r'"([^"]+)" to (\d+)', m.group(1))), um.ABI_VERSION_DIGITS)
        self.assertIn("output.versionCode.set(baseCode * 10 + digit)", gradle)
        self.assertIn(f"val maxBaseVersionCode = {um.MAX_BASE_VERSION_CODE:_}", gradle)
        kt = os.path.join(ROOT, "apps", "android", "app", "src", "main", "java", "org", "orbitmaps", "app", "update",
                          "VersionCodes.kt")
        with open(kt, encoding="utf-8") as f:
            m = re.search(r"ABI_DIGITS: Map<String, Int> = linkedMapOf\(([^)]*)\)", f.read())
        self.assertIsNotNone(m)
        self.assertEqual(dict((a, int(d)) for a, d in re.findall(r'"([^"]+)" to (\d+)', m.group(1))), um.ABI_VERSION_DIGITS)

    @unittest.skipIf(yaml is None, "PyYAML is not installed")
    def test_the_workflows_check_the_same_digits(self):
        for path, job in ((WORKFLOW, "release-test"), (RELEASE_WORKFLOW, "release")):
            with open(path, encoding="utf-8") as f:
                wf = yaml.safe_load(f)
            run = next(s for s in wf["jobs"][job]["steps"] if s.get("name") == "Verify and name the signed APKs")["run"]
            found = dict((a, int(d)) for a, d in re.findall(r"^\s*([a-z0-9_-]+)\) digit=(\d)", run, re.M))
            self.assertEqual(found, um.ABI_VERSION_DIGITS, path)


# Stand-ins for apksigner and aapt2 in the Verify steps: aapt2 prints the badging line
# with the versionCode named in STUB_CODES ("<file name>=<code>" lines).
APKSIGNER = """#!/usr/bin/env bash
echo "Signer #1 certificate SHA-256 digest: $(printf '%064d' 7)"
"""
AAPT2 = """#!/usr/bin/env bash
f="$(basename "$3")"
code="$(sed -n "s/^$f=//p" "$STUB_CODES")"
echo "package: name='$STUB_PACKAGE' versionCode='$code' versionName='$STUB_VERSION' platformBuildVersionName='16'"
"""


def run_verify(path, job, codes, package, version):
    """Runs a workflow's "Verify and name the signed APKs" step with stand-in SDK tools."""
    with open(path, encoding="utf-8") as f:
        wf = yaml.safe_load(f)
    step = next(s for s in wf["jobs"][job]["steps"] if s.get("name") == "Verify and name the signed APKs")
    with tempfile.TemporaryDirectory() as d:
        bt = os.path.join(d, "sdk", "build-tools", "36.0.0")
        os.makedirs(bt)
        for name, body in (("apksigner", APKSIGNER), ("aapt2", AAPT2)):
            with open(os.path.join(bt, name), "w", encoding="utf-8") as f:
                f.write(body)
            os.chmod(os.path.join(bt, name), 0o755)
        work = os.path.join(d, "apps", "android")
        apk_dir = os.path.join(work, "app", "build", "outputs", "apk", "release")
        os.makedirs(apk_dir)
        with open(os.path.join(d, "codes"), "w", encoding="utf-8") as f:
            for abi, code in codes.items():
                name = f"app-{abi}-release.apk"
                with open(os.path.join(apk_dir, name), "wb") as apk:
                    apk.write(os.urandom(64))
                f.write(f"{name}={code}\n")
        out = os.path.join(d, "github_output")
        env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "ANDROID_HOME": os.path.join(d, "sdk"),
               "RUNNER_TEMP": d, "GITHUB_OUTPUT": out, "GITHUB_STEP_SUMMARY": os.path.join(d, "summary"),
               "GITHUB_SHA": "1a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d", "ORBIT_COMMIT": "1a2b3c4",
               "STUB_CODES": os.path.join(d, "codes"), "STUB_PACKAGE": package, "STUB_VERSION": version}
        p = subprocess.run(["bash", "-c", step["run"]], cwd=work, env=env, capture_output=True, text=True)
        outputs = {}
        if os.path.exists(out):
            with open(out, encoding="utf-8") as f:
                outputs = dict(line.split("=", 1) for line in f.read().splitlines() if "=" in line)
        return p, outputs


@unittest.skipIf(yaml is None, "PyYAML is not installed")
class VerifyStepTest(unittest.TestCase):
    """The Verify steps accept one versionCode per ABI of one base and hand the base on."""

    cases = ((RELEASE_WORKFLOW, "release", "org.orbitmaps.app", "1.1.48"),
             (WORKFLOW, "release-test", "org.orbitmaps.app.beta", "0.1.0-1a2b3c4-test-signed"))

    def test_per_abi_codes_give_the_base_code(self):
        for path, job, package, version in self.cases:
            p, out = run_verify(path, job, {"arm64-v8a": 592, "armeabi-v7a": 591, "x86_64": 593}, package, version)
            self.assertEqual(p.returncode, 0, p.stdout + p.stderr)
            self.assertEqual(out["version_code"], "59", path)
            self.assertEqual(out["version_name"], version)

    def test_a_shared_or_wrong_code_fails(self):
        for path, job, package, version in self.cases:
            for codes in ({"arm64-v8a": 59, "armeabi-v7a": 59, "x86_64": 59},       # the old shared code
                          {"arm64-v8a": 591, "armeabi-v7a": 592, "x86_64": 593},    # digits swapped
                          {"arm64-v8a": 602, "armeabi-v7a": 591, "x86_64": 593}):   # two bases
                p, out = run_verify(path, job, codes, package, version)
                self.assertNotEqual(p.returncode, 0, f"{path} {codes}")
                self.assertNotIn("version_code", out)


@unittest.skipIf(yaml is None, "PyYAML is not installed")
class AndroidWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(WORKFLOW, encoding="utf-8") as f:
            cls.wf = yaml.safe_load(f)
        cls.jobs = cls.wf["jobs"]

    def step(self, job, name):
        return next(s for s in self.jobs[job]["steps"] if s.get("name") == name)

    def publish(self):
        return self.step("release-test", "Publish to the android-test-latest pre-release")

    def test_triggers_cover_the_script(self):
        on = self.wf.get("on", self.wf.get(True))
        for event in ("push", "pull_request"):
            self.assertIn("infra/scripts/update_manifest.py", on[event]["paths"])
            self.assertIn("infra/scripts/test_android_workflow.py", on[event]["paths"])
        self.assertIn("test_android_workflow.py", self.step("build", "Workflow and update.json tests")["run"])

    def test_publish_writes_update_json_and_uploads_it_last(self):
        pub = self.publish()
        # Only main's pushes publish: they are the only builds that may carry the beta key.
        self.assertEqual(pub["if"], "github.event_name == 'push' && github.ref == 'refs/heads/main'"
                         " && endsWith(steps.apks.outputs.version_name, '-beta')")
        self.assertEqual(pub["env"]["VERSION_NAME"], "${{ steps.apks.outputs.version_name }}")
        self.assertEqual(pub["env"]["VERSION_CODE"], "${{ steps.apks.outputs.version_code }}")
        verify = self.step("release-test", "Verify and name the signed APKs")
        self.assertEqual(verify["id"], "apks")
        self.assertIn('echo "version_name=$version" >> "$GITHUB_OUTPUT"', verify["run"])
        self.assertIn('echo "version_code=$code" >> "$GITHUB_OUTPUT"', verify["run"])
        run = pub["run"]
        self.assertIn("gh-release-ensure.sh", run)
        lines = run.splitlines()

        def first(pattern):
            return next(i for i, line in enumerate(lines) if re.search(pattern, line))

        written = first(r"update_manifest\.py")
        deleted = first(r"gh release delete-asset .* update\.json")
        apks = first(r'gh release upload "\$tag" "\$dist"/orbit-\*\.apk .*--clobber')
        manifest = first(r'gh release upload "\$tag" "\$manifest" --clobber')
        self.assertLess(written, apks)
        self.assertLess(deleted, apks)
        self.assertLess(apks, manifest)
        # Nothing is uploaded after update.json.
        self.assertFalse(any("gh release upload" in line for line in lines[manifest + 1:]))

    def run_publish(self, previous_assets):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(os.path.join(d, "bin"))
            gh = os.path.join(d, "bin", "gh")
            with open(gh, "w", encoding="utf-8") as f:
                f.write(GH)
            os.chmod(gh, 0o755)
            stub = os.path.join(d, "stub")
            os.makedirs(stub)
            with open(os.path.join(stub, "assets"), "w", encoding="utf-8") as f:
                f.write("".join(a + "\n" for a in previous_assets))
            os.makedirs(os.path.join(d, "infra"))
            os.symlink(HERE, os.path.join(d, "infra", "scripts"))
            shutil.copy(os.path.join(ROOT, "CHANGELOG.md"), os.path.join(d, "CHANGELOG.md"))
            work = os.path.join(d, "apps", "android")
            out = os.path.join(work, "app", "build", "outputs", "release-test")
            os.makedirs(out)
            version = "0.1.0-1a2b3c4-test-signed"
            for abi in ABIS:
                with open(os.path.join(out, f"orbit-{version}-{abi}.apk"), "wb") as f:
                    f.write(os.urandom(2048))
            runner = os.path.join(d, "runner")
            os.makedirs(runner)
            env = {"PATH": os.path.join(d, "bin") + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"),
                   "STUB_DIR": stub, "GITHUB_WORKSPACE": d, "RUNNER_TEMP": runner,
                   "GITHUB_SHA": "1a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d", "GITHUB_REPOSITORY": "namanwtf/orbit",
                   "GITHUB_STEP_SUMMARY": os.path.join(d, "summary.md"), "GH_TOKEN": "x",
                   "GH_RELEASE_BACKOFF_SECONDS": "0", "VERSION_NAME": version, "VERSION_CODE": "457"}
            script = re.sub(r"\$\{\{[^}]*\}\}", "457", self.publish()["run"])
            p = subprocess.run(["bash", "-c", script], cwd=work, env=env, capture_output=True, text=True)
            self.assertEqual(p.returncode, 0, p.stdout + p.stderr)
            with open(os.path.join(stub, "calls"), encoding="utf-8") as f:
                calls = f.read().splitlines()
            with open(os.path.join(stub, "published-update.json"), encoding="utf-8") as f:
                doc = json.load(f)
            with open(os.path.join(stub, "assets-when-manifest-uploaded"), encoding="utf-8") as f:
                before_manifest = f.read().split()
            with open(os.path.join(stub, "assets"), encoding="utf-8") as f:
                final = f.read().split()
            # What a phone downloads is what update.json describes.
            for a in doc["apks"].values():
                path = os.path.join(stub, "uploaded-" + a["name"])
                self.assertEqual((a["bytes"], a["sha256"]), (os.path.getsize(path), sha256(path)))
            return calls, doc, before_manifest, final

    def test_publish_step_uploads_a_valid_update_json_after_the_apks(self):
        calls, doc, before_manifest, final = self.run_publish(
            ["orbit-arm64-v8a.apk", "orbit-armeabi-v7a.apk", "orbit-x86_64.apk", "SHA256SUMS.txt", "update.json"])
        check_manifest(self, doc)
        self.assertEqual(doc["versionCode"], 457)
        self.assertEqual(doc["versionName"], "0.1.0-1a2b3c4-test-signed")
        self.assertEqual(doc["commit"], "1a2b3c4")
        self.assertEqual(set(doc["apks"]), set(ABIS))
        self.assertEqual(doc["apks"]["arm64-v8a"]["url"], URL_BASE + "orbit-arm64-v8a.apk")
        # Notes come from the real CHANGELOG "Unreleased" section, whose first
        # line changes with every push: check the shape, not the wording. The
        # paragraph leads with whichever Keep-a-Changelog category comes first
        # (Added, Changed, Fixed, …), so accept any of them rather than one.
        self.assertRegex(doc["notes"], r"^(Added|Changed|Fixed|Removed|Deprecated|Security): ")
        self.assertLessEqual(len(doc["notes"]), 600)
        # Every APK update.json names was there when it went up; the old update.json was not.
        for a in doc["apks"].values():
            self.assertIn(a["name"], before_manifest)
        self.assertNotIn("update.json", before_manifest)
        self.assertIn("update.json", final)
        # Order of the calls: the old manifest removed, the APKs uploaded, then the manifest, last.
        uploads = [i for i, c in enumerate(calls) if c.startswith("release upload")]
        delete = calls.index("release delete-asset android-test-latest update.json --yes")
        self.assertEqual(len(uploads), 2)
        self.assertLess(delete, uploads[0])
        self.assertIn("orbit-arm64-v8a.apk", calls[uploads[0]])
        self.assertIn("--clobber", calls[uploads[0]])
        self.assertNotIn("update.json", calls[uploads[0]])
        self.assertTrue(calls[uploads[1]].endswith("update.json --clobber"), calls[uploads[1]])
        self.assertEqual(uploads[1], max(i for i, c in enumerate(calls) if c.startswith("release ")))

    def test_first_publish_has_no_old_manifest_to_remove(self):
        calls, doc, before_manifest, final = self.run_publish([])
        self.assertFalse(any(c.startswith("release delete-asset") for c in calls))
        check_manifest(self, doc)
        self.assertEqual(sorted(final), sorted(["orbit-arm64-v8a.apk", "orbit-armeabi-v7a.apk", "orbit-x86_64.apk",
                                                "SHA256SUMS.txt", "update.json"]))

    def test_shell_steps_parse(self):
        for job, spec_ in self.jobs.items():
            for s in spec_["steps"]:
                if "run" not in s:
                    continue
                with tempfile.NamedTemporaryFile("w", suffix=".sh", delete=False) as f:
                    f.write(re.sub(r"\$\{\{[^}]*\}\}", "X", s["run"]))
                try:
                    p = subprocess.run(["bash", "-n", f.name], capture_output=True, text=True)
                finally:
                    os.unlink(f.name)
                self.assertEqual(p.returncode, 0, f"{job} / {s.get('name')}: {p.stderr}")

    def test_release_key_only_for_code_on_main(self):
        """The ORBIT_RELEASE_* secrets reach the release-test build only for a push to main or a
        manual run from main: never another branch, a pull request (a fork's too) or another ref."""
        sign = self.step("release-test", "Signed release APKs (release key on main, else the public test key)")
        secrets = {"KEYSTORE_B64": "ORBIT_RELEASE_KEYSTORE", "KEYSTORE_PASSWORD": "ORBIT_RELEASE_KEYSTORE_PASSWORD",
                   "KEY_ALIAS": "ORBIT_RELEASE_KEY_ALIAS", "KEY_PASSWORD": "ORBIT_RELEASE_KEY_PASSWORD"}
        cases = [("push", "refs/heads/main", True), ("workflow_dispatch", "refs/heads/main", True),
                 ("push", "refs/heads/feature", False), ("push", "refs/heads/milestone-1", False),
                 ("push", "refs/tags/v1.0.0", False), ("workflow_dispatch", "refs/heads/feature", False),
                 ("pull_request", "refs/pull/7/merge", False), ("pull_request", "refs/heads/main", False),
                 ("schedule", "refs/heads/main", False)]
        for var, secret in secrets.items():
            expr = sign["env"][var]
            m = re.fullmatch(r"\$\{\{ (.*) \}\}", expr)
            self.assertIsNotNone(m, expr)
            # GitHub's && and || return an operand, and && binds tighter: Python's and/or do the same.
            py = m.group(1).replace("&&", " and ").replace("||", " or ")
            self.assertEqual(re.findall(r"secrets\.(\w+)", py), [secret])
            py = py.replace(f"secrets.{secret}", "'KEY'")
            self.assertNotRegex(py, r"secrets|vars|inputs")
            for event, ref, gets in cases:
                value = eval(py.replace("github.event_name", repr(event)).replace("github.ref", repr(ref)),
                             {"__builtins__": {}})
                self.assertEqual(value, "KEY" if gets else "", f"{var} on {event} {ref}")
        # No other step or job of the workflow names a secret.
        with open(WORKFLOW, encoding="utf-8") as f:
            text = f.read()
        self.assertEqual(text.count("secrets."), len(secrets))
        self.assertIn("ORBIT_CHANNEL=test-signed", sign["run"])

    def test_gradle_wrapper_is_validated_before_every_build(self):
        for job in ("build", "reproducible", "release-test"):
            uses = [s.get("uses", "").split("@")[0] for s in self.jobs[job]["steps"]]
            self.assertLess(uses.index("gradle/actions/wrapper-validation"),
                            uses.index("gradle/actions/setup-gradle"), job)

    def uploaded_release_apks(self):
        return next(s for s in self.jobs["build"]["steps"]
                    if s.get("uses", "").startswith("actions/upload-artifact@")
                    and s["with"]["name"] == "orbit-release-unsigned-apk")

    def test_release_apks_are_scanned_for_trackers(self):
        upload = self.uploaded_release_apks()
        self.assertEqual(upload["with"]["path"], "apps/android/app/build/outputs/apk/release/*.apk")
        self.assertEqual(upload["with"]["if-no-files-found"], "error")
        job = self.jobs["trackers"]
        self.assertEqual(job["needs"], "build")
        download = next(s for s in job["steps"] if s.get("uses", "").startswith("actions/download-artifact@"))
        self.assertEqual(download["with"]["name"], "orbit-release-unsigned-apk")
        run = self.step("trackers", "Tracker, permission and size check (release APKs)")["run"]
        self.assertIn('apks=("$RUNNER_TEMP"/release/*.apk)', run)
        self.assertIn("tools/privacy/privacy_check.py", run)
        self.assertNotIn("--max-arm64-mb", run)  # the release budget (the script's default)

    def test_every_privacy_check_reads_classes_with_dexdump_too(self):
        runs = [(job, s) for job, spec_ in self.jobs.items() for s in spec_["steps"]
                if "privacy_check.py " in s.get("run", "")]
        self.assertGreaterEqual(len(runs), 3)
        for job, s in runs:
            for line in s["run"].split("python3 -I tools/privacy/privacy_check.py")[1:]:
                self.assertIn("--require-dexdump", line.split("\n\n")[0], f"{job} / {s.get('name')}")
        with open(RELEASE_WORKFLOW, encoding="utf-8") as f:
            release = yaml.safe_load(f)
        steps = [s for s in release["jobs"]["release"]["steps"] if "privacy_check.py " in s.get("run", "")]
        self.assertEqual(len(steps), 1)
        self.assertIn("--require-dexdump", steps[0]["run"])

    def test_tool_tests_run_in_the_build_job(self):
        run = self.step("build", "Privacy, reproducibility and store listing tool tests")["run"]
        for script in ("tools/privacy/test_privacy_check.py", "tools/repro/test_compare_apks.py",
                       "tools/fdroid/test_check_metadata.py", "tools/fdroid/check_metadata.py"):
            self.assertIn(f"python3 -I {script}", run)
        on = self.wf.get("on", self.wf.get(True))
        for event in ("push", "pull_request"):
            self.assertIn("fastlane/**", on[event]["paths"])

    def test_reproducible_job_builds_the_release_apks_again_the_same_way(self):
        job = self.jobs["reproducible"]
        self.assertEqual(job["needs"], "build")
        checkout = job["steps"][0]
        self.assertTrue(checkout["uses"].startswith("actions/checkout@"))
        path = checkout["with"]["path"]
        self.assertNotIn(path, ("", ".", "orbit"))  # another directory than the build job's checkout
        self.assertEqual(job["defaults"]["run"]["working-directory"], f"{path}/apps/android")
        first = self.step("build", "Debug APKs (one per ABI) and minified release APKs")["run"]
        again = self.step("reproducible", "Release APKs, built again")["run"]

        def props(cmd):
            return sorted(re.findall(r"-P\S+", cmd))

        self.assertEqual(props(first), props(again))
        self.assertIn("assembleRelease", again)
        self.assertIn("--no-build-cache", again)
        self.assertNotIn("ORBIT_CHANNEL", again)
        # The two jobs get the same version code and commit from the workflow env, and
        # neither job sets its own.
        self.assertIn("ORBIT_VERSION_CODE", self.wf["env"])
        self.assertIn("ORBIT_COMMIT", self.wf["env"])
        for name in ("build", "reproducible"):
            self.assertNotIn("env", self.jobs[name])
        download = next(s for s in job["steps"] if s.get("uses", "").startswith("actions/download-artifact@"))
        self.assertEqual(download["with"], {"name": "orbit-release-unsigned-apk", "path": "${{ runner.temp }}/first"})
        compare = self.step("reproducible", "Compare with the build job's APKs")["run"]
        self.assertIn('tools/repro/compare_apks.py "$RUNNER_TEMP/first" app/build/outputs/apk/release', compare)
        steps = [s.get("name") or s.get("uses") for s in job["steps"]]
        self.assertLess(steps.index("Release APKs, built again"), steps.index("Compare with the build job's APKs"))


@unittest.skipIf(yaml is None, "PyYAML is not installed")
class ReleaseWorkflowTest(unittest.TestCase):
    """The official release's update.json: APK links under the release's own tag, and the signer."""

    @classmethod
    def setUpClass(cls):
        with open(RELEASE_WORKFLOW, encoding="utf-8") as f:
            cls.wf = yaml.safe_load(f)
        cls.steps = cls.wf["jobs"]["release"]["steps"]

    def step(self, name):
        return next(s for s in self.steps if s.get("name") == name)

    def test_runs_in_the_release_environment(self):
        self.assertEqual(self.wf["jobs"]["release"]["environment"], "release")

    def run_step(self, name, env, gh=None):
        with tempfile.TemporaryDirectory() as d:
            path = os.environ.get("PATH", "/usr/bin:/bin")
            if gh is not None:
                with open(os.path.join(d, "gh"), "w", encoding="utf-8") as f:
                    f.write(gh)
                os.chmod(os.path.join(d, "gh"), 0o755)
                path = d + os.pathsep + path
            script = re.sub(r"\$\{\{[^}]*\}\}", "X", self.step(name)["run"])
            p = subprocess.run(["bash", "-e", "-c", script], cwd=d, env={"PATH": path, **env},
                               capture_output=True, text=True)
            return p.returncode, p.stdout + p.stderr

    def test_only_main_is_released(self):
        names = [s.get("name") or s.get("uses") for s in self.steps]
        self.assertEqual(names[0], "Require the main branch")
        self.assertEqual(self.step("Require the main branch")["env"]["REF"], "${{ github.ref }}")
        self.assertEqual(self.run_step("Require the main branch", {"REF": "refs/heads/main"})[0], 0)
        for ref in ("refs/heads/feature", "refs/heads/main2", "refs/tags/v1.0.0", "refs/pull/3/merge", ""):
            rc, log = self.run_step("Require the main branch", {"REF": ref})
            self.assertEqual(rc, 1, ref)
            self.assertIn("::error::official releases are built only from main", log)

    def test_only_a_commit_on_main_is_published(self):
        names = [s.get("name") or s.get("uses") for s in self.steps]
        guard = names.index("Require a commit on main")
        self.assertEqual(guard + 1, names.index("Publish the GitHub Release"))
        # Nothing before the guard publishes or uploads.
        for s in self.steps[:guard]:
            self.assertNotIn("gh release", s.get("run", ""))
        # A stand-in gh: answers the compare call only (base: the commit, head: main).
        gh = '#!/bin/sh\n[ "$2" = "repos/o/r/compare/$GITHUB_SHA...main" ] && echo "$STATUS"\n'
        for status, ok in (("identical", True), ("ahead", True), ("behind", False), ("diverged", False), ("", False)):
            rc, log = self.run_step("Require a commit on main",
                                    {"STATUS": status, "GH_REPO": "o/r", "GITHUB_SHA": "1a2b3c4d" * 5}, gh=gh)
            self.assertEqual(rc == 0, ok, f"{status}: {log}")
            if not ok:
                self.assertIn("is not on main", log)

    def test_gradle_wrapper_is_validated_before_the_build(self):
        uses = [s.get("uses", "").split("@")[0] for s in self.steps]
        self.assertLess(uses.index("gradle/actions/wrapper-validation"), uses.index("gradle/actions/setup-gradle"))

    def test_update_json_links_each_apk_by_its_release_tag(self):
        run = self.step("Publish the GitHub Release")["run"]
        self.assertIn('tag="v$VERSION_NAME"', run)
        self.assertIn('--url-base "https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/"', run)
        # "latest" moves to the next release, whose files have other names: never in an APK link.
        url_lines = [line for line in run.splitlines() if "--url-base" in line]
        self.assertEqual(len(url_lines), 1)
        self.assertNotIn("releases/latest/download", url_lines[0])

    def test_update_json_notes_are_the_store_notes(self):
        """The updater shows the curated store notes of this versionCode, the same file the
        release's own notes come from, which the step requires before it publishes."""
        lines = self.step("Publish the GitHub Release")["run"].splitlines()
        defined = next(i for i, line in enumerate(lines) if line.strip().startswith("notes_file="))
        self.assertEqual(
            lines[defined].strip(),
            'notes_file="$GITHUB_WORKSPACE/fastlane/metadata/android/en-US/changelogs/$VERSION_CODE.txt"')
        self.assertIn('if [ ! -f "$notes_file" ]; then', lines[defined + 1])
        start = next(i for i, line in enumerate(lines) if "update_manifest.py" in line and "python3" in line)
        end = start
        while lines[end].rstrip().endswith("\\"):
            end += 1
        command = lines[start:end + 1]
        self.assertLess(defined, start)
        self.assertTrue(any(line.strip().startswith('--notes-file "$notes_file"') for line in command), command)
        self.assertTrue(any("--channel release" in line for line in command), command)

    def test_update_json_names_the_signer_from_the_verify_step(self):
        verify = self.step("Verify and name the signed APKs")
        self.assertEqual(verify["id"], "apks")
        self.assertIn('echo "cert=$cert" >> "$GITHUB_OUTPUT"', verify["run"])
        pub = self.step("Publish the GitHub Release")
        self.assertEqual(pub["env"]["SIGNER"], "${{ steps.apks.outputs.cert }}")
        self.assertIn('--signer "$SIGNER"', pub["run"])

    def test_update_json_is_uploaded_after_the_apks(self):
        lines = self.step("Publish the GitHub Release")["run"].splitlines()
        apks = next(i for i, line in enumerate(lines) if re.search(r'gh release upload "\$tag" "\$DIST"/\*\.apk', line))
        manifest = next(i for i, line in enumerate(lines) if re.search(r'gh release upload "\$tag" "\$DIST/update\.json"', line))
        self.assertLess(apks, manifest)

    def test_shell_steps_parse(self):
        for s in self.steps:
            if "run" not in s:
                continue
            with tempfile.NamedTemporaryFile("w", suffix=".sh", delete=False) as f:
                f.write(re.sub(r"\$\{\{[^}]*\}\}", "X", s["run"]))
            try:
                p = subprocess.run(["bash", "-n", f.name], capture_output=True, text=True)
            finally:
                os.unlink(f.name)
            self.assertEqual(p.returncode, 0, f"{s.get('name')}: {p.stderr}")


class SupplyChainTest(unittest.TestCase):
    """Every action pinned to a commit, every Gradle distribution checked by its SHA-256."""

    def test_every_action_is_pinned_to_a_commit(self):
        workflows = os.path.join(ROOT, ".github", "workflows")
        seen = 0
        for name in sorted(os.listdir(workflows)):
            with open(os.path.join(workflows, name), encoding="utf-8") as f:
                for n, line in enumerate(f, 1):
                    m = re.match(r"^\s*(?:-\s+)?uses:\s*(\S+)(.*)$", line)
                    if not m:
                        continue
                    seen += 1
                    ref, rest = m.groups()
                    if ref.startswith("./"):
                        continue
                    # owner/repo[/path]@<40 hex> # vX.Y.Z (the tag it was, for review and updates)
                    self.assertRegex(ref, r"^[\w.-]+/[\w.-]+(/[\w./-]+)?@[0-9a-f]{40}$", f"{name}:{n}")
                    self.assertRegex(rest, r"^ # v\d+(\.\d+)*$", f"{name}:{n}")
        self.assertGreater(seen, 0)

    def test_every_gradle_wrapper_checks_its_distribution(self):
        for root in ("apps/android", "packages/search-core", "packages/guidance-core", "packages/transit-core"):
            path = os.path.join(ROOT, root, "gradle", "wrapper", "gradle-wrapper.properties")
            with open(path, encoding="utf-8") as f:
                props = dict(line.strip().split("=", 1) for line in f if "=" in line and not line.startswith("#"))
            self.assertRegex(props.get("distributionSha256Sum", ""), r"^[0-9a-f]{64}$", root)
            self.assertRegex(props["distributionUrl"],
                             r"^https\\://services\.gradle\.org/distributions/gradle-[\d.]+-bin\.zip$", root)


if __name__ == "__main__":
    unittest.main(verbosity=2)
