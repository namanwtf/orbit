#!/usr/bin/env python3
"""Reproducible build check: compares two builds of Orbit's release APKs.

    python3 -I apps/android/tools/repro/compare_apks.py FIRST SECOND [--summary FILE]

FIRST and SECOND are APK files or directories of APKs. Directories are paired
by file name, ignoring the "-unsigned" suffix AGP gives APKs built without a
key (app-arm64-v8a-release-unsigned.apk pairs with app-arm64-v8a-release.apk),
so an unsigned rebuild can be compared with a signed APK.

Signatures are stripped before comparing: the v1 JAR signature files under
META-INF/ (MANIFEST.MF, *.SF, *.RSA, *.DSA, *.EC) are skipped, and the v2/v3
APK Signing Block is not a zip entry, so it is never read. Everything else
must be identical:

  - the same entries, in the same order;
  - the same uncompressed bytes (SHA-256) for every entry;
  - the same zip metadata for every entry: compression method, compressed
    size, timestamp, CRC, permissions and extra field (alignment), because
    F-Droid compares whole files once the signature is copied over.

For a differing DEX file the report also says whether the two define the same
classes (the usual sign of non-deterministic ordering or optimisation) or
which classes only one of them has.

Exit status: 0 when every pair matches, 1 when anything differs or an APK has
no partner. Standard library only.
"""
import argparse
import hashlib
import os
import re
import sys
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "privacy"))
from privacy_check import read_dex  # noqa: E402

SIGNATURE_FILE = re.compile(r"META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))")


def is_signature(name):
    return bool(SIGNATURE_FILE.fullmatch(name))


def pair_key(path):
    """app-arm64-v8a-release-unsigned.apk and app-arm64-v8a-release.apk -> app-arm64-v8a-release."""
    name = os.path.basename(path)
    if name.endswith(".apk"):
        name = name[:-4]
    if name.endswith("-unsigned"):
        name = name[: -len("-unsigned")]
    return name


def list_apks(path):
    if os.path.isdir(path):
        return sorted(os.path.join(path, n) for n in os.listdir(path) if n.endswith(".apk"))
    return [path]


def pair_apks(first, second):
    """([(a, b)], [unpaired paths]). Two single files are always a pair."""
    a, b = list_apks(first), list_apks(second)
    if not os.path.isdir(first) and not os.path.isdir(second):
        return [(first, second)], []
    ka = {pair_key(p): p for p in a}
    kb = {pair_key(p): p for p in b}
    pairs = [(ka[k], kb[k]) for k in sorted(ka.keys() & kb.keys())]
    unpaired = sorted([ka[k] for k in ka.keys() - kb.keys()] + [kb[k] for k in kb.keys() - ka.keys()])
    return pairs, unpaired


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def entries(z):
    """Name -> (index, ZipInfo) of every entry that is not part of a v1 signature."""
    out = {}
    for i, info in enumerate(e for e in z.infolist() if not is_signature(e.filename)):
        out[info.filename] = (i, info)
    return out


def metadata(info):
    return {
        "method": info.compress_type,
        "compressed size": info.compress_size,
        "time": info.date_time,
        "crc": info.CRC,
        "attributes": info.external_attr,
        "internal attributes": info.internal_attr,
        "flags": info.flag_bits,
        "versions": (info.create_system, info.create_version, info.extract_version),
        "extra": info.extra.hex(),
        "comment": info.comment.hex(),
    }


APK_SIG_BLOCK_MAGIC = b"APK Sig Block 42"


def is_signed(path):
    """True when the APK has v1 signature files or an APK Signing Block (v2/v3) before its central directory."""
    with zipfile.ZipFile(path) as z:
        if any(is_signature(e.filename) for e in z.infolist()):
            return True
        start = z.start_dir
    with open(path, "rb") as f:
        f.seek(max(0, start - len(APK_SIG_BLOCK_MAGIC)))
        return f.read(len(APK_SIG_BLOCK_MAGIC)) == APK_SIG_BLOCK_MAGIC


