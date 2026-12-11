#!/usr/bin/env python3
"""Release-asset steps of the packs publish job (.github/workflows/packs.yml),
through the GitHub REST API (gh api). Standard library only.

    lock    --ref refs/locks/packs-manifest --sha SHA [--wait-minutes 30] [--stale-minutes 25]
            Take the manifest lock: create the git ref --ref, pointing at a new
            commit (tree of SHA) whose message names this run. Creating a ref is
            atomic, so only one run holds it. When another run holds it, wait
            with growing pauses; a lock older than --stale-minutes (its run died
            without releasing it) is taken over with a fast-forward-only update,
            so two waiters cannot both take it. Prints sha=<lock commit> to
            $GITHUB_OUTPUT. Exit 1 when the lock was not taken in time.
    unlock  --ref refs/locks/packs-manifest --sha LOCK_SHA
            Release the lock: delete the ref, only while it still points at
            LOCK_SHA (a run whose lock was taken over leaves the new holder's).
    fetch   --tag TAG --name packs.json --out FILE
            Download a release asset, with retries. Exit 3 when the release does
            not hold it (nor NAME.gz, which is decompressed instead), 1 when it
            could not be downloaded: a publish never merges onto an empty base
            because of a passing network error.
    put     --tag TAG --file FILE [--name NAME]
            Upload FILE as asset NAME (default: its file name) without a moment
            where a failed upload leaves no asset: upload it as NAME.next, then
            delete the old NAME and rename NAME.next to NAME (a second or so
            without it, instead of the whole upload with --clobber), each step
            retried with backoff; if the rename keeps failing, upload NAME
            directly. Checks that NAME is there with FILE's sha256 at the end;
            exit 1 otherwise.
    present --out-entries FILE ENTRY.json…
            Check that every file and gzip or xz copy of each entry is in its release
            (the asset its url names, with the entry's sha256). An entry with a
            missing file is left out with an error: it keeps its published
            entry. Exit 3 when one was left out.
    prune   --keep packs.json… --default-release TAG [--min-age-hours 6] [--max-fraction 0.5]
            [--minutes 5] [--dry-run]
            Delete region files no manifest given with --keep refers to: in the
            releases those manifests use, the assets shaped like region files
            (never packs.json, packs.json.gz, region-index.json) that no
            region's file or copy names (its url, or its name next to the
            manifest in TAG), uploaded more than --min-age-hours ago (so files
            of a publish still running are never touched). The publish job
            keeps the manifest it just published and the one it replaced, so a
            phone that read packs.json a little earlier still finds its files.
            A release where this would delete more than --max-fraction of its
            region files is skipped with a warning. Stops after --minutes.

Needs gh (GH_TOKEN, GH_REPO=owner/repo). RELEASE_ATTEMPTS (default 5) and
RELEASE_BACKOFF_SECONDS (default 10) set the retries.
"""
import argparse
import datetime as dt
import gzip
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time

ASSET_RE = re.compile(r"^https://github\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/([^/]+)$")
# Region files (packs_manifest.py FILES/OPTIONAL_FILES, their .gz and .xz copies, plain or content_name).
PACK_ASSET_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*\.(?:pmtiles|json|tar|bin)(?:\.gz|\.xz)?$")
# Never deleted by prune, whatever references them.
PROTECTED = {"packs.json", "packs.json.gz", "region-index.json"}
HTTP_STATUS_RE = re.compile(r"\(HTTP (\d{3})\)")


def log(msg):
    print(msg, file=sys.stderr, flush=True)


class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__(f"HTTP {status}: {message}")
        self.status = status


