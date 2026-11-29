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

    def test_publish(self):
        pub = self.jobs["publish"]
        self.assertEqual(pub["permissions"], {"contents": "write"})
        self.assertIn("!cancelled()", pub["if"])
        text = json.dumps(pub)
        self.assertIn("packs_manifest.py assets", text)
        self.assertIn("packs_manifest.py merge", text)
        # Region files are uploaded before the manifest.
        names = [s.get("name") for s in pub["steps"]]
        self.assertLess(names.index("Upload region files"), names.index("Publish the manifest"))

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
        self.assertEqual(ids, ["india-northern-zone", "india-southern-zone", "japan-hokkaido", "japan-kanto",
                               "netherlands", "kenya", "brazil-sudeste", "brazil-sul", "mexico"])
        self.assertEqual(outputs["count"], "9")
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
