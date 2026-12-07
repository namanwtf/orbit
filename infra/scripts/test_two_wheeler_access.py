#!/usr/bin/env python3
"""Tests for the two-wheeler access rule in Valhalla's tag transform
(infra/valhalla/graph.lua; infra/README.md, "Two-wheeler access").

The first tests need nothing but the checkout: the copy is upstream's file
plus Orbit's marked blocks only, it names the Valhalla version config.sh pins,
and build-valhalla.sh hands it to valhalla_build_config.

RoutingTest builds a few synthetic roads into routing tiles, with the copy and
with Valhalla's built-in rules, and routes across them. It runs only where
Docker is up, VALHALLA_IMAGE is already pulled (it never pulls) and osmium-tool
is installed (Valhalla reads only .osm.pbf); otherwise it is skipped. Standard
library only.

    python3 -I infra/scripts/test_two_wheeler_access.py
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
INFRA = os.path.dirname(HERE)
LUA = os.path.join(INFRA, "valhalla", "graph.lua")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def header_field(text, name):
    m = re.search(r"^-- %s: (\S+)$" % re.escape(name), text, re.M)
    return m.group(1) if m else None


def upstream_part(text):
    """The file without Orbit's header and its ORBIT BEGIN … ORBIT END blocks,
    each with the blank line that follows it."""
    lines = text.splitlines(keepends=True)
    end = next(i for i, l in enumerate(lines) if l.strip() == "-- ORBIT HEADER END")
    out, inside, after_block = [], False, False
    for line in lines[end + 1:]:
        s = line.strip()
        if after_block:
            after_block = False
            assert s == "", "an ORBIT block must be followed by a blank line"
            continue
        if s.startswith("-- ORBIT BEGIN"):
            assert not inside, "nested ORBIT BEGIN"
            inside = True
        elif s == "-- ORBIT END":
            assert inside, "ORBIT END without BEGIN"
            inside, after_block = False, True
        elif not inside:
            out.append(line)
    assert not inside, "ORBIT BEGIN without END"
    return "".join(out)


def config_default(name):
    """The default of NAME="${NAME:-…}" / "${NAME-…}" in config.sh."""
    m = re.search(r'^%s="\$\{%s:?-(.*)\}"$' % (name, name), read(os.path.join(HERE, "config.sh")), re.M)
    return m.group(1) if m else None


class GraphLuaTest(unittest.TestCase):
    def setUp(self):
        self.text = read(LUA)

    def test_only_marked_blocks_differ_from_upstream(self):
        want = header_field(self.text, "upstream-sha256")
        self.assertRegex(want or "", r"^[0-9a-f]{64}$")
        got = hashlib.sha256(upstream_part(self.text).encode("utf-8")).hexdigest()
        self.assertEqual(got, want, "graph.lua differs from upstream outside the ORBIT blocks")

    def test_rule_is_defined_and_called_before_oneway_swap(self):
        self.assertIn("function orbit_two_wheeler_access(kv)", self.text)
        call = self.text.index("\n  orbit_two_wheeler_access(kv)\n")
        # after the last :backward override, before oneway=-1 swaps directions
        self.assertGreater(call, self.text.index('kv["moped_backward"] = any_in(moped, kv["moped:backward"])'))
        self.assertLess(call, self.text.index('kv["oneway_reverse"] = "false"'))
        self.assertGreater(call, self.text.index("function orbit_two_wheeler_access(kv)"))

    def test_version_matches_pinned_image(self):
        version = header_field(self.text, "valhalla-version")
        self.assertRegex(version or "", r"^\d+\.\d+\.\d+-[0-9a-f]{7,}$")
        commit = version.split("-", 1)[1]
        self.assertIn("/valhalla/%s/lua/graph.lua" % commit, header_field(self.text, "upstream"))
        image = config_default("VALHALLA_IMAGE")
        self.assertRegex(image, r"@sha256:[0-9a-f]{64}$", "VALHALLA_IMAGE must stay pinned to the copy's version")
        self.assertIn(version, read(os.path.join(HERE, "config.sh")))

    def test_licence_kept(self):
        self.assertIn("Copyright (c) 2018 Valhalla contributors", self.text)
        self.assertIn("Copyright (c) 2015-2017 Mapillary AB, Mapzen", self.text)
        licence = read(os.path.join(INFRA, "valhalla", "LICENSE"))
        self.assertIn("The MIT License", licence)
        self.assertIn("Valhalla contributors", licence)

    def test_wired_into_the_build(self):
        self.assertEqual(config_default("VALHALLA_GRAPH_LUA"), "$INFRA_DIR/valhalla/graph.lua")
        build = read(os.path.join(HERE, "build-valhalla.sh"))
        self.assertIn('LUA_ARGS="--mjolnir-graph-lua-name /custom_files/graph.lua"', build)
        self.assertIn("$LUA_ARGS $CONFIG_ARGS", build)
        self.assertIn('[ "$have" != "$GRAPH_LUA_VERSION" ]', build)
        # a changed copy rebuilds a pack's routing tiles
        self.assertIn("graph_lua=", read(os.path.join(HERE, "package-region.sh")))


# --- routing on synthetic roads ------------------------------------------------
# Each case is its own little network: A and B joined by a direct road of
# ~0.98 km carrying the case's tags, and by a residential detour of ~3.2 km.
# A route shorter than 1.5 km took the direct road.
CASES = [
    # name, tags of the direct road, {costing: direct?} with Orbit's rule, same with upstream's
    ("trunk", {"highway": "trunk"}, {"motor_scooter": True}, {"motor_scooter": True}),
    ("motorcycle=no", {"highway": "trunk", "motorcycle": "no"},
     {"motor_scooter": False, "motorcycle": False, "auto": True}, {"motor_scooter": True}),
    ("motorcycle=no on a primary with motor_vehicle=yes",
     {"highway": "primary", "motorcycle": "no", "motor_vehicle": "yes"}, {"motor_scooter": False, "auto": True},
     {"motor_scooter": True}),
    ("moped=yes wins over motorcycle=no", {"highway": "trunk", "motorcycle": "no", "moped": "yes"},
     {"motor_scooter": True}, {"motor_scooter": True}),
    ("motorcycle=destination", {"highway": "trunk", "motorcycle": "destination"}, {"motor_scooter": True},
     {"motor_scooter": True}),
    ("motorcycle=private", {"highway": "trunk", "motorcycle": "private"}, {"motor_scooter": True},
     {"motor_scooter": True}),
    ("motorroad=yes", {"highway": "trunk", "motorroad": "yes"}, {"motor_scooter": False, "auto": True},
     {"motor_scooter": False}),
    ("motorroad=yes on a secondary", {"highway": "secondary", "motorroad": "yes"},
     {"motor_scooter": False, "auto": True}, {"motor_scooter": True}),
    ("motorroad=yes, motorcycle=yes", {"highway": "trunk", "motorroad": "yes", "motorcycle": "yes"},
     {"motor_scooter": True}, {"motor_scooter": False}),
    ("motorcycle=yes does not open a motorway", {"highway": "motorway", "motorcycle": "yes"},
     {"motor_scooter": False, "motorcycle": True}, {"motor_scooter": False}),
]
# motorcycle:backward=no: open from A to B, closed from B to A
DIRECTIONAL = ("motorcycle:backward=no", {"highway": "primary", "motorcycle:backward": "no"})

LAT0, LON0, STEP = 28.40, 77.00, 0.05  # Delhi; one row of cases per STEP of latitude


def build_osm(cases):
    """OSM XML with one A–B network per case; returns (xml, [(A, B)])."""
    nodes, ways, ends = [], [], []
    nid = wid = 0

    def node(lat, lon):
        nonlocal nid
        nid += 1
        nodes.append('  <node id="%d" version="1" lat="%.6f" lon="%.6f"/>' % (nid, lat, lon))
        return nid

    def way(refs, tags):
        nonlocal wid
        wid += 1
        body = "".join('    <nd ref="%d"/>\n' % r for r in refs)
        body += "".join('    <tag k="%s" v="%s"/>\n' % kv for kv in sorted(tags.items()))
        ways.append('  <way id="%d" version="1">\n%s  </way>' % (wid, body))

    for i, tags in enumerate(cases):
        lat = LAT0 + i * STEP
        a, b = node(lat, LON0), node(lat, LON0 + 0.01)
        c, d = node(lat + 0.01, LON0), node(lat + 0.01, LON0 + 0.01)
        way([a, b], tags)
        way([a, c, d, b], {"highway": "residential"})
        ends.append(((lat, LON0), (lat, LON0 + 0.01)))
    xml = '<?xml version="1.0" encoding="UTF-8"?>\n<osm version="0.6" generator="orbit-test">\n'
    xml += "\n".join(nodes + ways) + "\n</osm>\n"
    return xml, ends


def image():
    return os.environ.get("VALHALLA_IMAGE") or config_default("VALHALLA_IMAGE")


def docker_ready():
    if not shutil.which("docker") or not shutil.which("osmium"):
        return False
    try:
        return subprocess.run(["docker", "image", "inspect", image()], capture_output=True,
                              timeout=60).returncode == 0
    except (OSError, subprocess.TimeoutExpired):
        return False


SCRIPT = r'''
set -euo pipefail
cd /custom_files
for rules in orbit upstream; do
  lua=""
  if [ "$rules" = orbit ]; then lua="--mjolnir-graph-lua-name /custom_files/graph.lua"; fi
  valhalla_build_config --mjolnir-tile-dir /custom_files/$rules --mjolnir-tile-extract /custom_files/$rules.tar \
    --mjolnir-admin /custom_files/none.sqlite --mjolnir-timezone /custom_files/none.sqlite $lua > $rules.json
  valhalla_build_tiles -c $rules.json roads.osm.pbf > $rules-build.log 2>&1
  valhalla_build_extract -c $rules.json --overwrite >> $rules-build.log 2>&1
  while IFS= read -r req; do
    valhalla_service $rules.json route "$req" 2>/dev/null | tr -d "\n"; echo
  done < requests.txt > $rules-answers.txt
done
'''


@unittest.skipUnless(docker_ready(), "needs Docker with VALHALLA_IMAGE pulled")
class RoutingTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tags = [t for _, t, _, _ in CASES] + [DIRECTIONAL[1]]
        xml, ends = build_osm(tags)
        cls.requests = []
        for (a, b), (name, _, orbit, upstream) in zip(ends, CASES):
            for costing in sorted(set(orbit) | set(upstream)):
                cls.requests.append((name, costing, a, b))
        a, b = ends[-1]
        cls.requests += [(DIRECTIONAL[0] + " A-B", "motor_scooter", a, b),
                         (DIRECTIONAL[0] + " B-A", "motor_scooter", b, a)]
        cls.tmp = tempfile.mkdtemp(prefix="two-wheeler-")
        os.chmod(cls.tmp, 0o777)
        with open(os.path.join(cls.tmp, "roads.osm"), "w") as f:
            f.write(xml)
        subprocess.run(["osmium", "cat", "--no-progress", "-o", os.path.join(cls.tmp, "roads.osm.pbf"),
                        os.path.join(cls.tmp, "roads.osm")], check=True, timeout=60)
        shutil.copy(LUA, os.path.join(cls.tmp, "graph.lua"))
        with open(os.path.join(cls.tmp, "requests.txt"), "w") as f:
            for _, costing, a, b in cls.requests:
                f.write(json.dumps({"locations": [{"lat": a[0], "lon": a[1]}, {"lat": b[0], "lon": b[1]}],
                                    "costing": costing}) + "\n")
        subprocess.run(["docker", "run", "--rm", "--network", "none", "-u", "%d:%d" % (os.getuid(), os.getgid()),
                        "-v", cls.tmp + ":/custom_files", "--entrypoint", "/bin/bash", image(), "-c", SCRIPT],
                       check=True, timeout=600)
        cls.answers = {}
        for rules in ("orbit", "upstream"):
            with open(os.path.join(cls.tmp, rules + "-answers.txt")) as f:
                lines = f.read().splitlines()
            assert len(lines) == len(cls.requests), (rules, len(lines))
            for (name, costing, _, _), line in zip(cls.requests, lines):
                cls.answers[(rules, name, costing)] = route_km(line)

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def check(self, rules, name, costing, direct):
        km = self.answers[(rules, name, costing)]
        self.assertIsNotNone(km, "%s rules, %s, %s: no route" % (rules, name, costing))
        self.assertEqual(km < 1.5, direct, "%s rules, %s, %s: %.2f km" % (rules, name, costing, km))

    def test_orbit_rules(self):
        for name, _, orbit, _ in CASES:
            for costing, direct in orbit.items():
                with self.subTest(name=name, costing=costing):
                    self.check("orbit", name, costing, direct)

    def test_upstream_rules_as_measured(self):
        # Guards the cases above: these are the ones the copy changes.
        for name, _, _, upstream in CASES:
            for costing, direct in upstream.items():
                with self.subTest(name=name, costing=costing):
                    self.check("upstream", name, costing, direct)

    def test_direction(self):
        self.check("orbit", DIRECTIONAL[0] + " A-B", "motor_scooter", True)
        self.check("orbit", DIRECTIONAL[0] + " B-A", "motor_scooter", False)
        self.check("upstream", DIRECTIONAL[0] + " B-A", "motor_scooter", True)


def route_km(line):
    try:
        trip = json.loads(line)["trip"]
    except (ValueError, KeyError):
        return None
    return trip["summary"]["length"] if trip.get("status") == 0 else None


if __name__ == "__main__":
    unittest.main()