class GitHub:
    """gh api calls. Tests replace `run` (argv, stdin text) -> (exit status, stdout, stderr)
    and `sleep`/`now`."""

    def __init__(self, repo, attempts=5, backoff=10, run=None, sleep=time.sleep, now=time.time):
        self.repo = repo
        self.attempts = attempts
        self.backoff = backoff
        self.run = run or self._run
        self.sleep = sleep
        self.now = now

    @staticmethod
    def _run(argv, stdin=None):
        p = subprocess.run(argv, input=stdin, capture_output=True, text=True)
        return p.returncode, p.stdout, p.stderr

    def api(self, method, path, body=None):
        """One REST call: the decoded JSON body (None when empty). ApiError on failure."""
        argv = ["gh", "api", "-X", method, path]
        if body is not None:
            argv += ["--input", "-"]
        rc, out, err = self.run(argv, json.dumps(body) if body is not None else None)
        if rc != 0:
            m = HTTP_STATUS_RE.search(err) or HTTP_STATUS_RE.search(out)
            raise ApiError(int(m.group(1)) if m else 0, (err or out).strip()[:300])
        return json.loads(out) if out.strip() else None

    def retrying(self, what, fn, retry_on=lambda e: e.status == 0 or e.status >= 500 or e.status in (403, 408, 429)):
        """fn() with backoff on transient errors (network, 5xx, rate limits)."""
        for i in range(1, self.attempts + 1):
            try:
                return fn()
            except ApiError as e:
                if i >= self.attempts or not retry_on(e):
                    raise
                log(f"{what}: {e} (try {i} of {self.attempts}); trying again in {self.backoff * i} s")
                self.sleep(self.backoff * i)

    def release_id(self, tag):
        """The release's id, or None when there is no such release."""
        try:
            return self.retrying(f"release {tag}", lambda: self.api("GET", f"repos/{self.repo}/releases/tags/{tag}"))["id"]
        except ApiError as e:
            if e.status == 404:
                return None
            raise

    def assets(self, tag):
        """{name: asset} of a release (empty when there is none)."""
        rid = self.release_id(tag)
        out = {}
        if rid is None:
            return out
        page = 1
        while True:
            rows = self.retrying(f"assets of {tag}", lambda: self.api(
                "GET", f"repos/{self.repo}/releases/{rid}/assets?per_page=100&page={page}"))
            if not rows:
                return out
            for a in rows:
                out[a["name"]] = a
            page += 1

    def gh(self, what, argv):
        """A gh command other than api (upload, download), with retries; True when it worked."""
        for i in range(1, self.attempts + 1):
            rc, _out, err = self.run(argv, None)
            if rc == 0:
                return True
            log(f"{what} failed (try {i} of {self.attempts}): {err.strip()[:300]}")
            if i < self.attempts:
                self.sleep(self.backoff * i)
        return False


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def digest_ok(asset, want):
    """True when the asset is complete and its digest (when GitHub gives one) is sha256 `want`."""
    if asset is None or asset.get("state", "uploaded") != "uploaded":
        return False
    return not asset.get("digest") or asset["digest"] == f"sha256:{want}"


def parse_time(text):
    return dt.datetime.fromisoformat(str(text).replace("Z", "+00:00")).timestamp()


# --- lock ------------------------------------------------------------------

def lock_message():
    run = os.environ.get("GITHUB_RUN_ID", "local")
    attempt = os.environ.get("GITHUB_RUN_ATTEMPT", "1")
    server = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    return f"packs manifest lock\n\nHeld by run {run} (attempt {attempt}): {server}/{repo}/actions/runs/{run}\n"


def acquire(gh, ref, sha, wait_s, stale_s, first_pause=15, max_pause=120):
    """Take the lock ref; returns the lock commit's sha. ApiError/TimeoutError when it cannot."""
    short = ref[len("refs/"):]
    tree = gh.retrying("commit", lambda: gh.api("GET", f"repos/{gh.repo}/git/commits/{sha}"))["tree"]["sha"]

    def commit(parent):
        body = {"message": lock_message(), "tree": tree, "parents": [parent]}
        return gh.retrying("lock commit", lambda: gh.api("POST", f"repos/{gh.repo}/git/commits", body))["sha"]

    mine = commit(sha)
    deadline = gh.now() + wait_s
    pause = first_pause
    while True:
        try:
            gh.retrying("lock", lambda: gh.api("POST", f"repos/{gh.repo}/git/refs", {"ref": ref, "sha": mine}))
            log(f"took the lock {ref} ({mine})")
            return mine
        except ApiError as e:
            if e.status != 422:
                raise
        # Held (422: the ref exists). By whom, since when?
        try:
            held = gh.retrying("lock", lambda: gh.api("GET", f"repos/{gh.repo}/git/ref/{short}"))["object"]["sha"]
        except ApiError as e:
            if e.status == 404:
                continue  # released in between: try again at once
            raise
        if held == mine:
            # Our own create went through although its answer was lost (and it was sent again).
            log(f"took the lock {ref} ({mine})")
            return mine
        info = gh.retrying("lock commit", lambda: gh.api("GET", f"repos/{gh.repo}/git/commits/{held}"))
        age = gh.now() - parse_time(info["committer"]["date"])
        holder = info.get("message", "").strip().splitlines()[-1] if info.get("message") else held
        if age > stale_s:
            # Its run died without releasing it. A fast-forward-only update from exactly that commit:
            # when two runs try, the second fails (the ref has moved) and goes on waiting.
            take = commit(held)
            try:
                gh.retrying("lock", lambda: gh.api("PATCH", f"repos/{gh.repo}/git/refs/{short}",
                                                   {"sha": take, "force": False}))
                log(f"::warning::took over the manifest lock, unreleased for {age / 60:.0f} min ({holder})")
                return take
            except ApiError as e:
                if e.status not in (409, 422):
                    raise
                log("another run took the stale lock first")
        left = deadline - gh.now()
        if left <= 0:
            raise TimeoutError(f"the manifest lock is still held after {wait_s / 60:.0f} min: {holder}")
        log(f"waiting for the manifest lock (held for {age / 60:.1f} min: {holder}); next try in {min(pause, left):.0f} s")
        gh.sleep(min(pause, left))
        pause = min(pause * 2, max_pause)


