#!/usr/bin/env python3
"""Region-pack manifest (packs.json) for the Orbit apps. Standard library only.

    entry    --id ID --name NAME --bbox W,S,E,N --version YYYYMMDD --packs-dir DIR --out FILE
             Describe one region's pack files (bytes, sha256) as a manifest entry.
    merge    --out packs.json [--base old-packs.json] [--drop ID]… ENTRY.json…
             Merge region entries into a manifest. Entries replace regions with the
             same id; regions only in --base are kept (a partial rebuild keeps the rest)
             unless named with --drop. Invalid parts of --base are dropped with a warning.
    validate packs.json [--files-dir DIR]
             Check the manifest against the contract. With --files-dir, every listed
             file found there is also checked: size, sha256 and format.

Contract (shared by the packs workflow and the Android/iOS apps):

    {"v": 2, "generated": "<ISO 8601>", "regions": [{
       "id": "amsterdam", "name": "Amsterdam", "bbox": [w, s, e, n], "center": [lon, lat],
       "version": "YYYYMMDD",
       "files": {"map":      {"name": "amsterdam.pmtiles",         "bytes": N, "sha256": "…"},
                 "search":   {"name": "amsterdam-search.json",     "bytes": N, "sha256": "…"},
                 "features": {"name": "amsterdam-features.json",   "bytes": N, "sha256": "…"},
                 "routing":  {"name": "amsterdam-valhalla.tar",    "bytes": N, "sha256": "…"}}}]}

File names are relative to the manifest's own URL (the release download base).
"""
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import sys
import tarfile

MANIFEST_VERSION = 2
# kind → file name pattern (filled with the region id)
FILES = {
    "map": "{id}.pmtiles",
    "search": "{id}-search.json",
    "features": "{id}-features.json",
    "routing": "{id}-valhalla.tar",
}
FEATURE_KINDS = {"camera", "toll", "services", "rest_area", "exit", "parking", "fuel", "charging"}
ID_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
VERSION_RE = re.compile(r"^\d{8}$")
SHA_RE = re.compile(r"^[0-9a-f]{64}$")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def parse_bbox(text):
    w, s, e, n = (float(x) for x in text.split(","))
    return [w, s, e, n]


def cmd_entry(a):
    bbox = parse_bbox(a.bbox)
    w, s, e, n = bbox
    files = {}
    for kind, pattern in FILES.items():
        name = pattern.format(id=a.id)
        path = os.path.join(a.packs_dir, name)
        if not os.path.isfile(path):
            sys.exit(f"missing {path}")
        files[kind] = {"name": name, "bytes": os.path.getsize(path), "sha256": sha256(path)}
    entry = {
        "id": a.id,
        "name": a.name,
        "bbox": bbox,
        "center": [round((w + e) / 2, 5), round((s + n) / 2, 5)],
        "version": a.version,
        "files": files,
    }
    errors = check_region(entry)
    if errors:
        sys.exit("\n".join(errors))
    write_json(a.out, entry)
    total = sum(f["bytes"] for f in files.values())
    print(f"{a.id}: {len(files)} files, {total / 1e6:.1f} MB → {a.out}", file=sys.stderr)


def cmd_merge(a):
    regions = {}
    if a.base and os.path.isfile(a.base) and os.path.getsize(a.base) > 0:
        regions = load_base(a.base)
        print(f"base: {sorted(regions)}", file=sys.stderr)
    for rid in a.drop:
        if regions.pop(rid, None) is not None:
            print(f"dropped {rid}", file=sys.stderr)
    for path in a.entries:
        entry = load_json(path)
        errors = check_region(entry)
        if errors:
            sys.exit(f"{path}:\n" + "\n".join(errors))
        regions[entry["id"]] = entry
    manifest = {
        "v": MANIFEST_VERSION,
        "generated": dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z"),
        "regions": [regions[k] for k in sorted(regions)],
    }
    errors = check_manifest(manifest)
    if errors:
        sys.exit("\n".join(errors))
    write_json(a.out, manifest)
    print(f"{len(regions)} regions → {a.out}: {sorted(regions)}", file=sys.stderr)


