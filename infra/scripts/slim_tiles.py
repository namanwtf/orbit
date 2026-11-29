#!/usr/bin/env python3
"""Slim a region's map tiles down to what the app styles draw. Standard library only.

    slim_tiles.py rules [--styles GLOB…] [--hash]      the rules, as JSON (or only their hash)
    slim_tiles.py slim IN.pmtiles OUT.pmtiles [--styles GLOB…] [--mode features|attributes]
                  [--keep-keys k1,k2] [--jobs N] [--gzip-level 9]
    slim_tiles.py stats FILE.pmtiles [--json OUT]      size per zoom and per layer

Planetiler writes the full OpenMapTiles schema: every attribute of every
layer, every class, label points repeated in each neighbouring tile's
buffer. The Orbit styles (the Android app's exported style JSON, the
contract also used by map_layers.py) read a fraction of that. `slim`
rewrites a PMTiles v3 archive (MVT tiles, gzip) and keeps, for each
vector-tile layer:

  * the layer only when some style layer draws it ("source-layer");
  * the attributes a style layer drawing that layer reads (["get", k],
    ["has", k], a legacy filter's key, a "{k}" text token), plus
    --keep-keys; the others are dropped (name_de, name_int, name:<lang> the
    style does not read, surface, route_N_*, landcover subclass, water id…);
  * feature ids only when a style reads ["id"];
  * with --mode features (the default) only the features that at least one
    style layer's filter can accept: a filter is evaluated on the feature's
    own attributes, and anything that depends on the zoom, the geometry type
    or an operator this script does not know counts as "may draw", so a
    feature is dropped only when every layer's filter is certainly false for
    it (POI classes the style never shows, landuse classes it does not fill,
    country and state labels it does not write…). Zoom ranges are not used:
    a tilted map draws distant low-zoom tiles at the view's higher zoom;
  * point features whose anchor lies outside the tile, when the layer is
    drawn by symbol layers only: MapLibre lays out a symbol only in the tile
    that contains its anchor (symbol_layout: "anchorInsideTile"), so the
    copies Planetiler puts in each neighbour's buffer are never drawn.

Geometry is copied byte for byte: nothing moves, nothing is simplified. The
archive keeps its header fields (bounds, zooms, centre), its metadata (with
the dropped fields left out of "vector_layers" and the rules' hash under
"orbit_slim") and its tile ids; tiles that end up identical are stored once,
tiles left with no layer are left out. Tiles are gzipped again at
--gzip-level (default 9; Planetiler writes level 6-like gzip).

A style that starts drawing a class or reading an attribute is covered by the
next build: build-pmtiles.sh records the rules' hash with the map options, so
BUILD=auto rebuilds the tiles when the rules change (colour edits do not).
"""
import argparse
import glob
import gzip
import hashlib
import json
import os
import re
import struct
import sys
import tempfile
from multiprocessing import Pool

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.normpath(os.path.join(HERE, "..", ".."))
DEFAULT_STYLES = ("apps/android/app/src/main/assets/styles/*.json",)
RULES_VERSION = 1
HEADER_LEN = 127
ROOT_MAX = 16384 - HEADER_LEN


# --- protobuf ----------------------------------------------------------------

def varint(buf, pos):
    result = shift = 0
    while True:
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if not b & 0x80:
            return result, pos
        shift += 7


def put_varint(out, v):
    while v > 0x7F:
        out.append((v & 0x7F) | 0x80)
        v >>= 7
    out.append(v)


def fields(buf):
    """(field, wire type, value) of one message level; value is an int or a memoryview."""
    pos, end = 0, len(buf)
    while pos < end:
        key, pos = varint(buf, pos)
        fn, wt = key >> 3, key & 7
        if wt == 0:
            v, pos = varint(buf, pos)
        elif wt == 2:
            ln, pos = varint(buf, pos)
            v = buf[pos:pos + ln]
            pos += ln
        elif wt == 1:
            v = buf[pos:pos + 8]
            pos += 8
        elif wt == 5:
            v = buf[pos:pos + 4]
            pos += 4
        else:
            raise ValueError(f"unsupported protobuf wire type {wt}")
        yield fn, wt, v