def release(gh, ref, mine):
    """Delete the lock ref while it still points at `mine`. True when it is gone or not ours."""
    short = ref[len("refs/"):]
    try:
        held = gh.retrying("lock", lambda: gh.api("GET", f"repos/{gh.repo}/git/ref/{short}"))["object"]["sha"]
    except ApiError as e:
        if e.status == 404:
            log("the manifest lock is already released")
            return True
        raise
    if held != mine:
        log(f"::warning::the manifest lock is held by another run now ({held}); left as it is")
        return True
    gh.retrying("unlock", lambda: gh.api("DELETE", f"repos/{gh.repo}/git/refs/{short}"))
    log(f"released the lock {ref}")
    return True


def cmd_lock(gh, a):
    try:
        mine = acquire(gh, a.ref, a.sha, a.wait_minutes * 60, a.stale_minutes * 60)
    except (ApiError, TimeoutError) as e:
        log(f"::error::could not take the manifest lock: {e}")
        return 1
    out = os.environ.get("GITHUB_OUTPUT")
    if out:
        with open(out, "a", encoding="utf-8") as f:
            f.write(f"sha={mine}\n")
    print(mine)
    return 0


def cmd_unlock(gh, a):
    try:
        release(gh, a.ref, a.sha)
    except ApiError as e:
        log(f"::error::could not release the manifest lock {a.ref}: {e}. Another run takes it over once it "
            "is stale (--stale-minutes); delete the ref to release it sooner")
        return 1
    return 0


# --- fetch / put ------------------------------------------------------------

def fetch(gh, tag, name, out):
    """0: downloaded to `out`; 3: the release has neither NAME nor NAME.gz; 1: failed."""
    assets = gh.assets(tag)
    for asset_name, packed in ((name, False), (name + ".gz", True)):
        asset = assets.get(asset_name)
        if asset is None or asset.get("state", "uploaded") != "uploaded":
            continue
        if packed:
            log(f"::warning::{tag} has no {name}; using {asset_name}")
        with tempfile.TemporaryDirectory() as d:
            if not gh.gh(f"downloading {tag}/{asset_name}",
                         ["gh", "release", "download", tag, "--pattern", asset_name, "--dir", d, "--clobber"]):
                return 1
            got = os.path.join(d, asset_name)
            if not os.path.isfile(got) or (asset.get("size") is not None and os.path.getsize(got) != asset["size"]):
                log(f"{tag}/{asset_name}: incomplete download")
                return 1
            os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
            if packed:
                with gzip.open(got, "rb") as src, open(out, "wb") as dst:
                    shutil.copyfileobj(src, dst)
            else:
                shutil.move(got, out)
        return 0
    return 3


def put(gh, tag, path, name):
    """Upload `path` as asset `name` (see the module doc). True when it is there with the file's sha256."""
    want = sha256(path)
    temp = name + ".next"
    with tempfile.TemporaryDirectory() as d:
        staged = os.path.join(d, temp)
        shutil.copyfile(path, staged)
        for i in range(1, gh.attempts + 1):
            if i > 1:
                gh.sleep(gh.backoff * i)
            try:
                if not gh.gh(f"uploading {tag}/{temp}", ["gh", "release", "upload", tag, staged, "--clobber"]):
                    break
                assets = gh.assets(tag)
                new = assets.get(temp)
                if not digest_ok(new, want):
                    log(f"{tag}/{temp}: not there after the upload (try {i} of {gh.attempts})")
                    continue
                old = assets.get(name)
                if old is not None:
                    gh.retrying(f"deleting the old {name}",
                                lambda: gh.api("DELETE", f"repos/{gh.repo}/releases/assets/{old['id']}"))
                gh.retrying(f"renaming {temp}", lambda: gh.api("PATCH", f"repos/{gh.repo}/releases/assets/{new['id']}",
                                                               {"name": name}))
                if digest_ok(gh.assets(tag).get(name), want):
                    log(f"{tag}/{name} published ({want[:12]})")
                    return True
            except ApiError as e:
                log(f"{tag}/{name}: {e} (try {i} of {gh.attempts})")
        # Last resort: the plain upload (it replaces whatever is there).
        log(f"::warning::{tag}/{name}: the swap did not work; uploading it directly")
        direct = os.path.join(d, name)
        shutil.copyfile(path, direct)
        if gh.gh(f"uploading {tag}/{name}", ["gh", "release", "upload", tag, direct, "--clobber"]):
            try:
                if digest_ok(gh.assets(tag).get(name), want):
                    return True
            except ApiError as e:
                log(f"{tag}: {e}")
    return False


