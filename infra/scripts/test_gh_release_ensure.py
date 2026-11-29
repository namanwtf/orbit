#!/usr/bin/env python3
"""Tests for gh-release-ensure.sh with a stand-in gh on PATH: no network.
Standard library only; needs bash.

    python3 -I infra/scripts/test_gh_release_ensure.py
"""
import os
import subprocess
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "gh-release-ensure.sh")

# A stand-in for gh. `release view` succeeds once the release was created
# (STUB_DIR/created) or when STUB_EXISTS=1. `release create` follows
# STUB_TARGET (calls with --target) or STUB_NOTARGET (without), comma-separated,
# the last one repeating: ok, 403, 502 (an error), 502-created (an error
# reported although the release was created), 422-exists (another run created
# it), 422 (a validation error).
GH = r"""#!/usr/bin/env bash
printf '%s\n' "$*" >> "$STUB_DIR/calls"
[[ "$1" == release ]] || exit 9
case "$2" in
  view)
    [[ -f "$STUB_DIR/created" || "${STUB_EXISTS:-0}" == 1 ]] && exit 0
    echo "release not found" >&2
    exit 1 ;;
  create)
    if [[ " $* " == *" --target "* ]]; then key=TARGET; else key=NOTARGET; fi
    nf=""; prev=""
    for a in "$@"; do [[ "$prev" == --notes-file ]] && nf="$a"; prev="$a"; done
    cat "$nf" >> "$STUB_DIR/notes"
    var="STUB_$key"
    IFS=, read -ra plan <<< "${!var:-ok}"
    n="$(cat "$STUB_DIR/n_$key" 2>/dev/null || echo 0)"
    echo $((n + 1)) > "$STUB_DIR/n_$key"
    if [[ "$n" -ge "${#plan[@]}" ]]; then n=$((${#plan[@]} - 1)); fi
    case "${plan[$n]}" in
      ok) touch "$STUB_DIR/created"; echo "https://github.com/o/r/releases/tag/$3" ;;
      403) echo "HTTP 403: Resource not accessible by integration (https://api.github.com/repos/o/r/releases)" >&2; exit 1 ;;
      502) echo "HTTP 502: Bad Gateway (https://api.github.com/repos/o/r/releases)" >&2; exit 1 ;;
      502-created) touch "$STUB_DIR/created"; echo "HTTP 502: Bad Gateway" >&2; exit 1 ;;
      422-exists) touch "$STUB_DIR/created"; echo "HTTP 422: Validation Failed (tag_name already_exists)" >&2; exit 1 ;;
      422) echo "HTTP 422: Validation Failed (tag_name is not well-formed)" >&2; exit 1 ;;
    esac ;;
esac
"""


class EnsureTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.d = self.tmp.name
        b = os.path.join(self.d, "bin")
        os.makedirs(b)
        with open(os.path.join(b, "gh"), "w", encoding="utf-8") as f:
            f.write(GH)
        os.chmod(os.path.join(b, "gh"), 0o755)
        self.env = {"PATH": b + os.pathsep + os.environ.get("PATH", "/usr/bin:/bin"), "STUB_DIR": self.d,
                    "GH_RELEASE_BACKOFF_SECONDS": "0"}

    def tearDown(self):
        self.tmp.cleanup()

    def ensure(self, *args, stdin=None, **env):
        e = dict(self.env, **env)
        return subprocess.run(["bash", SCRIPT, *args], capture_output=True, text=True, env=e, input=stdin)

    def calls(self, what="create"):
        with open(os.path.join(self.d, "calls"), encoding="utf-8") as f:
            return [line.split() for line in f if line.startswith("release " + what)]

    def std(self, **env):
        return self.ensure("packs-africa", "--title", "Region packs: africa", "--notes", "Offline packs.",
                           "--target", "abc123", **env)

    def test_existing_release_is_left_alone(self):
        p = self.std(STUB_EXISTS="1")
        self.assertEqual((p.returncode, p.stdout), (0, "exists\n"), p.stderr)
        self.assertEqual(self.calls(), [])

    def test_created_with_target(self):
        p = self.std()
        self.assertEqual((p.returncode, p.stdout), (0, "created\n"), p.stderr)
        (call,) = self.calls()
        self.assertEqual(call[:3], ["release", "create", "packs-africa"])
        self.assertIn("--latest=false", call)
        self.assertEqual(call[call.index("--target") + 1], "abc123")

    def test_403_and_5xx_are_retried(self):
        p = self.std(STUB_TARGET="403,502,ok")
        self.assertEqual((p.returncode, p.stdout), (0, "created\n"), p.stderr)
        self.assertEqual(len(self.calls()), 3)
        self.assertIn("HTTP 403: Resource not accessible by integration", p.stderr)
        self.assertIn("try 2 of 5", p.stderr)
        # The same notes on every try (they are read once).
        with open(os.path.join(self.d, "notes"), encoding="utf-8") as f:
            self.assertEqual(f.read(), "Offline packs.\n" * 3)

    def test_without_target_after_every_try_with_target_failed(self):
        p = self.std(STUB_TARGET="403", STUB_NOTARGET="ok", GITHUB_ACTIONS="true")
        self.assertEqual((p.returncode, p.stdout), (0, "created\n"), p.stderr)
        calls = self.calls()
        self.assertEqual(len(calls), 6)
        self.assertTrue(all("--target" in c for c in calls[:5]))
        self.assertNotIn("--target", calls[5])
        self.assertIn("::warning title=release packs-africa::could not create packs-africa at abc123", p.stderr)
        self.assertIn("without --target", p.stderr)

    def test_fails_clearly(self):
        p = self.std(STUB_TARGET="403", STUB_NOTARGET="403", GITHUB_ACTIONS="true", GH_RELEASE_ATTEMPTS="3")
        self.assertEqual(p.returncode, 1)
        self.assertEqual(p.stdout, "")
        self.assertEqual(len(self.calls()), 4)
        self.assertIn("::error title=release packs-africa::could not create release packs-africa: HTTP 403", p.stderr)

    def test_other_errors_are_not_retried(self):
        p = self.ensure("bad tag", "--title", "x", "--notes", "y", STUB_NOTARGET="422")
        self.assertEqual(p.returncode, 1)
        self.assertEqual(len(self.calls()), 1)
        self.assertIn("not well-formed", p.stderr)

    def test_created_meanwhile_counts(self):
        for plan in ("422-exists", "502-created"):
            for f in ("created", "n_TARGET", "calls"):
                if os.path.exists(os.path.join(self.d, f)):
                    os.remove(os.path.join(self.d, f))
            p = self.std(STUB_TARGET=plan)
            self.assertEqual((p.returncode, p.stdout), (0, "exists\n"), p.stderr)
            self.assertEqual(len(self.calls()), 1, plan)

    def test_notes_from_stdin_and_prerelease(self):
        p = self.ensure("android-test-latest", "--title", "Test build", "--notes-file", "-", "--prerelease",
                        stdin="line 1\nline 2\n", STUB_NOTARGET="502,ok")
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertTrue(all("--prerelease" in c for c in self.calls()))
        with open(os.path.join(self.d, "notes"), encoding="utf-8") as f:
            self.assertEqual(f.read(), "line 1\nline 2\n" * 2)

    def test_usage(self):
        for args in ((), ("--title", "x"), ("t", "--title", "x"), ("t", "--notes", "n"), ("t", "--bogus")):
            p = self.ensure(*args)
            self.assertEqual(p.returncode, 2, args)
            self.assertIn("usage:", p.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)
