#!/usr/bin/env python3
"""Markdown summary of an emulator end-to-end run (for $GITHUB_STEP_SUMMARY).

    python3 -I apps/android/tools/e2e/summary.py OUT_DIR [--server-log server-requests.jsonl] [--pack-source TEXT]

Reads what run-e2e.sh collected in OUT_DIR:

- the drive test (OrbitE2ETest, with the on-device parser tests):
  instrumentation.txt and orbit-e2e/metrics.json;
- each scenario (ScenarioE2ETest, one instrumentation per test):
  instrumentation-<test>.txt and orbit-e2e/metrics-<test>.json;
- the pack server's request log.

Prints Markdown to stdout: one row per test (result, checks, screenshots,
time), then each test's checks, numbers, steps and screenshots. Standard
library only.
"""
import argparse
import collections
import glob
import json
import os
import re
import sys

MAIN_TEST = "offlineDriveEndToEnd"
# Shown in this order; scenarios found in OUT_DIR but not listed here follow, sorted.
SCENARIOS = ["placeFromMapLink", "walkWithTurnCard", "rerouteOnDevice", "addStopAhead", "mapStylesAndBorders"]
CRASH = ("INSTRUMENTATION_FAILED", "Process crashed", "INSTRUMENTATION_ABORTED")


def esc(text):
    return str(text).replace("|", "\\|").replace("\n", " ")


def read_text(path):
    if not os.path.isfile(path):
        return None
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.read()


def read_json(path):
    if not os.path.isfile(path):
        return None
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except ValueError:
        return None


def instrumentation_status(text):
    """passed / failed / crashed / no tests / not run, from `am instrument -w` output."""
    if text is None:
        return "not run"
    if any(c in text for c in CRASH):
        return "crashed"
    if "FAILURES!!!" in text:
        return "failed"
    m = re.search(r"^OK \((\d+) tests?\)", text, re.M)
    if m:
        return "passed" if int(m.group(1)) > 0 else "no tests"
    return "failed"


def test_result(instr_text, report):
    """One test's result from its instrumentation output and its metrics file."""
    status = instrumentation_status(instr_text)
    notes = (report or {}).get("notes", [])
    if any(str(n).startswith("skipped") for n in notes) and status in ("passed", "no tests"):
        return "skipped"
    if status == "passed" and report is not None and report.get("failures"):
        return "failed"
    if status == "passed" and report is None:
        return "passed (no metrics)"
    return status


def fmt_result(result):
    return result if result in ("passed", "skipped") else f"**{result}**"


def check_counts(report):
    checks = (report or {}).get("checks", [])
    return sum(1 for c in checks if c.get("ok")), len(checks)


def total_seconds(report):
    return sum(s.get("ms", 0) for s in (report or {}).get("steps", [])) / 1000


def scenario_names(out):
    found = set()
    for path in glob.glob(os.path.join(out, "instrumentation-*.txt")):
        found.add(os.path.basename(path)[len("instrumentation-"):-len(".txt")])
    for path in glob.glob(os.path.join(out, "orbit-e2e", "metrics-*.json")):
        found.add(os.path.basename(path)[len("metrics-"):-len(".json")])
    return [s for s in SCENARIOS if s in found] + sorted(found - set(SCENARIOS))


def checks_table(checks, with_group):
    if with_group:
        lines = ["| Area | Check | Value | Limit | Result | Detail |", "| --- | --- | --- | --- | --- | --- |"]
    else:
        lines = ["| Check | Value | Limit | Result | Detail |", "| --- | --- | --- | --- | --- |"]
    for c in checks:
        cells = [esc(c["name"]), esc(c["value"]), esc(c["limit"]), "ok" if c["ok"] else "**FAIL**", esc(c.get("detail", ""))[:300]]
        if with_group:
            cells.insert(0, esc(c.get("group", "")))
        lines.append("| " + " | ".join(cells) + " |")
    return lines + [""]


def details(report, heading, skip_metrics=(), group_tables=True):
    """Checks, numbers, steps, screenshots, notes and failures of one test, under #### headings."""
    lines = []
    checks = report.get("checks", [])
    if group_tables:
        for group, title in (("battery", "Battery"), ("privacy", "Privacy"), ("app", "App"), ("ui", "UI")):
            rows = [c for c in checks if c.get("group") == group]
            if rows:
                lines += [f"{heading} {title}", ""] + checks_table(rows, with_group=False)
        other = [c for c in checks if c.get("group") not in ("battery", "privacy", "app", "ui")]
        if other:
            lines += [f"{heading} Other checks", ""] + checks_table(other, with_group=True)
    elif checks:
        lines += [f"{heading} Checks", ""] + checks_table(checks, with_group=True)

    m = report.get("metrics", {})
    keys = [k for k in m if k not in skip_metrics]
    if keys:
        lines += [f"{heading} Numbers", "", "| Metric | Value |", "| --- | --- |"]
        lines += [f"| {esc(k)} | {esc(m[k])[:300]} |" for k in keys]
        lines.append("")

    steps = report.get("steps", [])
    if steps:
        lines += [f"{heading} Steps", "", "| Step | Time | Result |", "| --- | --- | --- |"]
        lines += [f"| {esc(s['name'])} | {s.get('ms', 0) / 1000:.1f} s | {'ok' if s.get('ok') else '**' + esc(s.get('error', 'failed'))[:200] + '**'} |" for s in steps]
        lines.append("")

    shots = report.get("screenshots", [])
    if shots:
        lines += [f"{heading} Screenshots", ""] + [f"- `{esc(s['file'])}` — {esc(s.get('caption', ''))}" for s in shots] + [""]

    notes = report.get("notes", [])
    if notes:
        lines += [f"{heading} Notes", ""] + [f"- {esc(n)}" for n in notes] + [""]
    fails = report.get("failures", [])
    if fails:
        lines += [f"{heading} Failures", ""] + [f"- {esc(x)}" for x in fails] + [""]
    return lines


