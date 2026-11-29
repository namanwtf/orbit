#!/usr/bin/env python3
"""Checks of .github/workflows/packs.yml: it parses, and the parts the world
catalog relies on are there. Uses PyYAML when installed (skipped otherwise).

    python3 -I infra/scripts/test_packs_workflow.py
"""
import json
import os
import re
import subprocess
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
        self.assertEqual(build["strategy"]["max-parallel"], 16)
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

    def test_scripts_named_in_the_workflow_exist(self):
        text = json.dumps(self.wf)
        for script in set(re.findall(r"infra/scripts/([a-z_\-]+\.(?:py|sh))", text)):
            self.assertTrue(os.path.isfile(os.path.join(HERE, script)), script)


if __name__ == "__main__":
    unittest.main(verbosity=2)
