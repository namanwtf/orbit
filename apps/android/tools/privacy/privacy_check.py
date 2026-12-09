#!/usr/bin/env python3
"""Privacy and size check for Orbit's Android APKs.

    python3 -I apps/android/tools/privacy/privacy_check.py app/build/outputs/apk/debug/*.apk
        [--summary "$GITHUB_STEP_SUMMARY"] [--strict] [--max-arm64-mb 45]

Fails (exit 1) when an APK
  1. defines classes of a known tracker, analytics, advertising or
     crash-reporting SDK, or of Google Play Services / Firebase (code
     signatures in trackers.txt, Exodus Privacy style), or contains one of
     their hosts in its DEX strings or native libraries (network signatures);
  2. requests a permission that permissions.txt does not allow (or allows
     only in test builds, application id ending in ".beta", and the APK is
     another build), or one it denies outright: the advertising ID
     (com.google.android.gms.permission.AD_ID), Android's ad services
     (ACCESS_ADSERVICES_*), the Play install referrer and Play push messaging;
  3. is larger than --max-arm64-mb (default 45 MB) for arm64-v8a.

Classes are read twice: by a small DEX reader in this file (class definitions,
referenced types and strings) and, when the Android SDK is available, by the
SDK's dexdump; the two class counts must agree (--require-dexdump fails when
dexdump is missing, so CI never falls back to one reader). Permissions come from the
SDK's aapt2 (ANDROID_HOME / ANDROID_SDK_ROOT, or --aapt2). Standard library
only.
"""
import argparse
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
MB = 1_000_000


# ---- Signatures -------------------------------------------------------------

def load_trackers(path):
    trackers = []
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = [p.strip() for p in line.split(";")]
            if len(parts) != 3 or not parts[0]:
                raise SystemExit(f"{path}:{n}: expected 'name ; prefixes ; hosts'")
            prefixes = [p.strip() for p in parts[1].split(",") if p.strip()]
            hosts = [h.strip().lower() for h in parts[2].split(",") if h.strip()]
            for p in prefixes:
                if not re.fullmatch(r"[a-z0-9_]+(\.[a-z0-9_]+)*\.", p):
                    raise SystemExit(f"{path}:{n}: package prefix must end with '.': {p}")
            trackers.append({"name": parts[0], "prefixes": prefixes, "hosts": hosts})
    return trackers


TEST_BUILD_SUFFIX = ".beta"


def load_permissions(path, package):
    """(allow, tolerate, test_only, deny) for an APK of [package]. "allow-test-build"
    permissions are allowed in test builds (package ending in .beta) and listed
    in test_only for any other APK, where they are an error. "deny" permissions
    (advertising ID, ad services, attribution) are an error in every APK and can
    never be allowed as well."""
    allow, tolerate, test_only, deny = set(), set(), set(), set()
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            kind, _, perm = line.partition(" ")
            perm = perm.strip().replace("{applicationId}", package)
            if kind == "allow":
                allow.add(perm)
            elif kind == "allow-test-build":
                (allow if package.endswith(TEST_BUILD_SUFFIX) else test_only).add(perm)
            elif kind == "tolerate":
                tolerate.add(perm)
            elif kind == "deny":
                deny.add(perm)
            else:
                raise SystemExit(f"{path}:{n}: expected 'allow <perm>', 'allow-test-build <perm>', 'tolerate <perm>' or 'deny <perm>'")
    both = deny & (allow | tolerate | test_only)
    if both:
        raise SystemExit(f"{path}: denied and allowed at once: {', '.join(sorted(both))}")
    return allow, tolerate, test_only, deny


# ---- DEX reader ---------------------------------------------------------------

def uleb128(buf, off):
    result = shift = 0
    while True:
        b = buf[off]
        off += 1
        result |= (b & 0x7F) << shift
        if b < 0x80:
            return result, off
        shift += 7


def read_dex(data):
    """Return (defined class names, referenced type names, strings) of one DEX file."""
    if data[:4] != b"dex\n":
        raise ValueError("not a DEX file")
    (string_ids_size, string_ids_off, type_ids_size, type_ids_off) = struct.unpack_from("<4I", data, 0x38)
    class_defs_size, class_defs_off = struct.unpack_from("<2I", data, 0x60)

    strings = []
    for i in range(string_ids_size):
        (off,) = struct.unpack_from("<I", data, string_ids_off + 4 * i)
        _, start = uleb128(data, off)  # UTF-16 length, not needed
        end = data.index(b"\0", start)
        # Modified UTF-8; lossy decoding is fine for package names and hosts.
        strings.append(data[start:end].decode("utf-8", errors="replace"))

    types = []
    for i in range(type_ids_size):
        (idx,) = struct.unpack_from("<I", data, type_ids_off + 4 * i)
        types.append(strings[idx])

    defined = []
    for i in range(class_defs_size):
        (type_idx,) = struct.unpack_from("<I", data, class_defs_off + 32 * i)
        defined.append(types[type_idx])
    return [java_name(t) for t in defined], [java_name(t) for t in types if t.startswith("L")], strings


