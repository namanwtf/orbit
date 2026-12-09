#!/usr/bin/env python3
"""Checks of infra/scripts/fdroid_repo.py (which releases and APKs the project's F-Droid
repository lists, its metadata and config) and of .github/workflows/fdroid-repo.yml: it
skips with a notice and stays green without the signing key secrets, checks every APK
against its release's update.json, and publishes on GitHub Pages under /fdroid/repo.
No network. The workflow checks need PyYAML (skipped without it).

    python3 -I infra/scripts/test_fdroid_repo.py
"""
import importlib.util
import json
import os
import re
import subprocess
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
WORKFLOW = os.path.join(ROOT, ".github", "workflows", "fdroid-repo.yml")
RELEASE_WORKFLOW = os.path.join(ROOT, ".github", "workflows", "release.yml")
FASTLANE = os.path.join(ROOT, "fastlane", "metadata", "android", "en-US")


def load(name):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, f"{name}.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


fr = load("fdroid_repo")
um = load("update_manifest")

try:
    import yaml
except ImportError:  # pragma: no cover
    yaml = None


def release(tag, draft=False, prerelease=False, manifest=True):
    assets = [{"name": f"orbit-{tag[1:]}-arm64-v8a.apk"}] + ([{"name": "update.json"}] if manifest else [])
    return {"tag_name": tag, "draft": draft, "prerelease": prerelease, "assets": assets}


RELEASES = [  # newest first, as the GitHub API lists them
    release("android-test-latest", prerelease=True),
    release("v1.1.49"),
    release("packs-2026-12", manifest=False),
    release("v1.1.48", draft=True),
    release("v1.1.47"),
    release("v1.1.46", manifest=False),
    release("v1.1.45"),
    release("v1.1.44"),
]


def manifest(base, per_abi=True):
    """update.json as update_manifest.py writes it (per_abi) or as releases before per-ABI codes did."""
    apks = {}
    for abi in um.ABIS:
        entry = {"name": f"orbit-1.1.{base}-{abi}.apk", "url": "https://example.org/x.apk", "bytes": 10,
                 "sha256": f"{um.ABI_VERSION_DIGITS[abi]:064d}"}
        if per_abi:
            entry["versionCode"] = um.abi_version_code(base, abi)
        apks[abi] = entry
    return {"v": 1, "channel": "release", "versionCode": base, "versionName": f"1.1.{base}",
            "package": "org.orbitmaps.app", "apks": apks}


class ReleaseTagsTest(unittest.TestCase):
    def test_newest_official_releases_with_an_update_json(self):
        self.assertEqual(fr.release_tags(RELEASES), ["v1.1.49", "v1.1.47", "v1.1.45"])
        self.assertEqual(fr.release_tags(RELEASES, keep=1), ["v1.1.49"])
        self.assertEqual(fr.release_tags(RELEASES, keep=10), ["v1.1.49", "v1.1.47", "v1.1.45", "v1.1.44"])

    def test_release_list_as_an_array_or_one_per_line(self):
        lines = "\n".join(json.dumps(r) for r in RELEASES) + "\n"
        self.assertEqual(fr.load_releases(lines), RELEASES)
        self.assertEqual(fr.load_releases(json.dumps(RELEASES)), RELEASES)
        self.assertEqual(fr.load_releases(""), [])

    def test_from_a_given_tag_down(self):
        self.assertEqual(fr.release_tags(RELEASES, keep=2, start="v1.1.47"), ["v1.1.47", "v1.1.45"])
        for bad in ("v9.9.9", "v1.1.48", "android-test-latest"):
            with self.assertRaises(SystemExit):
                fr.release_tags(RELEASES, start=bad)
        with self.assertRaises(SystemExit):
            fr.release_tags(RELEASES, keep=0)


