#!/usr/bin/env python3
"""Markdown summary of an emulator end-to-end run (for $GITHUB_STEP_SUMMARY).

    python3 -I apps/android/tools/e2e/summary.py OUT_DIR [--server-log server-requests.jsonl] [--pack-source TEXT]

Reads OUT_DIR/orbit-e2e/metrics.json (written by the instrumented test),
OUT_DIR/instrumentation.txt and the pack server's request log. Prints
Markdown to stdout. Standard library only.
"""
import argparse
import collections
import json
import os
import sys


def esc(text):
    return str(text).replace("|", "\\|").replace("\n", " ")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("out")
    ap.add_argument("--server-log")
    ap.add_argument("--pack-source", default="")
    a = ap.parse_args()

    lines = ["## Orbit emulator end-to-end", ""]
    metrics_path = os.path.join(a.out, "orbit-e2e", "metrics.json")
    instr_path = os.path.join(a.out, "instrumentation.txt")
    instr = open(instr_path, encoding="utf-8", errors="replace").read() if os.path.isfile(instr_path) else ""
    passed = "\nOK (" in "\n" + instr and "FAILURES!!!" not in instr
    if a.pack_source:
        lines += [f"Test region pack: {esc(a.pack_source)}", ""]

    if not os.path.isfile(metrics_path):
        lines += ["**No metrics.json** — the test did not get far enough to write it (or the emulator did not start).", ""]
        if instr:
            lines += ["Last lines of the test runner:", "", "```", *instr.strip().splitlines()[-30:], "```"]
        print("\n".join(lines))
        return 0

    with open(metrics_path, encoding="utf-8") as f:
        r = json.load(f)
    checks = r.get("checks", [])
    failed = [c for c in checks if not c.get("ok")]
    verdict = "passed" if passed and not r.get("failures") else "**failed**"
    lines += [f"Result: {verdict} — {len(checks) - len(failed)}/{len(checks)} checks ok, "
              f"{len(r.get('screenshots', []))} screenshots (artifact **orbit-e2e-screenshots**).", ""]

    m = r.get("metrics", {})
    if m.get("device"):
        lines += [f"Device: {esc(m['device'])}; app locale {esc(m.get('app_locale', '?'))}, units {esc(m.get('units', '?'))}.",
                  f"Route: {esc(m.get('route_source', '?'))}.", ""]

    for group, title in (("battery", "Battery"), ("privacy", "Privacy"), ("app", "App")):
        rows = [c for c in checks if c.get("group") == group]
        if not rows:
            continue
        lines += [f"### {title}", "", "| Check | Value | Limit | Result | Detail |", "| --- | --- | --- | --- | --- |"]
        for c in rows:
            lines.append(f"| {esc(c['name'])} | {esc(c['value'])} | {esc(c['limit'])} | {'ok' if c['ok'] else '**FAIL**'} | {esc(c.get('detail', ''))[:300]} |")
        lines.append("")

    keys = [k for k in m if k not in ("device", "app_locale", "units", "route_source")]
    if keys:
        lines += ["### Numbers", "", "| Metric | Value |", "| --- | --- |"]
        lines += [f"| {esc(k)} | {esc(m[k])[:300]} |" for k in keys]
        lines.append("")

    steps = r.get("steps", [])
    if steps:
        lines += ["### Steps", "", "| Step | Time | Result |", "| --- | --- | --- |"]
        lines += [f"| {esc(s['name'])} | {s.get('ms', 0) / 1000:.1f} s | {'ok' if s.get('ok') else '**' + esc(s.get('error', 'failed'))[:200] + '**'} |" for s in steps]
        lines.append("")

    shots = r.get("screenshots", [])
    if shots:
        lines += ["### Screenshots", ""] + [f"- `{esc(s['file'])}` — {esc(s.get('caption', ''))}" for s in shots] + [""]

    if a.server_log and os.path.isfile(a.server_log):
        reqs = [json.loads(x) for x in open(a.server_log, encoding="utf-8") if x.strip()]
        by = collections.Counter((q["method"], q["path"], q["status"]) for q in reqs)
        sent = sum(q.get("bytes", 0) for q in reqs)
        lines += ["### Requests to the pack server", "", f"{len(reqs)} requests, {sent / 1e6:.1f} MB served.", "",
                  "| Request | Status | Count |", "| --- | --- | --- |"]
        lines += [f"| {esc(meth)} {esc(path)} | {st} | {n} |" for (meth, path, st), n in sorted(by.items())]
        lines.append("")

    notes = r.get("notes", [])
    if notes:
        lines += ["### Notes", ""] + [f"- {esc(n)}" for n in notes] + [""]
    fails = r.get("failures", [])
    if fails:
        lines += ["### Failures", ""] + [f"- {esc(x)}" for x in fails] + [""]
    print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main())
