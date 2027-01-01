"""Low-level container for Orbit transit packs (format "ORTP", version 1).

Layout (all integers little-endian):

    offset 0   magic  b"ORTP"
           4   u16    major version (1)
           6   u16    minor version (1: optional TACC section, 2: optional ENTR section,
                                      3: optional ENTA section — entrance step-free status)
           8   u32    section count N
          12   N x 24-byte directory entries:
                 4s   tag            (e.g. b"STOP")
                 u32  offset         from the start of the file
                 u32  stored length  bytes on disk
                 u32  raw length     bytes after decompression
                 u32  crc32          of the raw bytes
                 u8   codec          0 = stored, 1 = zlib (RFC 1950)
                 3x   reserved (0)
          ...  section payloads, in directory order

Readers skip unknown tags, so new sections can be added without a major
version bump. Section payloads are streams of LEB128 varints; see
packages/transit-core/README.md for each section's fields.
"""

from __future__ import annotations

import struct
import zlib
from dataclasses import dataclass

MAGIC = b"ORTP"
MAJOR = 1
MINOR = 3
DIR_ENTRY = struct.Struct("<4sIIIIB3x")
HEADER = struct.Struct("<4sHHI")

CODEC_STORED = 0
CODEC_ZLIB = 1


class PackError(ValueError):
    pass


class Writer:
    """Append-only varint stream."""

    __slots__ = ("buf",)

    def __init__(self) -> None:
        self.buf = bytearray()

    def u(self, value: int) -> None:
        if value < 0:
            raise ValueError(f"unsigned varint got {value}")
        buf = self.buf
        while value >= 0x80:
            buf.append((value & 0x7F) | 0x80)
            value >>= 7
        buf.append(value)

    def z(self, value: int) -> None:
        self.u((value << 1) if value >= 0 else ((-value) << 1) - 1)

    def byte(self, value: int) -> None:
        self.buf.append(value & 0xFF)

    def raw(self, data: bytes) -> None:
        self.buf += data

    def string(self, text: str) -> None:
        data = text.encode("utf-8")
        self.u(len(data))
        self.buf += data

    def bytes(self) -> bytes:
        return bytes(self.buf)


class Reader:
    __slots__ = ("data", "pos")

    def __init__(self, data: bytes) -> None:
        self.data = data
        self.pos = 0

    def u(self) -> int:
        data = self.data
        shift = 0
        result = 0
        while True:
            b = data[self.pos]
            self.pos += 1
            result |= (b & 0x7F) << shift
            if b < 0x80:
                return result
            shift += 7
            if shift > 63:
                raise PackError("varint too long")

    def z(self) -> int:
        v = self.u()
        return (v >> 1) if not (v & 1) else -((v + 1) >> 1)

    def byte(self) -> int:
        b = self.data[self.pos]
        self.pos += 1
        return b

    def raw(self, n: int) -> bytes:
        out = self.data[self.pos : self.pos + n]
        if len(out) != n:
            raise PackError("truncated section")
        self.pos += n
        return out

    def string(self) -> str:
        return self.raw(self.u()).decode("utf-8")

    def at_end(self) -> bool:
        return self.pos >= len(self.data)


@dataclass(frozen=True)
class Section:
    tag: bytes
    payload: bytes


def write_container(sections: list[Section], compress: bool = True) -> bytes:
    """Serialise sections; each is zlib-compressed when that makes it smaller."""
    entries = []
    blobs = []
    offset = HEADER.size + DIR_ENTRY.size * len(sections)
    for s in sections:
        if len(s.tag) != 4:
            raise ValueError(f"bad tag {s.tag!r}")
        raw = s.payload
        stored, codec = raw, CODEC_STORED
        if compress and raw:
            packed = zlib.compress(raw, 9)
            if len(packed) < len(raw):
                stored, codec = packed, CODEC_ZLIB
        entries.append(DIR_ENTRY.pack(s.tag, offset, len(stored), len(raw), zlib.crc32(raw), codec))
        blobs.append(stored)
        offset += len(stored)
    return HEADER.pack(MAGIC, MAJOR, MINOR, len(sections)) + b"".join(entries) + b"".join(blobs)


def read_container(data: bytes, verify: bool = True) -> dict[bytes, bytes]:
    if len(data) < HEADER.size:
        raise PackError("file too small")
    magic, major, _minor, count = HEADER.unpack_from(data, 0)
    if magic != MAGIC:
        raise PackError("not an Orbit transit pack (bad magic)")
    if major != MAJOR:
        raise PackError(f"unsupported pack version {major}")
    out: dict[bytes, bytes] = {}
    for i in range(count):
        tag, off, stored_len, raw_len, crc, codec = DIR_ENTRY.unpack_from(data, HEADER.size + i * DIR_ENTRY.size)
        blob = data[off : off + stored_len]
        if len(blob) != stored_len:
            raise PackError(f"section {tag!r} truncated")
        if codec == CODEC_ZLIB:
            raw = zlib.decompress(blob)
        elif codec == CODEC_STORED:
            raw = blob
        else:
            raise PackError(f"section {tag!r}: unknown codec {codec}")
        if len(raw) != raw_len or (verify and zlib.crc32(raw) != crc):
            raise PackError(f"section {tag!r} is corrupt")
        out[tag] = raw
    return out
