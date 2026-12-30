#!/usr/bin/env python3
"""Content-addressed delta between two versions of a region's PMTiles map. Standard library only.

    pmtiles_delta.py diff  OLD.pmtiles NEW.pmtiles OUT.pmd   write a delta OLD -> NEW
    pmtiles_delta.py apply OLD.pmtiles DELTA.pmd OUT.pmtiles  rebuild NEW from OLD + delta
    pmtiles_delta.py size  OLD.pmtiles NEW.pmtiles            report the delta size, no output file

When a region is rebuilt its map is republished whole, so a phone that already
holds the region downloads the entire new PMTiles again even when little of the
ground truth moved. A PMTiles archive stores each distinct tile body once
(content-addressed) and the map pipeline writes those bodies deterministically
(gzip level 9, mtime 0; see slim_tiles.py). So between two builds of the same
region with the same style rules, the bodies that did not change are byte for
byte identical, and only the ones that did need sending again.

`diff` walks the NEW archive's data section in file order and, for every byte
of it, emits either

  * COPY(off, len)  — these bytes are already in OLD's data section at `off`
                      (matched by SHA-256 of the body), so the phone copies
                      them from the map it already has; or
  * LITERAL(bytes)  — a body (or a gap) not in OLD, carried in the delta.

The archive's header, root directory, metadata and leaf directories are small
and version-specific, so they travel in the delta verbatim. `apply` concatenates
header + root + metadata + leaves + the reconstructed data section, giving the
NEW archive BYTE FOR BYTE, and refuses unless the result's SHA-256 matches the
one `diff` recorded. OLD is likewise checked against the SHA-256 `diff` saw, so
a delta is only ever applied to the exact base it was built from.

Lossless and codec-blind: bodies are copied or carried as the opaque bytes the
archive already holds (any tile compression, any tile type), so neither the map
nor its rendering changes — a phone that applies the delta ends up with exactly
the file it would have downloaded. The delta is the foundation for a smaller
re-download; wiring it into the publish manifest and the on-device store is
described in docs/pack-download-size.md and is deliberately not part of this
tool.
"""
import argparse
import hashlib
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)
from slim_tiles import HEADER_LEN, put_varint, read_header, varint  # noqa: E402

MAGIC = b"OPMD\x01"
COPY = 0
LITERAL = 1
# A copied run shorter than this is carried as a literal instead: the COPY
# instruction (two varints) would cost about as much as the bytes themselves.
MIN_COPY = 12


def _sha(b):
    return hashlib.sha256(b).digest()


def _file_sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.digest()


def _sections(path):
    """(header bytes, root bytes, meta bytes, leaves bytes, data_off, data_len).

    The four leading sections are returned as the raw bytes stored in the file
    (compressed as the header says), not decoded: the delta carries them as is.
    """
    with open(path, "rb") as f:
        h = read_header(f)
        f.seek(0)
        header = f.read(HEADER_LEN)
        f.seek(h["root_off"])
        root = f.read(h["root_len"])
        f.seek(h["meta_off"])
        meta = f.read(h["meta_len"])
        f.seek(h["leaf_off"])
        leaves = f.read(h["leaf_len"])
    return h, header, root, meta, leaves


def _data_pieces(path, h):
    """Distinct tile bodies as (absolute offset, length), sorted by offset.

    Read from the archive's directories; a body shared by several tiles (a run,
    or an offset referenced more than once) is listed once.
    """
    from slim_tiles import decompress, parse_dir

    pieces = {}

    with open(path, "rb") as f:
        def walk(off, ln, depth=0):
            if depth > 4:
                raise ValueError("PMTiles directories nested too deep")
            f.seek(off)
            for tid, rl, length, o in parse_dir(decompress(f.read(ln), h["internal_comp"])):
                if rl == 0:
                    walk(h["leaf_off"] + o, length, depth + 1)
                else:
                    pieces.setdefault(h["data_off"] + o, length)

        walk(h["root_off"], h["root_len"])
    return sorted(pieces.items())


def _segments(path):
    """Partition a PMTiles data section into (absolute offset, length) runs that
    cover it exactly: every distinct body, plus any bytes between or around them
    (there are none in a pipeline archive, but a foreign writer may leave some),
    so concatenating the runs reproduces the data section byte for byte."""
    h, header, root, meta, leaves = _sections(path)
    pieces = _data_pieces(path, h)
    data_start = h["data_off"]
    data_end = h["data_off"] + h["data_len"]
    segs = []
    pos = data_start
    for off, length in pieces:
        if off < pos:
            raise ValueError("overlapping tile bodies in archive")
        if off > pos:
            segs.append((pos, off - pos))  # a gap: carried verbatim
        segs.append((off, length))
        pos = off + length
    if pos < data_end:
        segs.append((pos, data_end - pos))
    elif pos > data_end:
        raise ValueError("tile bodies run past the data section")
    return h, header, root, meta, leaves, segs


