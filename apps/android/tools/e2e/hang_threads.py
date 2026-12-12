#!/usr/bin/env python3
"""The threads worth reading in a Java stack dump of a hung app (run-e2e.sh's hang dump).

    python3 -I apps/android/tools/e2e/hang_threads.py TRACE_FILE [--main-only]

TRACE_FILE is ART's dump of every thread of one process (`debuggerd -j <pid>`, or what SIGQUIT
writes). Printed: the main thread's whole stack, then each other thread that is in the app's own
code or in Ferrostar's, that waits on or holds a lock (SessionGate, a ReentrantLock, a monitor:
"waiting to lock ... held by thread N", and that thread N), or that is Blocked, each cut to its
first lines; last, how many threads are in each state. With --main-only, the main thread alone
(for system_server, whose other threads are many). Nothing is printed for a file with no threads.
"""
import re
import sys

HEADER = re.compile(r'^"(?P<name>.*)"(?: daemon)? prio=\d+ tid=(?P<tid>\d+) (?P<state>\S+)')
APP_CODE = re.compile(r"^\s+at (org\.orbitmaps\.|com\.stadiamaps\.ferrostar\.|uniffi\.ferrostar\.)")
LOCKS = re.compile(r"SessionGate|ReentrantLock|AbstractQueuedSynchronizer|waiting to lock|held by thread")
HELD_BY = re.compile(r"held by thread (\d+)")

MAIN_LINES = 80
OTHER_LINES = 30
MOST_OTHERS = 20


def threads(text):
    """Each thread of the dump: {name, tid, state, lines} (lines: its header and stack)."""
    out = []
    current = None
    for line in text.splitlines():
        m = HEADER.match(line)
        if m:
            current = {"name": m["name"], "tid": int(m["tid"]), "state": m["state"], "lines": [line]}
            out.append(current)
        elif current is not None:
            if line.strip():
                current["lines"].append(line)
            else:
                current = None
    return out


def picked(all_threads):
    """The main thread, then the threads worth reading (in the dump's order), at most MOST_OTHERS;
    and how many more there were."""
    main = next((i for i, t in enumerate(all_threads) if t["tid"] == 1 or t["name"] == "main"), None)
    chosen = set()
    for i, t in enumerate(all_threads):
        if i == main:
            continue
        if t["state"] == "Blocked" or LOCKS.search("\n".join(t["lines"])) or any(APP_CODE.match(l) for l in t["lines"]):
            chosen.add(i)
    # The holders of the locks those threads (and the main thread) wait for.
    holders = set()
    for i in chosen | ({main} if main is not None else set()):
        holders.update(int(n) for n in HELD_BY.findall("\n".join(all_threads[i]["lines"])))
    chosen.update(i for i, t in enumerate(all_threads) if t["tid"] in holders and i != main)
    others = [all_threads[i] for i in sorted(chosen)]
    return (all_threads[main] if main is not None else None), others[:MOST_OTHERS], max(0, len(others) - MOST_OTHERS)


def cut(lines, most):
    if len(lines) <= most:
        return lines
    return lines[:most] + [f"  ... {len(lines) - most} more lines"]


def report(text, main_only=False):
    """The report's lines (empty when the dump has no threads)."""
    all_threads = threads(text)
    if not all_threads:
        return []
    main, others, left_out = picked(all_threads)
    out = []
    if main:
        out.append("main thread:")
        out += cut(main["lines"], MAIN_LINES)
    else:
        out.append("no main thread in the dump")
    if main_only:
        return out
    out.append("")
    if others:
        out.append("threads in the app's or Ferrostar's code, on a lock, or holding one:")
        for t in others:
            out += cut(t["lines"], OTHER_LINES)
            out.append("")
        if left_out:
            out.append(f"... and {left_out} more such threads (see the full dump)")
    else:
        out.append("no other thread is in the app's or Ferrostar's code or on a lock")
    states = {}
    for t in all_threads:
        states[t["state"]] = states.get(t["state"], 0) + 1
    out.append(f"{len(all_threads)} threads: " + ", ".join(f"{s} {n}" for s, n in sorted(states.items(), key=lambda kv: -kv[1])))
    return out


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    if len(args) != 1:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    with open(args[0], encoding="utf-8", errors="replace") as f:
        lines = report(f.read(), main_only="--main-only" in argv)
    if lines:
        print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