def put_bytes(out, fn, data):
    put_varint(out, (fn << 3) | 2)
    put_varint(out, len(data))
    out += data


def packed(buf):
    out, pos = [], 0
    while pos < len(buf):
        v, pos = varint(buf, pos)
        out.append(v)
    return out


def zigzag(v):
    return (v >> 1) ^ -(v & 1)


def mvt_value(buf):
    """A vector-tile Value message as a Python value."""
    for fn, wt, v in fields(buf):
        if fn == 1:
            return bytes(v).decode("utf-8", "replace")
        if fn == 2:
            return struct.unpack("<f", v)[0]
        if fn == 3:
            return struct.unpack("<d", v)[0]
        if fn in (4, 5):
            return v - (1 << 64) if fn == 4 and v >= 1 << 63 else v
        if fn == 6:
            return zigzag(v)
        if fn == 7:
            return bool(v)
    return None


def points_outside(geom, extent):
    """True when every point of a POINT geometry lies outside [0, extent]."""
    cmds = packed(geom)
    x = y = 0
    i = 0
    seen = False
    while i < len(cmds):
        cmd, count = cmds[i] & 7, cmds[i] >> 3
        i += 1
        if cmd != 1:
            return False  # not a point geometry after all: keep it
        for _ in range(count):
            if i + 1 >= len(cmds):
                return False
            x += zigzag(cmds[i])
            y += zigzag(cmds[i + 1])
            i += 2
            seen = True
            if 0 <= x <= extent and 0 <= y <= extent:
                return False
    return seen


# --- style rules -------------------------------------------------------------

TOKEN = re.compile(r"\{([^{}]+)\}")


def expr_keys(obj, out):
    """Attribute names an expression reads: ["get", k], ["has", k], "{k}" text
    tokens, legacy {"property": k} functions."""
    if isinstance(obj, str):
        out.update(TOKEN.findall(obj))
    elif isinstance(obj, list):
        if len(obj) >= 2 and obj[0] in ("get", "has", "!has") and isinstance(obj[1], str):
            out.add(obj[1])
        for x in obj:
            expr_keys(x, out)
    elif isinstance(obj, dict):
        if isinstance(obj.get("property"), str):
            out.add(obj["property"])
        for v in obj.values():
            expr_keys(v, out)


def filter_keys(f, out):
    if is_legacy(f):
        if f[0] in ("all", "any", "none"):
            for x in f[1:]:
                filter_keys(x, out)
        elif len(f) >= 2 and isinstance(f[1], str) and not f[1].startswith("$"):
            out.add(f[1])
    else:
        expr_keys(f, out)


def uses_id(obj):
    if isinstance(obj, list):
        if obj == ["id"]:
            return True
        return any(uses_id(x) for x in obj)
    if isinstance(obj, dict):
        return any(uses_id(v) for v in obj.values())
    return False


def style_files(patterns, repo=REPO):
    out = []
    for p in patterns:
        out += sorted(glob.glob(p if os.path.isabs(p) else os.path.join(repo, p)))
    return out


def build_rules(paths):
    """{"layers": {source-layer: {"keys": [...], "filters": [...] | None, "symbols_only": bool}},
    "ids": bool, "styles": [...]} from style JSON files."""
    layers = {}
    ids = False
    used = []
    for path in paths:
        with open(path, encoding="utf-8") as f:
            style = json.load(f)
        vector = {k for k, v in (style.get("sources") or {}).items() if (v or {}).get("type") == "vector"}
        if any(uses_id(s) for s in (style.get("sources") or {}).values() if isinstance(s, dict) and "promoteId" in s):
            ids = True
        n = 0
        for layer in style.get("layers") or []:
            sl = layer.get("source-layer")
            if not sl or layer.get("source") not in vector:
                continue
            n += 1
            r = layers.setdefault(sl, {"keys": set(), "filters": [], "symbols_only": True})
            filter_keys(layer.get("filter"), r["keys"])
            expr_keys([layer.get("layout"), layer.get("paint")], r["keys"])
            if "filter" in layer and r["filters"] is not None:
                r["filters"].append(layer["filter"])
            else:
                r["filters"] = None  # a layer without a filter draws every feature
            if layer.get("type") != "symbol":
                r["symbols_only"] = False
            if uses_id(layer):
                ids = True
        if n:
            used.append(os.path.relpath(path, REPO) if path.startswith(REPO) else path)
    out = {}
    for sl, r in sorted(layers.items()):
        flt = r["filters"]
        if flt is not None:
            uniq = []
            for f in flt:
                if f not in uniq:
                    uniq.append(f)
            flt = uniq
        out[sl] = {"keys": sorted(r["keys"]), "filters": flt, "symbols_only": r["symbols_only"]}
    return {"v": RULES_VERSION, "layers": out, "ids": ids, "styles": used}


