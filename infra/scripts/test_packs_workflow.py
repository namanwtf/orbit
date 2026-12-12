#!/usr/bin/env python3
"""Checks of .github/workflows/packs.yml: it parses, and the parts the world
catalog relies on are there. Uses PyYAML when installed (skipped otherwise).

    python3 -I infra/scripts/test_packs_workflow.py
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
WORKFLOW = os.path.join(os.path.dirname(os.path.dirname(HERE)), ".github", "workflows", "packs.yml")

try:
    import yaml
except ImportError:  # pragma: no cover
    yaml = None


# A stand-in gh for the publish steps: releases are folders under $FAKE_RELEASES
# (<tag>/<asset name>); asset ids are "<tag>:<name>"; every asset is old.
FAKE_GH = r'''#!@PYTHON@
import hashlib, json, os, re, shutil, sys
root = os.environ["FAKE_RELEASES"]
args = sys.argv[1:]

def assets(tag):
    d = os.path.join(root, tag)
    out = []
    for name in sorted(os.listdir(d)) if os.path.isdir(d) else []:
        data = open(os.path.join(d, name), "rb").read()
        out.append({"id": f"{tag}:{name}", "name": name, "size": len(data), "state": "uploaded",
                    "digest": "sha256:" + hashlib.sha256(data).hexdigest(), "created_at": "2026-01-01T00:00:00Z"})
    return out

if args[:2] == ["release", "view"]:
    sys.exit(0)
if args[:2] == ["release", "upload"]:
    tag, src = args[2], args[3]
    dst = os.path.join(root, tag, os.path.basename(src))
    if os.path.exists(dst) and "--clobber" not in args:
        sys.exit("asset under the same name already exists")
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copyfile(src, dst)
    sys.exit(0)
if args[:2] == ["release", "download"]:
    src = os.path.join(root, args[2], args[4])
    if not os.path.exists(src):
        sys.exit("no assets match the file pattern")
    shutil.copyfile(src, os.path.join(args[6], args[4]))
    sys.exit(0)
if args[0] == "api":
    method, path = args[2], args[3][len("repos/o/r/"):]
    body = json.load(sys.stdin) if "--input" in args else None
    m = re.match(r"releases/tags/(.+)$", path)
    if m:
        if not os.path.isdir(os.path.join(root, m.group(1))):
            sys.exit("gh: Not Found (HTTP 404)")
        print(json.dumps({"id": m.group(1)}))
        sys.exit(0)
    m = re.match(r"releases/(.+)/assets\?per_page=100&page=(\d+)$", path)
    if m:
        print(json.dumps(assets(m.group(1)) if m.group(2) == "1" else []))
        sys.exit(0)
    m = re.match(r"releases/assets/([^:]+):(.+)$", path)
    if m:
        f = os.path.join(root, m.group(1), m.group(2))
        if method == "DELETE":
            os.remove(f)
        elif method == "PATCH":
            os.rename(f, os.path.join(root, m.group(1), body["name"]))
        sys.exit(0)
sys.exit(f"unexpected gh {args}")
'''


@unittest.skipIf(yaml is None, "PyYAML is not installed")
class WorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(WORKFLOW, encoding="utf-8") as f:
            cls.wf = yaml.safe_load(f)
        cls.jobs = cls.wf["jobs"]

    def steps(self, job):
        return self.jobs[job]["steps"]

    def step(self, job, name):
        return next(s for s in self.steps(job) if s.get("name") == name)

    def test_triggers(self):
        on = self.wf.get("on", self.wf.get(True))  # YAML 1.1 reads a bare "on" as true
        scope = on["workflow_dispatch"]["inputs"]["scope"]
        for rid in ("amsterdam", "delhi-ncr", "tokyo", "nairobi", "sao-paulo", "mexico-city", "shenzhen"):
            self.assertIn(rid, scope["default"].split())
        self.assertTrue(scope["required"])
        # Where the extracts come from: a rerun can skip Geofabrik.
        source = on["workflow_dispatch"]["inputs"]["source"]
        self.assertEqual(source["type"], "choice")
        self.assertEqual(sorted(source["options"]), ["auto", "geofabrik", "osmfr"])
        self.assertEqual(source["default"], "auto")
        self.assertFalse(source.get("required", False))
        # Publishing an earlier run's packs, without building: optional, empty by default.
        publish_run = on["workflow_dispatch"]["inputs"]["publish_run"]
        self.assertEqual(publish_run["type"], "string")
        self.assertEqual(publish_run["default"], "")
        self.assertFalse(publish_run.get("required", False))
        # Scheduled and push runs have no inputs: auto.
        self.assertEqual(self.jobs["build"]["env"]["OSM_SOURCE"], "${{ inputs.source || 'auto' }}")
        # Daily rotation, not one weekly rebuild of everything.
        self.assertEqual(on["schedule"], [{"cron": "23 2 * * *"}])
        self.assertIn("rotation", self.step("plan", "Plan")["run"])

    def test_build_matrix(self):
        build = self.jobs["build"]
        self.assertEqual(build["needs"], "plan")
        self.assertFalse(build["strategy"]["fail-fast"])
        # Geofabrik asks heavy users to limit parallel downloads: one download
        # per job at a time, at most 8 jobs.
        self.assertLessEqual(build["strategy"]["max-parallel"], 8)
        self.assertLessEqual(build["timeout-minutes"], 360)
        self.assertEqual(build["strategy"]["matrix"]["batch"], "${{ fromJSON(needs.plan.outputs.batches) }}")
        self.assertIn("releases/download/", build["env"]["PACK_URL_BASE"])
        restore = self.step("build", "Restore OSM extracts")
        self.assertIn("matrix.batch.key", restore["with"]["key"])
        self.assertIn("needs.plan.outputs.week", restore["with"]["key"])
        self.assertEqual(self.step("build", "Save OSM extracts")["with"]["key"], restore["with"]["key"])
        self.assertEqual(self.step("build", "Upload packs")["if"], "${{ !cancelled() }}")
        # One artifact per job, even when jobs share an extract (and so the cache key).
        self.assertEqual(self.step("build", "Upload packs")["with"]["name"], "pack-${{ matrix.batch.artifact }}")
        # openstreetmap.fr fallback extracts are cached (and size-checked) with the others.
        self.assertIn("infra/data/sources/osmfr-*", restore["with"]["path"])
        self.assertIn("osmfr-*", self.step("build", "Check the extracts' size")["run"])
        self.assertIn("1500000000", self.step("build", "Check the extracts' size")["run"])
        # A region's clip leftovers (its polygon, its source record) are removed between regions.
        run = self.step("build", "Build and package")["run"]
        self.assertIn('"infra/data/osm/$r.source"', run)
        self.assertIn('"infra/data/osm/$r.poly"', run)
        # Every region is checked against the live packs.json, which comes before the build.
        self.assertEqual(build["env"]["PUBLISHED_MANIFEST"], "${{ github.workspace }}/infra/data/published/packs.json")
        self.assertEqual(build["env"]["PACK_ALLOW_SHRINK"], "${{ inputs.allow_shrink }}")
        names = [s.get("name") for s in build["steps"]]
        self.assertLess(names.index("Published manifest"), names.index("Build and package"))
        self.assertIn("exit 1", self.step("build", "Published manifest")["run"])
        # pack-index.jar and packs.json come once from the plan job, not from Gradle and the
        # release in every build job (Maven Central and GitHub rate-limit a hundred jobs).
        self.assertIn("packIndexJar", self.step("plan", "Build the search index writer")["run"])
        plan_uses = [st.get("uses", "") for st in self.jobs["plan"]["steps"]]
        self.assertTrue(any(u.startswith("gradle/actions/setup-gradle@") for u in plan_uses))
        self.assertIn("exit 1", self.step("plan", "Published manifest")["run"])
        self.assertNotIn("|| echo", self.step("plan", "Published manifest")["run"])
        # Geofabrik's index unreachable: the plan falls back to an earlier run's catalog on main.
        names_plan = [st.get("name") for st in self.jobs["plan"]["steps"]]
        self.assertLess(names_plan.index("World catalog"), names_plan.index("Earlier world catalog"))
        self.assertLess(names_plan.index("Earlier world catalog"), names_plan.index("Plan"))
        self.assertEqual(self.step("plan", "World catalog")["id"], "catalog")
        earlier = self.step("plan", "Earlier world catalog")
        self.assertEqual(earlier["if"], "steps.catalog.outcome != 'success'")
        self.assertIn('head_branch == "main"', earlier["run"])
        self.assertIn("(.regions | length) > 0", earlier["run"])
        self.assertEqual(self.jobs["plan"]["permissions"], {"contents": "read", "actions": "read"})
        self.assertIn("--retry-all-errors", self.step("plan", "World catalog")["run"])
        kept = self.step("plan", "Keep the shared files for the build jobs")["with"]
        self.assertEqual(kept["name"], "shared")
        self.assertIn("packages/search-core/build/libs/pack-index.jar", kept["path"])
        self.assertIn("infra/data/published/", kept["path"])
        self.assertEqual(self.step("build", "Shared files from the plan")["with"]["name"], "shared")
        self.assertLess(names.index("Shared files from the plan"), names.index("Published manifest"))
        self.assertNotIn("gradlew", json.dumps(build))
        self.assertNotIn("gh release download", json.dumps(build))
        on = self.wf.get("on", self.wf.get(True))
        self.assertEqual(on["workflow_dispatch"]["inputs"]["allow_shrink"]["default"], "")
        # Regions rebuilt with their published transit file kept as it is: the input, else the
        # PACKS_KEEP_TRANSIT variable, else delhi-ncr (its published timetables come from a feed
        # whose licence is not on the open-licence list, so no run may drop them).
        keep = on["workflow_dispatch"]["inputs"]["keep_transit"]
        self.assertEqual((keep["type"], keep["default"]), ("string", ""))
        self.assertFalse(keep.get("required", False))
        self.assertEqual(build["env"]["PACK_KEEP_TRANSIT"],
                         "${{ inputs.keep_transit || vars.PACKS_KEEP_TRANSIT || 'delhi-ncr' }}")
        self.assertEqual(self.step("plan", "Plan")["env"]["KEEP_TRANSIT"], "${{ inputs.keep_transit }}")
        self.assertIn(".carried_over", self.step("build", "Build and package")["run"])
        self.assertIn("test_region_checks.py", self.step("plan", "Test the manifest tool and the world catalog")["run"])

    def test_publish(self):
        pub = self.jobs["publish"]
        # actions: read to download the pack artifacts through the API (this run's or publish_run's).
        self.assertEqual(pub["permissions"], {"contents": "write", "actions": "read"})
        self.assertIn("!cancelled()", pub["if"])
        self.assertIn("github.event_name != 'push'", pub["if"])
        text = json.dumps(pub)
        self.assertIn("packs_manifest.py merge", text)
        # The packs are NOT downloaded all at once (a whole-world run does not fit on the disk):
        # publish-packs.sh takes one artifact at a time.
        for s in pub["steps"]:
            if "download-artifact" in s.get("uses", ""):
                self.assertEqual(s["with"]["name"], "catalog")
                self.assertNotIn("pattern", s["with"])
        names = [s.get("name") for s in pub["steps"]]
        upload = self.step("publish", "Upload region files")
        self.assertIn("./infra/scripts/publish-packs.sh --run \"$RUN\"", upload["run"])
        self.assertEqual(upload["env"]["RUN"], "${{ steps.source.outputs.run }}")
        self.assertIn("left_out=true", upload["run"])
        self.assertEqual(self.step("publish", "Report regions left out")["if"],
                         "steps.upload.outputs.left_out == 'true' || steps.manifest.outputs.left_out == 'true'")
        # Disk freed (as in the build jobs) before anything is downloaded.
        def commands(job):
            return [ln for ln in self.step(job, "Free disk space")["run"].splitlines() if not ln.startswith("#")]
        self.assertEqual(commands("publish"), commands("build"))
        self.assertLess(names.index("Free disk space"), names.index("Upload region files"))
        # The catalog marks split regions "superseded_by" their parts; it comes from the source run.
        catalog = self.step("publish", "World catalog")
        self.assertEqual(catalog["with"]["name"], "catalog")
        self.assertEqual(catalog["with"]["run-id"], "${{ steps.source.outputs.run }}")
        self.assertLess(names.index("Source run"), names.index("World catalog"))
        self.assertLess(names.index("World catalog"), names.index("Publish the manifest"))
        manifest = self.step("publish", "Publish the manifest")["run"]
        self.assertIn("--catalog infra/data/catalog/catalog.json", manifest)
        # The region files were checked before upload; they are not on the disk any more.
        self.assertIn("packs_manifest.py validate packs/packs.json --lenient\n", manifest)
        self.assertNotIn("--files-dir", manifest)
        # Region files are uploaded before the manifest.
        self.assertLess(names.index("Upload region files"), names.index("Publish the manifest"))
        # The offline region index is generated from the published manifest and uploaded, so it
        # stays in step with the catalogue (apps bundle a copy of it).
        self.assertIn("packs_manifest.py index", text)
        index_step = self.step("publish", "Publish the offline region index")
        self.assertIn("packs_manifest.py index --manifest packs/packs.json", index_step["run"])
        self.assertIn("region-index.json", index_step["run"])
        self.assertLess(names.index("Publish the manifest"), names.index("Publish the offline region index"))
        # Releases are made through the helper (with retries), before anything is uploaded to them.
        self.assertNotIn("gh release create", text)
        with open(os.path.join(HERE, "publish-packs.sh"), encoding="utf-8") as f:
            script = f.read()
        self.assertNotIn("gh release create", script)
        self.assertIn("gh-release-ensure.sh", script)
        self.assertLess(names.index("Release notes"), names.index("Upload region files"))
        notes = self.step("publish", "Release notes")["run"]
        self.assertIn("Offline region packs for the Orbit apps", notes)
        self.assertIn("Map data © OpenStreetMap contributors", notes)

    def test_manifest_is_published_under_a_lock(self):
        """Concurrent publishes: the read-merge-upload runs under a git-ref lock, released whatever
        happens; packs.json is never deleted before its replacement is up; old files are removed
        only when neither the new nor the replaced manifest names them."""
        names = [s.get("name") for s in self.steps("publish")]
        order = ["Upload region files", "Lock the manifest", "Publish the manifest",
                 "Publish the offline region index", "Remove files no manifest names", "Unlock the manifest",
                 "Report regions left out"]
        self.assertEqual([n for n in names if n in order], order)
        lock = self.step("publish", "Lock the manifest")
        self.assertEqual(lock["id"], "lock")
        self.assertIn("release_assets.py lock --ref refs/locks/packs-manifest", lock["run"])
        stale = int(re.search(r"--stale-minutes (\d+)", lock["run"]).group(1))
        wait = int(re.search(r"--wait-minutes (\d+)", lock["run"]).group(1))
        self.assertGreater(lock["timeout-minutes"], wait)
        unlock = self.step("publish", "Unlock the manifest")
        self.assertIn("always()", unlock["if"])
        self.assertIn("steps.lock.outputs.sha", unlock["if"])
        self.assertIn("release_assets.py unlock --ref refs/locks/packs-manifest", unlock["run"])
        # The locked steps finish before the lock counts as abandoned (another run would take it over).
        locked = ["Publish the manifest", "Publish the offline region index", "Remove files no manifest names"]
        held = sum(self.step("publish", n)["timeout-minutes"] for n in locked)
        self.assertLess(held, stale)
        # And all of it fits after the last upload starts (280 minutes) within the job's time.
        self.assertLessEqual(280 + lock["timeout-minutes"] + held, self.jobs["publish"]["timeout-minutes"])
        # No job-level concurrency on publish (it would cancel queued publishes).
        self.assertNotIn("concurrency", self.jobs["publish"])
        manifest = self.step("publish", "Publish the manifest")
        self.assertEqual(manifest["id"], "manifest")
        run = manifest["run"]
        self.assertIn("release_assets.py fetch --tag \"$RELEASE_TAG\" --name packs.json", run)
        self.assertIn("release_assets.py present", run)
        self.assertIn("release_assets.py put --tag \"$RELEASE_TAG\" --file packs/packs.json\n", run)
        self.assertIn("--applied-out applied.txt", run)
        text = json.dumps(self.jobs["publish"])
        self.assertNotIn("--clobber", text)  # nothing in the publish job overwrites an asset in place
        prune = self.step("publish", "Remove files no manifest names")
        self.assertIn("--keep packs/packs.json --keep base/packs.json", prune["run"])
        self.assertIn("--min-age-hours 6", prune["run"])
        self.assertTrue(prune.get("continue-on-error"))
        # Files of a publish still running are younger than 6 hours: the job cannot run longer.
        self.assertLess(self.jobs["publish"]["timeout-minutes"], 6 * 60)
        self.assertIn("put --tag \"$RELEASE_TAG\" --file packs/region-index.json",
                      self.step("publish", "Publish the offline region index")["run"])
        self.assertIn("test_release_assets.py", self.step("plan", "Test the manifest tool and the world catalog")["run"])

    def test_manifest_and_prune_steps_run(self):
        """The "Publish the manifest" and "Remove files no manifest names" steps as written in the
        workflow, against a stand-in gh holding releases as folders: a region whose files are not
        all in their release is left out, the newer build replaces the published one, and old
        files go only once neither the new nor the replaced manifest names them."""
        import importlib.util
        spec = importlib.util.spec_from_file_location("tpm", os.path.join(HERE, "test_packs_manifest.py"))
        tpm = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(tpm)
        pm = tpm.pm
        base_url = "https://github.com/o/r/releases/download/"
        with tempfile.TemporaryDirectory() as d:
            bin_dir, rel, work, build = (os.path.join(d, x) for x in ("bin", "releases", "work", "build"))
            for x in (bin_dir, rel, work, build):
                os.makedirs(x)
            os.makedirs(os.path.join(work, "infra"))
            os.symlink(HERE, os.path.join(work, "infra", "scripts"))
            with open(os.path.join(bin_dir, "gh"), "w", encoding="utf-8") as f:
                f.write(FAKE_GH.replace("@PYTHON@", sys.executable))
            with open(os.path.join(bin_dir, "sleep"), "w", encoding="utf-8") as f:
                f.write("#!/bin/sh\nexit 0\n")
            for x in ("gh", "sleep"):
                os.chmod(os.path.join(bin_dir, x), 0o755)

            def put_asset(tag, name, src):
                os.makedirs(os.path.join(rel, tag), exist_ok=True)
                shutil.copyfile(src, os.path.join(rel, tag, name))

            def build_region(rid, release, built_at, upload=True):
                """A built region entry with content-addressed urls; its files uploaded unless told not to.
                Features and routing carry gzip and xz copies, as package-region.sh publishes them."""
                out = os.path.join(build, f"{rid}-{built_at[:10]}")
                os.makedirs(out)
                tpm.write_pack(out, rid)
                with open(os.path.join(out, f"{rid}-search.json"), "a", encoding="utf-8") as f:
                    f.write(" " * len(built_at.split("T")[0]) + built_at[8:10] * 3)  # other bytes per build
                copies = []
                for kind, name in (("features", f"{rid}-features.json"), ("routing", f"{rid}-valhalla.tar")):
                    with open(os.path.join(out, name), "rb") as f:
                        data = f.read()
                    with open(os.path.join(out, name + ".gz"), "wb") as f:
                        f.write(tpm.gzip.compress(data, compresslevel=9, mtime=0))
                    with open(os.path.join(out, name + ".xz"), "wb") as f:
                        f.write(tpm.lzma.compress(data, format=tpm.lzma.FORMAT_XZ))
                    copies += ["--gzip", kind, "--xz", kind]
                path = os.path.join(out, f"{rid}.region.json")
                rc, err = tpm.run("entry", "--id", rid, "--name", rid.title(), "--bbox=1,2,3,4", "--version",
                                  "20261201", "--built-at", built_at, "--base-url", base_url + release,
                                  "--packs-dir", out, "--out", path, *copies)
                self.assertEqual(rc, 0, err)
                entry = json.load(open(path, encoding="utf-8"))
                for f in entry["files"].values():
                    for d in (f, f.get("gzip"), f.get("xz")):
                        if not d:
                            continue
                        asset = pm.content_name(d["name"], d["sha256"])
                        if upload:
                            put_asset(release, asset, os.path.join(out, d["name"]))
                        d["url"] = base_url + release + "/" + asset
                with open(path, "w", encoding="utf-8") as fh:
                    json.dump(entry, fh)
                return path, entry

            # Published: Kenya with the plain names of before, and Amsterdam.
            k0 = os.path.join(build, "k0")
            os.makedirs(k0)
            tpm.write_pack(k0, "kenya")
            rc, err = tpm.run("entry", "--id", "kenya", "--name", "Kenya", "--bbox=1,2,3,4", "--version", "20261120",
                              "--built-at", "2026-11-20T00:00:00Z", "--base-url", base_url + "packs-africa",
                              "--packs-dir", k0, "--out", os.path.join(k0, "kenya.region.json"))
            self.assertEqual(rc, 0, err)
            for name in os.listdir(k0):
                if not name.endswith(".region.json"):
                    put_asset("packs-africa", name, os.path.join(k0, name))
            _, ams = build_region("amsterdam", "packs-latest", "2026-11-25T00:00:00Z")
            first = {"v": 2, "generated": "2026-11-25T00:00:00Z",
                     "regions": [ams, json.load(open(os.path.join(k0, "kenya.region.json"), encoding="utf-8"))]}
            with open(os.path.join(d, "first.json"), "w", encoding="utf-8") as f:
                json.dump(first, f)
            put_asset("packs-latest", "packs.json", os.path.join(d, "first.json"))

            env = dict(os.environ, PATH=bin_dir + os.pathsep + os.environ["PATH"], FAKE_RELEASES=rel,
                       GH_REPO="o/r", GH_TOKEN="x", RELEASE_TAG="packs-latest", GITHUB_SHA="abc",
                       RELEASE_BACKOFF_SECONDS="0", RELEASE_ATTEMPTS="2",
                       GITHUB_OUTPUT=os.path.join(d, "out"), GITHUB_STEP_SUMMARY=os.path.join(d, "summary"))

            def publish(*entries):
                for x in ("packs", "base", "check"):
                    shutil.rmtree(os.path.join(work, x), ignore_errors=True)
                os.makedirs(os.path.join(work, "packs"))
                with open(os.path.join(work, "entries.txt"), "w", encoding="utf-8") as f:
                    f.write("".join(e + "\n" for e in entries))
                open(env["GITHUB_OUTPUT"], "w").close()
                logs = []
                for name in ("Publish the manifest", "Remove files no manifest names"):
                    p = subprocess.run(["bash", "-e", "-c", self.step("publish", name)["run"]], cwd=work, env=env,
                                       capture_output=True, text=True)
                    self.assertEqual(p.returncode, 0, f"{name}: {p.stdout}{p.stderr}")
                    logs.append(p.stdout + p.stderr)
                with open(os.path.join(rel, "packs-latest", "packs.json"), encoding="utf-8") as f:
                    published = {r["id"]: r for r in json.load(f)["regions"]}
                with open(env["GITHUB_OUTPUT"], encoding="utf-8") as f:
                    return published, f.read(), "\n".join(logs)

            # Run 1: Kenya rebuilt (files uploaded), the upload of Ghana's routing xz copy failed (not in its release).
            k1_path, k1 = build_region("kenya", "packs-africa", "2026-12-01T00:00:00Z")
            gh_path, gh_entry = build_region("ghana", "packs-africa", "2026-12-01T00:00:00Z")
            os.remove(os.path.join(rel, "packs-africa", gh_entry["files"]["routing"]["xz"]["url"].rsplit("/", 1)[1]))
            published, outputs, log = publish(k1_path, gh_path)
            self.assertIn("left_out=true", outputs)
            self.assertIn("::error title=ghana::", log)
            self.assertEqual(sorted(published), ["amsterdam", "kenya"])
            self.assertEqual(published["kenya"], k1)
            self.assertEqual(published["amsterdam"], ams)
            africa = sorted(os.listdir(os.path.join(rel, "packs-africa")))
            self.assertIn("kenya.pmtiles", africa)  # the replaced manifest still names it
            self.assertNotIn("packs.json.next", os.listdir(os.path.join(rel, "packs-latest")))
            self.assertIn("packs.json.gz", os.listdir(os.path.join(rel, "packs-latest")))
            # Ghana's uploaded files are named by no manifest: removed (the stand-in makes every file old).
            self.assertFalse([n for n in africa if n.startswith("ghana")], africa)
            # Run 2: Kenya again. Its plain-named files of before are named by neither manifest now.
            k2_path, k2 = build_region("kenya", "packs-africa", "2026-12-02T00:00:00Z")
            published, outputs, log = publish(k2_path)
            self.assertNotIn("left_out", outputs)
            self.assertEqual(published["kenya"], k2)
            africa = sorted(os.listdir(os.path.join(rel, "packs-africa")))
            self.assertNotIn("kenya.pmtiles", africa)
            def assets(e):
                return [d["url"].rsplit("/", 1)[1] for f in e["files"].values() for d in (f, f.get("gzip"), f.get("xz")) if d]

            want = sorted({a for e in (k1, k2) for a in assets(e)})
            self.assertEqual(africa, want)
            # The xz copies of features and routing stay, as their gzip copies do.
            for kind in ("features", "routing"):
                self.assertIn(k2["files"][kind]["xz"]["url"].rsplit("/", 1)[1], africa)
            self.assertEqual(sorted(os.listdir(os.path.join(rel, "packs-latest"))),
                             sorted(["packs.json", "packs.json.gz"] + assets(ams)))
            # Run 3: an older build of Kenya (publish_run of an earlier run) does not replace the newer one.
            published, outputs, log = publish(k1_path)
            self.assertEqual(published["kenya"], k2)
            self.assertIn("kenya: skipped", log)

    def test_kept_transit_stays_published(self):
        """A region rebuilt with keep_transit, through "Publish the manifest" and "Remove files no
        manifest names" as written in the workflow: its new files replace the published ones, while its
        published transit file (a plain-named asset) stays in the manifest and in the release, run after
        run, and is never uploaded again."""
        import importlib.util
        spec = importlib.util.spec_from_file_location("tpm", os.path.join(HERE, "test_packs_manifest.py"))
        tpm = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(tpm)
        base_url = "https://github.com/o/r/releases/download/"
        with tempfile.TemporaryDirectory() as d:
            bin_dir, rel, work = (os.path.join(d, x) for x in ("bin", "releases", "work"))
            for x in (bin_dir, os.path.join(rel, "packs-latest"), work):
                os.makedirs(x)
            os.makedirs(os.path.join(work, "infra"))
            os.symlink(HERE, os.path.join(work, "infra", "scripts"))
            with open(os.path.join(bin_dir, "gh"), "w", encoding="utf-8") as f:
                f.write(FAKE_GH.replace("@PYTHON@", sys.executable))
            with open(os.path.join(bin_dir, "sleep"), "w", encoding="utf-8") as f:
                f.write("#!/bin/sh\nexit 0\n")
            for x in ("gh", "sleep"):
                os.chmod(os.path.join(bin_dir, x), 0o755)
            latest = os.path.join(rel, "packs-latest")

            # Published: Delhi NCR with transit, every file under its plain name (as it is today).
            first = os.path.join(d, "first")
            os.makedirs(first)
            tpm.write_pack(first, "delhi-ncr", transit=True)
            rc, err = tpm.run("entry", "--id", "delhi-ncr", "--name", "Delhi NCR", "--bbox=76.8,28.3,77.6,28.9",
                              "--version", "20261207", "--built-at", "2026-12-07T03:02:03Z", "--transit",
                              "--base-url", base_url + "packs-latest", "--packs-dir", first,
                              "--out", os.path.join(d, "first.region.json"))
            self.assertEqual(rc, 0, err)
            for name in os.listdir(first):
                shutil.copyfile(os.path.join(first, name), os.path.join(latest, name))
            old = json.load(open(os.path.join(d, "first.region.json"), encoding="utf-8"))
            with open(os.path.join(latest, "packs.json"), "w", encoding="utf-8") as f:
                json.dump({"v": 2, "generated": "2026-12-07T04:00:00Z", "regions": [old]}, f)
            transit_bytes = open(os.path.join(latest, "delhi-ncr-transit.bin"), "rb").read()

            env = dict(os.environ, PATH=bin_dir + os.pathsep + os.environ["PATH"], FAKE_RELEASES=rel,
                       GH_REPO="o/r", GH_TOKEN="x", RELEASE_TAG="packs-latest", GITHUB_SHA="abc",
                       RELEASE_BACKOFF_SECONDS="0", RELEASE_ATTEMPTS="2",
                       GITHUB_OUTPUT=os.path.join(d, "out"), GITHUB_STEP_SUMMARY=os.path.join(d, "summary"))

            def rebuild(day):
                """A build keeping the published transit (entry --keep-published against the live
                packs.json), its files uploaded as publish-packs.sh does (packs_manifest.py assets);
                then the workflow's manifest and prune steps. Returns (published region, its entry)."""
                out = os.path.join(d, f"build-{day}")
                os.makedirs(out)
                tpm.write_pack(out, "delhi-ncr")
                with open(os.path.join(out, "delhi-ncr-search.json"), "a", encoding="utf-8") as f:
                    f.write(" " * day)  # other bytes per build
                live = os.path.join(d, f"live-{day}.json")
                shutil.copyfile(os.path.join(latest, "packs.json"), live)
                entry = os.path.join(out, "delhi-ncr.region.json")
                rc, err = tpm.run("entry", "--id", "delhi-ncr", "--name", "Delhi NCR", "--bbox=76.8,28.3,77.6,28.9",
                                  "--version", f"202612{day:02d}", "--built-at", f"2026-12-{day:02d}T10:00:00Z",
                                  "--keep-published", "transit", "--published", live,
                                  "--base-url", base_url + "packs-latest", "--packs-dir", out, "--out", entry)
                self.assertEqual(rc, 0, err)
                rc, err = tpm.run("assets", "--files-dir", out, "--default-release", "packs-latest", "--verify",
                                  "--content-names", "--download-base", base_url, "--entries-out-dir",
                                  os.path.join(out, "entries"), "--published", live,
                                  "--out-tsv", os.path.join(out, "assets.tsv"),
                                  "--out-entries", os.path.join(out, "ok.txt"), entry)
                self.assertEqual(rc, 0, err)
                with open(os.path.join(out, "assets.tsv"), encoding="utf-8") as f:
                    rows = [line.rstrip("\n").split("\t") for line in f]
                self.assertFalse([r for r in rows if "transit" in r[2]], rows)
                for tag, path, asset, _ in rows:
                    shutil.copyfile(path, os.path.join(rel, tag, asset))
                for x in ("packs", "base", "check"):
                    shutil.rmtree(os.path.join(work, x), ignore_errors=True)
                os.makedirs(os.path.join(work, "packs"))
                shutil.copyfile(os.path.join(out, "ok.txt"), os.path.join(work, "entries.txt"))
                open(env["GITHUB_OUTPUT"], "w").close()
                for name in ("Publish the manifest", "Remove files no manifest names"):
                    p = subprocess.run(["bash", "-e", "-c", self.step("publish", name)["run"]], cwd=work, env=env,
                                       capture_output=True, text=True)
                    self.assertEqual(p.returncode, 0, f"{name}: {p.stdout}{p.stderr}")
                with open(os.path.join(latest, "packs.json"), encoding="utf-8") as f:
                    region = json.load(f)["regions"][0]
                return region, json.load(open(os.path.join(out, "entries", "delhi-ncr.region.json"), encoding="utf-8"))

            r1, e1 = rebuild(11)
            self.assertEqual(r1, e1)
            self.assertEqual(r1["version"], "20261211")
            self.assertNotIn("carried_over", r1)
            self.assertEqual(r1["files"]["transit"], old["files"]["transit"])
            self.assertNotEqual(r1["files"]["search"]["sha256"], old["files"]["search"]["sha256"])
            # The replaced manifest still names the plain-named files: they stay for now.
            self.assertIn("delhi-ncr.pmtiles", os.listdir(latest))
            r2, _ = rebuild(12)
            self.assertEqual(r2["files"]["transit"], old["files"]["transit"])
            names = sorted(os.listdir(latest))
            # Named by neither manifest now: the old plain-named map is removed; the transit file stays,
            # under its plain name, with the same bytes, and no other transit asset was uploaded.
            self.assertNotIn("delhi-ncr.pmtiles", names)
            self.assertEqual([n for n in names if "transit" in n], ["delhi-ncr-transit.bin"])
            self.assertEqual(open(os.path.join(latest, "delhi-ncr-transit.bin"), "rb").read(), transit_bytes)

    def test_publish_run_skips_the_build(self):
        """publish_run: plan (and so build) are skipped; publish runs on the earlier run's artifacts."""
        self.assertIn("!inputs.publish_run", self.jobs["plan"]["if"])
        self.assertEqual(self.jobs["build"]["needs"], "plan")
        self.assertIn("inputs.publish_run ||", self.jobs["publish"]["if"])
        self.assertIn("inputs.publish_run", self.wf["concurrency"]["group"])
        self.assertIn("inputs.scope || 'default'", self.wf["concurrency"]["group"])

    def run_source_step(self, publish_run, accept=True):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(os.path.join(d, "bin"))
            # The step asks infra/scripts/check-publish-run.sh (tested in its own
            # file) whether another run may be published; stand in for it here.
            os.makedirs(os.path.join(d, "infra", "scripts"))
            check = os.path.join(d, "infra", "scripts", "check-publish-run.sh")
            with open(check, "w", encoding="utf-8") as f:
                if accept:
                    f.write('#!/usr/bin/env bash\necho "run $1 (workflow_dispatch on main, builds succeeded)"\n')
                else:
                    f.write('#!/usr/bin/env bash\necho "::error::run $1 is not a Region packs run of this repository on main"\nexit 1\n')
            os.chmod(check, 0o755)
            with open(os.path.join(d, "bin", "gh"), "w", encoding="utf-8") as f:
                f.write("#!/usr/bin/env bash\necho '.github/workflows/packs.yml #12 (workflow_dispatch, "
                        "completed failure, 2026-12-05T15:20:00Z)'\n")
            os.chmod(os.path.join(d, "bin", "gh"), 0o755)
            out = os.path.join(d, "out")
            env = {"PATH": os.path.join(d, "bin") + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"),
                   "PUBLISH_RUN": publish_run, "GITHUB_RUN_ID": "900", "GH_REPO": "o/r",
                   "GITHUB_SERVER_URL": "https://github.com", "GITHUB_OUTPUT": out,
                   "GITHUB_STEP_SUMMARY": os.path.join(d, "summary")}
            p = subprocess.run(["bash", "-c", self.step("publish", "Source run")["run"]], cwd=d, env=env,
                               capture_output=True, text=True)
            run = ""
            if os.path.exists(out):
                with open(out, encoding="utf-8") as f:
                    run = f.read().strip().removeprefix("run=")
            return p.returncode, run, p.stdout + p.stderr

    def test_source_run_step(self):
        self.assertEqual(self.run_source_step("")[:2], (0, "900"))
        rc, run, log = self.run_source_step(" 47534443466 ")
        self.assertEqual((rc, run), (0, "47534443466"), log)
        self.assertIn("Publishing the packs of run 47534443466", log)
        self.assertNotIn("::warning", log)
        rc, run, log = self.run_source_step("https://github.com/o/r/actions/runs/47534443466/job/1")
        self.assertEqual((rc, run), (0, "47534443466"), log)
        rc, run, log = self.run_source_step("latest")
        self.assertEqual(rc, 1)
        self.assertIn("publish_run must be a run id", log)
        rc, run, log = self.run_source_step("47534443466", accept=False)
        self.assertEqual((rc, run), (1, ""), log)
        self.assertIn("is not a Region packs run", log)

    def test_shell_steps_parse(self):
        for job, spec in self.jobs.items():
            for s in spec["steps"]:
                if "run" not in s:
                    continue
                with tempfile.NamedTemporaryFile("w", suffix=".sh", delete=False) as f:
                    f.write(re.sub(r"\$\{\{[^}]*\}\}", "X", s["run"]))
                try:
                    p = subprocess.run(["bash", "-n", f.name], capture_output=True, text=True)
                finally:
                    os.unlink(f.name)
                self.assertEqual(p.returncode, 0, f"{job} / {s.get('name')}: {p.stderr}")

    def run_plan_step(self, scope, edit_catalog=None, keep_transit=None):
        """Runs the plan job's "Plan" step as written in the workflow, on a
        catalog built from the fixture index (the extract-size lookup, the
        only network call, is stubbed). Returns (exit status, outputs, log)."""
        with tempfile.TemporaryDirectory() as d:
            scripts = os.path.join(d, "infra", "scripts")
            os.makedirs(scripts)
            os.symlink(os.path.join(os.path.dirname(HERE), "regions"), os.path.join(d, "infra", "regions"))
            with open(os.path.join(scripts, "world_catalog.py"), "w", encoding="utf-8") as f:
                f.write("import json, runpy, sys\n"
                        "if sys.argv[1] == 'sizes':\n"
                        "    out = sys.argv[sys.argv.index('--out') + 1]\n"
                        "    json.dump({}, open(out, 'w'))\n"
                        "    sys.exit(0)\n"
                        f"sys.argv[0] = {os.path.join(HERE, 'world_catalog.py')!r}\n"
                        "runpy.run_path(sys.argv[0], run_name='__main__')\n")
            catalog = os.path.join(d, "infra", "data", "catalog")
            p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "world_catalog.py"), "build", "--index",
                                os.path.join(HERE, "fixtures", "geofabrik-index-v1.json"), "--polys",
                                os.path.join(HERE, "fixtures", "polys"), "--reserved",
                                os.path.join(d, "infra", "regions"), "--out-dir", catalog],
                               capture_output=True, text=True)
            self.assertEqual(p.returncode, 0, p.stderr)
            if edit_catalog:
                edit_catalog(catalog)
            out, summary = os.path.join(d, "out.txt"), os.path.join(d, "summary.md")
            env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "EVENT": "workflow_dispatch",
                   "INPUT_SCOPE": scope, "SCHEDULE_SCOPE": "", "DEFAULT_SCOPE": "amsterdam",
                   "GITHUB_OUTPUT": out, "GITHUB_STEP_SUMMARY": summary}
            if keep_transit is not None:
                env["KEEP_TRANSIT"] = keep_transit
            p = subprocess.run(["bash", "-c", self.step("plan", "Plan")["run"]], cwd=d, env=env,
                               capture_output=True, text=True)
            outputs = {}
            if os.path.exists(out):
                with open(out, encoding="utf-8") as f:
                    outputs = dict(line.rstrip("\n").split("=", 1) for line in f if "=" in line)
            return p.returncode, outputs, p.stdout + p.stderr

    @unittest.skipIf(shutil.which("jq") is None, "jq is not installed")
    def test_plan_step_ids(self):
        scope = ("catalog:asia/india catalog:asia/japan catalog:europe/netherlands catalog:africa/kenya "
                 "catalog:south-america/brazil catalog:north-america/mexico")
        rc, outputs, log = self.run_plan_step(scope)
        self.assertEqual(rc, 0, log)
        ids = [rid for b in json.loads(outputs["batches"]) for rid in b["ids"].split()]
        provinces = ["netherlands-" + p for p in ("drenthe", "flevoland", "friesland", "gelderland", "groningen",
                                                  "limburg", "noord-brabant", "noord-holland", "overijssel",
                                                  "utrecht", "zeeland", "zuid-holland")]
        # Kanto by prefecture (BORDER_SPLITS, from the committed borders), as the workflow builds the catalog.
        kanto = ["japan-kanto-" + p for p in ("chiba", "gunma", "ibaraki", "kanagawa", "saitama", "tochigi",
                                              "tokyo")]
        self.assertEqual(ids, ["india-northern-zone", "india-southern-zone", "japan-hokkaido", *kanto,
                               *provinces, "kenya", "brazil-sudeste", "brazil-sul", "mexico"])
        self.assertEqual(outputs["count"], "26")
        # Every job uploads under its own artifact name; Kanto's parts share one download cache key.
        batches = json.loads(outputs["batches"])
        self.assertEqual(len({b["artifact"] for b in batches}), len(batches))
        self.assertEqual(len({b["key"] for b in batches if b["ids"].startswith("japan-kanto-")}), 1)
        rc, outputs, log = self.run_plan_step("catalog:asia/china")
        self.assertEqual(rc, 0, log)
        ids = sorted(rid for b in json.loads(outputs["batches"]) for rid in b["ids"].split())
        self.assertEqual(len(ids), 33)
        self.assertIn("china-guangdong", ids)
        self.assertIn("hong-kong", ids)
        self.assertIn("macau", ids)

    @unittest.skipIf(shutil.which("jq") is None, "jq is not installed")
    def test_plan_step_warns_about_keep_transit_regions_it_does_not_build(self):
        rc, outputs, log = self.run_plan_step("delhi-ncr amsterdam", keep_transit="delhi-ncr tokyo")
        self.assertEqual(rc, 0, log)
        self.assertIn("::warning::keep_transit names tokyo, which this run does not build", log)
        self.assertNotIn("keep_transit names delhi-ncr", log)
        rc, outputs, log = self.run_plan_step("delhi-ncr", keep_transit="")
        self.assertEqual(rc, 0, log)
        self.assertNotIn("keep_transit", log)

    @unittest.skipIf(shutil.which("jq") is None, "jq is not installed")
    def test_plan_step_refuses_doubled_ids(self):
        def double_kenya(catalog):
            path = os.path.join(catalog, "catalog.json")
            with open(path, encoding="utf-8") as f:
                cat = json.load(f)
            for r in cat["regions"]:
                if r["id"] == "kenya":
                    r["id"] = "kenya-kenya"
            with open(path, "w", encoding="utf-8") as f:
                json.dump(cat, f)
            os.rename(os.path.join(catalog, "regions", "kenya.env"), os.path.join(catalog, "regions", "kenya-kenya.env"))

        rc, outputs, log = self.run_plan_step("catalog:africa/kenya", double_kenya)
        self.assertNotEqual(rc, 0)
        self.assertIn("kenya-kenya: the id ends with 'kenya' twice", log)
        self.assertNotIn("batches", outputs)

    def test_scripts_named_in_the_workflow_exist(self):
        text = json.dumps(self.wf)
        for script in set(re.findall(r"infra/scripts/([a-z_\-]+\.(?:py|sh))", text)):
            self.assertTrue(os.path.isfile(os.path.join(HERE, script)), script)


if __name__ == "__main__":
    unittest.main(verbosity=2)
