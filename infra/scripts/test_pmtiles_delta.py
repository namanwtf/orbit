#!/usr/bin/env python3
"""Tests for pmtiles_delta.py: a delta turns OLD into NEW byte for byte, carries
only the bodies NEW does not share with OLD, and refuses a wrong base or a
tampered delta. Synthetic PMTiles archives, standard library only."""
import gzip
import hashlib
import os
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import pmtiles_delta as D
import slim_tiles as st


def tile_id(z, x, y):
    acc = sum(1 << (2 * i) for i in range(z))
    n = 1 << z
    d = 0
    s = n // 2
    while s > 0:
        rx = 1 if x & s else 0
        ry = 1 if y & s else 0
        d += s * s * ((3 * rx) ^ ry)
        if ry == 0:
            if rx == 1:
                x, y = s - 1 - x, s - 1 - y
            x, y = y, x
        s //= 2
    return acc + d


def write_pmtiles(path, tiles, meta=None, level=6):
    """tiles: {tile_id: raw bytes}; bodies stored gzip(level), deduped by content."""
    data = bytearray()
    entries = []
    by_body = {}
    for tid in sorted(tiles):
        comp = gzip.compress(tiles[tid], level, mtime=0)
        key = comp
        if key in by_body:
            off = by_body[key]
        else:
            off = len(data)
            by_body[key] = off
            data += comp
        entries.append((tid, 1, len(comp), off))
    # merge adjacent run of identical (tid+1, same body) into a run, like the writer
    merged = []
    for e in entries:
        if merged and merged[-1][3] == e[3] and merged[-1][0] + merged[-1][1] == e[0]:
            last = merged[-1]
            merged[-1] = (last[0], last[1] + e[1], last[2], last[3])
        else:
            merged.append(e)
    dpath = path + ".data"
    with open(dpath, "wb") as f:
        f.write(data)
    h = {"tile_type": 1, "min_zoom": 0, "max_zoom": 14,
         "bounds": (48000000, 521000000, 51000000, 524000000), "center_zoom": 10,
         "center": (49000000, 523000000)}
    st.write_archive(path, h, meta or {"name": "t", "vector_layers": []}, merged, dpath, len(data), len(by_body))
    os.unlink(dpath)


def body(seed, n=400):
    """Deterministic, compressible pseudo-bytes (so gzip is stable across files)."""
    import random
    r = random.Random(seed)
    # repeats make it compressible, like real MVT; distinct seeds -> distinct bodies
    return bytes(r.randrange(8) for _ in range(n))


def file_sha(path):
    return hashlib.sha256(open(path, "rb").read()).hexdigest()


def roundtrip(tmp, old_tiles, new_tiles):
    old = os.path.join(tmp, "old.pmtiles")
    new = os.path.join(tmp, "new.pmtiles")
    write_pmtiles(old, old_tiles)
    write_pmtiles(new, new_tiles)
    delta = D.diff(old, new)
    out = os.path.join(tmp, "out.pmtiles")
    sha = D.apply(old, delta, out)
    assert sha == file_sha(new)
    assert open(out, "rb").read() == open(new, "rb").read()  # byte for byte
    return old, new, delta, out


def test_identical_rebuild_is_tiny(tmp_path):
    tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(20)}
    old, new, delta, out = roundtrip(str(tmp_path), tiles, dict(tiles))
    # Nothing in the data section changed: the delta carries no tile literals,
    # only the (small) header/root/meta/leaves and COPY ops.
    assert len(delta) < os.path.getsize(new) // 4


def test_partial_refresh_carries_only_changed(tmp_path):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(30)}
    new_tiles = dict(old_tiles)
    # change 5 tiles, keep 25 identical
    for i in range(5):
        new_tiles[tile_id(14, 100 + i, 200)] = body(1000 + i)
    old, new, delta, out = roundtrip(str(tmp_path), old_tiles, new_tiles)
    # A delta that re-sent all 30 bodies would be ~ the whole new file; this one
    # should be far smaller because 25 bodies are copied from OLD.
    assert len(delta) < os.path.getsize(new) * 0.45


def test_disjoint_still_exact(tmp_path):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(15)}
    new_tiles = {tile_id(14, 300 + i, 200): body(5000 + i) for i in range(15)}
    # Reconstruction must be byte-exact even when nothing is shared.
    roundtrip(str(tmp_path), old_tiles, new_tiles)


def test_added_and_removed_tiles(tmp_path):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(10)}
    new_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(5)}  # drop half
    for i in range(10, 18):  # add new ones
        new_tiles[tile_id(14, 100 + i, 200)] = body(i)
    roundtrip(str(tmp_path), old_tiles, new_tiles)


def test_shared_body_across_many_tiles(tmp_path):
    # Same body on many tiles (dedup + run-length in the writer); delta must
    # still rebuild exactly.
    shared = body(42)
    old_tiles = {tile_id(14, 100 + i, 200): shared for i in range(12)}
    new_tiles = {tile_id(14, 100 + i, 200): shared for i in range(12)}
    new_tiles[tile_id(14, 105, 200)] = body(99)  # one differs
    roundtrip(str(tmp_path), old_tiles, new_tiles)


