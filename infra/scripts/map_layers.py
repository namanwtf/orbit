#!/usr/bin/env python3
"""Vector-tile layers the Orbit map styles draw. Standard library only.

    map_layers.py check --exclude housenumber,poi,... [--repo DIR]

Lists the OpenMapTiles layers ("source-layer") that the app styles use and
fails (exit 1) when one of them is in --exclude, the layers build-pmtiles.sh
leaves out of the tiles (MAP_EXCLUDE_LAYERS). Styles: the Android app's style
JSON files and the web app's sources (tests excluded: their fixtures are not
styles). Without any style in the checkout (infra used on its own) there is
nothing to check.
"""
import argparse
import glob
import os
import re
import sys

STYLE_GLOBS = (
    "apps/android/app/src/main/assets/styles/*.json",
    "apps/web/src/**/*.ts",
    "apps/web/src/**/*.tsx",
    "apps/web/src/**/*.js",
    "apps/web/src/**/*.json",
)
# Test files (*.test.ts, *.spec.ts, ...) may name layers in fixtures; not styles.
TEST_FILE = re.compile(r"\.(test|spec)\.[cm]?[jt]sx?$")
# "source-layer": "transportation" (JSON) or 'source-layer': 'water' (JS/TS)
SOURCE_LAYER = re.compile(r"""["']?source-layer["']?\s*:\s*["']([A-Za-z0-9_]+)["']""")


def used_layers(repo):
    """{layer: [style files that draw it]} for the styles in the checkout."""
    used = {}
    for pattern in STYLE_GLOBS:
        for path in sorted(glob.glob(os.path.join(repo, pattern), recursive=True)):
            if TEST_FILE.search(path):
                continue
            with open(path, encoding="utf-8", errors="replace") as f:
                text = f.read()
            for layer in SOURCE_LAYER.findall(text):
                files = used.setdefault(layer, [])
                rel = os.path.relpath(path, repo)
                if rel not in files:
                    files.append(rel)
    return used


def cmd_check(a):
    exclude = [x.strip() for x in a.exclude.split(",") if x.strip()]
    bad = [x for x in exclude if not re.fullmatch(r"[a-z0-9_]+", x)]
    if bad:
        sys.exit(f"MAP_EXCLUDE_LAYERS: not layer names: {bad}")
    used = used_layers(a.repo)
    if not used:
        print("map layers: no app styles in this checkout, nothing to check", file=sys.stderr)
        return
    print(f"map layers drawn by the app styles: {','.join(sorted(used))}", file=sys.stderr)
    clash = {x: used[x] for x in exclude if x in used}
    if clash:
        for layer, files in clash.items():
            print(f"error: layer {layer!r} is in MAP_EXCLUDE_LAYERS but drawn by {', '.join(files)}", file=sys.stderr)
        sys.exit("take those layers off MAP_EXCLUDE_LAYERS (infra/scripts/config.sh) so the tiles carry them")
    if exclude:
        print(f"map layers left out of the tiles: {','.join(exclude)}", file=sys.stderr)


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("check")
    c.add_argument("--exclude", default="", help="comma-separated layers left out of the tiles")
    c.add_argument("--repo", default=os.path.normpath(os.path.join(here, "..", "..")), help="repository root")
    a = ap.parse_args()
    {"check": cmd_check}[a.cmd](a)


if __name__ == "__main__":
    main()
