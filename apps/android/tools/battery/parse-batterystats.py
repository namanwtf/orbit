#!/usr/bin/env python3
"""The battery cost of one app, pulled from `dumpsys batterystats --checkin`.

    adb shell dumpsys batterystats --checkin | python3 -I parse-batterystats.py --package org.orbitmaps.app
    python3 -I parse-batterystats.py --package org.orbitmaps.app batterystats-checkin.txt
    python3 -I parse-batterystats.py --self-test

The checkin format is a stable CSV: every line is
`version,uid,category,type,fields...`. Package-to-uid is read from the info
lines (`9,0,i,uid,<uid>,<package>`); then every data line for that uid is
summed (several packages can share a uid — a `.debug` build next to the
release, say — and the phone bills them together, so we do too). Reported for
the requested package:

  - estimated power use, in mAh, if the build computed it (`pwi,uid,<mAh>`);
  - CPU time, user + system, in ms (`cpu,<userMs>,<sysMs>,...`);
  - GPS/GNSS time and request count (the `sr` line for sensor -10000);
  - partial wakelock time in ms and count (the `p` group of each `wl` line);
  - wakeup alarms: how many woke the device (`wua,<name>,<count>`).

Pure standard library, so it runs anywhere `adb` does. Unparseable numbers in a
line are skipped rather than aborting the run; a malformed dump yields zeros,
not a crash. `--self-test` parses the committed fixture and asserts the
numbers, so a change to the parser that breaks the shape is caught offline,
with no device.
"""
import argparse
import json
import os
import sys

GPS_SENSOR = "-10000"  # BatteryStats.Sensor.GPS: the GNSS engine's "sensor" number.
WAKE_MARKERS = {"f": "full", "p": "partial", "w": "window", "d": "draw"}


def _int(token):
    try:
        return int(token)
    except (ValueError, TypeError):
        return 0


def _float(token):
    try:
        return float(token)
    except (ValueError, TypeError):
        return 0.0


def uid_map(lines):
    """package -> set of uids, from the checkin's `i,uid,<uid>,<package>` lines."""
    out = {}
    for f in lines:
        # 9,0,i,uid,<uid>,<package>
        if len(f) >= 6 and f[2] == "i" and f[3] == "uid":
            out.setdefault(f[5], set()).add(f[4])
    return out


def _fields(text):
    """The checkin's non-empty lines, each split into its comma-separated fields."""
    rows = []
    for line in text.splitlines():
        line = line.strip()
        if line:
            rows.append(line.split(","))
    return rows


def parse(text, package):
    """Sum the battery cost of `package` across every data line for its uid(s)."""
    rows = _fields(text)
    uids = uid_map(rows).get(package, set())
    out = {
        "package": package,
        "uids": sorted(uids),
        "power_mah": 0.0,
        "power_mah_present": False,
        "cpu_ms": 0,
        "gps_ms": 0,
        "gps_count": 0,
        "partial_wakelock_ms": 0,
        "partial_wakelock_count": 0,
        "wakeup_alarm_count": 0,
    }
    if not uids:
        return out
    for f in rows:
        if len(f) < 4 or f[1] not in uids:
            continue
        kind = f[3]
        if kind == "pwi" and len(f) >= 6 and f[4] == "uid":
            out["power_mah"] += _float(f[5])
            out["power_mah_present"] = True
        elif kind == "cpu" and len(f) >= 6:
            out["cpu_ms"] += _int(f[4]) + _int(f[5])
        elif kind == "sr" and len(f) >= 6 and f[4] == GPS_SENSOR:
            out["gps_ms"] += _int(f[5])
            out["gps_count"] += _int(f[6]) if len(f) >= 7 else 0
        elif kind == "wl" and len(f) >= 8:
            # 9,uid,l,wl,<name>,<ms>,<marker>,<count>,<ms>,<marker>,<count>,...
            # groups of (ms, marker, count) start after the wakelock's name.
            i = 5
            while i + 1 < len(f):
                if f[i + 1] == "p":
                    out["partial_wakelock_ms"] += _int(f[i])
                    out["partial_wakelock_count"] += _int(f[i + 2]) if i + 2 < len(f) else 0
                i += 3
        elif kind == "wua" and len(f) >= 6:
            out["wakeup_alarm_count"] += _int(f[5])
    return out


def report(stats):
    """A short human-readable block for one package's parsed stats."""
    pkg = stats["package"]
    if not stats["uids"]:
        return f"{pkg}: no uid for this package in the checkin (did it run during the measured window?)"
    lines = [
        f"{pkg} (uid {', '.join(stats['uids'])})",
        f"  estimated power : {stats['power_mah']:.3f} mAh" if stats["power_mah_present"]
        else "  estimated power : not reported by this build (needs the power profile)",
        f"  CPU time        : {stats['cpu_ms'] / 1000:.1f} s",
        f"  GPS/GNSS time   : {stats['gps_ms'] / 1000:.1f} s over {stats['gps_count']} request(s)",
        f"  partial wakelock: {stats['partial_wakelock_ms'] / 1000:.1f} s over "
        f"{stats['partial_wakelock_count']} hold(s)",
        f"  wakeup alarms   : {stats['wakeup_alarm_count']}",
    ]
    return "\n".join(lines)


def self_test():
    """Parse the committed fixture and assert every number. Returns 0 on success."""
    here = os.path.dirname(os.path.abspath(__file__))
    path = os.path.join(here, "fixtures", "batterystats-checkin.sample.txt")
    with open(path, encoding="utf-8") as fh:
        text = fh.read()
    stats = parse(text, "org.orbitmaps.app")
    expected = {
        "package": "org.orbitmaps.app",
        "uids": ["10234"],
        "power_mah": 18.4,
        "power_mah_present": True,
        "cpu_ms": 51000,              # user 42000 + system 9000
        "gps_ms": 1800000,            # the -10000 sensor's 30 min
        "gps_count": 3,
        "partial_wakelock_ms": 1804500,   # OrbitNav 1799500 + *location* 5000
        "partial_wakelock_count": 6,      # 2 + 4
        "wakeup_alarm_count": 3,          # 2 + 1
    }
    ok = True
    for key, want in expected.items():
        got = stats[key]
        if isinstance(want, float):
            same = abs(got - want) < 1e-9
        else:
            same = got == want
        if not same:
            ok = False
            print(f"self-test FAIL: {key}: expected {want!r}, got {got!r}", file=sys.stderr)
    # A package that did not run must resolve to nothing, not to another uid.
    absent = parse(text, "com.example.absent")
    if absent["uids"]:
        ok = False
        print(f"self-test FAIL: absent package resolved to {absent['uids']}", file=sys.stderr)
    if ok:
        print("self-test OK")
        return 0
    return 1


def main(argv):
    ap = argparse.ArgumentParser(description="Per-app battery cost from dumpsys batterystats --checkin.")
    ap.add_argument("file", nargs="?", help="checkin file; omit to read stdin")
    ap.add_argument("-p", "--package", default="org.orbitmaps.app", help="the package to report on")
    ap.add_argument("--json", action="store_true", help="print the parsed numbers as JSON")
    ap.add_argument("--self-test", action="store_true", help="parse the committed fixture and assert its numbers")
    args = ap.parse_args(argv)

    if args.self_test:
        return self_test()

    text = open(args.file, encoding="utf-8").read() if args.file else sys.stdin.read()
    stats = parse(text, args.package)
    if args.json:
        print(json.dumps(stats, indent=2, sort_keys=True))
    else:
        print(report(stats))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