def rules_hash(rules):
    core = {"v": rules["v"], "layers": rules["layers"], "ids": rules["ids"]}
    return hashlib.sha256(json.dumps(core, sort_keys=True, separators=(",", ":")).encode()).hexdigest()[:16]


# --- filter evaluation (three-valued) -----------------------------------------

class _Unknown:
    def __repr__(self):
        return "UNKNOWN"


U = _Unknown()
COMPARE = {"==", "!=", "<", "<=", ">", ">="}
LEGACY = COMPARE | {"in", "!in", "has", "!has", "all", "any", "none"}


def is_legacy(f):
    """A legacy (pre-expression) filter: ["==", "class", "x"], ["in", "class", "a", "b"], ["has", "k"]…"""
    if not isinstance(f, list) or not f or not isinstance(f[0], str):
        return False
    op = f[0]
    if op in ("all", "any"):
        return len(f) > 1 and all(is_legacy(x) for x in f[1:])
    if op in ("none", "!in", "!has"):
        return True
    if op == "has":
        return len(f) == 2 and isinstance(f[1], str)
    if op == "in":
        return len(f) >= 2 and isinstance(f[1], str) and not (len(f) == 3 and isinstance(f[2], list))
    if op in COMPARE:
        return len(f) == 3 and isinstance(f[1], str) and not isinstance(f[2], list)
    return False


def truth(v):
    return U if v is U else bool(v)


def cmp(op, a, b):
    if a is U or b is U:
        return U
    if isinstance(a, bool) != isinstance(b, bool) and op in ("==", "!="):
        return op == "!="  # true == 1 is false in MapLibre
    if op == "==":
        return a == b
    if op == "!=":
        return a != b
    try:
        return {"<": a < b, "<=": a <= b, ">": a > b, ">=": a >= b}[op]
    except TypeError:
        return False


def legacy_eval(expr, props):
    op = expr[0]
    if op == "all":
        return t_all(legacy_eval(x, props) for x in expr[1:])
    if op == "any":
        return t_any(legacy_eval(x, props) for x in expr[1:])
    if op == "none":
        return t_not(t_any(legacy_eval(x, props) for x in expr[1:]))
    key = expr[1]
    if key in ("$type", "$id"):
        return U
    if op == "has":
        return key in props
    if op == "!has":
        return key not in props
    v = props.get(key)
    if op in ("in", "!in"):
        hit = v in expr[2:]
        return hit if op == "in" else not hit
    if key not in props:
        return op == "!="
    return cmp(op, v, expr[2] if len(expr) > 2 else None)


def t_all(vals):
    unknown = False
    for v in vals:
        if v is U:
            unknown = True
        elif not v:
            return False
    return U if unknown else True


def t_any(vals):
    unknown = False
    for v in vals:
        if v is U:
            unknown = True
        elif v:
            return True
    return U if unknown else False


def t_not(v):
    return U if v is U else not v