def java_name(descriptor):
    """'Lcom/example/Foo$Bar;' -> 'com.example.Foo$Bar' (arrays and primitives kept as is)."""
    if descriptor.startswith("L") and descriptor.endswith(";"):
        return descriptor[1:-1].replace("/", ".")
    return descriptor


# ---- SDK tools ------------------------------------------------------------------

def sdk_tool(name, explicit=None):
    if explicit:
        return explicit
    found = shutil.which(name)
    if found:
        return found
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = os.environ.get(env)
        bt = os.path.join(root, "build-tools") if root else None
        if bt and os.path.isdir(bt):
            versions = sorted(os.listdir(bt), key=lambda v: [int(x) if x.isdigit() else 0 for x in re.split(r"[.-]", v)])
            for v in reversed(versions):
                p = os.path.join(bt, v, name)
                if os.path.isfile(p) and os.access(p, os.X_OK):
                    return p
    return None


def dexdump_classes(dexdump, dex_path):
    out = subprocess.run([dexdump, "-n", dex_path], capture_output=True, text=True, errors="replace", check=True).stdout
    return [java_name(m) for m in re.findall(r"^  Class descriptor  : '([^']+)'", out, re.M)]


def manifest_permissions(aapt2, apk):
    out = subprocess.run([aapt2, "dump", "permissions", apk], capture_output=True, text=True, check=True).stdout
    package = None
    perms = []
    for line in out.splitlines():
        line = line.strip()
        m = re.match(r"package: (\S+)", line)
        if m:
            package = m.group(1)
        m = re.match(r"uses-permission(?:-sdk-23)?: name='([^']+)'", line)
        if m:
            perms.append(m.group(1))
    if not package:
        raise RuntimeError(f"aapt2 printed no package name for {apk}")
    return package, sorted(set(perms))


# ---- Checks ---------------------------------------------------------------------

def host_regex(trackers):
    hosts = sorted({h for t in trackers for h in t["hosts"]}, key=len, reverse=True)
    if not hosts:
        return None, None
    alt = "|".join(re.escape(h) for h in hosts)
    # A host matches on its own or as a parent domain of a longer name
    # (api.sentry.io matches sentry.io), never inside another word.
    text = re.compile(r"(?<![a-z0-9-])(?:[a-z0-9-]+\.)*(" + alt + r")(?![a-z0-9-])", re.I)
    binary = re.compile(rb"(?<![a-zA-Z0-9-])(?:[a-zA-Z0-9-]+\.)*(" + alt.encode() + rb")(?![a-zA-Z0-9-])", re.I)
    return text, binary


def tracker_for_host(trackers, host):
    host = host.lower()
    return [t["name"] for t in trackers if any(host == h or host.endswith("." + h) for h in t["hosts"])]