class RepoApksTest(unittest.TestCase):
    def test_every_abi_when_each_apk_has_its_own_code(self):
        picked = fr.repo_apks(manifest(59))
        self.assertEqual(sorted(n for n, _ in picked), sorted(f"orbit-1.1.59-{abi}.apk" for abi in um.ABIS))
        self.assertTrue(all(re.fullmatch(r"[0-9a-f]{64}", sha) for _, sha in picked))

    def test_only_arm64_from_a_release_with_one_shared_code(self):
        self.assertEqual([n for n, _ in fr.repo_apks(manifest(58, per_abi=False))], ["orbit-1.1.58-arm64-v8a.apk"])
        shared = manifest(58)
        for a in shared["apks"].values():
            a["versionCode"] = 58
        self.assertEqual([n for n, _ in fr.repo_apks(shared)], ["orbit-1.1.58-arm64-v8a.apk"])

    def test_a_file_that_is_not_the_official_apps_is_refused(self):
        beta = manifest(59)
        beta["package"] = "org.orbitmaps.app.beta"
        bad_sha = manifest(59)
        bad_sha["apks"]["x86_64"]["sha256"] = "zz"
        bad_name = manifest(59)
        bad_name["apks"]["x86_64"]["name"] = "../x.apk"
        no_arm64 = manifest(58, per_abi=False)
        del no_arm64["apks"]["arm64-v8a"]
        for doc in (beta, bad_sha, bad_name, no_arm64, {"v": 2, "apks": {}}):
            with self.assertRaises(SystemExit):
                fr.repo_apks(doc)

    def test_cli_prints_sha256sum_check_lines(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "update.json")
            with open(path, "w", encoding="utf-8") as f:
                json.dump(manifest(59), f)
            p = subprocess.run(["python3", "-I", os.path.join(HERE, "fdroid_repo.py"), "apks", path],
                               capture_output=True, text=True, check=True)
        for line in p.stdout.splitlines():
            self.assertRegex(line, r"^[0-9a-f]{64}  orbit-1\.1\.59-[a-z0-9_-]+\.apk$")


class MetadataTest(unittest.TestCase):
    def test_listing_from_fastlane_and_notes_of_the_newest_release(self):
        with tempfile.TemporaryDirectory() as d:
            fastlane = os.path.join(d, "fastlane")
            os.makedirs(os.path.join(fastlane, "changelogs"))
            os.makedirs(os.path.join(fastlane, "images", "phoneScreenshots"))
            for name, text in (("title.txt", "Orbit\n"), ("short_description.txt", "Maps.\n"),
                               ("full_description.txt", "Long.\n"), ("changelogs/58.txt", "Old.\n"),
                               ("changelogs/59.txt", "New.\n")):
                with open(os.path.join(fastlane, name), "w", encoding="utf-8") as f:
                    f.write(text)
            with open(os.path.join(fastlane, "images", "phoneScreenshots", "01.png"), "wb") as f:
                f.write(b"png")
            out = os.path.join(d, "work")
            listing = fr.write_metadata(fastlane, out, manifest(59))
            self.assertEqual(listing, os.path.join(out, "metadata", "org.orbitmaps.app", "en-US"))
            with open(os.path.join(listing, "changelogs", "default.txt"), encoding="utf-8") as f:
                self.assertEqual(f.read(), "New.\n")
            for name in ("title.txt", "short_description.txt", "full_description.txt",
                         "images/phoneScreenshots/01.png", "changelogs/58.txt"):
                self.assertTrue(os.path.isfile(os.path.join(listing, name)), name)
            with open(os.path.join(out, "metadata", "org.orbitmaps.app.yml"), encoding="utf-8") as f:
                meta = f.read()
            for line in ("License: Apache-2.0", "AutoName: Orbit", "SourceCode: https://github.com/namanwtf/orbit"):
                self.assertIn(line, meta)
            # No build recipe: this repository lists the project's own signed APKs.
            self.assertNotIn("Builds:", meta)
            if yaml is not None:
                self.assertEqual(yaml.safe_load(meta)["Categories"], ["Navigation"])
            # Again over the same directory (a re-run): replaced, not merged.
            os.remove(os.path.join(fastlane, "changelogs", "58.txt"))
            fr.write_metadata(fastlane, out, manifest(59))
            self.assertFalse(os.path.exists(os.path.join(listing, "changelogs", "58.txt")))
            with self.assertRaises(SystemExit):
                fr.write_metadata(os.path.join(d, "missing"), out, manifest(59))

    def test_the_real_listing_has_what_fdroid_reads(self):
        for name in ("title.txt", "short_description.txt", "full_description.txt", "images/icon.png"):
            self.assertTrue(os.path.isfile(os.path.join(FASTLANE, name)), name)
        self.assertTrue(os.listdir(os.path.join(FASTLANE, "images", "phoneScreenshots")))


