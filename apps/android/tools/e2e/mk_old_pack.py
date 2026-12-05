#!/usr/bin/env python3
"""Repack the e2e pack under another region id and file names (test aid for in-place updates).

    mk_old_pack.py --src e2e-pack --out old-pack --id delhi-ncr --name "Delhi NCR" --bbox w,s,e,n --version 20261203
"""
import argparse
import hashlib
import json
import os
import shutil

NAMES = {"map": "{id}.pmtiles", "search": "{id}-search.json", "features": "{id}-features.json", "routing": "{id}-valhalla.tar"}


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for c in iter(lambda: f.read(1 << 20), b""):
            h.update(c)
    return h.hexdigest()


ap = argparse.ArgumentParser()
ap.add_argument("--src", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--id", required=True)
ap.add_argument("--name", required=True)
ap.add_argument("--bbox", required=True)
ap.add_argument("--version", required=True)
a = ap.parse_args()
m = json.load(open(os.path.join(a.src, "packs.json")))
r = m["regions"][0]
os.makedirs(a.out, exist_ok=True)
files = {}
for k, f in r["files"].items():
    name = NAMES[k].format(id=a.id)
    dst = os.path.join(a.out, name)
    shutil.copyfile(os.path.join(a.src, f["name"]), dst)
    files[k] = {"name": name, "bytes": os.path.getsize(dst), "sha256": sha(dst)}
w, s, e, n = (float(x) for x in a.bbox.split(","))
region = {"id": a.id, "name": a.name, "bbox": [w, s, e, n], "center": r.get("center", [(w + e) / 2, (s + n) / 2]),
          "version": a.version, "files": files}
json.dump({"v": 2, "generated": "2026-12-03T00:00:00Z", "regions": [region]}, open(os.path.join(a.out, "packs.json"), "w"), indent=1)
print("old pack:", a.out, {k: v["bytes"] for k, v in files.items()})
