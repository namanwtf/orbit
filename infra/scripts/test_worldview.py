#!/usr/bin/env python3
"""Tests for worldview.py: the worldview vocabulary and the admin-boundary
plan the routing admin build follows. Standard library only.

    python3 -I infra/scripts/test_worldview.py
"""
import importlib.util
import os
import subprocess
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


W = load("worldview")


def run(*args, expect_ok=True):
    p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "worldview.py"), *args],
                       capture_output=True, text=True)
    if expect_ok:
        assert p.returncode == 0, f"{args} failed: {p.stderr}"
    return p


class NormalizeTest(unittest.TestCase):
    def test_canonical_values_pass_through(self):
        for v in ("local", "india", "neutral"):
            self.assertEqual(W.normalize(v), v)

    def test_empty_and_none_give_the_default(self):
        self.assertEqual(W.normalize(None), W.DEFAULT_WORLDVIEW)
        self.assertEqual(W.normalize(""), W.DEFAULT_WORLDVIEW)
        self.assertEqual(W.normalize("   "), W.DEFAULT_WORLDVIEW)

    def test_default_is_local(self):
        # local keeps the admin build exactly as it was before worldviews.
        self.assertEqual(W.DEFAULT_WORLDVIEW, "local")

    def test_case_and_space_insensitive(self):
        self.assertEqual(W.normalize("  India "), "india")
        self.assertEqual(W.normalize("NEUTRAL"), "neutral")

    def test_unknown_raises(self):
        with self.assertRaises(ValueError):
            W.normalize("china")
        with self.assertRaises(ValueError):
            W.normalize("IN")  # a world-base view code, not a worldview name

    def test_vocabulary_matches_the_map(self):
        # Must stay identical to style.ts BORDER_VIEWS (same values, same order).
        self.assertEqual(W.WORLDVIEWS, ("local", "india", "neutral"))
        style = os.path.join(HERE, "..", "..", "apps", "web", "src", "map", "style.ts")
        if os.path.exists(style):
            with open(style, encoding="utf-8") as f:
                text = f.read()
            self.assertIn("'local' | 'india' | 'neutral'", text)

    def test_view_codes_cover_every_worldview(self):
        self.assertEqual(set(W.VIEW_CODE), set(W.WORLDVIEWS))
        # India is the only point-of-view layer today (world_base.py VIEWS).
        self.assertEqual(W.VIEW_CODE["india"], "IN")
        self.assertIsNone(W.VIEW_CODE["local"])
        self.assertIsNone(W.VIEW_CODE["neutral"])


class AdminPlanTest(unittest.TestCase):
    def test_local_without_standin_uses_osm_and_is_supported(self):
        # The current, unchanged behaviour for a multi-country / real-polygon build.
        p = W.admin_plan("local", has_country_standin=False)
        self.assertTrue(p["supported"])
        self.assertEqual(p["boundary_source"], W.SOURCE_OSM)
        self.assertIsNone(p["view_code"])

    def test_default_without_standin_matches_local(self):
        self.assertEqual(W.admin_plan(None, has_country_standin=False),
                         W.admin_plan("local", has_country_standin=False))

    def test_standin_supports_every_worldview(self):
        # A single country covers the whole pack, so the worldview does not
        # change attribution inside it.
        for wv in W.WORLDVIEWS:
            p = W.admin_plan(wv, has_country_standin=True)
            self.assertTrue(p["supported"], wv)
            self.assertEqual(p["boundary_source"], W.SOURCE_STANDIN, wv)

    def test_standin_carries_the_view_code(self):
        self.assertEqual(W.admin_plan("india", has_country_standin=True)["view_code"], "IN")
        self.assertIsNone(W.admin_plan("neutral", has_country_standin=True)["view_code"])

    def test_india_and_neutral_without_standin_not_supported_yet(self):
        for wv in ("india", "neutral"):
            p = W.admin_plan(wv, has_country_standin=False)
            self.assertFalse(p["supported"], wv)
            self.assertEqual(p["boundary_source"], W.SOURCE_WORLD_BASE, wv)
            self.assertIn("world base", p["reason"])

    def test_unknown_worldview_raises(self):
        with self.assertRaises(ValueError):
            W.admin_plan("china", has_country_standin=True)

    def test_every_plan_is_self_consistent(self):
        for wv in W.WORLDVIEWS:
            for standin in (False, True):
                p = W.admin_plan(wv, standin)
                self.assertEqual(p["worldview"], wv)
                self.assertIn(p["boundary_source"],
                              (W.SOURCE_STANDIN, W.SOURCE_OSM, W.SOURCE_WORLD_BASE))
                self.assertIsInstance(p["supported"], bool)
                self.assertTrue(p["reason"])


class CliTest(unittest.TestCase):
    def test_normalize_default(self):
        self.assertEqual(run("normalize").stdout.strip(), "local")
        self.assertEqual(run("normalize", "").stdout.strip(), "local")

    def test_normalize_canonicalises(self):
        self.assertEqual(run("normalize", "India").stdout.strip(), "india")

    def test_normalize_rejects_unknown(self):
        p = run("normalize", "china", expect_ok=False)
        self.assertEqual(p.returncode, 2)
        self.assertIn("unknown worldview", p.stderr)

    def test_plan_get_supported_is_one_or_zero(self):
        self.assertEqual(run("plan", "--worldview", "local", "--standin", "0", "--get", "supported").stdout.strip(), "1")
        self.assertEqual(run("plan", "--worldview", "india", "--standin", "0", "--get", "supported").stdout.strip(), "0")
        self.assertEqual(run("plan", "--worldview", "india", "--standin", "1", "--get", "supported").stdout.strip(), "1")

    def test_plan_get_boundary_source(self):
        self.assertEqual(run("plan", "--worldview", "local", "--standin", "0", "--get", "boundary_source").stdout.strip(), "osm")
        self.assertEqual(run("plan", "--worldview", "neutral", "--standin", "1", "--get", "boundary_source").stdout.strip(), "standin")

    def test_plan_get_unknown_field_fails(self):
        p = run("plan", "--worldview", "local", "--standin", "0", "--get", "nope", expect_ok=False)
        self.assertEqual(p.returncode, 2)

    def test_plan_lines_are_shell_quoted(self):
        out = run("plan", "--worldview", "india", "--standin", "0").stdout
        self.assertIn("supported=", out)
        self.assertIn("boundary_source='world-base'", out)
        # The reason is a single shell-quoted token (spaces and quotes are safe to eval).
        reason_lines = [ln for ln in out.splitlines() if ln.startswith("reason=")]
        self.assertEqual(len(reason_lines), 1)
        self.assertTrue(reason_lines[0].startswith("reason='"))

    def test_plan_rejects_unknown_worldview(self):
        p = run("plan", "--worldview", "china", "--standin", "0", expect_ok=False)
        self.assertEqual(p.returncode, 2)


if __name__ == "__main__":
    unittest.main()