def load_base(path):
    """Valid regions of an earlier manifest, by id. A damaged or older-format
    manifest must not block publishing: invalid parts are dropped with a warning
    (those regions reappear once they are rebuilt)."""
    try:
        base = load_json(path)
    except (OSError, ValueError) as e:
        print(f"warning: ignoring {path}: {e}", file=sys.stderr)
        return {}
    if not isinstance(base, dict) or base.get("v") != MANIFEST_VERSION or not isinstance(base.get("regions"), list):
        print(f"warning: ignoring {path}: not a v{MANIFEST_VERSION} manifest", file=sys.stderr)
        return {}
    regions = {}
    for r in base["regions"]:
        errors = check_region(r)
        if errors:
            print(f"warning: dropping invalid region from {path}:\n  " + "\n  ".join(errors), file=sys.stderr)
        elif r["id"] in regions:
            print(f"warning: duplicate region {r['id']} in {path}, keeping the first", file=sys.stderr)
        else:
            regions[r["id"]] = r
    return regions


def cmd_validate(a):
    manifest = load_json(a.manifest)
    errors = check_manifest(manifest)
    checked = 0
    if a.files_dir and not errors:
        for r in manifest["regions"]:
            for kind, f in r["files"].items():
                path = os.path.join(a.files_dir, f["name"])
                if not os.path.isfile(path):
                    continue
                checked += 1
                errors += [f"{f['name']}: {e}" for e in check_file(kind, f, path, r["id"])]
    if errors:
        print("\n".join(errors), file=sys.stderr)
        sys.exit(1)
    ids = [r["id"] for r in manifest["regions"]]
    print(f"ok: {a.manifest} — {len(ids)} regions {ids}, {checked} files checked", file=sys.stderr)


# --- contract checks -------------------------------------------------------

def is_num(x):
    return isinstance(x, (int, float)) and not isinstance(x, bool)


def check_manifest(m):
    if not isinstance(m, dict):
        return ["manifest is not an object"]
    errors = []
    if m.get("v") != MANIFEST_VERSION:
        errors.append(f"v must be {MANIFEST_VERSION}")
    gen = m.get("generated")
    try:
        dt.datetime.fromisoformat(str(gen).replace("Z", "+00:00"))
    except ValueError:
        errors.append(f"generated is not ISO 8601: {gen!r}")
    regions = m.get("regions")
    if not isinstance(regions, list):
        return errors + ["regions must be a list"]
    seen = set()
    for r in regions:
        errors += check_region(r)
        rid = r.get("id") if isinstance(r, dict) else None
        if rid in seen:
            errors.append(f"duplicate region id {rid}")
        seen.add(rid)
    return errors


def check_region(r):
    if not isinstance(r, dict):
        return ["region is not an object"]
    rid = r.get("id")
    p = f"region {rid!r}: "
    errors = []
    if not isinstance(rid, str) or not ID_RE.match(rid):
        errors.append(p + "id must be lowercase letters, digits and dashes")
        rid = "?"
    if not isinstance(r.get("name"), str) or not r["name"].strip():
        errors.append(p + "name missing")
    bbox = r.get("bbox")
    if not (isinstance(bbox, list) and len(bbox) == 4 and all(map(is_num, bbox))):
        errors.append(p + "bbox must be [w,s,e,n]")
    else:
        w, s, e, n = bbox
        if not (-180 <= w < e <= 180 and -90 <= s < n <= 90):
            errors.append(p + f"bbox out of range or inverted: {bbox}")
        c = r.get("center")
        if not (isinstance(c, list) and len(c) == 2 and all(map(is_num, c))):
            errors.append(p + "center must be [lon,lat]")
        elif not (w <= c[0] <= e and s <= c[1] <= n):
            errors.append(p + f"center {c} outside bbox")
    if not isinstance(r.get("version"), str) or not VERSION_RE.match(r["version"]):
        errors.append(p + "version must be YYYYMMDD")
    files = r.get("files")
    if not isinstance(files, dict) or set(files) != set(FILES):
        return errors + [p + f"files must have exactly {sorted(FILES)}"]
    for kind, pattern in FILES.items():
        f = files[kind]
        if not isinstance(f, dict):
            errors.append(p + f"files.{kind} is not an object")
            continue
        if f.get("name") != pattern.format(id=rid):
            errors.append(p + f"files.{kind}.name must be {pattern.format(id=rid)}")
        if not (isinstance(f.get("bytes"), int) and not isinstance(f["bytes"], bool) and f["bytes"] > 0):
            errors.append(p + f"files.{kind}.bytes must be a positive integer")
        if not isinstance(f.get("sha256"), str) or not SHA_RE.match(f["sha256"]):
            errors.append(p + f"files.{kind}.sha256 must be 64 lowercase hex digits")
    return errors


