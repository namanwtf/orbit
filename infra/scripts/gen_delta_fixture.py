#!/usr/bin/env python3
"""Generate the cross-language delta fixture the Android store test reads.

Builds a small OLD and NEW PMTiles archive that share most of their tile bodies
(a few differ, like a routine region refresh), produces a real delta with the
repo's own tool (`pmtiles_delta.diff`, the exact `.pmd` format the on-device
apply must read), and writes three tiny HEX TEXT resources:

    apps/android/app/src/test/resources/packs-delta/old.hex    the OLD map bytes
    apps/android/app/src/test/resources/packs-delta/delta.hex  the .pmd delta bytes
    apps/android/app/src/test/resources/packs-delta/new.hex     the NEW map bytes

The Kotlin test reads old.hex + delta.hex, runs PmTilesDelta.apply, and asserts
the result's bytes and SHA-256 equal new.hex — proving the Python `diff` and the
Kotlin `apply` agree byte for byte. The archives are small synthetic test data
(standard-library gzip bodies, not map data), so the hex resources are safe to
commit; no .pmtiles binary is committed.

Deterministic: re-running reproduces the same three files. Standard library only
(plus the test helper's write_pmtiles). Usage:

    python3 -I infra/scripts/gen_delta_fixture.py
"""
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import pmtiles_delta as D  # noqa: E402
from test_pmtiles_delta import body, tile_id, write_pmtiles  # noqa: E402

OUT_DIR = os.path.normpath(os.path.join(
    HERE, "..", "..", "apps", "android", "app", "src", "test", "resources", "packs-delta"))


def _hex_lines(data, width=64):
    """Hex text, wrapped so git diffs stay readable; the reader strips whitespace."""
    h = data.hex()
    return "\n".join(h[i:i + width] for i in range(0, len(h), width)) + "\n"


def main():
    # Most tiles shared; a handful changed and a couple added — a routine refresh.
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(24)}
    new_tiles = dict(old_tiles)
    for i in range(4):  # change a few existing tiles
        new_tiles[tile_id(14, 100 + i, 200)] = body(5000 + i)
    for i in range(24, 27):  # add a few new ones
        new_tiles[tile_id(14, 100 + i, 200)] = body(9000 + i)

    with tempfile.TemporaryDirectory() as tmp:
        old = os.path.join(tmp, "old.pmtiles")
        new = os.path.join(tmp, "new.pmtiles")
        write_pmtiles(old, old_tiles)
        write_pmtiles(new, new_tiles)
        delta = D.diff(old, new)
        # The tool must round-trip here before we ever write the fixture.
        out = os.path.join(tmp, "out.pmtiles")
        D.apply(old, delta, out)
        with open(out, "rb") as f, open(new, "rb") as g:
            assert f.read() == g.read(), "apply did not reproduce NEW"
        old_bytes = open(old, "rb").read()
        new_bytes = open(new, "rb").read()

    os.makedirs(OUT_DIR, exist_ok=True)
    for name, data in (("old.hex", old_bytes), ("delta.hex", bytes(delta)), ("new.hex", new_bytes)):
        with open(os.path.join(OUT_DIR, name), "w") as f:
            f.write(_hex_lines(data))
    # A COPY-bearing delta that is well under the new map proves it shares bodies.
    assert len(delta) < len(new_bytes), "delta is not smaller than the new map"
    print(f"wrote old {len(old_bytes)} B, delta {len(delta)} B, new {len(new_bytes)} B -> {OUT_DIR}")


if __name__ == "__main__":
    main()
