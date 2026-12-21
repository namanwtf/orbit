#!/usr/bin/env python3
"""Tests for publish-packs.sh with a stand-in gh (no network): artifacts are
handled one at a time, checked before upload, and a region that fails keeps
its published files while the others are published.

    python3 -I infra/scripts/test_publish_packs.py
"""
import gzip
import hashlib
import importlib.util
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "publish-packs.sh")
MANIFEST = os.path.join(HERE, "packs_manifest.py")
BASE = "https://github.com/o/r/releases/download/"

_spec = importlib.util.spec_from_file_location("test_packs_manifest", os.path.join(HERE, "test_packs_manifest.py"))
tpm = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(tpm)

# The stand-in gh. Artifacts of the run: $STUB_DIR/artifacts.tsv (what the
# REST listing returns, already through --jq); their files:
# $STUB_DIR/artifacts/<name>/ (gh run download) and $STUB_DIR/zips/<id>.zip
# (the REST zip, see CURL). Assets already published: $STUB_DIR/published.tsv
# ("<tag>\t<name>\t<digest>"). The run (check-publish-run.sh): $STUB_DIR/run.tsv
# and its jobs $STUB_DIR/jobs.tsv, a trusted run by default. Every call is
# logged to $STUB_DIR/calls.
GH = r"""#!/usr/bin/env bash
printf '%s\n' "$*" >> "$STUB_DIR/calls"
case "$1 $2" in
  "api rate_limit") echo "4999 0" ;;
  "api repos/o/r/actions/workflows/packs.yml") echo 99 ;;
  "api repos/o/r/actions/runs/"*"/jobs?"*)
    [[ -f "$STUB_DIR/jobs-fail" ]] && exit 1
    if [[ "$2" == *"page=1" ]]; then
      if [[ -f "$STUB_DIR/jobs.tsv" ]]; then cat "$STUB_DIR/jobs.tsv"; else printf 'Plan\tcompleted\tsuccess\nBuild a\tcompleted\tsuccess\n'; fi
    fi
    exit 0 ;;
  "api repos/o/r/actions/runs/"*"/artifacts?"*)
    [[ -f "$STUB_DIR/list-fails" ]] && exit 1
    [[ "$2" == *"page=1" ]] && cat "$STUB_DIR/artifacts.tsv"
    exit 0 ;;
  "api repos/o/r/actions/runs/"*)
    # The run itself (already through --jq): $STUB_DIR/run.tsv, or a trusted run.
    if [[ -f "$STUB_DIR/run.tsv" ]]; then cat "$STUB_DIR/run.tsv"
    else printf '99\t.github/workflows/packs.yml\tworkflow_dispatch\tmain\to/r\to/r\tcompleted\tfailure\t7\t2026-12-05T10:00:00Z\n'; fi ;;
  "api repos/o/r/releases/tags/"*) echo 7 ;;
  "api repos/o/r/releases/7/assets"*)
    [[ "$2" == *"page=1" && -f "$STUB_DIR/published.tsv" ]] && cut -f2- "$STUB_DIR/published.tsv"
    exit 0 ;;
  "run download")
    shift 2
    run="$1"; name="$3"; dest="$5"
    [[ "$run" == 4242 ]] || exit 1
    [[ -f "$STUB_DIR/artifacts/$name.fail" ]] && exit 1
    echo "$name: $(find "$dest" -type f | wc -l) files before (gh)" >> "$STUB_DIR/disk"
    cp "$STUB_DIR/artifacts/$name/"* "$dest/" ;;
  "release view")
    if [[ -f "$STUB_DIR/created-$3" || " ${STUB_EXISTING:-} " == *" $3 "* ]]; then
      [[ "$*" == *"assets | length"* ]] && echo "${STUB_ASSET_COUNT:-3}"
      exit 0
    fi
    echo "release not found" >&2; exit 1 ;;
  "release create")
    [[ " ${STUB_REFUSE:-} " == *" $3 "* ]] && { echo "HTTP 422: Validation Failed" >&2; exit 1; }
    touch "$STUB_DIR/created-$3" ;;
  "release upload")
    [[ -f "$STUB_DIR/upload-fails-$3" ]] && exit 1
    for f in "${@:4}"; do
      if [[ "$f" == --clobber ]]; then echo "$3" >> "$STUB_DIR/clobbers"; else echo "$3: $(basename "$f")"; fi
    done >> "$STUB_DIR/uploads" ;;
  "release download")
    # The published packs.json (read first), or a release asset from
    # $STUB_DIR/release-assets/<tag>/<asset> (the published map, for PACK_DELTAS).
    if [[ "$5" == packs.json ]]; then
      [[ "$3" == packs-latest && -f "$STUB_DIR/published-packs.json" ]] || exit 1
      cp "$STUB_DIR/published-packs.json" "$7/packs.json"
    else
      [[ -f "$STUB_DIR/release-assets/$3/$5" ]] || exit 1
      cp "$STUB_DIR/release-assets/$3/$5" "$7/$5"
    fi ;;
  *) echo "unexpected gh $*" >&2; exit 9 ;;
esac
"""