def dex_detail(da, db):
    try:
        ca, cb = set(read_dex(da)[0]), set(read_dex(db)[0])
    except Exception as e:  # a damaged DEX is reported, not fatal
        return f"could not read classes ({e})"
    if ca == cb:
        return f"same {len(ca)} classes, different bytes"
    only_a, only_b = sorted(ca - cb), sorted(cb - ca)
    parts = []
    if only_a:
        parts.append(f"{len(only_a)} classes only in the first, e.g. {', '.join(only_a[:3])}")
    if only_b:
        parts.append(f"{len(only_b)} classes only in the second, e.g. {', '.join(only_b[:3])}")
    return "; ".join(parts)


def compare(apk_a, apk_b):
    """A list of differences (empty when the two match apart from their signatures)."""
    diffs = []
    with zipfile.ZipFile(apk_a) as za, zipfile.ZipFile(apk_b) as zb:
        ea, eb = entries(za), entries(zb)
        for name in sorted(ea.keys() - eb.keys()):
            diffs.append(f"only in the first: {name}")
        for name in sorted(eb.keys() - ea.keys()):
            diffs.append(f"only in the second: {name}")
        common = sorted(ea.keys() & eb.keys(), key=lambda n: ea[n][0])
        order_a = [n for n in sorted(ea, key=lambda n: ea[n][0]) if n in eb]
        order_b = [n for n in sorted(eb, key=lambda n: eb[n][0]) if n in ea]
        if order_a != order_b:
            first = next(i for i, (x, y) in enumerate(zip(order_a, order_b)) if x != y)
            diffs.append(f"entry order differs from entry {first}: {order_a[first]} / {order_b[first]}")
        for name in common:
            ia, ib = ea[name][1], eb[name][1]
            da, db = za.read(ia), zb.read(ib)
            if hashlib.sha256(da).digest() != hashlib.sha256(db).digest():
                detail = f"{len(da)} / {len(db)} bytes"
                if re.fullmatch(r"classes\d*\.dex", name):
                    detail += f"; {dex_detail(da, db)}"
                diffs.append(f"content differs: {name} ({detail})")
                continue
            ma, mb = metadata(ia), metadata(ib)
            changed = [k for k in ma if ma[k] != mb[k]]
            if changed:
                diffs.append(f"zip metadata differs: {name} ({', '.join(f'{k} {ma[k]} / {mb[k]}' for k in changed)})")
    if not diffs and not is_signed(apk_a) and not is_signed(apk_b) and sha256_file(apk_a) != sha256_file(apk_b):
        diffs.append("both unsigned, same entries, but the files differ outside them (central directory or zip comment)")
    return diffs


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("first", help="an APK, or a directory of APKs")
    ap.add_argument("second", help="an APK, or a directory of APKs")
    ap.add_argument("--summary", help="append a Markdown report to this file (e.g. $GITHUB_STEP_SUMMARY)")
    args = ap.parse_args()
    for path in (args.first, args.second):
        if not os.path.exists(path):
            ap.error(f"{path} does not exist")

    pairs, unpaired = pair_apks(args.first, args.second)
    failed = bool(unpaired) or not pairs
    md = ["### Reproducible build check", "",
          "Two builds of the same commit, compared entry by entry with the signatures stripped.", "",
          "| APK | Entries | Whole file | Result |", "| --- | --- | --- | --- |"]
    notes = []
    if not pairs:
        print("ERROR no APKs to compare")
        notes.append("- **no APKs to compare**")
    for p in unpaired:
        print(f"ERROR {p} has no partner in the other build")
        notes.append(f"- **{os.path.basename(p)} has no partner in the other build**")
    for a, b in pairs:
        diffs = compare(a, b)
        same_file = sha256_file(a) == sha256_file(b)
        with zipfile.ZipFile(a) as z:
            n = sum(1 for e in z.infolist() if not is_signature(e.filename))
        name = pair_key(a)
        status = "FAIL" if diffs else "ok"
        failed |= bool(diffs)
        whole = "identical" if same_file else "differs (signature only)" if not diffs else "differs"
        print(f"{name}: {status} — {n} entries compared; whole file {whole}")
        for d in diffs[:50]:
            print(f"  {d}")
        if len(diffs) > 50:
            print(f"  … and {len(diffs) - 50} more")
        md.append(f"| {name} | {n} | {whole} | {'**FAIL**' if diffs else 'ok'} |")
        notes += [f"- {name}: {d}" for d in diffs[:20]]
    if notes:
        md += ["", *notes]
    md.append("")
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as f:
            f.write("\n".join(md) + "\n")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
