#!/usr/bin/env python3
"""The pure parts of the F-Droid repository workflow (.github/workflows/fdroid-repo.yml,
docs/fdroid.md): which releases and APKs go into the repository, the app's metadata
from the fastlane store listing, and the repository settings for fdroid's config.yml.
fdroidserver itself (fdroid init, fdroid update) runs in the workflow. Standard
library only.

    python3 -I infra/scripts/fdroid_repo.py tags RELEASES_JSON [--keep N] [--tag vX.Y.Z]

prints the tags of the newest N official releases (v<major>.<minor>.<patch>, published,
not a pre-release, with an update.json), newest first, starting at --tag when given.
RELEASES_JSON is the GitHub API's list of releases (GET /repos/OWNER/REPO/releases),
newest first: one JSON array, or one release per line (gh api --paginate --jq '.[]').

    python3 -I infra/scripts/fdroid_repo.py apks UPDATE_JSON

prints "<sha256>  <name>" (sha256sum -c input) for each APK the repository takes from
that release: every ABI when update.json gives each APK its own versionCode (one
versionCode per ABI, base * 10 + digit), only arm64-v8a for a release from before that
(its three APKs share one versionCode, and F-Droid lists one APK per versionCode).

    python3 -I infra/scripts/fdroid_repo.py metadata --fastlane DIR --out WORKDIR \\
        --manifest NEWEST_UPDATE_JSON

writes WORKDIR/metadata/org.orbitmaps.app.yml and copies the store listing (title,
descriptions, changelogs, icon, feature graphic, screenshots) to
WORKDIR/metadata/org.orbitmaps.app/en-US/, where fdroid update reads it; the newest
release's changelog (changelogs/<base versionCode>.txt) becomes changelogs/default.txt,
the "What's new" of every APK of that release.

    python3 -I infra/scripts/fdroid_repo.py config --config WORKDIR/config.yml --repo-url URL

adds the repository's name, description, address and the signing passwords (read from
the FDROID_KEYSTORE_PASS environment variable by fdroid, never written to the file) to
the config.yml that fdroid init wrote.
"""
import argparse
import json
import os
import re
import shutil
import sys

PACKAGE = "org.orbitmaps.app"
TAG = re.compile(r"v[0-9]+\.[0-9]+\.[0-9]+")
SHA256 = re.compile(r"[0-9a-f]{64}")
APK_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]*\.apk")
# The one APK of a release from before per-ABI versionCodes: what almost every phone needs.
SHARED_CODE_ABI = "arm64-v8a"
DEFAULT_KEEP = 3

REPO_NAME = "Orbit"
REPO_DESCRIPTION = (
    "The Orbit project's own F-Droid repository: the official, signed releases of Orbit, "
    "offline maps, search and navigation from open data. Built from "
    "https://github.com/namanwtf/orbit releases."
)

# The listing's fixed fields; name, summary, description, changelog and graphics come
# from the fastlane listing. The same as docs/fdroid/org.orbitmaps.app.yml (the draft
# for the main F-Droid repository) without its build recipe: this repository lists the
# project's own signed release APKs.
METADATA = """\
# Written by infra/scripts/fdroid_repo.py for the project's own F-Droid repository
# (.github/workflows/fdroid-repo.yml). Name, summary, description, changelog and
# graphics come from metadata/{package}/en-US/ (the fastlane store listing).
Categories:
  - Navigation
License: Apache-2.0
AuthorName: Orbit contributors
WebSite: https://github.com/namanwtf/orbit
SourceCode: https://github.com/namanwtf/orbit
IssueTracker: https://github.com/namanwtf/orbit/issues
Changelog: https://github.com/namanwtf/orbit/blob/HEAD/CHANGELOG.md
AutoName: Orbit
AntiFeatures:
  NonFreeNet:
    en-US: Region downloads and the online map services are hosted on servers the project does not run.
"""


def load_releases(text):
    """The GitHub API's release list: one JSON array, or one release object per line
    (gh api --paginate --jq '.[]', which reads every page)."""
    text = text.strip()
    if not text:
        return []
    if text.startswith("["):
        return json.loads(text)
    return [json.loads(line) for line in text.splitlines() if line.strip()]


def release_tags(releases, keep=DEFAULT_KEEP, start=None):
    """Tags of up to keep official releases, newest first (the API's order), from start down."""
    if keep < 1:
        raise SystemExit(f"--keep must be at least 1, got {keep}")
    if start and not TAG.fullmatch(start):
        raise SystemExit(f"--tag must be an official release tag (vX.Y.Z), got {start!r}")
    tags, seen = [], start is None or start == ""
    for r in releases:
        tag = r.get("tag_name") or ""
        if not seen:
            if tag != start:
                continue
            seen = True
        if r.get("draft") or r.get("prerelease") or not TAG.fullmatch(tag):
            if tag == start:
                raise SystemExit(f"{start} is not a published official release")
            continue
        if not any(a.get("name") == "update.json" for a in r.get("assets") or []):
            continue
        tags.append(tag)
        if len(tags) == keep:
            break
    if not seen:
        raise SystemExit(f"no release {start}")
    return tags


