#!/usr/bin/env python3
"""Writes update.json for the Android app's in-app updater.

    python3 -I infra/scripts/update_manifest.py --dist DIR --version-code N \\
        --version-name NAME --commit SHA --changelog CHANGELOG.md \\
        --url-base https://github.com/OWNER/REPO/releases/download/android-test-latest/ \\
        --out update.json [--published 2026-11-29T10:00:00Z] \\
        [--channel beta] [--name-template orbit-{abi}.apk] \\
        [--package org.orbitmaps.app.beta] [--signer SHA256_OF_SIGNING_CERT] \\
        [--notes-file fastlane/metadata/android/en-US/changelogs/N.txt]

DIR holds the APKs named by --name-template: the test channel publishes
orbit-<abi>.apk (the default), the official release orbit-<versionName>-<abi>.apk
(--name-template 'orbit-{version}-{abi}.apk' --channel release, with the
releases/download/<tag>/ --url-base of that release, so a saved offer's links keep
working after the next release). The file names each one with its download
URL, size and SHA-256, so the app can check what it downloaded before it installs it
(apps/android/app/src/main/java/org/orbitmaps/app/update/UpdateManifest.kt
reads it). "package" is the applicationId of the APKs (left out when --package
is not given); the app never offers a file whose package is not its own. "signer"
is the SHA-256 of the APKs' signing certificate (left out when --signer is not
given); the app does not offer APKs signed with another key than its own.
"versionCode" is the release's base code, the one the app compares with its own
(BuildConfig.BASE_VERSION_CODE); each APK entry also carries its own
"versionCode", base * 10 + the ABI's digit (ABI_VERSION_DIGITS, the same as
app/build.gradle.kts), which the app ignores and the F-Droid repository
workflow reads (infra/scripts/fdroid_repo.py).
"notes" is one paragraph made from the Unreleased section of
CHANGELOG.md (lines that start with "Testing:" are internal and left out), or,
with --notes-file, from that file's bullet lines: the official release passes
the store notes it already curates (fastlane/.../changelogs/<versionCode>.txt),
so the updater shows what users notice instead of the first CHANGELOG lines.
Standard library only.

    python3 -I infra/scripts/update_manifest.py notes CHANGELOG.md

prints just that paragraph.
"""
import argparse
import datetime
import hashlib
import json
import os
import re
import sys

ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
# One versionCode per ABI: base * 10 + digit (app/build.gradle.kts, abiVersionDigits).
ABI_VERSION_DIGITS = {"armeabi-v7a": 1, "arm64-v8a": 2, "x86_64": 3}
# The largest base code: base * 10 + 9 stays within Android's 2100000000.
MAX_BASE_VERSION_CODE = 209_999_999
MAX_NOTES = 600
SKIP_SECTIONS = {"in progress"}
# CHANGELOG lines with this prefix are about the project's own tests, not the app.
INTERNAL_PREFIXES = ("testing:",)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def plain(text):
    """Markdown of one changelog line to plain text."""
    text = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", text)  # links
    text = re.sub(r"\*\*|__|`", "", text)  # bold, code
    text = re.sub(r"\s*\(\d{4}-\d{2}-\d{2}\)\s*$", "", text)  # the date at the end
    return re.sub(r"\s+", " ", text).strip()


def first_sentence(text):
    m = re.match(r"(.+?[.!?])(?=\s+[A-Z0-9(\"“]|$)", text)
    return (m.group(1) if m else text).strip()


def section(changelog_text, want):
    """[(subsection, [bullet, ...]), ...] of the first '## ' block whose title
    (lower-cased) satisfies want(title), in file order."""
    sections, current, bullet, inside = [], None, None, False
    for line in changelog_text.splitlines():
        if line.startswith("## "):
            if inside:
                break
            inside = want(line[3:].strip().lower())
            continue
        if not inside:
            continue
        if line.startswith("### "):
            current = (line[4:].strip(), [])
            sections.append(current)
            bullet = None
        elif current is not None and line.startswith("- "):
            bullet = [line[2:]]
            current[1].append(bullet)
        elif current is not None and bullet is not None and line.startswith("  ") and line.strip():
            bullet.append(line.strip())
        elif not line.strip():
            bullet = None
    return [(name, [plain(" ".join(b)) for b in items]) for name, items in sections]


def unreleased(changelog_text):
    """[(section, [bullet, ...]), ...] of the Unreleased section, in file order."""
    return section(changelog_text, lambda title: title == "unreleased")


def _notes_from(sections, limit):
    out = ""
    for name, items in sections:
        if name.lower() in SKIP_SECTIONS:
            continue
        label = f"{name}: "
        kept = [item for item in items if item and not item.lower().startswith(INTERNAL_PREFIXES)]
        for i, item in enumerate(kept):
            piece = (label if i == 0 else "") + first_sentence(item)
            candidate = (out + " " + piece).strip()
            if len(candidate) > limit:
                return out or candidate[: limit - 1].rstrip() + "…"
            out = candidate
    return out


def notes(changelog_text, limit=MAX_NOTES):
    """One paragraph: 'Added: A. B. Changed: C.', newest lines first, cut at a
    whole sentence. Taken from the Unreleased section; right after a release,
    when Unreleased carries no changes yet (only In progress, or empty), from
    the newest released version so a fresh build still says what shipped."""
    out = _notes_from(unreleased(changelog_text), limit)
    if out:
        return out
    return _notes_from(section(changelog_text, lambda title: title != "unreleased"), limit)


