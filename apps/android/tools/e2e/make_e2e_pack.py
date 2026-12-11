#!/usr/bin/env python3
"""Assemble the one-region pack directory the emulator test downloads.

The test pack has the app's packs.json contract (v2) with a single region and
only the files the app downloads by default (map, search, features and the
Valhalla routing tiles for on-device routing), plus the binary search index
when the source pack has one (the app then downloads it instead of the search
file, which stays listed as it does for apps that do not read it). Like the
published packs, the search index (and its binary form), road features and
routing tiles also get a gzip copy
(`<name>.gz`, listed under "gzip"): the app downloads the copy and keeps those
files compact on the phone (the routing tiles split into a folder), so the
test drives over the same storage users get. The binary search index, road
features and routing tiles also get an xz copy (`<name>.xz`, listed under
"xz"), which the app takes before the gzip one and keeps in the same form, as
it does from the published packs. Two sources:

  # the published release (packs-latest): pick one region, verify checksums
  make_e2e_pack.py names --manifest rel/packs.json --region amsterdam
  make_e2e_pack.py from-manifest --manifest rel/packs.json --region amsterdam --files-dir rel --out e2e-pack

  # a small clip packaged in CI with infra/scripts/package-region.sh
  make_e2e_pack.py from-manifest --manifest infra/data/packs/packs.json --region e2e-amsterdam \
      --files-dir infra/data/packs --out e2e-pack

Standard library only.
"""
import argparse
import datetime as dt
import gzip
import hashlib
import json
import lzma
import os
import re
import shutil
import sys

APP_KINDS = ("map", "search", "features", "routing")
# Files the app also downloads by default when a region has them: the binary search index
# (packages/search-core/FORMAT.md, version 2), which packs built before it do not have. The first
# layout ("search-index", <id>-search.bin) is not taken: the app does not read it.
OPTIONAL_KINDS = ("search-index-v2",)
NAMES = {"map": "{id}.pmtiles", "search": "{id}-search.json", "features": "{id}-features.json", "routing": "{id}-valhalla.tar",
         "search-index-v2": "{id}-search-v2.bin"}


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


# The kinds published with a gzip copy (infra/scripts/package-region.sh); the map is read in place.
GZIP_KINDS = ("search", "features", "routing", "search-index-v2")