def test_tiny_shared_body_reconstructs(tmp_path):
    # A body smaller than MIN_COPY is carried as a literal rather than COPY;
    # reconstruction is still exact.
    old_tiles = {tile_id(14, 100 + i, 200): body(i, n=4) for i in range(8)}
    new_tiles = dict(old_tiles)
    new_tiles[tile_id(14, 100, 200)] = body(777, n=4)
    roundtrip(str(tmp_path), old_tiles, new_tiles)


def test_apply_rejects_wrong_base(tmp_path):
    tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(8)}
    old = os.path.join(str(tmp_path), "old.pmtiles")
    new = os.path.join(str(tmp_path), "new.pmtiles")
    other = os.path.join(str(tmp_path), "other.pmtiles")
    write_pmtiles(old, tiles)
    write_pmtiles(new, {**tiles, tile_id(14, 100, 200): body(55)})
    write_pmtiles(other, {tile_id(14, 100 + i, 200): body(i + 1) for i in range(8)})
    delta = D.diff(old, new)
    with pytest.raises(ValueError, match="base does not match"):
        D.apply(other, delta, os.path.join(str(tmp_path), "o.pmtiles"))


def test_apply_rejects_bad_magic(tmp_path):
    tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(5)}
    old = os.path.join(str(tmp_path), "old.pmtiles")
    write_pmtiles(old, tiles)
    with pytest.raises(ValueError, match="not a PMTiles delta"):
        D.apply(old, b"nope" + b"\x00" * 64, os.path.join(str(tmp_path), "o.pmtiles"))


def test_apply_rejects_tampered_literal(tmp_path):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(6)}
    new_tiles = {**old_tiles, tile_id(14, 100, 200): body(55)}
    old = os.path.join(str(tmp_path), "old.pmtiles")
    new = os.path.join(str(tmp_path), "new.pmtiles")
    write_pmtiles(old, old_tiles)
    write_pmtiles(new, new_tiles)
    delta = bytearray(D.diff(old, new))
    # Flip a byte near the end (inside a literal body); the result's SHA must fail.
    delta[-1] ^= 0xFF
    with pytest.raises(ValueError, match="SHA-256|truncated|unknown delta op|run past"):
        D.apply(old, bytes(delta), os.path.join(str(tmp_path), "o.pmtiles"))
    assert not os.path.exists(os.path.join(str(tmp_path), "o.pmtiles"))


def test_apply_rejects_trailing_bytes(tmp_path):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(6)}
    new_tiles = {**old_tiles, tile_id(14, 100, 200): body(55)}
    old = os.path.join(str(tmp_path), "old.pmtiles")
    new = os.path.join(str(tmp_path), "new.pmtiles")
    write_pmtiles(old, old_tiles)
    write_pmtiles(new, new_tiles)
    delta = D.diff(old, new) + b"\x00"
    with pytest.raises(ValueError, match="trailing bytes"):
        D.apply(old, delta, os.path.join(str(tmp_path), "o.pmtiles"))


def test_recorded_shas_match_files(tmp_path):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(6)}
    new_tiles = {**old_tiles, tile_id(14, 101, 200): body(321)}
    old = os.path.join(str(tmp_path), "old.pmtiles")
    new = os.path.join(str(tmp_path), "new.pmtiles")
    write_pmtiles(old, old_tiles)
    write_pmtiles(new, new_tiles)
    delta = D.diff(old, new)
    off = len(D.MAGIC)
    assert delta[off:off + 32] == hashlib.sha256(open(old, "rb").read()).digest()
    assert delta[off + 32:off + 64] == hashlib.sha256(open(new, "rb").read()).digest()


def test_cli_diff_apply_size(tmp_path, capsys):
    old_tiles = {tile_id(14, 100 + i, 200): body(i) for i in range(10)}
    new_tiles = {**old_tiles, tile_id(14, 100, 200): body(55)}
    old = os.path.join(str(tmp_path), "old.pmtiles")
    new = os.path.join(str(tmp_path), "new.pmtiles")
    pmd = os.path.join(str(tmp_path), "d.pmd")
    out = os.path.join(str(tmp_path), "out.pmtiles")
    write_pmtiles(old, old_tiles)
    write_pmtiles(new, new_tiles)
    D.main(["diff", old, new, pmd])
    D.main(["apply", old, pmd, out])
    assert open(out, "rb").read() == open(new, "rb").read()
    capsys.readouterr()
    D.main(["size", old, new])
    fields = capsys.readouterr().out.split()
    assert int(fields[0]) == os.path.getsize(pmd)
    assert int(fields[1]) == os.path.getsize(new)


if __name__ == "__main__":
    raise SystemExit(pytest.main([__file__, "-q"]))