def cmd_fetch(gh, a):
    try:
        rc = fetch(gh, a.tag, a.name, a.out)
    except ApiError as e:
        log(f"::error::could not list the assets of {a.tag}: {e}")
        return 1
    if rc == 3:
        log(f"{a.tag} has no {a.name}")
    elif rc != 0:
        log(f"::error::could not download {a.tag}/{a.name}")
    return rc


def cmd_put(gh, a):
    name = a.name or os.path.basename(a.file)
    try:
        ok = put(gh, a.tag, a.file, name)
    except ApiError as e:
        log(f"{a.tag}: {e}")
        ok = False
    if not ok:
        log(f"::error::could not publish {a.tag}/{name}")
        return 1
    return 0


# --- references --------------------------------------------------------------

def file_assets(region, repo, default_release):
    """(release, asset name, sha256) of every file and gzip or xz copy of a manifest region: from its url
    (a release download URL of `repo`), else its name next to the manifest. Other hosts: None."""
    out = []
    files = region.get("files") if isinstance(region, dict) else None
    for f in (files.values() if isinstance(files, dict) else []):
        for d in (f, *((f.get("gzip"), f.get("xz")) if isinstance(f, dict) else ())):
            if not isinstance(d, dict) or not isinstance(d.get("name"), str):
                continue
            url = d.get("url")
            if isinstance(url, str):
                m = ASSET_RE.match(url)
                if not m or f"{m.group(1)}/{m.group(2)}".lower() != repo.lower():
                    out.append(None)
                    continue
                out.append((m.group(3), m.group(4), d.get("sha256")))
            else:
                out.append((default_release, d["name"], d.get("sha256")))
    return out


def load_manifest(path):
    with open(path, encoding="utf-8") as f:
        m = json.load(f)
    if not isinstance(m, dict) or m.get("v") != 2 or not isinstance(m.get("regions"), list) or not m["regions"]:
        raise ValueError(f"{path} is not a packs.json v2 with regions")
    return m


def cmd_present(gh, a):
    cache, kept, missing = {}, [], []
    for path in a.entries:
        with open(path, encoding="utf-8") as f:
            entry = json.load(f)
        problems = []
        for ref in file_assets(entry, gh.repo, a.default_release):
            if ref is None:
                problems.append("a file url is not a release of this repository")
                continue
            tag, name, want = ref
            if tag not in cache:
                try:
                    cache[tag] = gh.assets(tag)
                except ApiError as e:
                    log(f"::error::could not list the assets of {tag}: {e}")
                    return 1
            if not digest_ok(cache[tag].get(name), want):
                problems.append(f"{tag}/{name} is missing (or differs from the entry)")
        if problems:
            missing.append(entry.get("id", path))
            log(f"::error title={entry.get('id')}::{entry.get('id')} is not published (it keeps its published "
                "entry): " + "; ".join(problems))
        else:
            kept.append(path)
    with open(a.out_entries, "w", encoding="utf-8") as f:
        f.write("".join(p + "\n" for p in kept))
    log(f"{len(kept)} entries have all their files in place" + (f"; left out: {' '.join(missing)}" if missing else ""))
    return 3 if missing else 0


# --- prune -------------------------------------------------------------------