def gzip_copy(path):
    """Write <path>.gz next to path (no name or time in its header, so it is the same every run)
    and return its manifest entry."""
    gz = path + ".gz"
    with open(path, "rb") as src, open(gz, "wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=6, mtime=0) as out:
            shutil.copyfileobj(src, out, 1 << 20)
    return {"name": os.path.basename(gz), "bytes": os.path.getsize(gz), "sha256": sha256(gz)}


# The kinds published with an xz copy as well (PACK_XZ in infra/scripts/config.sh).
XZ_KINDS = ("search-index-v2", "features", "routing")


def xz_copy(path):
    """Write <path>.xz next to path with an 8 MiB dictionary, as the pack pipeline does (the app
    decodes copies that need up to 16 MiB), and return its manifest entry."""
    xz = path + ".xz"
    filters = [{"id": lzma.FILTER_LZMA2, "preset": 6, "dict_size": 8 << 20}]
    with open(path, "rb") as src, lzma.open(xz, "wb", format=lzma.FORMAT_XZ, check=lzma.CHECK_CRC64, filters=filters) as out:
        shutil.copyfileobj(src, out, 1 << 20)
    return {"name": os.path.basename(xz), "bytes": os.path.getsize(xz), "sha256": sha256(xz)}


def add_gzip_copies(out, files):
    for k in GZIP_KINDS:
        if k in files:
            files[k]["gzip"] = gzip_copy(os.path.join(out, files[k]["name"]))
    for k in XZ_KINDS:
        if k in files:
            files[k]["xz"] = xz_copy(os.path.join(out, files[k]["name"]))


def kinds_of(r):
    """The kinds of region entry r the test pack takes: the default ones, and the optional ones it has."""
    return list(APP_KINDS) + [k for k in OPTIONAL_KINDS if k in r.get("files", {})]


def write_manifest(out, region):
    manifest = {"v": 2, "generated": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), "regions": [region]}
    with open(os.path.join(out, "packs.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=1)
        f.write("\n")
    total = sum(v["bytes"] for v in region["files"].values())
    print(f"{out}/packs.json: {region['id']} ({region['name']}), {total / 1e6:.1f} MB", file=sys.stderr)


def check_pmtiles(path):
    with open(path, "rb") as f:
        head = f.read(8)
    if head[:7] != b"PMTiles" or head[7:8] != b"\x03":
        sys.exit(f"{path}: not a PMTiles v3 archive")


def find_region(manifest_path, rid):
    with open(manifest_path, encoding="utf-8") as f:
        m = json.load(f)
    if m.get("v") != 2:
        sys.exit(f"{manifest_path}: packs.json v{m.get('v')} (expected 2)")
    for r in m.get("regions", []):
        if r.get("id") == rid:
            missing = [k for k in APP_KINDS if k not in r.get("files", {})]
            if missing:
                sys.exit(f"region {rid} has no {', '.join(missing)} file")
            return r
    return None


def asset_name(f):
    """The release asset a manifest file is downloaded from: the last part of its "url" (the
    packs workflow uploads each file under a name with a short checksum in it), else its name."""
    url = f.get("url")
    if isinstance(url, str) and "/" in url:
        name = url.rsplit("/", 1)[1]
        if name and not name.startswith(".") and re.fullmatch(r"[A-Za-z0-9._-]+", name):
            return name
    return f["name"]


def cmd_names(a):
    r = find_region(a.manifest, a.region)
    if r is None:
        return 3
    for k in kinds_of(r):
        print(asset_name(r["files"][k]))
    return 0


def cmd_from_manifest(a):
    r = find_region(a.manifest, a.region)
    if r is None:
        sys.exit(f"region {a.region} is not in {a.manifest}")
    os.makedirs(a.out, exist_ok=True)
    files = {}
    for k in kinds_of(r):
        f = r["files"][k]
        name = f["name"]
        if os.path.basename(name) != name or name.startswith("."):
            sys.exit(f"bad file name {name!r}")
        # Downloaded under its asset name (names), or built here under its own name.
        src = os.path.join(a.files_dir, asset_name(f))
        if not os.path.isfile(src):
            src = os.path.join(a.files_dir, name)
        if not os.path.isfile(src):
            sys.exit(f"missing {src}")
        size, digest = os.path.getsize(src), sha256(src)
        if size != f["bytes"] or digest != f["sha256"]:
            sys.exit(f"{src}: {size} B / {digest} does not match the manifest ({f['bytes']} B / {f['sha256']})")
        shutil.copyfile(src, os.path.join(a.out, name))
        files[k] = {"name": name, "bytes": size, "sha256": digest}
    check_pmtiles(os.path.join(a.out, files["map"]["name"]))
    add_gzip_copies(a.out, files)
    region = {k: r[k] for k in ("id", "name", "bbox", "center", "version") if k in r}
    if "country" in r:
        region["country"] = r["country"]
    region["files"] = files
    write_manifest(a.out, region)
    return 0


def cmd_from_build(a):
    if not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", a.id):
        sys.exit(f"bad region id {a.id!r}")
    w, s, e, n = (float(x) for x in a.bbox.split(","))
    if not (-180 <= w < e <= 180 and -90 <= s < n <= 90):
        sys.exit(f"bad bbox {a.bbox}")
    os.makedirs(a.out, exist_ok=True)
    files = {}
    sources = [("map", a.map), ("search", a.search), ("features", a.features), ("routing", a.routing)]
    if a.search_index:
        sources.append(("search-index-v2", a.search_index))
    for k, src in sources:
        if not os.path.isfile(src) or os.path.getsize(src) == 0:
            sys.exit(f"missing or empty {src}")
        name = NAMES[k].format(id=a.id)
        dst = os.path.join(a.out, name)
        shutil.copyfile(src, dst)
        files[k] = {"name": name, "bytes": os.path.getsize(dst), "sha256": sha256(dst)}
    check_pmtiles(os.path.join(a.out, files["map"]["name"]))
    add_gzip_copies(a.out, files)
    version = a.version or dt.datetime.now(dt.timezone.utc).strftime("%Y%m%d")
    region = {"id": a.id, "name": a.name, "bbox": [w, s, e, n],
              "center": [round((w + e) / 2, 5), round((s + n) / 2, 5)], "version": version, "files": files}
    write_manifest(a.out, region)
    return 0


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("names", help="print the release asset names of a region's files (exit 3 if absent)")
    p.add_argument("--manifest", required=True)
    p.add_argument("--region", required=True)
    p = sub.add_parser("from-manifest")
    p.add_argument("--manifest", required=True)
    p.add_argument("--region", required=True)
    p.add_argument("--files-dir", required=True)
    p.add_argument("--out", required=True)
    p = sub.add_parser("from-build")
    p.add_argument("--id", required=True)
    p.add_argument("--name", required=True)
    p.add_argument("--bbox", required=True, help="w,s,e,n")
    p.add_argument("--version", help="YYYYMMDD (default: today, UTC)")
    p.add_argument("--map", required=True)
    p.add_argument("--search", required=True)
    p.add_argument("--features", required=True)
    p.add_argument("--routing", required=True, help="Valhalla tile extract (.tar)")
    p.add_argument("--search-index", help="binary search index (<id>-search-v2.bin), optional")
    p.add_argument("--out", required=True)
    a = ap.parse_args()
    return {"names": cmd_names, "from-manifest": cmd_from_manifest, "from-build": cmd_from_build}[a.cmd](a)


if __name__ == "__main__":
    sys.exit(main())
