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
        on = self.wf.get("on", self.wf.get(True))
        self.assertEqual(on["workflow_dispatch"]["inputs"]["allow_shrink"]["default"], "")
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
        self.assertEqual(self.step("publish", "Report regions left out")["if"], "steps.upload.outputs.left_out == 'true'")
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
        self.assertIn("packs_manifest.py validate packs/packs.json\n", manifest)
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

    def test_publish_run_skips_the_build(self):
        """publish_run: plan (and so build) are skipped; publish runs on the earlier run's artifacts."""
        self.assertIn("!inputs.publish_run", self.jobs["plan"]["if"])
        self.assertEqual(self.jobs["build"]["needs"], "plan")
        self.assertIn("inputs.publish_run ||", self.jobs["publish"]["if"])
        self.assertIn("inputs.publish_run", self.wf["concurrency"]["group"])
        self.assertIn("inputs.scope || 'default'", self.wf["concurrency"]["group"])

    def run_source_step(self, publish_run):
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(os.path.join(d, "bin"))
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

    def run_plan_step(self, scope, edit_catalog=None):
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