class ConfigTest(unittest.TestCase):
    def test_settings_added_to_fdroid_init_config(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "config.yml")
            with open(path, "w", encoding="utf-8") as f:
                f.write("---\nsdk_path: /sdk\nrepo_keyalias: orbit-repo\nkeystore: /tmp/k\n")
            fr.add_config(path, "https://namanwtf.github.io/orbit/fdroid/repo")
            with open(path, encoding="utf-8") as f:
                text = f.read()
            # The passwords are read from the environment by fdroid, never written down.
            self.assertIn("keystorepass: {env: FDROID_KEYSTORE_PASS}", text)
            self.assertIn("keypass: {env: FDROID_KEYSTORE_PASS}", text)
            if yaml is not None:
                cfg = yaml.safe_load(text)
                self.assertEqual(cfg["repo_url"], "https://namanwtf.github.io/orbit/fdroid/repo")
                self.assertEqual(cfg["repo_name"], "Orbit")
                self.assertEqual(cfg["archive_older"], 0)
                self.assertEqual(cfg["keystorepass"], {"env": "FDROID_KEYSTORE_PASS"})
                self.assertEqual(cfg["repo_keyalias"], "orbit-repo")
            # A second run would set the keys twice: refused rather than written.
            with self.assertRaises(SystemExit):
                fr.add_config(path, "https://namanwtf.github.io/orbit/fdroid/repo")
        for bad in ("http://example.org/fdroid/repo", "https://example.org/fdroid", "https://x/repo\nkeypass: 1"):
            with self.assertRaises(SystemExit):
                fr.config_lines(bad)