# The stand-in curl: only the artifact zip download.
CURL = r"""#!/usr/bin/env bash
printf 'curl %s\n' "$*" >> "$STUB_DIR/calls"
out=""; prev=""
for a in "$@"; do [[ "$prev" == -o ]] && out="$a"; prev="$a"; done
url="${*: -1}"
[[ "$url" =~ ^https://api.github.com/repos/o/r/actions/artifacts/([0-9]+)/zip$ ]] || exit 3
[[ " $* " == *" Authorization: Bearer tok "* ]] || exit 22
zip="$STUB_DIR/zips/${BASH_REMATCH[1]}.zip"
[[ -f "$zip" ]] || exit 22
# The work directory holds nothing from an earlier artifact.
echo "${BASH_REMATCH[1]}: $(find work -type f | wc -l) files before" >> "$STUB_DIR/disk"
cp "$zip" "$out"
"""


def sha(path):
    with open(path, "rb") as f:
        return hashlib.sha256(f.read()).hexdigest()


class PublishPacksTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name
        os.makedirs(os.path.join(self.d, "bin"))
        gh = os.path.join(self.d, "bin", "gh")
        with open(gh, "w", encoding="utf-8") as f:
            f.write(GH)
        os.chmod(gh, 0o755)
        curl = os.path.join(self.d, "bin", "curl")
        with open(curl, "w", encoding="utf-8") as f:
            f.write(CURL)
        os.chmod(curl, 0o755)
        self.cwd = os.path.join(self.d, "repo")
        os.makedirs(self.cwd)
        with open(os.path.join(self.cwd, "notes.md"), "w", encoding="utf-8") as f:
            f.write("Offline region packs\n")
        self.rows = []
        self.env = {"PATH": os.path.join(self.d, "bin") + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"),
                    "STUB_DIR": self.d, "GH_REPO": "o/r", "GH_TOKEN": "tok", "PUBLISH_BACKOFF_SECONDS": "0",
                    "GH_RELEASE_BACKOFF_SECONDS": "0", "GH_RELEASE_ATTEMPTS": "1", "STUB_EXISTING": "packs-latest"}

    def tearDown(self):
        self.tmp.cleanup()

    def artifact(self, aid, name, regions, expired=False, zipped=True, tamper=None, built_at="2026-12-05T10:00:00Z",
                 entry_args=()):
        """An artifact of the run: regions are (id, release or None for packs-latest)."""
        d = os.path.join(self.d, "artifacts", name)
        os.makedirs(d)
        for rid, release in regions:
            tpm.write_pack(d, rid)
            extra = []
            if release:
                with open(os.path.join(d, f"{rid}-valhalla.tar"), "rb") as src, \
                        open(os.path.join(d, f"{rid}-valhalla.tar.gz"), "wb") as dst:
                    dst.write(gzip.compress(src.read()))
                extra = ["--base-url", BASE + release, "--gzip", "routing"]
            p = subprocess.run([sys.executable, "-I", MANIFEST, "entry", "--id", rid, "--name", rid.title(),
                                "--bbox=1,2,3,4", "--version", "20261205", "--built-at", built_at, *extra, *entry_args,
                                "--packs-dir", d, "--out", os.path.join(d, f"{rid}.region.json")],
                               capture_output=True, text=True)
            self.assertEqual(p.returncode, 0, p.stderr)
        if tamper:
            tamper(d)
        size = sum(os.path.getsize(os.path.join(d, f)) for f in os.listdir(d))
        if zipped:
            os.makedirs(os.path.join(self.d, "zips"), exist_ok=True)
            with zipfile.ZipFile(os.path.join(self.d, "zips", f"{aid}.zip"), "w") as z:
                for f in os.listdir(d):
                    z.write(os.path.join(d, f), f)
        self.rows.append(f"{aid}\t{name}\t{'true' if expired else 'false'}\t{size}")
        return d

    def publish(self, run="4242", *extra):
        with open(os.path.join(self.d, "artifacts.tsv"), "w", encoding="utf-8") as f:
            f.write("".join(r + "\n" for r in self.rows))
        p = subprocess.run(["bash", SCRIPT, "--run", run, "--release", "packs-latest", "--target", "abc123",
                            "--notes-file", "notes.md", "--work", "work", "--entries-dir", "packs",
                            "--out-entries", "entries.txt", *extra], cwd=self.cwd, env=self.env,
                           capture_output=True, text=True)
        return p.returncode, p.stdout + p.stderr

    def read(self, name, base=None):
        path = os.path.join(base or self.d, name)
        if not os.path.exists(path):
            return ""
        with open(path, encoding="utf-8") as f:
            return f.read()

    def assets_of(self, d, rid):
        """{file name: content-addressed asset name} of every file and copy of a built region."""
        entry = tpm.read_json(os.path.join(d, f"{rid}.region.json"))
        return {g["name"]: tpm.pm.content_name(g["name"], g["sha256"])
                for f in entry["files"].values() for g in (f, f.get("gzip")) if g}

    def uploaded(self):
        """{release: sorted asset names uploaded}."""
        out = {}
        for line in self.read("uploads").splitlines():
            tag, name = line.split(": ")
            out.setdefault(tag, []).append(name)
        return {k: sorted(v) for k, v in out.items()}

    def test_publishes_one_artifact_at_a_time_and_leaves_out_failures(self):
        a = self.artifact(11, "pack-a", [("amsterdam", None), ("kenya", "packs-africa")])
        def tamper(d):
            with open(os.path.join(d, "germany-bayern-features.json"), "r+b") as f:
                f.write(b" ")  # same size, other bytes

        self.artifact(12, "pack-b", [("germany-bayern", "packs-europe-germany")], tamper=tamper)
        self.artifact(13, "pack-c", [("chile", "packs-south-america")], expired=True)
        d = self.artifact(14, "pack-d", [("tokyo", "packs-asia")], zipped=False)  # the zip fails, gh run download works
        self.rows.append("15\tcatalog\tfalse\t100")
        ams, ken, tok = self.assets_of(a, "amsterdam"), self.assets_of(a, "kenya"), self.assets_of(d, "tokyo")
        # Amsterdam's map is published already, byte for byte: not sent again. Its search file's
        # asset is there but broken (an upload that died half-way, nothing names it): replaced.
        with open(os.path.join(self.d, "published.tsv"), "w", encoding="utf-8") as f:
            f.write(f"packs-latest\t{ams['amsterdam.pmtiles']}\tsha256:{sha(os.path.join(a, 'amsterdam.pmtiles'))}\n"
                    f"packs-latest\t{ams['amsterdam-search.json']}\t\n"
                    # The files of the published build stay as they are.
                    f"packs-latest\tamsterdam.pmtiles\tsha256:{'1' * 64}\n")

        rc, log = self.publish()
        self.assertEqual(rc, 3, log)
        self.assertEqual(self.read("entries.txt", self.cwd).split(),
                         ["packs/amsterdam.region.json", "packs/kenya.region.json", "packs/tokyo.region.json"])
        # Only the small entries are kept; the downloads are gone.
        self.assertEqual(sorted(os.listdir(os.path.join(self.cwd, "packs"))),
                         ["amsterdam.region.json", "kenya.region.json", "tokyo.region.json"])
        self.assertFalse(os.path.exists(os.path.join(self.cwd, "work")))
        self.assertEqual(self.read("disk").splitlines(),
                         ["11: 0 files before", "12: 0 files before", "pack-d: 0 files before (gh)"])
        self.assertIn("downloading the zip of pack-d failed; trying gh run download", log)
        # Every file goes up under a name of its own content; no published name is reused.
        self.assertEqual(self.uploaded(), {
            "packs-latest": sorted(v for k, v in ams.items() if k != "amsterdam.pmtiles"),
            "packs-africa": sorted(ken.values()),
            "packs-asia": sorted(tok.values()),
        })
        self.assertEqual(self.read("clobbers").split(), ["packs-latest"])  # only the broken copy
        self.assertIn(f"packs-latest/{ams['amsterdam.pmtiles']}: already published", log)
        # The entries name those assets; "name" stays what the apps store.
        kenya = tpm.read_json(os.path.join(self.cwd, "packs", "kenya.region.json"))
        self.assertEqual(kenya["files"]["map"]["name"], "kenya.pmtiles")
        self.assertEqual(kenya["files"]["map"]["url"], BASE + "packs-africa/" + ken["kenya.pmtiles"])
        self.assertEqual(kenya["files"]["routing"]["gzip"]["url"],
                         BASE + "packs-africa/" + ken["kenya-valhalla.tar.gz"])
        amsterdam = tpm.read_json(os.path.join(self.cwd, "packs", "amsterdam.region.json"))
        self.assertEqual(amsterdam["files"]["search"]["url"], BASE + "packs-latest/" + ams["amsterdam-search.json"])
        self.assertIn("germany-bayern-features.json: sha256 differs from manifest", log)
        self.assertIn("::error title=germany-bayern::germany-bayern was left out", log)
        self.assertIn("::warning::artifact pack-c has expired", log)
        # Releases are created when a region needs them: not for the left-out one.
        self.assertTrue(os.path.exists(os.path.join(self.d, "created-packs-africa")))
        self.assertFalse(os.path.exists(os.path.join(self.d, "created-packs-europe-germany")))
        self.assertNotIn("catalog", self.read("calls").replace("actions/runs/4242/artifacts", ""))

    def test_everything_published(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        self.artifact(12, "pack-b", [("kenya", "packs-africa"), ("uganda", "packs-africa")])
        self.env["STUB_ASSET_COUNT"] = "950"
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        self.assertEqual(len(self.read("entries.txt", self.cwd).split()), 3)
        self.assertIn("3 regions published (14 files uploaded, 0 already there)", log)
        self.assertIn("::warning::release packs-africa has 950 assets", log)

    def test_upload_failure_keeps_the_region_out(self):
        self.artifact(11, "pack-a", [("amsterdam", None), ("kenya", "packs-africa")])
        open(os.path.join(self.d, "upload-fails-packs-africa"), "w").close()
        self.env["PUBLISH_ATTEMPTS"] = "2"
        rc, log = self.publish()
        self.assertEqual(rc, 3, log)
        self.assertEqual(self.read("entries.txt", self.cwd).split(), ["packs/amsterdam.region.json"])
        self.assertIn("uploading kenya to packs-africa failed", log)
        self.assertEqual(self.read("calls").count("release upload packs-africa"), 2)

    def published_manifest(self, *entries):
        regions = [tpm.read_json(p) for p in entries]
        with open(os.path.join(self.d, "published-packs.json"), "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-12-06T00:00:00Z", "regions": regions}, f)

    def test_a_published_asset_is_never_replaced(self):
        a = self.artifact(11, "pack-a", [("kenya", "packs-africa")])
        ken = self.assets_of(a, "kenya")
        # The live packs.json names kenya's map under this very asset name, but the asset's digest
        # differs (it cannot be this build's file): refused, the region keeps its published entry.
        published = tpm.read_json(os.path.join(a, "kenya.region.json"))
        published["files"]["map"]["url"] = BASE + "packs-africa/" + ken["kenya.pmtiles"]
        published["built_at"] = "2026-12-01T00:00:00Z"
        with open(os.path.join(self.d, "old.region.json"), "w", encoding="utf-8") as f:
            json.dump(published, f)
        self.published_manifest(os.path.join(self.d, "old.region.json"))
        with open(os.path.join(self.d, "published.tsv"), "w", encoding="utf-8") as f:
            f.write(f"packs-africa\t{ken['kenya.pmtiles']}\tsha256:{'2' * 64}\n")
        rc, log = self.publish()
        self.assertEqual(rc, 1, log)  # nothing left to publish
        self.assertIn(f"packs-africa/{ken['kenya.pmtiles']} is named by the published packs.json", log)
        self.assertNotIn(ken["kenya.pmtiles"], self.read("uploads"))
        self.assertEqual(self.read("clobbers"), "")

    def test_region_with_a_newer_published_build_is_skipped(self):
        """publish_run of an older run: regions the live packs.json has newer builds of are not uploaded."""
        newer = self.artifact(11, "pack-new", [("kenya", "packs-africa")], built_at="2026-12-06T10:00:00Z")
        self.published_manifest(os.path.join(newer, "kenya.region.json"))
        self.rows = []
        shutil.rmtree(os.path.join(self.d, "artifacts"))
        shutil.rmtree(os.path.join(self.d, "zips"))
        self.artifact(11, "pack-a", [("amsterdam", None), ("kenya", "packs-africa")], built_at="2026-12-04T10:00:00Z")
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        self.assertEqual(self.read("entries.txt", self.cwd).split(), ["packs/amsterdam.region.json"])
        self.assertIn("kenya: skipped", log)
        self.assertIn("::notice::not published, the published packs.json has a newer build: kenya", log)
        self.assertNotIn("packs-africa", self.read("uploads"))

    def published_with_transit(self, rid):
        """The live packs.json: `rid` built 2026-12-01 with transit, its files at plain names in
        packs-latest (as Delhi NCR is published). Returns its entry."""
        pub = os.path.join(self.d, "pub")
        os.makedirs(pub)
        tpm.write_pack(pub, rid, transit=True)
        old = os.path.join(pub, f"{rid}.region.json")
        p = subprocess.run([sys.executable, "-I", MANIFEST, "entry", "--id", rid, "--name", rid.title(),
                            "--bbox=1,2,3,4", "--version", "20261201", "--built-at", "2026-12-01T00:00:00Z",
                            "--transit", "--base-url", BASE + "packs-latest", "--packs-dir", pub, "--out", old],
                           capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.published_manifest(old)
        entry = tpm.read_json(old)
        with open(os.path.join(self.d, "published.tsv"), "w", encoding="utf-8") as f:
            f.write("".join(f"packs-latest\t{g['name']}\tsha256:{g['sha256']}\n" for g in entry["files"].values()))
        return entry

    def test_a_kept_transit_is_neither_checked_nor_uploaded(self):
        """A region built with PACK_KEEP_TRANSIT: its other files go up, its entry keeps the published
        transit file (same url, same asset) and the transit asset is not sent again."""
        old = self.published_with_transit("delhi-ncr")
        keep = ["--keep-published", "transit", "--published", os.path.join(self.d, "published-packs.json")]
        a = self.artifact(11, "pack-a", [("delhi-ncr", None)], entry_args=keep)
        self.assertFalse(os.path.exists(os.path.join(a, "delhi-ncr-transit.bin")))
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        self.assertIn("delhi-ncr: transit kept as published (delhi-ncr-transit.bin", log)
        built = self.assets_of(a, "delhi-ncr")
        del built["delhi-ncr-transit.bin"]
        self.assertEqual(self.uploaded(), {"packs-latest": sorted(built.values())})
        self.assertNotIn("transit", self.read("uploads"))
        entry = tpm.read_json(os.path.join(self.cwd, "packs", "delhi-ncr.region.json"))
        self.assertNotIn("carried_over", entry)
        self.assertEqual(entry["files"]["transit"], old["files"]["transit"])
        self.assertEqual(entry["files"]["transit"]["url"], BASE + "packs-latest/delhi-ncr-transit.bin")
        self.assertEqual(entry["files"]["map"]["url"], BASE + "packs-latest/" + built["delhi-ncr.pmtiles"])

    def test_a_kept_transit_that_changed_since_the_build_leaves_the_region_out(self):
        old = self.published_with_transit("delhi-ncr")
        keep = ["--keep-published", "transit", "--published", os.path.join(self.d, "published-packs.json")]
        self.artifact(11, "pack-a", [("delhi-ncr", None)], entry_args=keep)
        # Another run published other timetables for the region after this build.
        now = json.loads(json.dumps(old))
        now["files"]["transit"]["sha256"] = "ab" * 32
        with open(os.path.join(self.d, "published-packs.json"), "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-12-06T00:00:00Z", "regions": [now]}, f)
        rc, log = self.publish()
        self.assertEqual(rc, 1, log)  # nothing left to publish
        self.assertIn("transit is kept as published, but it is not the published one", log)
        self.assertIn("::error title=delhi-ncr::delhi-ncr was left out", log)
        self.assertEqual(self.read("uploads"), "")

    def test_release_that_cannot_be_created(self):
        self.artifact(11, "pack-a", [("amsterdam", None), ("kenya", "packs-africa"), ("ghana", "packs-africa")])
        self.env["STUB_REFUSE"] = "packs-africa"
        rc, log = self.publish()
        self.assertEqual(rc, 3, log)
        self.assertEqual(self.read("entries.txt", self.cwd).split(), ["packs/amsterdam.region.json"])
        # Tried once, not again for every region of that release.
        self.assertEqual(self.read("calls").count("release create packs-africa --target"), 1)

    def test_nothing_to_publish(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        # The manifest release cannot be made: nothing is downloaded.
        self.env.update(STUB_EXISTING="", STUB_REFUSE="packs-latest")
        rc, log = self.publish()
        self.assertEqual(rc, 1, log)
        self.assertNotIn("run download", self.read("calls"))
        # No pack artifact at all (every build failed).
        self.env.update(STUB_EXISTING="packs-latest", STUB_REFUSE="")
        self.rows = ["15\tcatalog\tfalse\t100"]
        rc, log = self.publish()
        self.assertEqual(rc, 1, log)
        self.assertIn("has no pack-* artifact", log)
        # The listing fails.
        open(os.path.join(self.d, "list-fails"), "w").close()
        rc, log = self.publish()
        self.assertEqual(rc, 1, log)
        self.assertIn("could not list the artifacts of run 4242", log)

    def test_deadline(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        self.artifact(12, "pack-b", [("kenya", "packs-africa")])
        rc, log = self.publish("4242", "--deadline", "4102444800")  # 2100: far away
        self.assertEqual(rc, 0, log)
        rc, log = self.publish("4242", "--deadline", "1")  # passed: nothing is started
        self.assertEqual(rc, 1, log)
        self.assertIn("not reached before the time limit: pack-a pack-b", log)
        self.assertIn("publish_run=4242", log)

    def test_bad_arguments(self):
        rc, log = self.publish(run="not-a-run")
        self.assertEqual(rc, 2, log)

    def source_run(self, **changes):
        """$STUB_DIR/run.tsv: a trusted run, with the given fields changed."""
        run = {"workflow_id": "99", "path": ".github/workflows/packs.yml", "event": "workflow_dispatch",
               "head_branch": "main", "head_repo": "o/r", "repo": "o/r", "status": "completed",
               "conclusion": "failure", "number": "7", "created": "2026-12-05T10:00:00Z"}
        run.update(changes)
        with open(os.path.join(self.d, "run.tsv"), "w", encoding="utf-8") as f:
            f.write("\t".join(run.values()) + "\n")

    def jobs(self, *rows):
        with open(os.path.join(self.d, "jobs.tsv"), "w", encoding="utf-8") as f:
            f.write("".join("\t".join(r) + "\n" for r in rows))

    def assert_refused(self, reason):
        rc, log = self.publish()
        self.assertEqual(rc, 1, log)
        self.assertIn("::error::run 4242 cannot be published: " + reason, log)
        # Nothing of that run is read or published.
        calls = self.read("calls")
        self.assertNotIn("/artifacts", calls)
        self.assertNotIn("release ", calls)
        self.assertNotIn("curl", calls)
        os.remove(os.path.join(self.d, "calls"))

    def test_only_a_trusted_run_is_published(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        # A scheduled run on main whose publish job failed: its builds all succeeded.
        self.source_run(event="schedule")
        self.jobs(("Plan", "completed", "success"), ("Build a", "completed", "success"),
                  ("Build b", "completed", "success"), ("Publish", "completed", "failure"))
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        self.assertIn("run 4242: .github/workflows/packs.yml #7 (schedule on main, completed failure", log)
        self.assertIn("2 builds", log)

    def test_a_fork_pull_request_run_is_refused(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        # A fork's pull request that edited packs.yml: same path and workflow id.
        self.source_run(event="pull_request", head_repo="mallory/r", head_branch="main", conclusion="success")
        self.assert_refused("its code comes from mallory/r, not from o/r")
        rc, log = self.publish()
        self.assertIn("it was started by 'pull_request'", log)

    def test_untrusted_runs_are_refused(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        self.source_run(event="push")
        self.assert_refused("it was started by 'push'; only workflow_dispatch and schedule runs are published")
        self.source_run(head_branch="feature")
        self.assert_refused("it ran on the branch 'feature', not on main")
        self.source_run(workflow_id="12", path=".github/workflows/other.yml")
        self.assert_refused("it is a run of .github/workflows/other.yml (workflow 12)")
        self.source_run(workflow_id="12")  # another workflow at the same path (deleted and added again)
        self.assert_refused("it is a run of .github/workflows/packs.yml (workflow 12)")
        self.source_run(head_repo="null")  # the fork was deleted
        self.assert_refused("its code comes from null, not from o/r")
        self.source_run(status="in_progress")
        self.assert_refused("it is in_progress, not completed")

    def test_a_run_with_a_failed_build_is_refused(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        self.source_run()
        self.jobs(("Plan", "completed", "success"), ("Build a", "completed", "success"),
                  ("Build b", "completed", "failure"))
        self.assert_refused("its job 'Build b' is failure, not success")
        self.jobs(("Plan", "completed", "success"), ("Build a", "completed", "cancelled"))
        self.assert_refused("its job 'Build a' is cancelled, not success")
        self.jobs(("Plan", "completed", "success"), ("Publish", "completed", "skipped"))
        self.assert_refused("it has no Build job (no region pack was built)")
        open(os.path.join(self.d, "jobs-fail"), "w").close()
        self.assert_refused("its jobs could not be listed")

    def test_the_current_run_needs_no_check(self):
        self.artifact(11, "pack-a", [("amsterdam", None)])
        self.source_run(event="push", status="in_progress")  # would be refused as another run
        self.env["GITHUB_RUN_ID"] = "4242"
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        self.assertNotIn("api repos/o/r/actions/runs/4242 ", self.read("calls") + " ")
        self.assertNotIn("/jobs", self.read("calls"))

    def test_pack_deltas_publishes_a_map_delta_against_the_published_map(self):
        """PACK_DELTAS set: a region already published whose new build shares most tiles also gets a
        small ".pmd" map delta (its published map is downloaded and diffed); the full map still goes up."""
        rid = "delhi-ncr"
        old_tiles = {tpm.tile_id(14, 100 + i, 200): tpm.body(i) for i in range(30)}
        new_tiles = dict(old_tiles)
        new_tiles[tpm.tile_id(14, 100, 200)] = tpm.body(9001)  # one tile changed → a tiny delta
        # The artifact's NEW map must be a real PMTiles archive (the delta tool diffs it).
        dd = os.path.join(self.d, "artifacts", "pack-a")
        os.makedirs(dd)
        tpm.write_pack(dd, rid)
        tpm.write_pmtiles(os.path.join(dd, f"{rid}.pmtiles"), new_tiles)
        out = os.path.join(dd, f"{rid}.region.json")
        p = subprocess.run([sys.executable, "-I", MANIFEST, "entry", "--id", rid, "--name", "Delhi",
                            "--bbox=1,2,3,4", "--version", "20261210", "--built-at", "2026-12-10T00:00:00Z",
                            "--base-url", BASE + "packs-latest/", "--packs-dir", dd, "--out", out],
                           capture_output=True, text=True)
        self.assertEqual(p.returncode, 0, p.stderr)
        os.makedirs(os.path.join(self.d, "zips"), exist_ok=True)
        with zipfile.ZipFile(os.path.join(self.d, "zips", "31.zip"), "w") as z:
            for f in os.listdir(dd):
                z.write(os.path.join(dd, f), f)
        size = sum(os.path.getsize(os.path.join(dd, f)) for f in os.listdir(dd))
        self.rows.append(f"31\tpack-a\tfalse\t{size}")
        # The previous published map: a real PMTiles sharing most tiles, as its content-named asset.
        prev = os.path.join(self.d, "prev.pmtiles")
        tpm.write_pmtiles(prev, old_tiles)
        prev_sha = sha(prev)
        prev_asset = tpm.pm.content_name(f"{rid}.pmtiles", prev_sha)
        os.makedirs(os.path.join(self.d, "release-assets", "packs-latest"))
        shutil.copy(prev, os.path.join(self.d, "release-assets", "packs-latest", prev_asset))
        # The live packs.json: delhi-ncr built earlier, its map at that published asset.
        published = tpm.read_json(out)
        published.update(built_at="2026-12-01T00:00:00Z", version="20261201")
        published["files"]["map"].update(bytes=os.path.getsize(prev), sha256=prev_sha,
                                         url=BASE + "packs-latest/" + prev_asset)
        with open(os.path.join(self.d, "old.region.json"), "w", encoding="utf-8") as f:
            json.dump(published, f)
        self.published_manifest(os.path.join(self.d, "old.region.json"))
        self.env["PACK_DELTAS"] = "1"
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        entry = tpm.read_json(os.path.join(self.cwd, "packs", f"{rid}.region.json"))
        d = entry["files"]["map"]["delta"]
        self.assertEqual(d["name"], f"{rid}.pmtiles.pmd")
        self.assertEqual(d["base"], prev_sha)  # diffed against exactly the published map
        self.assertLess(d["bytes"], entry["files"]["map"]["bytes"])
        asset = tpm.pm.content_name(d["name"], d["sha256"])
        self.assertEqual(d["url"], BASE + "packs-latest/" + asset)
        # The .pmd and the full map both went up, each under its own content name.
        self.assertIn(asset, self.uploaded().get("packs-latest", []))
        self.assertIn(tpm.pm.content_name(f"{rid}.pmtiles", entry["files"]["map"]["sha256"]),
                      self.uploaded().get("packs-latest", []))
        # Off by default: without PACK_DELTAS the published map is never downloaded and no delta is added.
        shutil.rmtree(os.path.join(self.cwd, "packs"), ignore_errors=True)
        del self.env["PACK_DELTAS"]
        open(os.path.join(self.d, "calls"), "w").close()  # the stub's call log is cumulative; start fresh
        rc, log = self.publish()
        self.assertEqual(rc, 0, log)
        self.assertNotIn("delta", tpm.read_json(os.path.join(self.cwd, "packs", f"{rid}.region.json"))["files"]["map"])
        self.assertNotIn(prev_asset, self.read("calls"))

    @unittest.skipIf(shutil.which("shellcheck") is None, "shellcheck is not installed")
    def test_shellcheck(self):
        for script in (SCRIPT, os.path.join(HERE, "check-publish-run.sh")):
            p = subprocess.run(["shellcheck", "-x", "-P", HERE, script], capture_output=True, text=True)
            self.assertEqual(p.returncode, 0, p.stdout + p.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)