def last_lines(text, n=30):
    return ["```", *text.strip().splitlines()[-n:], "```", ""]


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("out")
    ap.add_argument("--server-log")
    ap.add_argument("--pack-source", default="")
    a = ap.parse_args()

    lines = ["## Orbit emulator end-to-end", ""]
    if a.pack_source:
        lines += [f"Test region pack: {esc(a.pack_source)}", ""]

    main_instr = read_text(os.path.join(a.out, "instrumentation.txt"))
    main_report = read_json(os.path.join(a.out, "orbit-e2e", "metrics.json"))
    tests = [(MAIN_TEST, "Drive end to end, with the on-device parser tests", main_instr, main_report)]
    for name in scenario_names(a.out):
        tests.append((name, "Scenario", read_text(os.path.join(a.out, f"instrumentation-{name}.txt")),
                      read_json(os.path.join(a.out, "orbit-e2e", f"metrics-{name}.json"))))

    results = [test_result(instr, rep) for _, _, instr, rep in tests]
    ok = sum(1 for r in results if r in ("passed", "skipped"))
    verdict = "passed" if ok == len(tests) else "**failed**"
    shots_total = sum(len((rep or {}).get("screenshots", [])) for *_, rep in tests)
    lines += [f"Result: {verdict} — {ok}/{len(tests)} tests ok, {shots_total} screenshots (artifact **orbit-e2e-screenshots**).", ""]

    lines += ["| Test | Result | Checks ok | Screenshots | Time |", "| --- | --- | --- | --- | --- |"]
    for (name, _, _, rep), result in zip(tests, results):
        good, total = check_counts(rep)
        shots = len((rep or {}).get("screenshots", []))
        time = f"{total_seconds(rep):.0f} s" if rep else "—"
        lines.append(f"| `{esc(name)}` | {fmt_result(result)} | {good}/{total} | {shots} | {time} |")
    lines.append("")

    m = (main_report or {}).get("metrics", {})
    if m.get("device"):
        lines += [f"Device: {esc(m['device'])}; app locale {esc(m.get('app_locale', '?'))}, units {esc(m.get('units', '?'))}.",
                  f"Route (drive test): {esc(m.get('route_source', '?'))}.", ""]

    # The drive test: battery, privacy and app checks as before.
    lines += [f"### Drive end to end (`{MAIN_TEST}`): {fmt_result(results[0])}", ""]
    if main_report is None:
        lines += ["**No metrics.json** — the test did not get far enough to write it (or the emulator did not start).", ""]
        if main_instr:
            lines += ["Last lines of the test runner:", ""] + last_lines(main_instr)
    else:
        good, total = check_counts(main_report)
        lines += [f"{good}/{total} checks ok, {len(main_report.get('screenshots', []))} screenshots.", ""]
        lines += details(main_report, "####", skip_metrics=("device", "app_locale", "units", "route_source"))

    for (name, _, instr, rep), result in zip(tests[1:], results[1:]):
        lines += [f"### Scenario `{esc(name)}`: {fmt_result(result)}", ""]
        if rep is None:
            lines += [f"No metrics-{esc(name)}.json — the test did not run or stopped before writing it.", ""]
            if instr:
                lines += ["Last lines of the test runner:", ""] + last_lines(instr, 20)
            continue
        good, total = check_counts(rep)
        lines += [f"{good}/{total} checks ok, {len(rep.get('screenshots', []))} screenshots.", ""]
        lines += details(rep, "####", skip_metrics=("test", "device", "app_locale", "units", "route_source"), group_tables=False)
        if result not in ("passed", "skipped") and instr and not rep.get("failures"):
            lines += ["Last lines of the test runner:", ""] + last_lines(instr, 20)

    if a.server_log and os.path.isfile(a.server_log):
        with open(a.server_log, encoding="utf-8") as f:
            reqs = [json.loads(x) for x in f if x.strip()]
        by = collections.Counter((q["method"], q["path"], q["status"]) for q in reqs)
        sent = sum(q.get("bytes", 0) for q in reqs)
        lines += ["### Requests to the pack server", "", f"{len(reqs)} requests, {sent / 1e6:.1f} MB served.", "",
                  "| Request | Status | Count |", "| --- | --- | --- |"]
        lines += [f"| {esc(meth)} {esc(path)} | {st} | {n} |" for (meth, path, st), n in sorted(by.items())]
        lines.append("")

    print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main())