def diff(old_path, new_path):
    """The delta bytes turning OLD into NEW."""
    old_sha = _file_sha(old_path)
    new_sha = _file_sha(new_path)
    oh, *_ = _sections(old_path)
    # SHA-256 of every distinct OLD body -> its absolute offset in OLD.
    old_index = {}
    with open(old_path, "rb") as f:
        for off, length in _data_pieces(old_path, oh):
            f.seek(off)
            old_index.setdefault(_sha(f.read(length)), (off, length))

    h, header, root, meta, leaves, segs = _segments(new_path)
    out = bytearray()
    out += MAGIC
    out += old_sha
    out += new_sha
    for blob in (header, root, meta, leaves):
        put_varint(out, len(blob))
        out += blob
    body = bytearray()
    n = 0
    with open(new_path, "rb") as f:
        for off, length in segs:
            f.seek(off)
            chunk = f.read(length)
            match = old_index.get(_sha(chunk))
            if match is not None and length >= MIN_COPY:
                put_varint(body, COPY)
                put_varint(body, match[0])
                put_varint(body, length)
            else:
                put_varint(body, LITERAL)
                put_varint(body, length)
                body += chunk
            n += 1
    put_varint(out, n)
    out += body
    return bytes(out)


def _read_exact(buf, pos, n):
    if pos + n > len(buf):
        raise ValueError("truncated delta")
    return buf[pos:pos + n], pos + n


def _varint(buf, pos):
    """varint() but a read past the end is a clean ValueError, not IndexError:
    a corrupt or truncated delta must never crash with an unexpected error."""
    try:
        return varint(buf, pos)
    except IndexError:
        raise ValueError("truncated delta") from None


def apply(old_path, delta, out_path):
    """Rebuild NEW at out_path from OLD and the delta bytes; return NEW's SHA-256.

    Any malformed, truncated or tampered delta raises ValueError and leaves no
    output file; the result is only kept when its SHA-256 matches the one the
    delta recorded for NEW, so a bad delta can never install a wrong map."""
    tmp = out_path + ".part"
    try:
        pos = 0
        magic, pos = _read_exact(delta, pos, len(MAGIC))
        if magic != MAGIC:
            raise ValueError("not a PMTiles delta")
        old_sha, pos = _read_exact(delta, pos, 32)
        new_sha, pos = _read_exact(delta, pos, 32)
        if _file_sha(old_path) != bytes(old_sha):
            raise ValueError("delta base does not match this OLD archive")
        blobs = []
        for _ in range(4):
            ln, pos = _varint(delta, pos)
            blob, pos = _read_exact(delta, pos, ln)
            blobs.append(blob)
        n, pos = _varint(delta, pos)
        digest = hashlib.sha256()
        with open(old_path, "rb") as old, open(tmp, "wb") as out:
            for blob in blobs:
                out.write(blob)
                digest.update(blob)
            for _ in range(n):
                tag, pos = _varint(delta, pos)
                if tag == COPY:
                    off, pos = _varint(delta, pos)
                    length, pos = _varint(delta, pos)
                    old.seek(off)
                    chunk = old.read(length)
                    if len(chunk) != length:
                        raise ValueError("COPY runs past the OLD archive")
                elif tag == LITERAL:
                    length, pos = _varint(delta, pos)
                    chunk, pos = _read_exact(delta, pos, length)
                    chunk = bytes(chunk)
                else:
                    raise ValueError(f"unknown delta op {tag}")
                out.write(chunk)
                digest.update(chunk)
        if pos != len(delta):
            raise ValueError("trailing bytes after delta")
        if digest.digest() != bytes(new_sha):
            raise ValueError("rebuilt archive does not match the expected SHA-256")
    except BaseException:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise
    os.replace(tmp, out_path)
    return digest.hexdigest()


def cmd_diff(a):
    d = diff(a.old, a.new)
    with open(a.out, "wb") as f:
        f.write(d)
    full = os.path.getsize(a.new)
    print(f"delta: {len(d):,} bytes, {100 * len(d) / max(full, 1):.1f} % of the {full:,}-byte new map", file=sys.stderr)


def cmd_apply(a):
    sha = apply(a.old, open(a.delta, "rb").read(), a.out)
    print(f"rebuilt {a.out} ({os.path.getsize(a.out):,} bytes), sha256 {sha}", file=sys.stderr)


def cmd_size(a):
    d = diff(a.old, a.new)
    full = os.path.getsize(a.new)
    print(f"{len(d)} {full} {100 * len(d) / max(full, 1):.2f}")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    d = sub.add_parser("diff")
    d.add_argument("old")
    d.add_argument("new")
    d.add_argument("out")
    p = sub.add_parser("apply")
    p.add_argument("old")
    p.add_argument("delta")
    p.add_argument("out")
    s = sub.add_parser("size")
    s.add_argument("old")
    s.add_argument("new")
    a = ap.parse_args(argv)
    {"diff": cmd_diff, "apply": cmd_apply, "size": cmd_size}[a.cmd](a)


if __name__ == "__main__":
    main()