@unittest.skipIf(yaml is None, "PyYAML is not installed")
class FdroidWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(WORKFLOW, encoding="utf-8") as f:
            cls.wf = yaml.safe_load(f)
        cls.on = cls.wf.get("on", cls.wf.get(True))
        cls.jobs = cls.wf["jobs"]

    def step(self, job, name):
        return next(s for s in self.jobs[job]["steps"] if s.get("name") == name)

    def run_check(self, rc=0, **env):
        step = self.step("check", "Signing key secrets and release kind")
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "out")
            # A stand-in gh: answers the compare call (base: the release's commit, head: main).
            with open(os.path.join(d, "gh"), "w", encoding="utf-8") as f:
                f.write('#!/bin/sh\n[ "$2" = "repos/o/r/compare/$SHA...main" ] && echo "$STATUS"\n')
            os.chmod(os.path.join(d, "gh"), 0o755)
            base = {"PATH": d + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"), "GITHUB_OUTPUT": out,
                    "KEYSTORE_B64": "", "KEYSTORE_PASS": "", "KEY_ALIAS": "", "EVENT": "workflow_dispatch",
                    "RELEASE_TAG": "", "PRERELEASE": "", "REF": "refs/heads/main", "SHA": "1a2b3c4d" * 5,
                    "GH_REPO": "o/r", "STATUS": "ahead"}
            base.update(env)
            p = subprocess.run(["bash", "-c", step["run"]], env=base, capture_output=True, text=True)
            self.assertEqual(p.returncode, rc, p.stdout + p.stderr)
            if rc:
                return "", p.stdout
            with open(out, encoding="utf-8") as f:
                return f.read().strip(), p.stdout

    def test_triggers(self):
        self.assertEqual(self.on["release"], {"types": ["published"]})
        self.assertIn("workflow_dispatch", self.on)
        self.assertIn("tag", self.on["workflow_call"]["inputs"])
        for name in ("FDROID_KEYSTORE", "FDROID_KEYSTORE_PASS", "FDROID_KEY_ALIAS"):
            self.assertFalse(self.on["workflow_call"]["secrets"][name]["required"])
        self.assertEqual(self.wf["permissions"], {"contents": "read"})

    def test_missing_secrets_skip_with_a_notice(self):
        out, stdout = self.run_check()
        self.assertEqual(out, "ready=false")
        self.assertIn("::notice", stdout)
        self.assertIn("FDROID_KEYSTORE", stdout)
        out, _ = self.run_check(KEYSTORE_B64="eA==", KEYSTORE_PASS="x")
        self.assertEqual(out, "ready=false")
        out, _ = self.run_check(KEYSTORE_B64="eA==", KEYSTORE_PASS="x", KEY_ALIAS="orbit-repo")
        self.assertEqual(out, "ready=true")
        # Everything that touches the key or Pages waits for the check.
        self.assertEqual(self.jobs["publish"]["needs"], "check")
        self.assertEqual(self.jobs["publish"]["if"], "needs.check.outputs.ready == 'true'")
        self.assertEqual(self.jobs["check"]["outputs"]["ready"], "${{ steps.check.outputs.ready }}")

    def test_only_official_releases_start_it(self):
        key = dict(KEYSTORE_B64="eA==", KEYSTORE_PASS="x", KEY_ALIAS="a", EVENT="release")
        self.assertEqual(self.run_check(RELEASE_TAG="v1.2.3", PRERELEASE="false", **key)[0], "ready=true")
        self.assertEqual(self.run_check(RELEASE_TAG="v1.2.3", PRERELEASE="true", **key)[0], "ready=false")
        self.assertEqual(self.run_check(RELEASE_TAG="packs-2026-12", PRERELEASE="false", **key)[0], "ready=false")

    def test_the_key_signs_only_for_code_on_main(self):
        key = dict(KEYSTORE_B64="eA==", KEYSTORE_PASS="x", KEY_ALIAS="a")
        step = self.step("check", "Signing key secrets and release kind")
        self.assertEqual(step["env"]["REF"], "${{ github.ref }}")
        self.assertEqual(step["env"]["SHA"], "${{ github.sha }}")
        # A manual run (or a Release call) from another ref fails before anything is signed.
        for ref in ("refs/heads/feature", "refs/tags/v1.2.3", "refs/pull/4/merge"):
            _, stdout = self.run_check(rc=1, REF=ref, **key)
            self.assertIn("::error::the F-Droid repository is signed only from main", stdout)
        # Without the key there is nothing to protect: the notice, as before.
        self.assertEqual(self.run_check(REF="refs/heads/feature")[0], "ready=false")
        # A release: its commit must be on main.
        rel = dict(EVENT="release", RELEASE_TAG="v1.2.3", PRERELEASE="false", REF="refs/tags/v1.2.3", **key)
        for status in ("identical", "ahead"):
            self.assertEqual(self.run_check(STATUS=status, **rel)[0], "ready=true")
        for status in ("behind", "diverged", ""):
            _, stdout = self.run_check(rc=1, STATUS=status, **rel)
            self.assertIn("is not on main", stdout)

    def test_checkout_keeps_no_token(self):
        checkout = next(s for s in self.jobs["publish"]["steps"] if s.get("uses", "").startswith("actions/checkout@"))
        self.assertFalse(checkout["with"]["persist-credentials"])

    def test_fdroidserver_builds_and_signs_the_index(self):
        install = self.step("publish", "Install fdroidserver")["run"]
        self.assertRegex(install, r"fdroidserver==\d+\.\d+\.\d+")
        build = self.step("publish", "Build and sign the repository")
        run = build["run"]
        for cmd in ("fdroid init --keystore", "fdroid_repo.py\" config", "fdroid_repo.py\" metadata", "fdroid update"):
            self.assertIn(cmd, run)
        self.assertLess(run.index("fdroid init"), run.index("fdroid update"))
        self.assertIn('repo_url="${BASE_URL%/}/fdroid/repo"', run)
        self.assertIn('trap \'rm -f "$store"\' EXIT', run)
        self.assertIn('cp -r repo "$site/fdroid/repo"', run)
        self.assertEqual(build["env"]["FDROID_KEYSTORE_PASS"], "${{ secrets.FDROID_KEYSTORE_PASS }}")
        # The keystore lives in the runner's temp directory, outside the published site.
        self.assertIn('store="$RUNNER_TEMP/fdroid-repo.keystore"', run)
        self.assertIn('site="$RUNNER_TEMP/site"', run)

    def test_every_apk_is_checked_against_update_json(self):
        run = self.step("publish", "Download the release APKs")["run"]
        self.assertIn('fdroid_repo.py apks "$d/update.json" > "$d/SHA256SUMS"', run)
        self.assertIn("sha256sum --strict -c SHA256SUMS", run)
        self.assertLess(run.index("sha256sum --strict -c"), run.index('cp "$d"/*.apk'))

    def test_published_with_github_pages(self):
        job = self.jobs["publish"]
        self.assertEqual(job["permissions"], {"contents": "read", "pages": "write", "id-token": "write"})
        self.assertEqual(job["environment"]["name"], "github-pages")
        uses = [s.get("uses", "") for s in job["steps"]]
        for action in ("actions/configure-pages@", "actions/upload-pages-artifact@", "actions/deploy-pages@"):
            self.assertTrue(any(u.startswith(action) for u in uses), action)
        upload = next(s for s in job["steps"] if s.get("uses", "").startswith("actions/upload-pages-artifact@"))
        self.assertEqual(upload["with"]["path"], "${{ steps.repo.outputs.site }}")
        self.assertFalse(job["concurrency"]["cancel-in-progress"])

    def test_the_release_workflow_calls_it(self):
        with open(RELEASE_WORKFLOW, encoding="utf-8") as f:
            release_wf = yaml.safe_load(f)
        job = release_wf["jobs"]["fdroid-repo"]
        self.assertEqual(job["uses"], "./.github/workflows/fdroid-repo.yml")
        self.assertEqual(job["needs"], "release")
        self.assertEqual(job["secrets"], "inherit")
        self.assertEqual(job["with"]["tag"], "${{ needs.release.outputs.tag }}")
        self.assertEqual(job["permissions"], {"contents": "read", "pages": "write", "id-token": "write"})
        self.assertEqual(release_wf["jobs"]["release"]["outputs"]["tag"], "${{ steps.publish.outputs.tag }}")
        publish = next(s for s in release_wf["jobs"]["release"]["steps"] if s.get("name") == "Publish the GitHub Release")
        self.assertEqual(publish["id"], "publish")
        self.assertIn('echo "tag=$tag" >> "$GITHUB_OUTPUT"', publish["run"])

    def test_shell_steps_parse(self):
        for job, spec_ in self.jobs.items():
            for s in spec_.get("steps", []):
                if "run" not in s:
                    continue
                with tempfile.NamedTemporaryFile("w", suffix=".sh", delete=False) as f:
                    f.write(re.sub(r"\$\{\{[^}]*\}\}", "X", s["run"]))
                try:
                    p = subprocess.run(["bash", "-n", f.name], capture_output=True, text=True)
                finally:
                    os.unlink(f.name)
                self.assertEqual(p.returncode, 0, f"{job} / {s.get('name')}: {p.stderr}")

    def test_no_expression_is_expanded_inside_a_script(self):
        # Values reach the scripts through env, never pasted into the shell text.
        for job, spec_ in self.jobs.items():
            for s in spec_.get("steps", []):
                self.assertNotIn("${{", s.get("run", ""), f"{job} / {s.get('name')}")


if __name__ == "__main__":
    unittest.main(verbosity=2)