def ev(expr, props):
    """Value of a MapLibre expression for a feature's properties; U when it
    cannot be known here (zoom, geometry, unsupported operators)."""
    if not isinstance(expr, list):
        return expr  # literal string / number / bool / null
    if not expr:
        return U
    op = expr[0]
    if not isinstance(op, str):
        return U
    a = expr[1:]
    if op == "literal":
        return a[0] if a else None
    if op == "get":
        if len(a) != 1 or not isinstance(a[0], str):
            return U
        return props.get(a[0])
    if op == "has":
        if len(a) != 1 or not isinstance(a[0], str):
            return U
        return a[0] in props
    if op == "!":
        return t_not(truth(ev(a[0], props)))
    if op == "all":
        return t_all(truth(ev(x, props)) for x in a)
    if op == "any":
        return t_any(truth(ev(x, props)) for x in a)
    if op in COMPARE:
        if len(a) < 2:
            return U
        return cmp(op, ev(a[0], props), ev(a[1], props))
    if op == "in":
        needle, hay = ev(a[0], props), ev(a[1], props)
        if needle is U or hay is U:
            return U
        if isinstance(hay, list):
            return needle in hay
        if isinstance(hay, str) and isinstance(needle, str):
            return needle in hay
        return False
    if op == "match":
        val = ev(a[0], props)
        if val is U:
            return U
        rest = a[1:]
        for i in range(0, len(rest) - 1, 2):
            labels = rest[i] if isinstance(rest[i], list) else [rest[i]]
            if val in labels:
                return ev(rest[i + 1], props)
        return ev(rest[-1], props) if len(rest) % 2 else U
    if op == "case":
        for i in range(0, len(a) - 1, 2):
            c = truth(ev(a[i], props))
            if c is U:
                return U
            if c:
                return ev(a[i + 1], props)
        return ev(a[-1], props) if len(a) % 2 else U
    if op in ("boolean", "string", "number"):
        # Type assertion: the first argument of the type (an error, i.e. a
        # false filter, when none is).
        want = {"boolean": (bool,), "string": (str,), "number": (int, float)}[op]
        for x in a:
            v = ev(x, props)
            if v is U:
                return U
            if isinstance(v, want) and (op == "boolean" or not isinstance(v, bool)):
                return v
        return False
    if op == "to-boolean":
        v = ev(a[0], props) if a else U
        return U if v is U else bool(v)
    if op == "coalesce":
        for x in a:
            v = ev(x, props)
            if v is U:
                return U
            if v is not None:
                return v
        return None
    return U


def may_draw(filters, props):
    """False only when every filter is certainly false for the feature."""
    if filters is None:
        return True
    for f in filters:
        r = legacy_eval(f, props) if is_legacy(f) else truth(ev(f, props))
        if r is U or r:
            return True
    return False


# --- tiles -------------------------------------------------------------------

def slim_layer(layer, rule, mode, keep_ids, keep_extra):
    """Re-encoded layer bytes, or None when nothing of it is left."""
    name = None
    extent = 4096
    version = None
    feats, keys, vals = [], [], []
    for fn, wt, v in fields(layer):
        if fn == 1:
            name = bytes(v).decode()
        elif fn == 2:
            feats.append(v)
        elif fn == 3:
            keys.append(bytes(v).decode("utf-8", "replace"))
        elif fn == 4:
            vals.append(v)
        elif fn == 5:
            extent = v
        elif fn == 15:
            version = v
    keep_key = [k in rule["keys"] or k in keep_extra for k in keys]
    filters = rule["filters"] if mode == "features" else None
    decoded = {}
    new_keys, key_map, new_vals, val_map = [], {}, [], {}
    out_feats = []
    for feat in feats:
        fid = None
        tags = ()
        gtype = 0
        geom = None
        for fn, wt, v in fields(feat):
            if fn == 1:
                fid = v
            elif fn == 2:
                tags = packed(v)
            elif fn == 3:
                gtype = v
            elif fn == 4:
                geom = v
        if geom is None:
            continue
        if gtype == 1 and rule["symbols_only"] and points_outside(geom, extent):
            continue
        if filters is not None:
            props = {}
            for i in range(0, len(tags) - 1, 2):
                vi = tags[i + 1]
                if vi not in decoded:
                    decoded[vi] = mvt_value(vals[vi])
                props[keys[tags[i]]] = decoded[vi]
            if not may_draw(filters, props):
                continue
        new_tags = []
        for i in range(0, len(tags) - 1, 2):
            ki, vi = tags[i], tags[i + 1]
            if not keep_key[ki]:
                continue
            if ki not in key_map:
                key_map[ki] = len(new_keys)
                new_keys.append(keys[ki])
            if vi not in val_map:
                val_map[vi] = len(new_vals)
                new_vals.append(vals[vi])
            new_tags += (key_map[ki], val_map[vi])
        f = bytearray()
        if keep_ids and fid is not None:
            put_varint(f, 1 << 3)
            put_varint(f, fid)
        if new_tags:
            t = bytearray()
            for x in new_tags:
                put_varint(t, x)
            put_bytes(f, 2, t)
        if gtype:
            put_varint(f, 3 << 3)
            put_varint(f, gtype)
        put_bytes(f, 4, geom)
        out_feats.append(f)
    if not out_feats:
        return None
    out = bytearray()
    put_varint(out, (15 << 3))
    put_varint(out, version if version is not None else 2)
    put_bytes(out, 1, name.encode())
    for f in out_feats:
        put_bytes(out, 2, f)
    for k in new_keys:
        put_bytes(out, 3, k.encode())
    for v in new_vals:
        put_bytes(out, 4, v)
    put_varint(out, 5 << 3)
    put_varint(out, extent)
    return bytes(out)