def notes_from_file(text, limit=MAX_NOTES):
    """One paragraph from curated notes (one '- ' bullet per line, a line that
    is not a bullet continues the one before): each bullet ends with a full
    stop, the bullets joined by spaces, cut at a whole bullet to stay within
    limit."""
    bullets = []
    for line in text.splitlines():
        line = line.strip()
        if not line:
            continue
        if line.startswith(("- ", "* ")):
            bullets.append(line[2:])
        elif bullets:
            bullets[-1] += " " + line
        else:
            bullets.append(line)
    out = ""
    for bullet in bullets:
        bullet = re.sub(r"\s+", " ", bullet).strip()
        if not bullet:
            continue
        if bullet[-1] not in ".!?":
            bullet += "."
        candidate = (out + " " + bullet).strip()
        if len(candidate) > limit:
            return out or candidate[: limit - 1].rstrip() + "…"
        out = candidate
    return out


def abi_version_code(base, abi):
    """The versionCode of the APK for abi of the release whose base code is base."""
    if not 1 <= base <= MAX_BASE_VERSION_CODE:
        raise SystemExit(f"base versionCode out of range: {base}")
    if abi not in ABI_VERSION_DIGITS:
        raise SystemExit(f"no versionCode digit for ABI {abi!r}")
    return base * 10 + ABI_VERSION_DIGITS[abi]


def build(dist, version_code, version_name, commit, changelog_text, url_base, published,
          channel="beta", name_template="orbit-{abi}.apk", package=None, signer=None, notes_text=None):
    """update.json as a dict. notes_text: curated notes (notes_from_file) in place of
    the CHANGELOG paragraph; None keeps the CHANGELOG one."""
    if not url_base.startswith("https://"):
        raise SystemExit(f"--url-base must be https: {url_base}")
    if not url_base.endswith("/"):
        url_base += "/"
    if not re.fullmatch(r"[0-9a-f]{7,40}", commit.lower()):
        raise SystemExit(f"--commit must be a git commit id: {commit}")
    if not 1 <= version_code <= MAX_BASE_VERSION_CODE:
        raise SystemExit(f"--version-code (the base code) out of range: {version_code}")
    apks = {}
    for abi in ABIS:
        # The test channel publishes orbit-<abi>.apk; the official release publishes
        # orbit-<versionName>-<abi>.apk. The template ({abi}, {version}) names either.
        name = name_template.format(abi=abi, version=version_name)
        path = os.path.join(dist, name)
        if not os.path.isfile(path):
            continue
        apks[abi] = {"name": name, "url": url_base + name, "bytes": os.path.getsize(path), "sha256": sha256(path),
                     "versionCode": abi_version_code(version_code, abi)}
    if not apks:
        raise SystemExit(f"no APK matching {name_template!r} in {dist}")
    doc = {
        "v": 1,
        "channel": channel,
        "versionCode": version_code,
        "versionName": version_name,
        "commit": commit.lower()[:7],
        "published": published,
        "notes": notes(changelog_text) if notes_text is None else notes_from_file(notes_text),
    }
    if package:
        if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+", package):
            raise SystemExit(f"--package must be an application id: {package}")
        doc["package"] = package
    if signer is not None:
        cert = signer.strip().replace(":", "").lower()
        if not re.fullmatch(r"[0-9a-f]{64}", cert):
            raise SystemExit(f"--signer must be a SHA-256 digest (64 hex digits): {signer!r}")
        doc["signer"] = cert
    doc["apks"] = apks
    return doc


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv[:1] == ["notes"]:
        if len(argv) != 2:
            raise SystemExit("usage: update_manifest.py notes CHANGELOG.md")
        with open(argv[1], encoding="utf-8") as f:
            print(notes(f.read()))
        return 0
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--dist", required=True)
    ap.add_argument("--version-code", type=int, required=True)
    ap.add_argument("--version-name", required=True)
    ap.add_argument("--commit", required=True)
    ap.add_argument("--changelog", required=True)
    ap.add_argument("--url-base", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--published", help="ISO 8601 UTC (default: now)")
    ap.add_argument("--channel", default="beta", help='update.json "channel" field (default: beta)')
    ap.add_argument("--name-template", default="orbit-{abi}.apk",
                    help="APK file name per ABI: {abi} and {version} placeholders (default: orbit-{abi}.apk)")
    ap.add_argument("--package", help='update.json "package" field: the applicationId of the APKs (default: not written)')
    ap.add_argument("--signer", help='update.json "signer" field: SHA-256 of the signing certificate (default: not written)')
    ap.add_argument("--notes-file", help='update.json "notes" from this file\'s bullet lines, e.g. the store notes '
                    "(default: from the CHANGELOG's Unreleased section)")
    args = ap.parse_args(argv)
    published = args.published or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    with open(args.changelog, encoding="utf-8") as f:
        changelog_text = f.read()
    notes_text = None
    if args.notes_file:
        with open(args.notes_file, encoding="utf-8") as f:
            notes_text = f.read()
        if not notes_from_file(notes_text):
            raise SystemExit(f"--notes-file has no notes: {args.notes_file}")
    doc = build(args.dist, args.version_code, args.version_name, args.commit, changelog_text, args.url_base, published,
                channel=args.channel, name_template=args.name_template, package=args.package, signer=args.signer,
                notes_text=notes_text)
    tmp = args.out + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(doc, f, ensure_ascii=False, indent=1)
        f.write("\n")
    os.replace(tmp, args.out)
    print(f"{args.out}: versionCode {doc['versionCode']}, {', '.join(doc['apks'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
