#!/usr/bin/env python3
"""Tests for summary.py on synthetic run folders (no emulator needed).

    python3 -I apps/android/tools/e2e/test_summary.py
"""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import summary  # noqa: E402

OK_RUN = "org.orbitmaps.app.e2e.OrbitE2ETest:.\n\nTime: 312.5\n\nOK (8 tests)\n"
FAILED_RUN = "org.orbitmaps.app.e2e.ScenarioE2ETest:E\nTime: 40\nThere was 1 failure:\n1) rerouteOnDevice\nFAILURES!!!\nTests run: 1,  Failures: 1\n"


def report(checks=(), shots=(), notes=(), failures=(), steps=(("launch", True),), metrics=None):
    return {
        "steps": [{"name": n, "ok": ok, "ms": 1500} for n, ok in steps],
        "checks": [{"group": g, "name": n, "ok": ok, "value": "1", "limit": "0", "detail": ""} for g, n, ok in checks],
        "metrics": metrics or {},
        "screenshots": [{"name": s, "file": s + ".png", "caption": "cap " + s} for s in shots],
        "notes": list(notes),
        "failures": list(failures),
    }


class SummaryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.out = self.tmp.name
        os.makedirs(os.path.join(self.out, "orbit-e2e"))

    def tearDown(self):
        self.tmp.cleanup()

    def write(self, rel, content):
        path = os.path.join(self.out, rel)
        with open(path, "w", encoding="utf-8") as f:
            f.write(content if isinstance(content, str) else json.dumps(content))

    def run_summary(self, *extra):
        argv = sys.argv
        sys.argv = ["summary.py", self.out, *extra]
        buf = io.StringIO()
        try:
            with contextlib.redirect_stdout(buf):
                self.assertEqual(summary.main(), 0)
        finally:
            sys.argv = argv
        return buf.getvalue()

    def test_status_from_instrumentation_output(self):
        self.assertEqual(summary.instrumentation_status(None), "not run")
        self.assertEqual(summary.instrumentation_status(OK_RUN), "passed")
        self.assertEqual(summary.instrumentation_status("OK (0 tests)\n"), "no tests")
        self.assertEqual(summary.instrumentation_status(FAILED_RUN), "failed")
        self.assertEqual(summary.instrumentation_status("INSTRUMENTATION_FAILED: x\n"), "crashed")
        self.assertEqual(summary.instrumentation_status("Process crashed.\nOK (1 test)\n"), "crashed")
        self.assertEqual(summary.instrumentation_status("still running"), "failed")

    def test_result_uses_metrics_failures_and_skips(self):
        self.assertEqual(summary.test_result(OK_RUN, report()), "passed")
        self.assertEqual(summary.test_result(OK_RUN, report(failures=["x"])), "failed")
        self.assertEqual(summary.test_result(OK_RUN, report(notes=["skipped (-e reroute false)"])), "skipped")
        self.assertEqual(summary.test_result(OK_RUN, None), "passed (no metrics)")
        self.assertEqual(summary.test_result(None, report()), "not run")

    def test_every_test_with_its_screenshots(self):
        self.write("instrumentation.txt", OK_RUN)
        self.write("orbit-e2e/metrics.json", report(
            checks=[("battery", "idle frames", True), ("privacy", "bytes", True), ("ui", "list filled", False)],
            shots=["01-first-start", "02-map-day"],
            metrics={"device": "Google sdk, Android 14", "units": "METRIC", "drive_map_fps": 12.5},
            failures=["ui / list filled"]))
        self.write("instrumentation-placeFromMapLink.txt", "OK (1 test)\n")
        self.write("orbit-e2e/metrics-placeFromMapLink.json", report(
            checks=[("app", "route options to Rijksmuseum", True)], shots=["placeFromMapLink-01-place-card"],
            metrics={"test": "placeFromMapLink", "route_s": 1.2}))
        self.write("instrumentation-rerouteOnDevice.txt", FAILED_RUN)
        self.write("orbit-e2e/metrics-rerouteOnDevice.json", report(
            checks=[("app", "test GPS provider", False)], steps=(("mock gps", False),), failures=["app / test GPS provider"]))
        self.write("instrumentation-walkWithTurnCard.txt", "OK (1 test)\n")
        self.write("orbit-e2e/metrics-walkWithTurnCard.json", report(shots=["walkWithTurnCard-01-walking"]))
        md = self.run_summary("--pack-source", "packs-latest (amsterdam)")

        self.assertIn("Test region pack: packs-latest (amsterdam)", md)
        self.assertIn("Result: **failed** — 2/4 tests ok, 4 screenshots", md)
        # One row per test, scenarios in their fixed order.
        rows = [line for line in md.splitlines() if line.startswith("| `")]
        self.assertEqual([r.split("`")[1] for r in rows], ["offlineDriveEndToEnd", "placeFromMapLink", "walkWithTurnCard", "rerouteOnDevice"])
        self.assertIn("| `offlineDriveEndToEnd` | **failed** | 2/3 | 2 |", md)
        self.assertIn("| `placeFromMapLink` | passed | 1/1 | 1 |", md)
        self.assertIn("| `rerouteOnDevice` | **failed** | 0/1 | 0 |", md)
        # The drive test keeps its area tables, now with UI checks too.
        self.assertIn("#### Battery", md)
        self.assertIn("#### UI", md)
        self.assertIn("| drive_map_fps | 12.5 |", md)
        self.assertNotIn("| device |", md)
        # Screenshots listed per test.
        self.assertIn("- `02-map-day.png` — cap 02-map-day", md)
        self.assertIn("- `placeFromMapLink-01-place-card.png` — cap placeFromMapLink-01-place-card", md)
        self.assertIn("### Scenario `rerouteOnDevice`: **failed**", md)
        self.assertIn("| app | test GPS provider | 1 | 0 | **FAIL** |", md)
        self.assertNotIn("| test | placeFromMapLink |", md)

    def test_missing_files(self):
        self.write("instrumentation.txt", "INSTRUMENTATION_FAILED: org.orbitmaps.app.debug.test\n")
        self.write("instrumentation-placeFromMapLink.txt", "OK (1 test)\n")
        md = self.run_summary()
        self.assertIn("**No metrics.json**", md)
        self.assertIn("| `offlineDriveEndToEnd` | **crashed** | 0/0 | 0 | — |", md)
        self.assertIn("| `placeFromMapLink` | **passed (no metrics)** |", md)
        self.assertIn("No metrics-placeFromMapLink.json", md)
        self.assertIn("Result: **failed** — 0/2 tests ok", md)

    def test_all_passed_with_a_skip_and_server_log(self):
        self.write("instrumentation.txt", OK_RUN)
        self.write("orbit-e2e/metrics.json", report(checks=[("app", "map renders", True)]))
        self.write("instrumentation-rerouteOnDevice.txt", "OK (1 test)\n")
        self.write("orbit-e2e/metrics-rerouteOnDevice.json", report(notes=["skipped (-e reroute false)"], steps=()))
        log = os.path.join(self.out, "server.jsonl")
        with open(log, "w", encoding="utf-8") as f:
            f.write(json.dumps({"method": "GET", "path": "/packs/packs.json", "status": 200, "bytes": 2000}) + "\n")
            f.write(json.dumps({"method": "GET", "path": "/packs/packs.json", "status": 200, "bytes": 2000}) + "\n")
        md = self.run_summary("--server-log", log)
        self.assertIn("Result: passed — 2/2 tests ok", md)
        self.assertIn("| `rerouteOnDevice` | skipped |", md)
        self.assertIn("| GET /packs/packs.json | 200 | 2 |", md)
        self.assertIn("- skipped (-e reroute false)", md)


if __name__ == "__main__":
    unittest.main()
