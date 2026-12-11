#!/usr/bin/env python3
"""Tests for release_assets.py against a stand-in GitHub (no network): the
manifest lock, the swap upload of packs.json, the base download, the check
that a run's files are in place, and the removal of files no manifest names.

    python3 -I infra/scripts/test_release_assets.py
"""
import gzip
import hashlib
import importlib.util
import io
import json
import os
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout

HERE = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("release_assets", os.path.join(HERE, "release_assets.py"))
ra = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ra)

REPO = "o/r"
BASE = "https://github.com/o/r/releases/download/"
T0 = 1_800_000_000.0  # the stand-in clock starts here
HOUR = 3600


def iso(t):
    import datetime as dt
    return dt.datetime.fromtimestamp(t, dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def sha(data):
    return hashlib.sha256(data).hexdigest()


class FakeGitHub:
    """Just enough of the REST API and gh release upload/download. `fail` maps a call prefix
    ("METHOD path" or "release upload <tag> <name>") to a list of statuses to answer first."""

    def __init__(self):
        self.now = T0
        self.refs = {}
        self.commits = {"base": {"tree": {"sha": "tree0"}, "message": "base", "committer": {"date": iso(T0 - 9e5)}}}
        self.releases = {}
        self.calls = []
        self.fail = {}
        self.sleeps = []
        self.on_sleep = None
        self.next_id = 100

    # --- state helpers
    def asset(self, tag, name, data=b"x", age=10 * HOUR, state="uploaded"):
        rel = self.releases.setdefault(tag, {"id": len(self.releases) + 1, "assets": {}})
        self.next_id += 1
        rel["assets"][name] = {"id": self.next_id, "name": name, "size": len(data), "state": state,
                               "digest": f"sha256:{sha(data)}", "created_at": iso(self.now - age), "data": data}
        return rel["assets"][name]

    def names(self, tag):
        return sorted(self.releases.get(tag, {"assets": {}})["assets"])

    def sleep(self, s):
        self.sleeps.append(s)
        self.now += s
        if self.on_sleep:
            self.on_sleep(self)

    def _failure(self, key):
        for prefix, statuses in self.fail.items():
            if key.startswith(prefix) and statuses:
                return statuses.pop(0)
        return None

    def run(self, argv, stdin=None):
        self.calls.append(" ".join(argv[1:]))
        if argv[1] == "api":
            method, path = argv[3], argv[4]
            body = json.loads(stdin) if stdin else None
            status = self._failure(f"{method} {path}")
            if status:
                return 1, "", f"gh: injected (HTTP {status})"
            status, out = self.api(method, path, body)
            if status >= 300:
                return 1, json.dumps({"message": out}), f"gh: {out} (HTTP {status})"
            return 0, json.dumps(out) if out is not None else "", ""
        if argv[1:3] == ["release", "upload"]:
            tag, path = argv[3], argv[4]
            name = os.path.basename(path)
            if self._failure(f"release upload {tag} {name}"):
                return 1, "", "upload failed"
            rel = self.releases.get(tag)
            if rel is None:
                return 1, "", "release not found"
            if name in rel["assets"] and "--clobber" not in argv:
                return 1, "", "asset under the same name already exists"
            with open(path, "rb") as f:
                self.asset(tag, name, f.read(), age=0)
            return 0, "", ""
        if argv[1:3] == ["release", "download"]:
            tag, name, d = argv[3], argv[5], argv[7]
            if self._failure(f"release download {tag} {name}"):
                return 1, "", "download failed"
            a = self.releases.get(tag, {"assets": {}})["assets"].get(name)
            if a is None:
                return 1, "", "no assets match the file pattern"
            with open(os.path.join(d, name), "wb") as f:
                f.write(a["data"])
            return 0, "", ""
        raise AssertionError(f"unexpected gh {argv}")

    def api(self, method, path, body):
        assert path.startswith(f"repos/{REPO}/"), path
        p = path[len(f"repos/{REPO}/"):]
        if method == "GET" and p.startswith("git/commits/"):
            c = self.commits.get(p.split("/")[-1])
            return (200, dict(c, sha=p.split("/")[-1])) if c else (404, "Not Found")
        if method == "POST" and p == "git/commits":
            self.next_id += 1
            s = f"c{self.next_id}"
            self.commits[s] = {"tree": {"sha": body["tree"]}, "parents": body["parents"], "message": body["message"],
                               "committer": {"date": iso(self.now)}}
            return 201, {"sha": s}
        if method == "POST" and p == "git/refs":
            if body["ref"] in self.refs:
                return 422, "Reference already exists"
            self.refs[body["ref"]] = body["sha"]
            return 201, {"ref": body["ref"], "object": {"sha": body["sha"]}}
        if p.startswith("git/ref/") or p.startswith("git/refs/"):
            ref = "refs/" + p.split("/", 2)[2]
            if ref not in self.refs:
                return 404, "Not Found"
            if method == "GET":
                return 200, {"ref": ref, "object": {"sha": self.refs[ref]}}
            if method == "DELETE":
                del self.refs[ref]
                return 204, None
            if method == "PATCH":
                if not body.get("force") and self.refs[ref] not in self.commits.get(body["sha"], {}).get("parents", []):
                    return 422, "Update is not a fast forward"
                self.refs[ref] = body["sha"]
                return 200, {"ref": ref, "object": {"sha": body["sha"]}}
        if method == "GET" and p.startswith("releases/tags/"):
            rel = self.releases.get(p.split("/")[-1])
            return (200, {"id": rel["id"]}) if rel else (404, "Not Found")
        if method == "GET" and p.startswith("releases/") and "/assets?" in p:
            rid = int(p.split("/")[1])
            page = int(p.rsplit("page=", 1)[1])
            rel = next(r for r in self.releases.values() if r["id"] == rid)
            rows = [{k: v for k, v in a.items() if k != "data"} for a in rel["assets"].values()]
            return 200, rows[(page - 1) * 100:page * 100]
        if p.startswith("releases/assets/"):
            aid = int(p.split("/")[-1])
            for rel in self.releases.values():
                for name, a in list(rel["assets"].items()):
                    if a["id"] != aid:
                        continue
                    if method == "DELETE":
                        del rel["assets"][name]
                        return 204, None
                    if method == "PATCH":
                        if body["name"] in rel["assets"]:
                            return 422, "already_exists"
                        del rel["assets"][name]
                        a["name"] = body["name"]
                        rel["assets"][body["name"]] = a
                        return 200, {k: v for k, v in a.items() if k != "data"}
            return 404, "Not Found"
        raise AssertionError(f"unexpected {method} {path}")


class ReleaseAssetsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name
        self.fake = FakeGitHub()
        self.gh = ra.GitHub(REPO, attempts=3, backoff=1, run=self.fake.run, sleep=self.fake.sleep,
                            now=lambda: self.fake.now)
        self.out = os.path.join(self.d, "github_output")
        self.env = {k: os.environ.get(k) for k in ("GITHUB_OUTPUT", "GITHUB_RUN_ID")}
        os.environ["GITHUB_OUTPUT"] = self.out
        os.environ["GITHUB_RUN_ID"] = "777"

    def tearDown(self):
        for k, v in self.env.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
        self.tmp.cleanup()

    def main(self, *argv):
        err = io.StringIO()
        with redirect_stderr(err), redirect_stdout(io.StringIO()):
            rc = ra.main(list(argv), gh=self.gh)
        return rc, err.getvalue()

    def p(self, name):
        return os.path.join(self.d, name)

    def write(self, name, data):
        with open(self.p(name), "wb") as f:
            f.write(data)
        return self.p(name)

    REF = "refs/locks/packs-manifest"

    def lock(self, *extra):
        return self.main("lock", "--ref", self.REF, "--sha", "base", *extra)

    # --- lock

    def test_lock_and_unlock(self):
        rc, log = self.lock()
        self.assertEqual(rc, 0, log)
        mine = self.fake.refs[self.REF]
        self.assertIn("run 777", self.fake.commits[mine]["message"])
        self.assertEqual(self.fake.commits[mine]["tree"], {"sha": "tree0"})
        with open(self.out, encoding="utf-8") as f:
            self.assertEqual(f.read(), f"sha={mine}\n")
        # Another run's lock is never released by this one.
        self.fake.refs[self.REF] = "someone-else"
        rc, log = self.main("unlock", "--ref", self.REF, "--sha", mine)
        self.assertEqual(rc, 0, log)
        self.assertEqual(self.fake.refs[self.REF], "someone-else")
        self.assertIn("held by another run now", log)
        self.fake.refs[self.REF] = mine
        rc, log = self.main("unlock", "--ref", self.REF, "--sha", mine)
        self.assertEqual(rc, 0, log)
        self.assertNotIn(self.REF, self.fake.refs)
        # Already gone: fine.
        rc, log = self.main("unlock", "--ref", self.REF, "--sha", mine)
        self.assertEqual(rc, 0, log)

    def held_by_other(self, age):
        self.fake.commits["other"] = {"tree": {"sha": "tree0"}, "parents": ["base"],
                                      "message": "packs manifest lock\n\nHeld by run 555 (attempt 1): url",
                                      "committer": {"date": iso(self.fake.now - age)}}
        self.fake.refs[self.REF] = "other"

    def test_lock_waits_for_the_holder(self):
        self.held_by_other(age=60)

        def release_after_three(fake):
            if len(fake.sleeps) == 3:
                del fake.refs[self.REF]
        self.fake.on_sleep = release_after_three
        rc, log = self.lock()
        self.assertEqual(rc, 0, log)
        self.assertIn("waiting for the manifest lock", log)
        self.assertIn("Held by run 555", log)
        self.assertEqual(self.fake.sleeps, [15, 30, 60])  # growing pauses
        self.assertNotEqual(self.fake.refs[self.REF], "other")

    def test_lock_gives_up_after_the_wait(self):
        self.held_by_other(age=60)
        rc, log = self.lock("--wait-minutes", "5", "--stale-minutes", "30")
        self.assertEqual(rc, 1, log)
        self.assertIn("::error::could not take the manifest lock", log)
        self.assertEqual(self.fake.refs[self.REF], "other")
        self.assertFalse(os.path.exists(self.out))
        self.assertLessEqual(sum(self.fake.sleeps), 5 * 60)

    def test_stale_lock_is_taken_over_once(self):
        self.held_by_other(age=31 * 60)
        rc, log = self.lock()
        self.assertEqual(rc, 0, log)
        self.assertIn("took over the manifest lock", log)
        mine = self.fake.refs[self.REF]
        self.assertEqual(self.fake.commits[mine]["parents"], ["other"])
        self.assertIn("-X PATCH repos/o/r/git/refs/locks/packs-manifest", "\n".join(self.fake.calls))
        # Two runs see the same stale lock: the second one's fast-forward fails and it waits.
        self.held_by_other(age=31 * 60)
        racer = {"done": False}
        real_api = self.fake.api

        def api(method, path, body):
            if method == "PATCH" and "git/refs" in path and not racer["done"]:
                racer["done"] = True
                self.fake.commits["winner"] = {"tree": {"sha": "tree0"}, "parents": ["other"], "message": "winner",
                                               "committer": {"date": iso(self.fake.now)}}
                self.fake.refs[self.REF] = "winner"
            return real_api(method, path, body)
        self.fake.api = api
        rc, log = self.lock("--wait-minutes", "1")
        self.assertEqual(rc, 1, log)
        self.assertIn("another run took the stale lock first", log)
        self.assertEqual(self.fake.refs[self.REF], "winner")

    def test_lost_answer_to_the_lock_request(self):
        # The ref was created but the answer was lost (502): the retry sees its own lock.
        real_api = self.fake.api
        state = {"n": 0}

        def api(method, path, body):
            status, out = real_api(method, path, body)
            if method == "POST" and path.endswith("git/refs") and state["n"] == 0:
                state["n"] += 1
                return 502, "Bad Gateway"
            return status, out
        self.fake.api = api
        rc, log = self.lock()
        self.assertEqual(rc, 0, log)
        self.assertEqual(self.fake.sleeps, [1])  # one retry, no waiting for a stale lock

    # --- put

    def test_put_swaps_without_deleting_first(self):
        self.fake.asset("packs-latest", "packs.json", b'{"old": 1}')
        new = self.write("packs.json", b'{"new": 2}')
        rc, log = self.main("put", "--tag", "packs-latest", "--file", new)
        self.assertEqual(rc, 0, log)
        a = self.fake.releases["packs-latest"]["assets"]["packs.json"]
        self.assertEqual(a["data"], b'{"new": 2}')
        self.assertEqual(self.fake.names("packs-latest"), ["packs.json"])
        uploads = [c for c in self.fake.calls if c.startswith("release upload")]
        self.assertEqual(len(uploads), 1)
        self.assertTrue(uploads[0].endswith("packs.json.next --clobber"), uploads)
        # Uploaded first, then the old one deleted and the new one renamed.
        calls = "\n".join(self.fake.calls)
        self.assertLess(calls.index("release upload"), calls.index("-X DELETE"))
        self.assertLess(calls.index("-X DELETE"), calls.index("-X PATCH"))

    def test_put_retries_and_falls_back(self):
        self.fake.asset("packs-latest", "packs.json", b"old")
        new = self.write("packs.json", b"new")
        # The first upload fails, the second works.
        self.fake.fail = {"release upload packs-latest packs.json.next": [1]}
        rc, log = self.main("put", "--tag", "packs-latest", "--file", new)
        self.assertEqual(rc, 0, log)
        self.assertEqual(self.fake.releases["packs-latest"]["assets"]["packs.json"]["data"], b"new")
        # The rename keeps failing: the plain upload replaces it.
        self.fake.fail = {"PATCH repos/o/r/releases/assets/": [500] * 20}
        newer = self.write("packs.json", b"newer")
        rc, log = self.main("put", "--tag", "packs-latest", "--file", newer)
        self.assertEqual(rc, 0, log)
        self.assertIn("uploading it directly", log)
        self.assertEqual(self.fake.releases["packs-latest"]["assets"]["packs.json"]["data"], b"newer")
        # Nothing works: a loud failure.
        self.fake.fail = {"release upload": [1] * 50}
        rc, log = self.main("put", "--tag", "packs-latest", "--file", newer)
        self.assertEqual(rc, 1, log)
        self.assertIn("::error::could not publish packs-latest/packs.json", log)

    # --- fetch

    def test_fetch(self):
        out = self.p("base/packs.json")
        self.fake.asset("packs-latest", "region-index.json", b"{}")
        rc, log = self.main("fetch", "--tag", "packs-latest", "--name", "packs.json", "--out", out)
        self.assertEqual(rc, 3, log)  # not published yet: merge without a base
        rc, log = self.main("fetch", "--tag", "packs-nowhere", "--name", "packs.json", "--out", out)
        self.assertEqual(rc, 3, log)
        self.fake.asset("packs-latest", "packs.json.gz", gzip.compress(b'{"gz": 1}'))
        rc, log = self.main("fetch", "--tag", "packs-latest", "--name", "packs.json", "--out", out)
        self.assertEqual(rc, 0, log)
        with open(out, "rb") as f:
            self.assertEqual(f.read(), b'{"gz": 1}')
        self.fake.asset("packs-latest", "packs.json", b'{"plain": 1}')
        rc, log = self.main("fetch", "--tag", "packs-latest", "--name", "packs.json", "--out", out)
        self.assertEqual(rc, 0, log)
        with open(out, "rb") as f:
            self.assertEqual(f.read(), b'{"plain": 1}')
        # Listed but the download keeps failing: an error, never "no base".
        self.fake.fail = {"release download packs-latest packs.json": [1] * 10}
        rc, log = self.main("fetch", "--tag", "packs-latest", "--name", "packs.json", "--out", out)
        self.assertEqual(rc, 1, log)
        # The listing fails: an error too.
        self.fake.fail = {"GET repos/o/r/releases/tags/packs-latest": [502] * 10}
        rc, log = self.main("fetch", "--tag", "packs-latest", "--name", "packs.json", "--out", out)
        self.assertEqual(rc, 1, log)

    # --- present / prune

    def region(self, rid, release, files, url=True):
        """A manifest region whose files are {kind: (name, data)} in `release`, uploaded as content names."""
        out = {}
        for kind, (name, data) in files.items():
            stem, dot, ext = name.partition(".")
            d = {"name": name, "bytes": len(data), "sha256": sha(data)}
            if url:
                asset = f"{stem}-{sha(data)[:12]}{dot}{ext}"
                d["url"] = f"{BASE}{release}/{asset}"
            out[kind] = d
        return {"id": rid, "files": out}

    def test_present_leaves_out_entries_with_missing_files(self):
        ok = self.region("kenya", "packs-africa", {"map": ("kenya.pmtiles", b"k1")})
        gone = self.region("ghana", "packs-africa", {"map": ("ghana.pmtiles", b"g1"), "search": ("ghana-search.json", b"s")})
        self.fake.asset("packs-africa", ok["files"]["map"]["url"].rsplit("/", 1)[1], b"k1")
        self.fake.asset("packs-africa", gone["files"]["map"]["url"].rsplit("/", 1)[1], b"g1")
        # ghana's search file is there under its name, but with other bytes.
        self.fake.asset("packs-africa", gone["files"]["search"]["url"].rsplit("/", 1)[1], b"other")
        paths = []
        for r in (ok, gone):
            path = self.p(f"{r['id']}.region.json")
            with open(path, "w", encoding="utf-8") as f:
                json.dump(r, f)
            paths.append(path)
        rc, log = self.main("present", "--default-release", "packs-latest", "--out-entries", self.p("ok.txt"), *paths)
        self.assertEqual(rc, 3, log)
        self.assertIn("::error title=ghana::", log)
        with open(self.p("ok.txt"), encoding="utf-8") as f:
            self.assertEqual(f.read().split(), [paths[0]])

    def manifest(self, name, *regions):
        path = self.p(name)
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"v": 2, "generated": "2026-12-07T00:00:00Z", "regions": list(regions)}, f)
        return path

    def test_prune_keeps_what_the_new_and_the_previous_manifest_name(self):
        f = self.fake
        # Kenya: built three times. v1 (named by no manifest any more), v2 (the manifest just
        # replaced), v3 (the new one). Uganda: never rebuilt, plain names from before content names.
        k1 = self.region("kenya", "packs-africa", {"map": ("kenya.pmtiles", b"k1")})
        k2 = self.region("kenya", "packs-africa", {"map": ("kenya.pmtiles", b"k2")})
        k3 = self.region("kenya", "packs-africa", {"map": ("kenya.pmtiles", b"k3")})
        ug = self.region("uganda", "packs-africa", {"map": ("uganda.pmtiles", b"u")})
        ug["files"]["map"]["url"] = BASE + "packs-africa/uganda.pmtiles"
        ams = self.region("amsterdam", "packs-latest", {"map": ("amsterdam.pmtiles", b"a")}, url=False)
        for r in (k1, k2, k3):
            f.asset("packs-africa", r["files"]["map"]["url"].rsplit("/", 1)[1], b"?")
        f.asset("packs-africa", "kenya.pmtiles", b"legacy")  # the name before content names
        f.asset("packs-africa", "uganda.pmtiles", b"u")
        f.asset("packs-africa", "uganda-search-0123456789ab.json", b"y", age=1 * HOUR)  # a run still uploading
        f.asset("packs-africa", "notes.txt", b"n")  # not a region file
        f.asset("packs-latest", "amsterdam.pmtiles", b"a")
        f.asset("packs-latest", "packs.json", b"{}")
        f.asset("packs-latest", "region-index.json", b"{}")
        f.asset("packs-latest", "tokyo-0123456789ab.pmtiles", b"t")
        new = self.manifest("new.json", k3, ug, ams)
        prev = self.manifest("prev.json", k2, ug, ams)
        before = {t: f.names(t) for t in ("packs-africa", "packs-latest")}
        rc, log = self.main("prune", "--keep", new, "--keep", prev, "--default-release", "packs-latest",
                            "--max-fraction", "0.9", "--dry-run")
        self.assertEqual(rc, 0, log)
        self.assertEqual({t: f.names(t) for t in before}, before)  # nothing deleted in a dry run
        self.assertIn("would delete packs-africa/kenya.pmtiles", log)
        rc, log = self.main("prune", "--keep", new, "--keep", prev, "--default-release", "packs-latest",
                            "--max-fraction", "0.9")
        self.assertEqual(rc, 0, log)
        k = lambda r: r["files"]["map"]["url"].rsplit("/", 1)[1]  # noqa: E731
        self.assertEqual(f.names("packs-africa"), sorted([k(k2), k(k3), "notes.txt", "uganda-search-0123456789ab.json",
                                                          "uganda.pmtiles"]))
        self.assertEqual(f.names("packs-latest"), ["amsterdam.pmtiles", "packs.json", "region-index.json"])
        self.assertIn("removed 3 region files", log)

    def test_prune_refuses_to_delete_most_of_a_release(self):
        f = self.fake
        kept = self.region("kenya", "packs-africa", {"map": ("kenya.pmtiles", b"k")})
        f.asset("packs-africa", kept["files"]["map"]["url"].rsplit("/", 1)[1], b"k")
        for rid in ("ghana", "mali", "chad"):
            f.asset("packs-africa", f"{rid}.pmtiles", b"x")
        new = self.manifest("new.json", kept)
        rc, log = self.main("prune", "--keep", new, "--default-release", "packs-latest")
        self.assertEqual(rc, 0, log)
        self.assertIn("::warning::packs-africa: 3 of its 4 region files", log)
        self.assertEqual(len(f.names("packs-africa")), 4)
        # A manifest that cannot be read: nothing is deleted.
        with open(self.p("bad.json"), "w", encoding="utf-8") as fh:
            fh.write("{}")
        rc, log = self.main("prune", "--keep", new, "--keep", self.p("bad.json"), "--default-release", "packs-latest",
                            "--max-fraction", "1")
        self.assertEqual(rc, 0, log)
        self.assertIn("not removing old region files", log)
        self.assertEqual(len(f.names("packs-africa")), 4)

    def test_xz_copies_are_region_files(self):
        """prune looks at .xz copies too (a superseded one goes; one a manifest names stays)."""
        for name in ("kenya-search-v2.bin.xz", "kenya-search-v2-0123456789ab.bin.xz", "kenya-search-v2.bin.gz"):
            self.assertRegex(name, ra.PACK_ASSET_RE)
        self.assertNotRegex("kenya-search-v2.bin.zst", ra.PACK_ASSET_RE)

    def test_file_assets(self):
        r = self.region("kenya", "packs-africa", {"map": ("kenya.pmtiles", b"k")})
        r["files"]["routing"] = {"name": "kenya-valhalla.tar", "sha256": "a" * 64,
                                 "gzip": {"name": "kenya-valhalla.tar.gz", "sha256": "b" * 64,
                                          "url": "https://github.com/O/R/releases/download/packs-africa/x.tar.gz"}}
        r["files"]["search"] = {"name": "kenya-search.json", "url": "https://example.org/kenya-search.json"}
        r["files"]["search-index-v2"] = {"name": "kenya-search-v2.bin", "sha256": "c" * 64,
                                         "gzip": {"name": "kenya-search-v2.bin.gz", "sha256": "d" * 64},
                                         "xz": {"name": "kenya-search-v2.bin.xz", "sha256": "e" * 64}}
        refs = ra.file_assets(r, REPO, "packs-latest")
        # Both transport copies are named, so prune keeps them.
        self.assertIn(("packs-latest", "kenya-search-v2.bin.gz", "d" * 64), refs)
        self.assertIn(("packs-latest", "kenya-search-v2.bin.xz", "e" * 64), refs)
        self.assertIn(("packs-latest", "kenya-valhalla.tar", "a" * 64), refs)
        self.assertIn(("packs-africa", "x.tar.gz", "b" * 64), refs)  # owner/repo compared without case
        self.assertIn(None, refs)  # another host


if __name__ == "__main__":
    unittest.main(verbosity=2)