def repo_apks(doc):
    """[(name, sha256)] of the APKs the repository takes from one release's update.json."""
    if doc.get("v") != 1:
        raise SystemExit(f"update.json version {doc.get('v')!r} is not supported")
    if doc.get("package") not in (None, PACKAGE):
        raise SystemExit(f"update.json is for {doc.get('package')}, not {PACKAGE}")
    apks = doc.get("apks") or {}
    entries = []
    for abi, a in apks.items():
        name, sha = a.get("name", ""), str(a.get("sha256", "")).lower()
        if not APK_NAME.fullmatch(name) or not SHA256.fullmatch(sha):
            raise SystemExit(f"update.json: bad entry for {abi}")
        entries.append((abi, name, sha, a.get("versionCode")))
    codes = [code for _, _, _, code in entries]
    per_abi = bool(entries) and all(isinstance(c, int) and c > 0 for c in codes) and len(set(codes)) == len(codes)
    picked = [(name, sha) for abi, name, sha, _ in entries if per_abi or abi == SHARED_CODE_ABI]
    if not picked:
        raise SystemExit("update.json lists no APK the repository can take")
    return picked


def write_metadata(fastlane, out, newest):
    """metadata/<package>.yml and metadata/<package>/en-US/ under out (fdroid's working directory)."""
    meta = os.path.join(out, "metadata")
    listing = os.path.join(meta, PACKAGE, "en-US")
    for required in ("title.txt", "short_description.txt", "full_description.txt"):
        if not os.path.isfile(os.path.join(fastlane, required)):
            raise SystemExit(f"{fastlane} has no {required}")
    if os.path.exists(listing):
        shutil.rmtree(listing)
    shutil.copytree(fastlane, listing)
    base = newest.get("versionCode")
    if not isinstance(base, int):
        raise SystemExit("the newest update.json has no versionCode")
    notes = os.path.join(listing, "changelogs", f"{base}.txt")
    if os.path.isfile(notes):
        shutil.copyfile(notes, os.path.join(listing, "changelogs", "default.txt"))
    else:
        print(f"warning: no changelogs/{base}.txt; the repository shows no notes for this release", file=sys.stderr)
    with open(os.path.join(meta, f"{PACKAGE}.yml"), "w", encoding="utf-8") as f:
        f.write(METADATA.format(package=PACKAGE))
    return listing


def config_lines(repo_url):
    """Lines for fdroid's config.yml (YAML; the passwords are read from the environment)."""
    if not re.fullmatch(r"https://[A-Za-z0-9.-]+(/[A-Za-z0-9._~-]+)*/repo", repo_url):
        raise SystemExit(f"--repo-url must be an https URL ending in /repo: {repo_url!r}")
    return [
        "",
        "# Added by infra/scripts/fdroid_repo.py (.github/workflows/fdroid-repo.yml).",
        f"repo_url: {json.dumps(repo_url)}",
        f"repo_name: {json.dumps(REPO_NAME)}",
        f"repo_description: {json.dumps(REPO_DESCRIPTION)}",
        # Every APK of the releases the workflow picked stays in the repository; none is archived.
        "archive_older: 0",
        # PKCS12 (keytool's default): the key password is the keystore password.
        "keystorepass: {env: FDROID_KEYSTORE_PASS}",
        "keypass: {env: FDROID_KEYSTORE_PASS}",
    ]


def add_config(path, repo_url):
    with open(path, encoding="utf-8") as f:
        text = f.read()
    ours = config_lines(repo_url)
    keys = {line.split(":", 1)[0] for line in ours if line and not line.startswith("#")}
    for line in text.splitlines():
        key = line.split(":", 1)[0]
        if key in keys:
            raise SystemExit(f"{path} already sets {key}")
    with open(path, "a", encoding="utf-8") as f:
        if not text.endswith("\n"):
            f.write("\n")
        f.write("\n".join(ours) + "\n")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("tags")
    p.add_argument("releases")
    p.add_argument("--keep", type=int, default=DEFAULT_KEEP)
    p.add_argument("--tag", default="")
    p = sub.add_parser("apks")
    p.add_argument("manifest")
    p = sub.add_parser("metadata")
    p.add_argument("--fastlane", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--manifest", required=True, help="update.json of the newest release in the repository")
    p = sub.add_parser("config")
    p.add_argument("--config", required=True)
    p.add_argument("--repo-url", required=True)
    args = ap.parse_args(argv)
    if args.cmd == "tags":
        with open(args.releases, encoding="utf-8") as f:
            releases = load_releases(f.read())
        for tag in release_tags(releases, args.keep, args.tag or None):
            print(tag)
    elif args.cmd == "apks":
        with open(args.manifest, encoding="utf-8") as f:
            doc = json.load(f)
        for name, sha in repo_apks(doc):
            print(f"{sha}  {name}")
    elif args.cmd == "metadata":
        with open(args.manifest, encoding="utf-8") as f:
            newest = json.load(f)
        write_metadata(args.fastlane, args.out, newest)
    elif args.cmd == "config":
        add_config(args.config, args.repo_url)
    return 0


if __name__ == "__main__":
    sys.exit(main())