def prepare(rules):
    """The rules with each layer's keys as a set (for slim_tile)."""
    return {"ids": rules["ids"], "layers": {name: {**r, "keys": frozenset(r["keys"])}
                                             for name, r in rules["layers"].items()}}


def slim_tile(raw, rules, mode, keep_extra):
    """The tile without what the styles never draw (rules: prepare()), and the
    bytes of each layer kept."""
    out = bytearray()
    kept = {}
    for fn, wt, v in fields(raw):
        if fn != 3:
            continue
        name = None
        for lfn, lwt, lv in fields(v):
            if lfn == 1:
                name = bytes(lv).decode()
                break
        rule = rules["layers"].get(name)
        if rule is None:
            continue
        layer = slim_layer(v, rule, mode, rules["ids"], keep_extra)
        if layer is not None:
            put_bytes(out, 3, layer)
            kept[name] = len(layer)
    return bytes(out), kept


# --- PMTiles v3 --------------------------------------------------------------

def read_header(f):
    f.seek(0)
    h = f.read(HEADER_LEN)
    if len(h) < HEADER_LEN or h[:7] != b"PMTiles" or h[7] != 3:
        raise ValueError("not a PMTiles v3 archive")
    q = struct.unpack("<11Q", h[8:96])
    names = ("root_off", "root_len", "meta_off", "meta_len", "leaf_off", "leaf_len", "data_off", "data_len",
             "n_addressed", "n_entries", "n_contents")
    d = dict(zip(names, q))
    (d["clustered"], d["internal_comp"], d["tile_comp"], d["tile_type"], d["min_zoom"],
     d["max_zoom"]) = h[96:102]
    d["bounds"] = struct.unpack("<4i", h[102:118])
    d["center_zoom"] = h[118]
    d["center"] = struct.unpack("<2i", h[119:127])
    return d


def decompress(data, comp):
    if comp == 1:
        return data
    if comp == 2:
        return gzip.decompress(data)
    raise ValueError(f"unsupported PMTiles compression {comp} (gzip or none only)")


def parse_dir(buf):
    pos = 0
    n, pos = varint(buf, pos)
    ids, rls, lens, offs = [], [], [], []
    last = 0
    for _ in range(n):
        v, pos = varint(buf, pos)
        last += v
        ids.append(last)
    for _ in range(n):
        v, pos = varint(buf, pos)
        rls.append(v)
    for _ in range(n):
        v, pos = varint(buf, pos)
        lens.append(v)
    for i in range(n):
        v, pos = varint(buf, pos)
        offs.append(offs[i - 1] + lens[i - 1] if v == 0 and i > 0 else v - 1)
    return list(zip(ids, rls, lens, offs))