def plan_prune(manifests, assets_by_tag, repo, default_release, now, min_age_s, max_fraction):
    """{tag: [assets to delete]} and warnings: region-file assets no manifest refers to, older than
    min_age_s; a release where that is more than max_fraction of its region files is left alone."""
    referenced = set()
    for m in manifests:
        for r in m["regions"]:
            referenced.update((ref[0], ref[1]) for ref in file_assets(r, repo, default_release) if ref)
    plan, warnings = {}, []
    for tag, assets in sorted(assets_by_tag.items()):
        files = [a for a in assets.values() if PACK_ASSET_RE.match(a["name"]) and a["name"] not in PROTECTED]
        gone = []
        for a in files:
            if (tag, a["name"]) in referenced:
                continue
            created = a.get("created_at")
            try:
                age = now - parse_time(created)
            except (TypeError, ValueError):
                continue  # unknown age: kept
            if age >= min_age_s:
                gone.append(a)
        if gone and len(gone) > max_fraction * len(files):
            warnings.append(f"{tag}: {len(gone)} of its {len(files)} region files are referenced by no manifest; "
                            f"more than {max_fraction:.0%}, so none are deleted (check the manifests)")
            continue
        if gone:
            plan[tag] = sorted(gone, key=lambda a: a["name"])
    return plan, warnings


def cmd_prune(gh, a):
    try:
        manifests = [load_manifest(p) for p in a.keep]
    except (OSError, ValueError) as e:
        log(f"::warning::not removing old region files: {e}")
        return 0
    tags = {a.default_release}
    for m in manifests:
        for r in m["regions"]:
            tags.update(ref[0] for ref in file_assets(r, gh.repo, a.default_release) if ref)
    # Only releases of region packs.
    tags = sorted(t for t in tags if t.startswith("packs-") or t == a.default_release)
    try:
        assets_by_tag = {t: gh.assets(t) for t in tags}
    except ApiError as e:
        log(f"::warning::not removing old region files: {e}")
        return 0
    plan, warnings = plan_prune(manifests, assets_by_tag, gh.repo, a.default_release, gh.now(),
                                a.min_age_hours * 3600, a.max_fraction)
    for w in warnings:
        log(f"::warning::{w}")
    stop = gh.now() + a.minutes * 60
    deleted = failed = 0
    for tag, gone in plan.items():
        for asset in gone:
            if gh.now() > stop:
                log(f"time is up: {sum(len(g) for g in plan.values()) - deleted - failed} old files left for the next run")
                break
            if a.dry_run:
                log(f"would delete {tag}/{asset['name']}")
                continue
            try:
                gh.retrying(f"deleting {tag}/{asset['name']}",
                            lambda: gh.api("DELETE", f"repos/{gh.repo}/releases/assets/{asset['id']}"))
                deleted += 1
                log(f"deleted {tag}/{asset['name']}")
            except ApiError as e:
                failed += 1
                log(f"::warning::could not delete {tag}/{asset['name']}: {e}")
    log(f"removed {deleted} region files no manifest refers to" + (f" ({failed} could not be deleted)" if failed else ""))
    return 0


def main(argv=None, gh=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    lk = sub.add_parser("lock")
    lk.add_argument("--ref", required=True)
    lk.add_argument("--sha", required=True, help="a commit of the repository (its tree is reused)")
    lk.add_argument("--wait-minutes", type=float, default=30)
    lk.add_argument("--stale-minutes", type=float, default=25)
    ul = sub.add_parser("unlock")
    ul.add_argument("--ref", required=True)
    ul.add_argument("--sha", required=True, help="the lock commit printed by lock")
    fe = sub.add_parser("fetch")
    fe.add_argument("--tag", required=True)
    fe.add_argument("--name", required=True)
    fe.add_argument("--out", required=True)
    pu = sub.add_parser("put")
    pu.add_argument("--tag", required=True)
    pu.add_argument("--file", required=True)
    pu.add_argument("--name")
    pr = sub.add_parser("present")
    pr.add_argument("--default-release", required=True)
    pr.add_argument("--out-entries", required=True)
    pr.add_argument("entries", nargs="*")
    pn = sub.add_parser("prune")
    pn.add_argument("--keep", action="append", required=True, metavar="PACKS_JSON")
    pn.add_argument("--default-release", required=True)
    pn.add_argument("--min-age-hours", type=float, default=6)
    pn.add_argument("--max-fraction", type=float, default=0.5)
    pn.add_argument("--minutes", type=float, default=5)
    pn.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)
    if gh is None:
        repo = os.environ.get("GH_REPO")
        if not repo:
            sys.exit("GH_REPO (owner/repo) must be set")
        gh = GitHub(repo, attempts=int(os.environ.get("RELEASE_ATTEMPTS", "5")),
                    backoff=float(os.environ.get("RELEASE_BACKOFF_SECONDS", "10")))
    return {"lock": cmd_lock, "unlock": cmd_unlock, "fetch": cmd_fetch, "put": cmd_put,
            "present": cmd_present, "prune": cmd_prune}[a.cmd](gh, a)


if __name__ == "__main__":
    sys.exit(main())
