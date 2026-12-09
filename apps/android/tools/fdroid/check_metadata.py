#!/usr/bin/env python3
"""Checks the store listing F-Droid reads from fastlane/metadata/android/<locale>/.

    python3 -I apps/android/tools/fdroid/check_metadata.py [--root REPO] [--gradle app/build.gradle.kts]

Per locale (en-US must exist):
  - title.txt (1 to 50 characters), short_description.txt (1 to 80),
    full_description.txt (1 to 4000), all UTF-8, no leading or trailing blank lines;
  - changelogs/<versionCode>.txt for the versionCode literal in
    app/build.gradle.kts (en-US only), at most 500 characters; an older
    changelog over 500 characters is a warning (released notes are not
    rewritten);
  - images/icon.png: a 512 x 512 PNG; images/featureGraphic.(png|jpg): 1024 x 500;
    images/phoneScreenshots/: at least two PNG or JPEG files, each between 320 and
    3840 pixels on both sides, none larger than 8 MB (en-US only; other locales
    fall back to it).

Exit status 1 with one line per problem; warnings do not fail. Standard library only (image sizes are
read from the PNG and JPEG headers).
"""
import argparse
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", "..", "..", ".."))
LIMITS = {"title.txt": 50, "short_description.txt": 80, "full_description.txt": 4000}
CHANGELOG_LIMIT = 500


def image_size(path):
    """(kind, width, height) from a PNG or JPEG header; ValueError for anything else."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:8] == b"\x89PNG\r\n\x1a\n" and data[12:16] == b"IHDR":
        w, h = struct.unpack(">II", data[16:24])
        return "png", w, h
    if data[:2] == b"\xff\xd8":
        i = 2
        while i + 4 <= len(data):
            if data[i] != 0xFF:
                raise ValueError(f"{path}: broken JPEG marker at byte {i}")
            marker = data[i + 1]
            if marker in (0xD8, 0x01) or 0xD0 <= marker <= 0xD7:
                i += 2
                continue
            (length,) = struct.unpack(">H", data[i + 2:i + 4])
            # Start of frame (baseline, progressive, ...), not DHT/JPG/DAC.
            if 0xC0 <= marker <= 0xCF and marker not in (0xC4, 0xC8, 0xCC):
                h, w = struct.unpack(">HH", data[i + 5:i + 9])
                return "jpeg", w, h
            i += 2 + length
        raise ValueError(f"{path}: no JPEG frame header")
    raise ValueError(f"{path}: not a PNG or JPEG file")


def version_code(gradle_file):
    with open(gradle_file, encoding="utf-8") as f:
        m = re.search(r"^\s*versionCode\s*=\s*(\d+)\s*$", f.read(), re.M)
    if not m:
        raise SystemExit(f"{gradle_file}: no 'versionCode = <number>' line")
    return int(m.group(1))


def check_text(path, limit, problems, warnings=None):
    if not os.path.isfile(path):
        problems.append(f"{path}: missing")
        return
    try:
        with open(path, encoding="utf-8") as f:
            text = f.read()
    except UnicodeDecodeError:
        problems.append(f"{path}: not UTF-8")
        return
    body = text.strip()
    if not body:
        problems.append(f"{path}: empty")
    elif len(body) > limit:
        (problems if warnings is None else warnings).append(f"{path}: {len(body)} characters, the limit is {limit}")
    if text.startswith(("\n", " ", "\t")):
        problems.append(f"{path}: starts with blank space")


def check_locale(folder, code, problems, warnings, main=False):
    for name, limit in LIMITS.items():
        if main or os.path.exists(os.path.join(folder, name)):
            check_text(os.path.join(folder, name), limit, problems)
    changelogs = os.path.join(folder, "changelogs")
    if os.path.isdir(changelogs):
        for name in sorted(os.listdir(changelogs)):
            if not re.fullmatch(r"\d+\.txt", name):
                problems.append(f"{os.path.join(changelogs, name)}: changelogs are named <versionCode>.txt")
                continue
            current = code is not None and name == f"{code}.txt"
            check_text(os.path.join(changelogs, name), CHANGELOG_LIMIT, problems, None if current else warnings)
    if main and code is not None and not os.path.isfile(os.path.join(changelogs, f"{code}.txt")):
        problems.append(f"{changelogs}: no {code}.txt for versionCode {code} in app/build.gradle.kts")
    images = os.path.join(folder, "images")
    if not main and not os.path.isdir(images):
        return

    def sized(path, want_kind, w, h):
        try:
            kind, iw, ih = image_size(path)
        except (OSError, ValueError) as e:
            problems.append(str(e))
            return
        if want_kind and kind != want_kind:
            problems.append(f"{path}: a {kind.upper()} file, expected {want_kind.upper()}")
        if (iw, ih) != (w, h):
            problems.append(f"{path}: {iw} x {ih} pixels, expected {w} x {h}")

    icon = os.path.join(images, "icon.png")
    if os.path.isfile(icon):
        sized(icon, "png", 512, 512)
    elif main:
        problems.append(f"{icon}: missing")
    features = [os.path.join(images, n) for n in ("featureGraphic.png", "featureGraphic.jpg") if os.path.isfile(os.path.join(images, n))]
    if len(features) > 1:
        problems.append(f"{images}: both featureGraphic.png and featureGraphic.jpg")
    for f in features:
        sized(f, None, 1024, 500)
    if main and not features:
        problems.append(f"{images}/featureGraphic.png: missing")
    shots_dir = os.path.join(images, "phoneScreenshots")
    shots = sorted(os.listdir(shots_dir)) if os.path.isdir(shots_dir) else []
    if main and len(shots) < 2:
        problems.append(f"{shots_dir}: {len(shots)} screenshots, at least 2 expected")
    for n in shots:
        p = os.path.join(shots_dir, n)
        if not re.fullmatch(r"[A-Za-z0-9_.-]+\.(png|jpg|jpeg)", n):
            problems.append(f"{p}: screenshots are .png or .jpg files with plain names")
            continue
        if os.path.getsize(p) > 8_000_000:
            problems.append(f"{p}: larger than 8 MB")
        try:
            _, w, h = image_size(p)
        except (OSError, ValueError) as e:
            problems.append(str(e))
            continue
        if not (320 <= w <= 3840 and 320 <= h <= 3840):
            problems.append(f"{p}: {w} x {h} pixels, each side must be 320 to 3840")


def check(root, gradle_file):
    """(problems, warnings)."""
    problems, warnings = [], []
    base = os.path.join(root, "fastlane", "metadata", "android")
    if not os.path.isdir(os.path.join(base, "en-US")):
        return [f"{base}/en-US: missing"], warnings
    code = version_code(gradle_file) if gradle_file else None
    for locale in sorted(os.listdir(base)):
        folder = os.path.join(base, locale)
        if os.path.isdir(folder):
            check_locale(folder, code, problems, warnings, main=(locale == "en-US"))
    return problems, warnings


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--root", default=ROOT, help="repository root (default: this checkout)")
    ap.add_argument("--gradle", default=os.path.join(ROOT, "apps", "android", "app", "build.gradle.kts"),
                    help="the app's build file, for its versionCode literal ('' to skip)")
    args = ap.parse_args()
    problems, warnings = check(args.root, args.gradle or None)
    for p in problems:
        print("ERROR " + p.replace(os.path.join(args.root, ""), ""))
    for w in warnings:
        print("warning " + w.replace(os.path.join(args.root, ""), ""))
    if not problems:
        print("fastlane metadata: ok")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