def check_apk(apk, trackers, args):
    errors, warnings, info = [], [], {}
    size = os.path.getsize(apk)
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        dex_names = sorted(n for n in names if re.fullmatch(r"classes\d*\.dex", n))
        abis = sorted({n.split("/")[1] for n in names if n.startswith("lib/") and n.count("/") >= 2})
        defined, referenced = set(), set()
        host_hits = {}
        text_re, bin_re = host_regex(trackers)
        dexdump = sdk_tool("dexdump", args.dexdump)
        if not dexdump and getattr(args, "require_dexdump", False):
            errors.append("dexdump not found: set ANDROID_HOME or pass --dexdump (--require-dexdump)")
        dexdump_count = 0 if dexdump else None
        with tempfile.TemporaryDirectory() as tmp:
            for dn in dex_names:
                data = z.read(dn)
                d, r, strings = read_dex(data)
                defined.update(d)
                referenced.update(r)
                if text_re:
                    for s in strings:
                        for m in text_re.finditer(s):
                            host_hits.setdefault(m.group(0).lower(), set()).add(dn)
                if dexdump:
                    p = os.path.join(tmp, dn)
                    with open(p, "wb") as f:
                        f.write(data)
                    via_dexdump = dexdump_classes(dexdump, p)
                    dexdump_count += len(via_dexdump)
                    defined.update(via_dexdump)
                    if len(via_dexdump) != len(d):
                        errors.append(f"{dn}: dexdump lists {len(via_dexdump)} classes, the DEX reader {len(d)}")
        if bin_re:
            for n in names:
                if n.endswith(".so"):
                    for m in bin_re.finditer(z.read(n)):
                        host_hits.setdefault(m.group(0).decode("ascii", "replace").lower(), set()).add(n)

    info["size"] = size
    info["abis"] = abis
    info["dex_files"] = len(dex_names)
    info["classes"] = len(defined)
    info["dexdump"] = "yes" if dexdump else "not found (DEX reader only)"
    if dexdump_count is not None:
        info["classes_dexdump"] = dexdump_count

    # 1. Trackers: defined classes fail, referenced-only types warn, hosts fail.
    found = []
    for t in trackers:
        hits_def = sorted(c for c in defined if any(c.startswith(p) for p in t["prefixes"]))
        hits_ref = sorted(c for c in referenced - defined if any(c.startswith(p) for p in t["prefixes"]))
        if hits_def:
            errors.append(f"{t['name']}: {len(hits_def)} classes, e.g. {', '.join(hits_def[:3])}")
            found.append(t["name"])
        elif hits_ref:
            warnings.append(f"{t['name']}: referenced but not included: {', '.join(hits_ref[:3])}")
    for host, where in sorted(host_hits.items()):
        names_ = ", ".join(tracker_for_host(trackers, host)) or "tracker host"
        errors.append(f"{names_}: host '{host}' in {', '.join(sorted(where)[:3])}")
        found.append(names_)
    info["trackers"] = sorted(set(found))

    # 2. Permissions.
    aapt2 = sdk_tool("aapt2", args.aapt2)
    if not aapt2:
        errors.append("aapt2 not found: set ANDROID_HOME or pass --aapt2 (permissions not checked)")
        info["permissions"] = None
    else:
        package, perms = manifest_permissions(aapt2, apk)
        allow, tolerate, test_only, deny = load_permissions(args.permissions, package)
        info["package"] = package
        info["permissions"] = perms
        for p in perms:
            if p in deny:
                errors.append(f"permission {p} is an advertising or tracking permission (denied in permissions.txt)")
                continue
            if p in allow:
                continue
            if p in test_only:
                errors.append(f"permission {p} is allowed only in test builds ({TEST_BUILD_SUFFIX} application id), not in {package}")
            elif p in tolerate:
                (errors if args.strict else warnings).append(f"permission {p} is tolerated, not wanted (see permissions.txt)")
            else:
                errors.append(f"permission {p} is not in the allowlist (permissions.txt)")

    # 3. Size (arm64 is what almost every phone installs).
    limit = int(args.max_arm64_mb * MB)
    if "arm64-v8a" in abis and size > limit:
        errors.append(f"{size / MB:.1f} MB is over the {args.max_arm64_mb:g} MB limit for arm64-v8a")
    return errors, warnings, info


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("apks", nargs="+")
    ap.add_argument("--trackers", default=os.path.join(HERE, "trackers.txt"))
    ap.add_argument("--permissions", default=os.path.join(HERE, "permissions.txt"))
    ap.add_argument("--max-arm64-mb", type=float, default=45.0)
    ap.add_argument("--strict", action="store_true", help="tolerated permissions fail too")
    ap.add_argument("--aapt2")
    ap.add_argument("--dexdump")
    ap.add_argument("--require-dexdump", action="store_true",
                    help="fail when the SDK's dexdump is not found (classes are then read by both readers)")
    ap.add_argument("--summary", help="append a Markdown report to this file (e.g. $GITHUB_STEP_SUMMARY)")
    args = ap.parse_args()

    trackers = load_trackers(args.trackers)
    failed = False
    md = ["### Privacy and size check", "",
          f"{len(trackers)} SDK signatures ({os.path.basename(args.trackers)}), "
          f"permission allowlist ({os.path.basename(args.permissions)}), arm64 limit {args.max_arm64_mb:g} MB.", "",
          "| APK | Size | ABIs | Classes | Trackers | Permissions | Result |",
          "| --- | --- | --- | --- | --- | --- | --- |"]
    notes = []
    for apk in args.apks:
        errors, warnings, info = check_apk(apk, trackers, args)
        name = os.path.basename(apk)
        status = "FAIL" if errors else "ok"
        failed |= bool(errors)
        print(f"{name}: {status} — {info['size'] / MB:.1f} MB, ABIs {', '.join(info['abis']) or 'none'}, "
              f"{info['classes']} classes in {info['dex_files']} DEX files (dexdump: {info['dexdump']})")
        perms = info.get("permissions")
        if perms is not None:
            print("  permissions: " + ", ".join(p.replace("android.permission.", "") for p in perms))
        for e in errors:
            print(f"  ERROR {e}")
        for w in warnings:
            print(f"  warning {w}")
        short = ", ".join(p.replace("android.permission.", "").replace(info.get("package", "") + ".", "") for p in perms) if perms else "?"
        md.append(f"| {name} | {info['size'] / MB:.1f} MB | {', '.join(info['abis']) or '—'} | {info['classes']} | "
                  f"{', '.join(info['trackers']) or '0'} | {short} | {'**FAIL**' if errors else 'ok'} |")
        notes += [f"- {name}: **{e}**" for e in errors] + [f"- {name}: {w}" for w in warnings]
    if notes:
        md += ["", *notes]
    md.append("")
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as f:
            f.write("\n".join(md) + "\n")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