def read_archive(path):
    """(header, metadata dict, [(tile_id, run_length, length, absolute offset)])."""
    with open(path, "rb") as f:
        h = read_header(f)
        entries = []

        def walk(off, ln, depth=0):
            if depth > 4:
                raise ValueError("PMTiles directories nested too deep")
            f.seek(off)
            for tid, rl, length, o in parse_dir(decompress(f.read(ln), h["internal_comp"])):
                if rl == 0:
                    walk(h["leaf_off"] + o, length, depth + 1)
                else:
                    entries.append((tid, rl, length, h["data_off"] + o))

        walk(h["root_off"], h["root_len"])
        f.seek(h["meta_off"])
        meta = json.loads(decompress(f.read(h["meta_len"]), h["internal_comp"]) or b"{}")
    entries.sort()
    return h, meta, entries


def serialize_dir(entries):
    out = bytearray()
    put_varint(out, len(entries))
    last = 0
    for e in entries:
        put_varint(out, e[0] - last)
        last = e[0]
    for e in entries:
        put_varint(out, e[1])
    for e in entries:
        put_varint(out, e[2])
    for i, e in enumerate(entries):
        if i > 0 and e[3] == entries[i - 1][3] + entries[i - 1][2]:
            put_varint(out, 0)
        else:
            put_varint(out, e[3] + 1)
    return gzip.compress(bytes(out), compresslevel=9, mtime=0)


def build_dirs(entries):
    """(root bytes, leaves bytes) as in the PMTiles reference writer."""
    root = serialize_dir(entries)
    if len(root) <= ROOT_MAX:
        return root, b""
    leaf_size = 4096
    while True:
        leaves = bytearray()
        root_entries = []
        for i in range(0, len(entries), leaf_size):
            chunk = entries[i:i + leaf_size]
            data = serialize_dir(chunk)
            root_entries.append((chunk[0][0], 0, len(data), len(leaves)))
            leaves += data
        root = serialize_dir(root_entries)
        if len(root) <= ROOT_MAX:
            return root, bytes(leaves)
        leaf_size = int(leaf_size * 1.2)


def write_archive(path, h, meta, entries, data_path, data_len, n_contents):
    """entries: [(tile_id, run_length, length, offset in data file)], sorted."""
    root, leaves = build_dirs(entries)
    meta_b = gzip.compress(json.dumps(meta, separators=(",", ":"), ensure_ascii=False).encode(), 9, mtime=0)
    root_off = HEADER_LEN
    meta_off = root_off + len(root)
    leaf_off = meta_off + len(meta_b)
    data_off = leaf_off + len(leaves)
    head = bytearray(b"PMTiles\x03")
    head += struct.pack("<11Q", root_off, len(root), meta_off, len(meta_b), leaf_off, len(leaves), data_off,
                        data_len, sum(e[1] for e in entries), len(entries), n_contents)
    head += bytes([1, 2, 2, h["tile_type"], h["min_zoom"], h["max_zoom"]])
    head += struct.pack("<4i", *h["bounds"])
    head += bytes([h["center_zoom"]])
    head += struct.pack("<2i", *h["center"])
    assert len(head) == HEADER_LEN
    with open(path, "wb") as out, open(data_path, "rb") as data:
        out.write(head)
        out.write(root)
        out.write(meta_b)
        out.write(leaves)
        while True:
            chunk = data.read(1 << 22)
            if not chunk:
                break
            out.write(chunk)


def zoom_of(tid):
    z, acc = 0, 0
    while tid >= acc + (1 << (2 * z)):
        acc += 1 << (2 * z)
        z += 1
    return z


# --- commands ----------------------------------------------------------------

_W = {}


def _init(path, rules, mode, keep_extra, level):
    _W.update(fh=open(path, "rb"), rules=prepare(rules) if rules else None, mode=mode,
              keep=frozenset(keep_extra), level=level)


def _work(batch):
    out = []
    fh = _W["fh"]
    for off, ln in batch:
        fh.seek(off)
        raw = gzip.decompress(fh.read(ln))
        tile, kept = slim_tile(raw, _W["rules"], _W["mode"], _W["keep"])
        comp = gzip.compress(tile, compresslevel=_W["level"], mtime=0) if tile else b""
        out.append((off, comp, ln, kept))
    return out