def check_file(kind, f, path, rid):
    errors = []
    size = os.path.getsize(path)
    if size != f["bytes"]:
        errors.append(f"size {size} != manifest {f['bytes']}")
    if sha256(path) != f["sha256"]:
        errors.append("sha256 differs from manifest")
    try:
        errors += check_content(kind, path, rid)
    except (OSError, ValueError, tarfile.TarError) as e:
        errors.append(f"unreadable {kind} file: {e}")
    return errors


def check_content(kind, path, rid):
    """Format checks: what the apps rely on when they open each file."""
    errors = []
    if kind == "map":
        with open(path, "rb") as fh:
            head = fh.read(8)
        if head[:7] != b"PMTiles" or head[7:8] != b"\x03":
            errors.append("not a PMTiles v3 archive")
    elif kind == "search":
        d = load_json(path)
        if (not isinstance(d, dict) or d.get("v") not in (1, 2) or d.get("region") != rid
                or not isinstance(d.get("attribution"), str) or not isinstance(d.get("items"), list)):
            errors.append(f'search index must be {{"v":1|2,"region":"{rid}","attribution":"…","items":[…]}}')
        else:
            n = 6 if d["v"] == 2 else 5
            bad = [i for i in d["items"] if not (
                isinstance(i, list) and 5 <= len(i) <= n and isinstance(i[0], str)
                and isinstance(i[1], str) and is_num(i[2]) and is_num(i[3]) and is_num(i[4])
                and (len(i) == 5 or isinstance(i[5], str)))]
            if bad:
                errors.append(f"{len(bad)} malformed search items, e.g. {bad[0]!r}")
    elif kind == "features":
        d = load_json(path)
        if not isinstance(d, dict) or d.get("v") != 1 or not isinstance(d.get("items"), list):
            errors.append('features index must be {"v":1,"items":[…]}')
        else:
            bad = [i for i in d["items"] if not (
                isinstance(i, list) and len(i) == 5 and i[0] in FEATURE_KINDS
                and is_num(i[1]) and is_num(i[2]) and isinstance(i[3], str) and isinstance(i[4], str))]
            if bad:
                errors.append(f"{len(bad)} malformed feature items, e.g. {bad[0]!r}")
    elif kind == "routing":
        # Valhalla reads the extract in place (memory-mapped), so it must be an
        # uncompressed tar that starts with its index, followed by graph tiles.
        with tarfile.open(path, "r:") as t:
            names = t.getnames()
        if not names or names[0] != "index.bin":
            errors.append(f"not a Valhalla tile extract (first member {names[:1]}, expected index.bin)")
        elif not any(n.endswith(".gph") for n in names):
            errors.append("Valhalla tile extract has no graph tiles")
    return errors


def load_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def write_json(path, obj):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)
        f.write("\n")
    os.replace(tmp, path)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    e = sub.add_parser("entry")
    e.add_argument("--id", required=True)
    e.add_argument("--name", required=True)
    e.add_argument("--bbox", required=True, help="w,s,e,n")
    e.add_argument("--version", required=True, help="YYYYMMDD")
    e.add_argument("--packs-dir", required=True)
    e.add_argument("--out", required=True)
    m = sub.add_parser("merge")
    m.add_argument("--out", required=True)
    m.add_argument("--base")
    m.add_argument("--drop", action="append", default=[], metavar="ID", help="remove this region (repeatable)")
    m.add_argument("entries", nargs="*")
    v = sub.add_parser("validate")
    v.add_argument("manifest")
    v.add_argument("--files-dir")
    a = ap.parse_args()
    {"entry": cmd_entry, "merge": cmd_merge, "validate": cmd_validate}[a.cmd](a)


if __name__ == "__main__":
    main()