def cmd_rules(a):
    rules = build_rules(style_files(a.styles))
    if a.hash:
        # "none" without styles (infra used on its own): there is nothing to slim by.
        print(rules_hash(rules) if rules["layers"] else "none")
        return
    print(json.dumps({**rules, "hash": rules_hash(rules)}, indent=1, sort_keys=True))


def slim(src, dst, rules, mode="features", keep_extra=(), jobs=None, level=9, log=print):
    h, meta, entries = read_archive(src)
    if h["tile_type"] != 1:
        raise ValueError("not an MVT archive")
    if h["tile_comp"] != 2:
        raise ValueError("tiles are not gzip-compressed")
    contents = sorted({(e[3], e[2]) for e in entries})
    batches = [contents[i:i + 256] for i in range(0, len(contents), 256)]
    result = {}
    layer_bytes = {}
    with Pool(jobs or os.cpu_count(), initializer=_init, initargs=(src, rules, mode, keep_extra, level)) as pool:
        for res in pool.imap_unordered(_work, batches):
            for off, comp, _ln, kept in res:
                result[off] = comp
                for k, v in kept.items():
                    layer_bytes[k] = layer_bytes.get(k, 0) + v
    fd, data_path = tempfile.mkstemp(prefix=".slim-", dir=os.path.dirname(os.path.abspath(dst)) or ".")
    new_entries = []
    by_hash = {}
    data_len = 0
    try:
        with os.fdopen(fd, "wb") as data:
            for tid, rl, _ln, off in entries:
                comp = result[off]
                if not comp:
                    continue
                key = hashlib.sha256(comp).digest()
                if key in by_hash:
                    doff = by_hash[key]
                else:
                    doff = data_len
                    by_hash[key] = doff
                    data.write(comp)
                    data_len += len(comp)
                last = new_entries[-1] if new_entries else None
                if last and last[3] == doff and last[0] + last[1] == tid:
                    new_entries[-1] = (last[0], last[1] + rl, last[2], last[3])
                else:
                    new_entries.append((tid, rl, len(comp), doff))
        meta = dict(meta)
        vl = []
        for layer in meta.get("vector_layers") or []:
            rule = rules["layers"].get(layer.get("id"))
            if rule is None:
                continue
            layer = dict(layer)
            if isinstance(layer.get("fields"), dict):
                layer["fields"] = {k: v for k, v in layer["fields"].items() if k in rule["keys"] or k in keep_extra}
            vl.append(layer)
        if "vector_layers" in meta:
            meta["vector_layers"] = vl
        meta["orbit_slim"] = {"rules": rules_hash(rules), "mode": mode}
        tmp = dst + ".part"
        write_archive(tmp, h, meta, new_entries, data_path, data_len, len(by_hash))
        os.replace(tmp, dst)
    finally:
        if os.path.exists(data_path):
            os.unlink(data_path)
    before, after = os.path.getsize(src), os.path.getsize(dst)
    log(f"slim: {before:,} -> {after:,} bytes ({100 * (before - after) / max(before, 1):.1f} % smaller), "
        f"{len(contents):,} -> {len(by_hash):,} tile contents, mode {mode}, rules {rules_hash(rules)}")
    return before, after


def cmd_slim(a):
    rules = build_rules(style_files(a.styles))
    if not rules["layers"]:
        sys.exit("slim: no style layers found (--styles); refusing to strip every layer")
    keep = [k.strip() for k in (a.keep_keys or "").split(",") if k.strip()]
    slim(a.input, a.output, rules, a.mode, keep, a.jobs, a.gzip_level,
         log=lambda m: print(m, file=sys.stderr))


def _stats_work(batch):
    fh = _W["fh"]
    zooms, layers = {}, {}
    for tid, off, ln in batch:
        fh.seek(off)
        raw = gzip.decompress(fh.read(ln))
        z = zoom_of(tid)
        zr = zooms.setdefault(z, [0, 0, 0])
        zr[0] += 1
        zr[1] += ln
        zr[2] += len(raw)
        parts = [bytes(v) for fn, wt, v in fields(raw) if fn == 3]
        sizes = [len(gzip.compress(p, 6, mtime=0)) for p in parts]
        total = sum(sizes) or 1
        for p, s in zip(parts, sizes):
            name = next(bytes(v).decode() for fn, wt, v in fields(p) if fn == 1)
            lr = layers.setdefault(f"{name}|{z}", [0.0, 0])
            lr[0] += ln * s / total  # the tile's compressed bytes, shared by the layers' gzip sizes
            lr[1] += len(p)
    return zooms, layers


def stats(path, jobs=None):
    h, meta, entries = read_archive(path)
    first = {}
    for tid, rl, ln, off in entries:
        first.setdefault(off, (tid, off, ln))
    contents = sorted(first.values())
    batches = [contents[i:i + 256] for i in range(0, len(contents), 256)]
    zooms, layers = {}, {}
    with Pool(jobs or os.cpu_count(), initializer=_init, initargs=(path, None, None, (), 6)) as pool:
        for z, lay in pool.imap_unordered(_stats_work, batches):
            for k, v in z.items():
                acc = zooms.setdefault(k, [0, 0, 0])
                for i in range(3):
                    acc[i] += v[i]
            for k, v in lay.items():
                acc = layers.setdefault(k, [0.0, 0])
                acc[0] += v[0]
                acc[1] += v[1]
    return {"file_bytes": os.path.getsize(path), "tile_bytes": sum(v[1] for v in zooms.values()),
            "entries": len(entries), "contents": len(contents),
            "zooms": {str(k): v for k, v in sorted(zooms.items())},
            "layers": {k: [round(v[0]), v[1]] for k, v in sorted(layers.items())}}


def cmd_stats(a):
    s = stats(a.file, a.jobs)
    if a.json:
        with open(a.json, "w", encoding="utf-8") as f:
            json.dump(s, f, indent=1)
    tot = s["tile_bytes"] or 1
    print(f"{a.file}: {s['file_bytes'] / 1e6:.2f} MB, {s['entries']:,} entries, {s['contents']:,} tile contents")
    print("zoom   tiles      MB   share")
    for z, (n, c, _r) in s["zooms"].items():
        print(f"z{int(z):<3} {n:>7} {c / 1e6:8.2f} {100 * c / tot:6.1f} %")
    per = {}
    for k, (c, _r) in s["layers"].items():
        name, z = k.split("|")
        per.setdefault(name, {})[int(z)] = c
    print("layer                    MB   share   z12 MB   z13 MB   z14 MB")
    for name, zs in sorted(per.items(), key=lambda x: -sum(x[1].values())):
        c = sum(zs.values())
        print(f"{name:20} {c / 1e6:8.2f} {100 * c / tot:6.1f} % "
              + " ".join(f"{zs.get(z, 0) / 1e6:8.2f}" for z in (12, 13, 14)))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("rules")
    r.add_argument("--styles", nargs="+", default=list(DEFAULT_STYLES))
    r.add_argument("--hash", action="store_true", help="print only the rules' hash (\"none\" without styles)")
    s = sub.add_parser("slim")
    s.add_argument("input")
    s.add_argument("output")
    s.add_argument("--styles", nargs="+", default=list(DEFAULT_STYLES))
    s.add_argument("--mode", choices=("features", "attributes"), default="features")
    s.add_argument("--keep-keys", default="", help="comma-separated attributes kept in every layer")
    s.add_argument("--jobs", type=int, default=None)
    s.add_argument("--gzip-level", type=int, default=9, choices=range(1, 10))
    t = sub.add_parser("stats")
    t.add_argument("file")
    t.add_argument("--json")
    t.add_argument("--jobs", type=int, default=None)
    a = ap.parse_args()
    {"rules": cmd_rules, "slim": cmd_slim, "stats": cmd_stats}[a.cmd](a)


if __name__ == "__main__":
    main()
