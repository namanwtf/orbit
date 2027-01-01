#!/usr/bin/env python3
"""Region-pack manifest (packs.json) for the Orbit apps. Standard library only.

    entry    --id ID --name NAME --bbox W,S,E,N --version YYYYMMDD [--country CC] [--transit] [--terrain] [--satellite] [--search-index]
             [--gzip KIND]… [--xz KIND]… [--base-url URL] [--continent C] [--parent ID] [--path "A|B"]
             [--countries "CC CC…"] [--source-url URL]… [--source-clip HOW] [--source-fallback]
             [--built-at ISO] [--keep-published KIND --published packs.json] [--delta-base MAP.pmtiles]
             --packs-dir DIR --out FILE
             Describe one region's pack files (bytes, sha256) as a manifest entry.
             "built_at" is the time the entry is written (the files were just
             built), or --built-at.
             --source-url (with --source-clip, --source-fallback) records the OSM
             extract(s) the pack was built from as "source".
             --transit adds the optional timetable file <id>-transit.bin.
             --search-index adds <id>-search-v2.bin ("search-index-v2"), the search
             index in binary form (packages/search-core/FORMAT.md), which apps that
             know it download and open instead of <id>-search.json.
             --terrain adds the optional terrain files <id>-terrain.pmtiles (elevation tiles for
             a hillshade) and <id>-contours.pmtiles (contour lines); see terrain.py.
             --satellite adds the optional offline satellite imagery <id>-satellite.pmtiles
             (true-colour raster tiles from Sentinel-2); see satellite.py.
             --gzip KIND also describes <file>.gz, a gzip copy of that kind's file
             (a smaller download; apps that know it fetch it and decompress it).
             --xz KIND also describes <file>.xz, an xz copy of that kind's file
             (smaller still; only for the kinds in XZ_KINDS, see "xz" below).
             --delta-base MAP.pmtiles (the PREVIOUS published map on local disk)
             adds a map "delta": a byte-exact diff from that map to the one built
             now (pmtiles_delta.py), written as <map name>.pmd, so a phone that
             already holds that map rebuilds the new one from a tiny download.
             A delta is added only when it is worthwhile (under 70% of the new map)
             and never fails the build: a missing base, a diff error or a
             not-worthwhile delta prints a note to stderr and adds nothing.
             --base-url gives every file (and copy) an absolute "url": URL + name.
             --keep-published KIND (only kinds in CARRY_KINDS: transit) copies the region's
             KIND entry from --published (the live packs.json) as it is, with its url and
             copies, instead of a file built now: see "carried_over" below. Fails when
             the published manifest has no such file for the region.
    merge    --out packs.json [--base old-packs.json] [--drop ID]… [--catalog catalog.json]
             [--applied-out FILE] [--origin URL] [--mirror "NAME=BASE_URL"]… ENTRY.json…
             Merge region entries into a manifest. Entries replace regions with the
             same id; regions only in --base are kept (a partial rebuild keeps the rest)
             unless named with --drop. An entry older than the region in --base (by
             version, then built_at: an earlier run published again, or an overlapping
             scope) does not replace it; it is skipped with a note. A --base region
             that fails a check added since it was published, but that the apps can
             still read (readable_errors), is kept with a warning; one they cannot
             read is dropped with a warning. --applied-out lists the ids of the
             entries that went in.
             --catalog (world_catalog.py build): a region the catalog has split (its id
             is the "parent" of catalog regions, not a region itself) gets
             "superseded_by", once all of its parts are in the manifest.
             An entry's "carried_over" note is dropped (it is never published).
             --origin is the absolute base URL every file "url" is published under
             (the release download base, "…/releases/download/"); it is written as
             the manifest's top-level "origin" so a mirror knows the prefix to
             replace. --mirror "NAME=BASE_URL" (repeatable) adds a self-hostable
             mirror of that base (top-level "mirrors"); needs --origin. When
             --origin is given but some file url is not under it (so a mirror could
             not serve every file), a warning is printed and neither field is
             written — the manifest publishes as before.
    validate packs.json [--files-dir DIR] [--lenient]
             Check the manifest against the contract. With --files-dir, every listed
             file found there is also checked: size, sha256 and format. --lenient: a
             region that fails the contract but that the apps can still read (a
             published region kept by merge) is a warning, not an error.
    index    --manifest packs.json --out region-index.json
             Write the compact offline region index the apps bundle: each
             region's id, name, bbox, center, default-download size and tree
             fields (no file names, hashes or URLs). Lets the catalogue, "Near
             you" and the download prompt work with no network; the live
             manifest takes over when it can be fetched. Regenerate it from the
             published packs.json so it stays in step with the catalogue.
    assets   --files-dir DIR --default-release TAG --out-tsv FILE --out-entries FILE [--verify]
             [--content-names --download-base URL --entries-out-dir DIR] [--published packs.json]
             ENTRY.json…
             Release assets to upload for built regions: one
             "<release>\t<path>\t<asset name>\t<sha256>" line per file and copy (the
             release is taken from the file's "url", a GitHub release download URL;
             TAG when it has none). --content-names: each file and copy is uploaded
             under its content_name ("amsterdam-3fa2b1c4d5e6.pmtiles"), and its entry,
             written to --entries-out-dir (listed in --out-entries), gets that asset's
             URL as "url" (URL + release + "/" + asset for a file that had none). A
             published asset is then never replaced in place: apps holding the
             published manifest keep downloading the files it names while a new
             build is uploaded. --published: a region whose published entry is newer
             (by version, then built_at) is skipped, which is not an error. A region with a file over
             GitHub's 2 GiB asset limit, or a missing file, is left out with an error
             and its entry is not listed in --out-entries (it keeps its published
             files). --verify also checks every file and copy as "validate
             --files-dir" does (size, sha256, format) and leaves out a region whose
             files differ from its entry: the publish job checks each downloaded
             batch this way before it uploads and deletes it. The kinds an entry
             lists in "carried_over" are neither checked on disk nor uploaded, and
             keep their url: with --published they must be the published region's
             entry for that kind exactly (else the region is left out); the
             entries written to --entries-out-dir no longer have the note. Exit
             status 1 when a region was left out.

Contract (shared by the packs workflow and the Android/iOS apps):

    {"v": 2, "generated": "<ISO 8601>", "regions": [{
       "id": "amsterdam", "name": "Amsterdam", "country": "NL",
       "bbox": [w, s, e, n], "center": [lon, lat], "version": "YYYYMMDD",
       "files": {"map":      {"name": "amsterdam.pmtiles",         "bytes": N, "sha256": "…"},
                 "search":   {"name": "amsterdam-search.json",     "bytes": N, "sha256": "…"},
                 "features": {"name": "amsterdam-features.json",   "bytes": N, "sha256": "…"},
                 "routing":  {"name": "amsterdam-valhalla.tar",    "bytes": N, "sha256": "…",
                              "gzip": {"name": "amsterdam-valhalla.tar.gz", "bytes": M, "sha256": "…"}},
                 "transit":  {"name": "amsterdam-transit.bin",     "bytes": N, "sha256": "…"},
                 "search-index-v2": {"name": "amsterdam-search-v2.bin", "bytes": N, "sha256": "…",
                              "gzip": {"name": "amsterdam-search-v2.bin.gz", "bytes": M, "sha256": "…"},
                              "xz":   {"name": "amsterdam-search-v2.bin.xz", "bytes": X, "sha256": "…"}}}}]}

"country" (ISO 3166-1 alpha-2, upper case) is the country the region lies in;
apps take driving side, units and sign styles from it. It is left out for a
region that spans borders, and manifests written before it existed have none.
"transit" (an Orbit transit pack, format ORTP v1) is optional: regions without
open timetables have no such entry. "terrain" (Terrarium PNG elevation tiles) and
"contours" (vector contour lines) are optional PMTiles archives built from the
Copernicus DEM (terrain.py); apps offer them as an extra download per region and
they are not counted in the default download size. "satellite" (true-colour raster
tiles, JPEG or WEBP) is an optional PMTiles archive built from open Copernicus
Sentinel-2 L2A scenes (satellite.py), offered as an extra download per region in
the same way. "search-index-v2" (optional,
packages/search-core/FORMAT.md) is <id>-search.json's index in binary form,
with everything else the apps take from the search file: apps that know it
download it by default instead of "search" and open it in place; "search" stays
listed for apps that do not. "search-index" (<id>-search.bin) is the first
layout of it, which packs built before version 2 still list. Apps ignore file
kinds they do not know.
File names are relative to the manifest's own URL (the release download base),
unless the file has a "url".

"url" (optional, on any file and on its "gzip" and "xz" copies) is the absolute http(s)
URL to download that file from. It ends with "/" + the file's "name", or with
"/" + the file's content_name: its name with "-" and the first 12 hex digits
of its own sha256 before the extension ("amsterdam-3fa2b1c4d5e6.pmtiles",
"amsterdam-valhalla-0a1b2c3d4e5f.tar.gz" for a gzip copy, likewise ".bin.xz"). The publish job
uploads every file under its content_name, so a new build never replaces a
file that a published manifest points at.
World-catalog regions are published in per-continent releases, not next to the
manifest, so their files carry one. Apps that know the field download from
"url" when present and from <manifest base> + "/" + name otherwise; "name"
stays the file name the app stores. Older apps ignore "url" and can only
download regions whose files sit next to the manifest.

"origin" and "mirrors" (both optional, top-level, added at v2 — older apps
ignore top-level keys they do not know and keep downloading from "url"/the
manifest base as today, so this is backward-compatible):

    {"v": 2, "generated": "…",
     "origin": "https://github.com/OWNER/REPO/releases/download/",
     "mirrors": [{"name": "Example CDN", "base_url": "https://packs.example.org/orbit/"}],
     "regions": […]}

"origin" is the absolute base URL every file "url" in the manifest is published
under (the GitHub release download base; it ends with "/"). When it is present,
EVERY file and copy "url" starts with it — the invariant that lets a mirror
serve the whole manifest. "mirrors" is a list of alternative, self-hostable
bases that each carry a byte-for-byte copy of everything under "origin": an app
(or an operator) that prefers a mirror fetches a file from
<mirror base_url> + <the file's url with "origin" stripped> and verifies the
same bytes and sha256 as always, falling back to "origin" (or the next mirror)
on any failure. A mirror needs "origin" (without it a file's mirror path is
undefined), each mirror has a non-empty "name" and an absolute "base_url"
ending in "/", and names are unique. Since every published file already carries
a content-addressed "url" (immutable, safe to cache forever on a static CDN),
a mirror is a plain static file tree; docs/self-hosting-mirrors.md is the
how-to. Ids, file names, sizes and hashes never depend on either field.

Optional region fields from the world catalog (apps ignore what they do not
know): "continent" (slug, e.g. "europe", "north-america"), "parent" (id of the
group the region belongs to, e.g. "germany-bayern"; not itself a region),
"path" (display names of that group's levels, e.g. ["Germany", "Bayern"]) and
"countries" (ISO codes of an extract that spans several countries, which
therefore has no "country", e.g. ["MY", "SG", "BN"]).

"superseded_by" (optional) lists the ids of the regions that replace this one
after the catalog split it (e.g. "netherlands" by its twelve provinces), all
in the manifest. Its files stay published, so installed copies keep working;
apps that know the field offer the replacements (the ones covering the
installed region's area) and stop listing it for new downloads.

"built_at" (optional) is when the region's files were built, UTC, as
"YYYY-MM-DDTHH:MM:SSZ". "version" is the date of the OpenStreetMap data, so a
region rebuilt from the same extract (new search places, a fixed routing
file) keeps its version; apps that know "built_at" tell people that the
update is a rebuild of the same data and when it was built, instead of
showing the installed data date as "newer". Regions merged from an older
manifest keep theirs, or have none; apps accept manifests without it.

"deck_ramp_units" (optional, a positive integer) is the scale a flyover deck's "ramp" tile
attribute is a share of the full height in, read from the map's "orbit_flyover_decks" metadata
(flyover_decks.py). It is left out for a map with no decks, and for packs built before the scale was
recorded. The apps divide a deck's drawn height by this scale; a pack that declares none is read on
the scale packs used before the field, so every pack renders its ramps at the right height. Ids,
file names and URLs never depend on it; apps that do not know it ignore it.

"source" (optional) says where the region's OpenStreetMap data came from:
{"provider": "geofabrik" | "openstreetmap.fr" | <host>, "urls": [the
extract URL(s) downloaded], "clip": "none" (the extract is the region) |
"polygon" (cut along the region's boundary polygon) | "bbox", "fallback":
true when the region's own extract could not be downloaded and another
source covering it was used}. Ids, file names and URLs never depend on it;
apps ignore it.

"carried_over" (a build note, never in a published manifest): the kinds of
an entry written by "entry --keep-published" whose file entry is the
published one, copied unchanged (package-region.sh PACK_KEEP_TRANSIT: a
region rebuilt with its published transit file as it is). That file is not
in the build's output and is not uploaded again: the release asset its url
names stays, and so does everything the file carries (feeds, publishers,
attribution). "assets" checks the copy against the published manifest and
drops the note; "merge" drops it too; "validate" refuses a manifest that
still has one.

"gzip" (optional, on any file) names a gzip-compressed copy of the file, for
transport only: its "name" is the file's name plus ".gz", its "bytes" and
"sha256" are those of the compressed copy, while the file's own "bytes" and
"sha256" stay those of the uncompressed file the app stores and opens. Apps
that know the field download the .gz, decompress it as it streams in and check
the uncompressed size and sha256; older apps ignore it and download the plain
file, which is always published as well.

"xz" (optional, only on the kinds in XZ_KINDS) names an xz copy of the file,
for transport only, described as "gzip" is: its "name" is the file's name plus
".xz". It is an .xz stream (LZMA2) that decompresses within XZ_MEMLIMIT bytes
of decoder memory (the packs use an 8 MiB dictionary; apps refuse more). Apps
that know the field download it instead of the gzip copy, decompress it as it
streams in, check the uncompressed size and sha256 and store the file in the
same form as from the gzip copy (the binary search index plain, routing as
gzip tiles, features as gzip). Measured on Amsterdam, less to download than
the gzip copy: binary search index 18 %, features 24 %, routing 32 %. Android
1.1.52 takes it for the binary search index only; older apps ignore it. Both
download the gzip copy, which stays published next to it.

"delta" (optional, ONLY on the "map" file) names a content-addressed delta that
rebuilds THIS map (the entry's own bytes/sha256) from ONE specific previous
published map (pmtiles_delta.py). Its "name" is the map's name plus ".pmd", its
"bytes" and "sha256" are the delta blob's own (apps verify them on download),
and "base" is the full 64-hex SHA-256 of the previous map the delta applies to.
A store uses the delta only when the map already on the phone has exactly that
sha256; it downloads the small .pmd, applies it to the stored map to rebuild the
new one byte for byte (checked against the map's own sha256) and, on any
mismatch, falls back to the full map or its "xz"/"gzip" copy. There is at most
one delta, against the immediately previous published map (no chains), and it is
published only when it is worthwhile (its size below DELTA_MAX_FRACTION of the
new map; a schema change makes it ~= the whole map, so none is emitted). The
assets content-name step uploads it as <id>-<sha12>.pmtiles.pmd and fills its
"url", exactly as for the "gzip"/"xz" copies. Older apps ignore the unknown
"delta" key and download the full map (always published) as today.
"""
import argparse
import datetime as dt
import gzip
import hashlib
import json
import lzma
import os
import re
import struct
import sys
import tarfile
import urllib.parse
import zlib

MANIFEST_VERSION = 2
# Version of the compact offline region index (packs_manifest.py index).
INDEX_VERSION = 1
# kind → file name pattern (filled with the region id)
FILES = {
    "map": "{id}.pmtiles",
    "search": "{id}-search.json",
    "features": "{id}-features.json",
    "routing": "{id}-valhalla.tar",
}
# Files a region may have, e.g. transit only where open timetables exist.
OPTIONAL_FILES = {
    "transit": "{id}-transit.bin",
    # Terrain, added by the user per region (terrain.py): Terrarium elevation tiles for a hillshade,
    # and contour lines with heights. Never part of the default download.
    "terrain": "{id}-terrain.pmtiles",
    "contours": "{id}-contours.pmtiles",
    # Self-built offline satellite imagery (satellite.py): true-colour raster tiles from open
    # Copernicus Sentinel-2 L2A scenes, so a region's satellite layer works with no network.
    # Added by the user per region ("Download satellite"); never part of the default download.
    "satellite": "{id}-satellite.pmtiles",
    # The search index in binary form (build-search-binary.sh): downloaded by default, instead of
    # "search", by apps that read it.
    "search-index-v2": "{id}-search-v2.bin",
}
# Kinds packs no longer get but entries written before still list: still checked when present.
LEGACY_FILES = {
    # The binary search index's first layout (format version 1), read only by apps 1.1.49.
    "search-index": "{id}-search.bin",
}
ALL_FILES = {**FILES, **OPTIONAL_FILES, **LEGACY_FILES}
# Optional kinds the apps download by default when a region has them (counted in its download size).
DEFAULT_OPTIONAL = {"search-index-v2"}
# Required kinds an app that downloads a default optional kind leaves out: the binary search index has
# everything the app takes from the search file.
REPLACED_BY = {"search-index-v2": "search"}
# First bytes and format version of a binary search index per kind (packages/search-core/FORMAT.md).
SEARCH_INDEX_MAGIC = b"ORBSIDX\n"
SEARCH_INDEX_VERSIONS = {"search-index-v2": 2, "search-index": 1}
# Suffix of a file's gzip-compressed transport copy ("gzip" in its manifest entry).
GZIP_SUFFIX = ".gz"
# Suffix of a file's xz-compressed transport copy ("xz"), and the kinds that may have one (apps store
# features and routing in the form they make from the gzip copy, whichever copy they download).
XZ_SUFFIX = ".xz"
XZ_KINDS = ("search-index-v2", "features", "routing", "map", "transit", "terrain", "contours", "satellite")
# Suffix of a map's content-addressed delta ("delta" in its manifest entry): a byte-exact diff from
# ONE previous published map (pmtiles_delta.py), so a phone that already holds that map rebuilds the
# new map from a tiny download instead of fetching the whole map again. Only the "map" kind has one.
PMD_SUFFIX = ".pmd"
# A map delta is published only when it is worthwhile: its size must be below this fraction of the new
# map's size. A schema/style change touches every tile, so its delta is ~= the whole map and none is emitted.
DELTA_MAX_FRACTION = 0.70
# Kinds a build may carry over unchanged from the published manifest ("carried_over", entry --keep-published).
CARRY_KINDS = ("transit",)
# Decoder memory an xz copy may need (the apps refuse more): an LZMA2 dictionary of up to 8 MiB.
XZ_MEMLIMIT = 16 * 1024 * 1024
# Must list every kind build_features_index.py writes (test_packs_manifest checks it).
FEATURE_KINDS = {"camera", "toll", "services", "rest_area", "exit", "parking", "fuel", "charging",
                 "signals", "avgspeed_start", "avgspeed_end", "lane_closed",
                 "landmark", "gate", "steps", "footbridge", "underpass", "level_crossing", "gateway", "bump"}
ID_RE = re.compile(r"^[a-z0-9]+(?:-[a-z0-9]+)*$")
VERSION_RE = re.compile(r"^\d{8}$")
# "built_at": a UTC time to the second, as "generated" is written.
BUILT_AT_RE = re.compile(r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$")
SHA_RE = re.compile(r"^[0-9a-f]{64}$")
COUNTRY_RE = re.compile(r"^[A-Z]{2}$")
URL_RE = re.compile(r"^https?://[^/\s]+/\S*$")
# A base URL a mirror serves from, and the manifest's "origin": absolute http(s), ending in "/".
BASE_URL_RE = re.compile(r"^https?://[^/\s]+/\S*/$")
# GitHub release assets must be smaller than 2 GiB.
MAX_ASSET_BYTES = 2 * 1024 ** 3 - 1
# "source": hosts of the extract providers, and how a region was cut out.
PROVIDERS = {"download.geofabrik.de": "geofabrik", "download.openstreetmap.fr": "openstreetmap.fr"}
SOURCE_CLIPS = ("none", "polygon", "bbox")
RELEASE_URL_RE = re.compile(r"^https://github\.com/[^/]+/[^/]+/releases/download/([^/]+)/[^/]+$")
# Hex digits of a file's sha256 in its release asset name (content_name).
CONTENT_TAG_LEN = 12


def map_deck_ramp_units(path):
    """The deck ramp-unit scale a map's flyover tiles were built on: "ramp_units" of the
    "orbit_flyover_decks" object in the map's PMTiles metadata (flyover_decks.py). None when the map
    has no decks or records no scale — a pack built before the scale was recorded, whose ramps the
    apps read on the scale of their day (a pack-correctness default in the apps, not here). Best-effort:
    a read error warns to stderr and returns None, so it never fails the build (the map's bytes, sha256
    and PMTiles format are checked by "validate --files-dir"/"assets --verify")."""
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    try:
        import slim_tiles
        with open(path, "rb") as f:
            h = slim_tiles.read_header(f)
            if not h["meta_len"]:
                return None
            f.seek(h["meta_off"])
            meta = json.loads(slim_tiles.decompress(f.read(h["meta_len"]), h["internal_comp"]) or b"{}")
    except (OSError, ValueError, KeyError) as e:
        print(f"warning: could not read deck metadata from {path}: {e}", file=sys.stderr)
        return None
    decks = meta.get("orbit_flyover_decks")
    units = decks.get("ramp_units") if isinstance(decks, dict) else None
    if isinstance(units, bool) or not isinstance(units, int) or not (1 <= units <= 10000):
        return None
    return units


def content_name(name, sha):
    """The release asset name a file (or gzip copy) named `name` with sha256
    `sha` is published under: its name with "-" and the first 12 hex digits of
    the sha256 before the extension, which starts at the first dot (region ids
    have none): amsterdam.pmtiles is amsterdam-3fa2b1c4d5e6.pmtiles,
    amsterdam-valhalla.tar.gz is amsterdam-valhalla-<12 hex>.tar.gz. Every build
    of a file gets its own asset, so a published one is never overwritten."""
    stem, dot, ext = name.partition(".")
    return f"{stem}-{sha[:CONTENT_TAG_LEN]}{dot}{ext}"


def build_key(region):
    """How new a region's build is: its data version, then built_at (missing
    or malformed ones sort first). merge and assets keep the newer of two."""
    version = region.get("version") if isinstance(region.get("version"), str) else ""
    built = region.get("built_at") if isinstance(region.get("built_at"), str) else ""
    return (version, built if BUILT_AT_RE.match(built) else "")


def describe_build(region):
    return f"version {region.get('version')}, built {region.get('built_at') or 'at an unknown time'}"


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def utc_now():
    """The current UTC time as "YYYY-MM-DDTHH:MM:SSZ" ("generated", "built_at")."""
    return dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def valid_time(text):
    try:
        dt.datetime.strptime(text, "%Y-%m-%dT%H:%M:%SZ")
        return True
    except ValueError:
        return False


def parse_bbox(text):
    w, s, e, n = (float(x) for x in text.split(","))
    return [w, s, e, n]


def cmd_entry(a):
    bbox = parse_bbox(a.bbox)
    w, s, e, n = bbox
    files = {}
    kinds = dict(FILES)
    if a.transit:
        kinds["transit"] = OPTIONAL_FILES["transit"]
    if a.search_index:
        kinds["search-index-v2"] = OPTIONAL_FILES["search-index-v2"]
    if a.terrain:
        kinds["terrain"] = OPTIONAL_FILES["terrain"]
        kinds["contours"] = OPTIONAL_FILES["contours"]
    if a.satellite:
        kinds["satellite"] = OPTIONAL_FILES["satellite"]
    for kind, pattern in kinds.items():
        name = pattern.format(id=a.id)
        path = os.path.join(a.packs_dir, name)
        if not os.path.isfile(path):
            sys.exit(f"missing {path}")
        files[kind] = {"name": name, "bytes": os.path.getsize(path), "sha256": sha256(path)}
    for kind in a.gzip:
        if kind not in files:
            sys.exit(f"--gzip {kind}: the region has no {kind} file")
        name = files[kind]["name"] + GZIP_SUFFIX
        path = os.path.join(a.packs_dir, name)
        if not os.path.isfile(path):
            sys.exit(f"missing {path}")
        files[kind]["gzip"] = {"name": name, "bytes": os.path.getsize(path), "sha256": sha256(path)}
    for kind in a.xz:
        if kind not in XZ_KINDS:
            sys.exit(f"--xz {kind}: only {', '.join(XZ_KINDS)} have xz copies")
        if kind not in files:
            sys.exit(f"--xz {kind}: the region has no {kind} file")
        name = files[kind]["name"] + XZ_SUFFIX
        path = os.path.join(a.packs_dir, name)
        if not os.path.isfile(path):
            sys.exit(f"missing {path}")
        files[kind]["xz"] = {"name": name, "bytes": os.path.getsize(path), "sha256": sha256(path)}
    if a.delta_base and "map" in files:
        note = add_delta(files["map"], a.delta_base, a.packs_dir, a.id)
        print(note, file=sys.stderr)
    if a.base_url:
        base = a.base_url if a.base_url.endswith("/") else a.base_url + "/"
        for f in files.values():
            for d in file_and_copies(f):
                if d:
                    d["url"] = base + d["name"]
    carried = []
    if a.keep_published:
        for kind, f in carried_files(a.published, a.id, a.keep_published, files).items():
            files[kind] = f
            carried.append(kind)
            print(f"{a.id}: {kind} kept as published: {f['name']}, {f['bytes']} B, sha256 {f['sha256'][:12]}…",
                  file=sys.stderr)
    # The map's recorded deck ramp-unit scale, so the apps read this pack's flyover ramps at the scale
    # its tiles were built on (absent → the apps' older-pack default). Read from the built map on disk.
    deck_ramp_units = map_deck_ramp_units(os.path.join(a.packs_dir, files["map"]["name"]))
    path = [p.strip() for p in a.path.split("|") if p.strip()] if a.path else []
    countries = a.countries.split() if a.countries else []
    source = None
    if a.source_url:
        host = urllib.parse.urlparse(a.source_url[0]).hostname or ""
        source = {"provider": PROVIDERS.get(host, host), "urls": a.source_url,
                  "clip": a.source_clip or "none", "fallback": a.source_fallback}
    entry = {
        "id": a.id,
        "name": a.name,
        **({"country": a.country} if a.country else {}),
        **({"countries": countries} if countries else {}),
        **({"continent": a.continent} if a.continent else {}),
        **({"parent": a.parent} if a.parent else {}),
        **({"path": path} if path else {}),
        **({"source": source} if source else {}),
        "bbox": bbox,
        "center": [round((w + e) / 2, 5), round((s + n) / 2, 5)],
        "version": a.version,
        "built_at": a.built_at or utc_now(),
        **({"deck_ramp_units": deck_ramp_units} if deck_ramp_units else {}),
        "files": files,
        **({"carried_over": carried} if carried else {}),
    }
    errors = check_region(entry)
    if errors:
        sys.exit("\n".join(errors))
    write_json(a.out, entry)
    total = sum(f["bytes"] for f in files.values())
    print(f"{a.id}: {len(files)} files, {total / 1e6:.1f} MB stored, {download_bytes(entry) / 1e6:.1f} MB"
          f" to download → {a.out}", file=sys.stderr)


def carried_files(published_path, rid, kinds, built):
    """{kind: the published region's file entry} for --keep-published, copied as it is (url, gzip
    and xz copies included). Exits with an error when a kind cannot be carried: not in CARRY_KINDS,
    also built now, or not in the published manifest for the region."""
    if not published_path:
        sys.exit("--keep-published needs --published (the published packs.json)")
    try:
        manifest = load_json(published_path)
    except (OSError, ValueError) as e:
        sys.exit(f"--keep-published: cannot read the published manifest {published_path}: {e}")
    regions = manifest.get("regions") if isinstance(manifest, dict) else None
    region = next((r for r in regions if isinstance(r, dict) and r.get("id") == rid), None) \
        if isinstance(regions, list) else None
    out = {}
    for kind in kinds:
        if kind not in CARRY_KINDS:
            sys.exit(f"--keep-published {kind}: only {', '.join(CARRY_KINDS)} can be kept as published")
        if kind in built:
            sys.exit(f"--keep-published {kind}: the {kind} file is also built now (keep one or the other)")
        files = region.get("files") if isinstance(region, dict) else None
        f = files.get(kind) if isinstance(files, dict) else None
        if not isinstance(f, dict):
            sys.exit(f"--keep-published {kind}: the published manifest {published_path} has no {kind} file "
                     f"for {rid}, so there is none to keep")
        out[kind] = json.loads(json.dumps(f))
    return out


def add_delta(map_file, delta_base, packs_dir, rid):
    """Best-effort: add a content-addressed map "delta" (pmtiles_delta.py) that rebuilds the built
    map `map_file` from the previous published map at `delta_base`. Writes <map name>.pmd into
    `packs_dir` and sets map_file["delta"] = {name, bytes, sha256, base} ONLY when the diff is
    worthwhile (its size below DELTA_MAX_FRACTION of the new map). Never raises and never exits: a
    missing base, a diff failure (e.g. a foreign archive or a schema change the diff cannot read) or
    a not-worthwhile delta adds nothing. Returns a one-line note for stderr."""
    # Only needed when a delta is asked for, and pulls in slim_tiles. The script's own directory is
    # not on sys.path under "python3 -I", so add it, as pmtiles_delta.py does for slim_tiles.
    here = os.path.dirname(os.path.abspath(__file__))
    if here not in sys.path:
        sys.path.insert(0, here)
    import pmtiles_delta
    new_path = os.path.join(packs_dir, map_file["name"])
    new_bytes = map_file["bytes"]
    if not os.path.isfile(delta_base):
        return f"{rid}: no map delta: --delta-base {delta_base} does not exist"
    try:
        delta = pmtiles_delta.diff(delta_base, new_path)
    except Exception as e:  # noqa: BLE001 — a delta must never fail the build (contract)
        return f"{rid}: no map delta: diff {delta_base} -> {map_file['name']} failed: {e}"
    pct = 100 * len(delta) / max(new_bytes, 1)
    if len(delta) >= DELTA_MAX_FRACTION * new_bytes:
        return (f"{rid}: no map delta: {len(delta)} B is {pct:.0f}% of the {new_bytes}-byte map "
                f"(>= {DELTA_MAX_FRACTION * 100:.0f}%), not worthwhile")
    name = map_file["name"] + PMD_SUFFIX
    with open(os.path.join(packs_dir, name), "wb") as f:
        f.write(delta)
    base_sha = sha256(delta_base)
    map_file["delta"] = {"name": name, "bytes": len(delta),
                         "sha256": hashlib.sha256(delta).hexdigest(), "base": base_sha}
    return f"{rid}: map delta {len(delta)} B ({pct:.0f}% of the map) against base {base_sha[:12]}… → {name}"


def file_and_copies(f):
    """A file's manifest entry and those of its copies it has: the transport copies ("gzip", "xz")
    and, on the map, the "delta". Each is uploaded as its own release asset under a content name and
    carries its own url. (The "delta" is an alternative download that needs a base, not a transport
    copy of the whole file, so "transfer" never returns it and it is not counted in a download size.)"""
    return [d for d in (f, f.get("gzip"), f.get("xz"), f.get("delta")) if d]


def transfer(f):
    """What an app that knows "gzip" and "xz" downloads for file entry `f`: its xz copy, else its
    gzip copy, else the file."""
    return f.get("xz") or f.get("gzip") or f


def region_urls(region):
    """Every absolute "url" a region's files and their copies carry (file, gzip, xz, delta)."""
    files = region.get("files")
    if not isinstance(files, dict):
        return
    for f in files.values():
        if isinstance(f, dict):
            for d in file_and_copies(f):
                if isinstance(d.get("url"), str):
                    yield d["url"]


def mirror_url(file_url, origin, base_url):
    """The URL to fetch `file_url` from the mirror at `base_url` instead of from "origin".

    A mirror carries a byte-for-byte copy of everything published under "origin", so the mirror URL
    is `base_url` + the path of `file_url` below `origin`. Returns None when `file_url` is not under
    `origin` (the file is not on the mirror; the app keeps its origin URL). `base_url` and `origin`
    both end in "/", so paths join without a separator."""
    if not (isinstance(file_url, str) and isinstance(origin, str) and isinstance(base_url, str)
            and file_url.startswith(origin)):
        return None
    return base_url + file_url[len(origin):]


def download_bytes(region):
    """Bytes an app that understands "gzip" and "xz" downloads for the region."""
    return sum(transfer(f)["bytes"] for f in region["files"].values())


def download_bytes_default(region):
    """Bytes to download the files an app installs by default (the required
    kinds: map, search, features, routing; the binary search index instead of
    the search file when the region has one), the figure the apps show as a
    region's download size. The optional transit pack and terrain are not
    counted."""
    files = region["files"]
    left_out = {REPLACED_BY[k] for k in DEFAULT_OPTIONAL if k in files}
    return sum(transfer(f)["bytes"] for kind, f in files.items()
               if (kind in FILES or kind in DEFAULT_OPTIONAL) and kind not in left_out)


def split_groups(catalog):
    """{old region id: [the catalog regions that replace it]} from a world
    catalog (world_catalog.py build): a region's "parent" is the group it
    belongs to; a group that is not itself a catalog region was split
    (the Netherlands into provinces, Mexico into states). A group whose id
    starts with another group's id and "-" is inside it (ids are extract paths
    joined by "-": germany-bayern is in germany), so a group lists every
    region below it."""
    regions = catalog.get("regions") if isinstance(catalog, dict) else None
    if not isinstance(regions, list) or not all(isinstance(r, dict) and "id" in r for r in regions):
        raise ValueError("not a world catalog (no regions)")
    ids = {r["id"] for r in regions}
    direct = {}
    for r in regions:
        parent = r.get("parent")
        if parent and parent not in ids:
            direct.setdefault(parent, []).append(r["id"])
    return {g: sorted({rid for h, rs in direct.items() if h == g or h.startswith(g + "-") for rid in rs})
            for g in direct}


def apply_supersession(regions, groups):
    """Mark each region the catalog has split with "superseded_by" (its
    replacements), once every replacement is in the manifest; apps then offer
    to replace an installed copy. A region already marked keeps its mark."""
    for rid, parts in sorted(groups.items()):
        r = regions.get(rid)
        if r is None or "superseded_by" in r:
            continue
        have = [p for p in parts if p in regions]
        if len(have) == len(parts):
            r["superseded_by"] = parts
            print(f"{rid}: superseded by {' '.join(parts)}", file=sys.stderr)
        else:
            print(f"{rid}: split into {len(parts)} regions, {len(have)} published so far; "
                  "not marked superseded yet", file=sys.stderr)


def cmd_merge(a):
    regions = {}
    # Base regions kept although they fail a check added after they were published.
    kept_old = set()
    if a.base and os.path.isfile(a.base) and os.path.getsize(a.base) > 0:
        regions = load_base(a.base, kept_old)
        print(f"base: {sorted(regions)}", file=sys.stderr)
    for rid in a.drop:
        if regions.pop(rid, None) is not None:
            kept_old.discard(rid)
            print(f"dropped {rid}", file=sys.stderr)
    applied = []
    for path in a.entries:
        entry = load_json(path)
        errors = check_region(entry)
        if errors:
            sys.exit(f"{path}:\n" + "\n".join(errors))
        # A build note (files kept as published); the manifest never lists it.
        entry.pop("carried_over", None)
        old = regions.get(entry["id"])
        if old is not None and build_key(old) > build_key(entry):
            # An earlier run published again (publish_run), or an overlapping scope that finished
            # later: newer data must not be replaced by older (apps would offer it as an update).
            print(f"{entry['id']}: skipped {path} ({describe_build(entry)}): the published entry is newer "
                  f"({describe_build(old)})", file=sys.stderr)
            continue
        regions[entry["id"]] = entry
        kept_old.discard(entry["id"])
        applied.append(entry["id"])
    if a.catalog:
        try:
            groups = split_groups(load_json(a.catalog))
        except (OSError, ValueError) as e:
            print(f"warning: --catalog {a.catalog}: {e}; no region marked superseded", file=sys.stderr)
            groups = {}
        apply_supersession(regions, groups)
    for r in regions.values():
        marks = r.get("superseded_by")
        gone = [x for x in marks if x not in regions] if isinstance(marks, list) else []
        if gone:
            # A replacement was dropped: the region is no longer fully replaced.
            print(f"warning: {r['id']}: superseded_by names regions not in the manifest ({' '.join(gone)}); "
                  "mark removed", file=sys.stderr)
            del r["superseded_by"]
    manifest = {
        "v": MANIFEST_VERSION,
        "generated": utc_now(),
    }
    mirrors = parse_mirrors(a.mirror)
    origin = a.origin or None
    if origin:
        if not BASE_URL_RE.match(origin):
            sys.exit(f"--origin must be an absolute http(s) URL ending in '/' (got {origin!r})")
        # A mirror can only serve the manifest when every file url is under "origin". If a region
        # (e.g. one carried from an older base) has a url elsewhere, drop origin/mirrors rather than
        # fail the publish: the manifest then works as it did before either field existed.
        outside = sorted({u for r in regions.values() for u in region_urls(r) if not u.startswith(origin)})
        if outside:
            print(f"warning: --origin {origin} dropped: {len(outside)} file url(s) are not under it "
                  f"(e.g. {outside[0]}); no \"origin\"/\"mirrors\" written", file=sys.stderr)
            origin = None
            mirrors = []
    elif mirrors:
        sys.exit("--mirror needs --origin (the base URL the mirrors copy)")
    if origin:
        manifest["origin"] = origin
        if mirrors:
            manifest["mirrors"] = mirrors
            print(f"mirrors: {', '.join(mr['name'] for mr in mirrors)}", file=sys.stderr)
    manifest["regions"] = [regions[k] for k in sorted(regions)]
    errors = check_manifest(manifest, lenient=kept_old)
    if errors:
        sys.exit("\n".join(errors))
    write_manifest(a.out, manifest)
    if a.applied_out:
        with open(a.applied_out, "w", encoding="utf-8") as f:
            f.write("".join(rid + "\n" for rid in applied))
    print(f"{len(regions)} regions → {a.out}: {sorted(regions)}", file=sys.stderr)


def parse_mirrors(specs):
    """Parse the repeatable --mirror "NAME=BASE_URL" flags into [{"name", "base_url"}], in order.
    Exits on a malformed spec, a bad base URL or a duplicate name (check_mirrors re-checks the shape)."""
    mirrors, names = [], set()
    for spec in specs or []:
        name, sep, base = spec.partition("=")
        name = name.strip()
        if not sep or not name:
            sys.exit(f'--mirror must be "NAME=BASE_URL" (got {spec!r})')
        if not BASE_URL_RE.match(base):
            sys.exit(f"--mirror {name}: base URL must be absolute http(s) ending in '/' (got {base!r})")
        if name in names:
            sys.exit(f"--mirror {name}: duplicate mirror name")
        names.add(name)
        mirrors.append({"name": name, "base_url": base})
    return mirrors


def load_base(path, kept_old=None):
    """Regions of an earlier manifest, by id. A damaged or older-format
    manifest must not block publishing. A region that fails the contract as it
    stands now (a check added since it was published) but that the apps can
    still read (readable_errors) is kept, with a warning, and its id added to
    `kept_old`: dropping it would take a published region away from everyone
    until it is rebuilt. A region the apps cannot read is dropped with a
    warning (it reappears once it is rebuilt)."""
    try:
        base = load_json(path)
    except (OSError, ValueError) as e:
        print(f"warning: ignoring {path}: {e}", file=sys.stderr)
        return {}
    if not isinstance(base, dict) or base.get("v") != MANIFEST_VERSION or not isinstance(base.get("regions"), list):
        print(f"warning: ignoring {path}: not a v{MANIFEST_VERSION} manifest", file=sys.stderr)
        return {}
    regions = {}
    for r in base["regions"]:
        errors = check_region(r)
        if errors and readable_errors(r):
            print(f"warning: dropping invalid region from {path}:\n  " + "\n  ".join(errors), file=sys.stderr)
        elif r["id"] in regions:
            print(f"warning: duplicate region {r['id']} in {path}, keeping the first", file=sys.stderr)
        else:
            regions[r["id"]] = r
            if errors:
                print(f"warning: keeping published region {r['id']} from {path} although it fails a newer check "
                      "(the apps can still read it; rebuild it to fix):\n  " + "\n  ".join(errors), file=sys.stderr)
                print(f"::warning title={r['id']}::published region {r['id']} fails a newer manifest check "
                      f"and is kept as it is until it is rebuilt: {errors[0]}", file=sys.stderr)
                if kept_old is not None:
                    kept_old.add(r["id"])
    return regions


def cmd_validate(a):
    manifest = load_json(a.manifest)
    lenient = set()
    if a.lenient and isinstance(manifest, dict) and isinstance(manifest.get("regions"), list):
        for r in manifest["regions"]:
            problems = check_region(r)
            if problems and not readable_errors(r):
                lenient.add(r["id"])
                print(f"warning: region {r['id']} fails the contract but the apps can read it:\n  "
                      + "\n  ".join(problems), file=sys.stderr)
    errors = check_manifest(manifest, lenient=lenient)
    checked = 0
    if a.files_dir and not errors:
        for r in manifest["regions"]:
            for kind, f in r["files"].items():
                path = os.path.join(a.files_dir, f["name"])
                if not os.path.isfile(path):
                    continue
                checked += 1
                errors += [f"{f['name']}: {e}" for e in check_file(kind, f, path, r["id"])]
            for f in r["files"].values():
                for key, check in (("gzip", check_gzip), ("xz", check_xz), ("delta", check_delta_variant)):
                    copy = f.get(key)
                    path = os.path.join(a.files_dir, copy["name"]) if copy else None
                    if path and os.path.isfile(path):
                        checked += 1
                        errors += [f"{copy['name']}: {e}" for e in check(f, path)]
    if errors:
        print("\n".join(errors), file=sys.stderr)
        sys.exit(1)
    ids = [r["id"] for r in manifest["regions"]]
    print(f"ok: {a.manifest} — {len(ids)} regions {ids}, {checked} files checked", file=sys.stderr)


# --- offline region index --------------------------------------------------

# Fields of a full manifest region carried into the compact index, by their
# short index key. Only what the apps need to list, place and size a region
# with no network (packs/RegionIndex.kt): no file names, hashes or URLs — those
# stay in packs.json, which the live download reads.
INDEX_FIELDS = (("country", "c"), ("continent", "k"), ("parent", "p"),
                ("path", "path"), ("countries", "cc"), ("superseded_by", "sup"))


def index_entry(region):
    """One region as the compact offline index lists it: its id, name, box,
    centre, default-download size ("dl") and the tree/supersession fields it
    has. Boxes and centres are rounded to ~11 m (4 decimals), plenty for the
    "which region am I in" and "Near you" lookups and smaller to ship."""
    entry = {
        "id": region["id"],
        "name": region["name"],
        "bbox": [round(x, 4) for x in region["bbox"]],
        "center": [round(x, 4) for x in region["center"]],
        "dl": download_bytes_default(region),
    }
    for field, key in INDEX_FIELDS:
        if region.get(field):
            entry[key] = region[field]
    return entry


def cmd_index(a):
    """Compact offline region index (region-index.json) from a packs.json, for
    the apps to bundle: the catalogue, "Near you" and the "Download this
    region?" prompt then work with no network, and the live manifest takes
    over (authoritative URLs, hashes and sizes) whenever it can be fetched.
    Kept in step with the published catalogue by regenerating it from the same
    packs.json. Tiny: ids, boxes and sizes for the whole world."""
    manifest = load_json(a.manifest)
    errors = check_manifest(manifest)
    if errors:
        sys.exit("\n".join(errors))
    index = {
        "v": INDEX_VERSION,
        "generated": manifest.get("generated", ""),
        "regions": [index_entry(r) for r in manifest["regions"]],
    }
    write_index(a.out, index)
    print(f"{len(index['regions'])} regions → {a.out} ({os.path.getsize(a.out)} bytes)", file=sys.stderr)


def cmd_mirrors(a):
    """List what a static mirror must serve: the path of every file below the manifest's "origin",
    one per line (deduped, sorted), with a storage estimate on stderr. With --base-url, each line is
    the full URL on that mirror instead. Needs a manifest with a top-level "origin" (merge --origin);
    for standing up and verifying a mirror (docs/self-hosting-mirrors.md)."""
    manifest = load_json(a.manifest)
    errors = check_manifest(manifest)
    if errors:
        sys.exit("\n".join(errors))
    origin = manifest.get("origin")
    if not (isinstance(origin, str) and BASE_URL_RE.match(origin)):
        sys.exit(f"{a.manifest} has no usable top-level \"origin\"; a mirror needs one (merge --origin)")
    if a.base_url and not BASE_URL_RE.match(a.base_url):
        sys.exit(f"--base-url must be an absolute http(s) URL ending in '/' (got {a.base_url!r})")
    # path below origin -> bytes. Content-addressed names make each path its own blob, so a path
    # shared by several regions (unlikely) counts once.
    assets = {}
    for r in manifest["regions"]:
        for u in region_urls(r):
            if u.startswith(origin):
                rel = u[len(origin):]
                assets.setdefault(rel, file_bytes_for_url(r, u))
    for rel in sorted(assets):
        print(a.base_url + rel if a.base_url else rel)
    total = sum(b for b in assets.values() if isinstance(b, int))
    print(f"{len(assets)} files, {total / 1e9:.2f} GB, under origin {origin}", file=sys.stderr)
    for mr in manifest.get("mirrors", []) or []:
        print(f"mirror \"{mr['name']}\": {mr['base_url']}", file=sys.stderr)


def file_bytes_for_url(region, url):
    """The byte size recorded for whichever file or copy of `region` carries `url` (0 if not found)."""
    for f in region.get("files", {}).values():
        if isinstance(f, dict):
            for d in file_and_copies(f):
                if d.get("url") == url:
                    return d.get("bytes", 0)
    return 0


def write_index(path, index):
    """One region per line (like the manifest): small to ship, still diffs well."""
    tmp = path + ".part"
    head = {k: v for k, v in index.items() if k != "regions"}
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(json.dumps(head, ensure_ascii=False, separators=(",", ":"))[:-1] + ',"regions":[\n')
        f.write(",\n".join(json.dumps(r, ensure_ascii=False, separators=(",", ":")) for r in index["regions"]))
        f.write("\n]}\n")
    os.replace(tmp, path)


# --- contract checks -------------------------------------------------------

def is_num(x):
    return isinstance(x, (int, float)) and not isinstance(x, bool)


def check_manifest(m, lenient=()):
    """Contract errors of a whole manifest. Regions whose id is in `lenient`
    only need to be readable by the apps (readable_errors): published regions
    kept by merge although they fail a newer check."""
    if not isinstance(m, dict):
        return ["manifest is not an object"]
    errors = []
    if m.get("v") != MANIFEST_VERSION:
        errors.append(f"v must be {MANIFEST_VERSION}")
    gen = m.get("generated")
    try:
        dt.datetime.fromisoformat(str(gen).replace("Z", "+00:00"))
    except ValueError:
        errors.append(f"generated is not ISO 8601: {gen!r}")
    origin = m.get("origin")
    origin_ok = isinstance(origin, str) and bool(BASE_URL_RE.match(origin))
    if origin is not None and not origin_ok:
        errors.append(f"origin must be an absolute http(s) URL ending in '/' (got {origin!r})")
    if "mirrors" in m:
        errors += check_mirrors(m["mirrors"], origin_ok)
    regions = m.get("regions")
    if not isinstance(regions, list):
        return errors + ["regions must be a list"]
    if origin_ok:
        outside = sorted({u for r in regions if isinstance(r, dict) for u in region_urls(r)
                          if not u.startswith(origin)})
        if outside:
            errors.append(f"origin is {origin!r} but {len(outside)} file url(s) are not under it, so a "
                          f"mirror could not serve them: {outside[:3]}")
    seen = set()
    for r in regions:
        rid = r.get("id") if isinstance(r, dict) else None
        errors += readable_errors(r) if isinstance(rid, str) and rid in lenient else check_region(r)
        if isinstance(r, dict) and "carried_over" in r:
            errors.append(f"region {rid!r}: carried_over is a build note, never part of a manifest")
        if rid in seen:
            errors.append(f"duplicate region id {rid}")
        seen.add(rid)
    for r in regions:
        if isinstance(r, dict) and isinstance(r.get("superseded_by"), list):
            gone = [x for x in r["superseded_by"] if x not in seen]
            if gone:
                errors.append(f"region {r.get('id')!r}: superseded_by names regions not in the manifest: {gone}")
    return errors


def check_mirrors(mirrors, origin_ok):
    """Contract errors of a manifest's top-level "mirrors": a list of self-hostable bases, each
    {"name": non-empty string, "base_url": absolute http(s) URL ending in "/"}, names unique. A
    non-empty list needs a valid top-level "origin" (the base the mirrors copy)."""
    if not isinstance(mirrors, list):
        return ["mirrors must be a list of {name, base_url}"]
    errors = []
    if mirrors and not origin_ok:
        errors.append("mirrors need a valid top-level \"origin\" (the base URL they mirror)")
    names = []
    for i, mr in enumerate(mirrors):
        p = f"mirrors[{i}]"
        if not isinstance(mr, dict):
            errors.append(p + " must be an object")
            continue
        if isinstance(mr.get("name"), str) and mr["name"].strip():
            names.append(mr["name"])
        else:
            errors.append(p + ".name must be a non-empty string")
        if not (isinstance(mr.get("base_url"), str) and BASE_URL_RE.match(mr["base_url"])):
            errors.append(p + f".base_url must be an absolute http(s) URL ending in '/' (got {mr.get('base_url')!r})")
    if len(set(names)) != len(names):
        errors.append("mirror names must be unique")
    return errors


def check_region(r):
    if not isinstance(r, dict):
        return ["region is not an object"]
    rid = r.get("id")
    p = f"region {rid!r}: "
    errors = []
    if not isinstance(rid, str) or not ID_RE.match(rid):
        errors.append(p + "id must be lowercase letters, digits and dashes")
        rid = "?"
    if not isinstance(r.get("name"), str) or not r["name"].strip():
        errors.append(p + "name missing")
    # Optional: manifests from before the field existed have none.
    if "country" in r and not (isinstance(r["country"], str) and COUNTRY_RE.match(r["country"])):
        errors.append(p + f"country must be an ISO 3166-1 alpha-2 code like NL (got {r['country']!r})")
    # Optional world-catalog fields.
    if "countries" in r and not (isinstance(r["countries"], list) and r["countries"]
                                 and all(isinstance(c, str) and COUNTRY_RE.match(c) for c in r["countries"])):
        errors.append(p + f"countries must be a list of ISO 3166-1 alpha-2 codes (got {r['countries']!r})")
    if "continent" in r and not (isinstance(r["continent"], str) and ID_RE.match(r["continent"])):
        errors.append(p + f"continent must be a lowercase slug like europe (got {r['continent']!r})")
    if "parent" in r and not (isinstance(r["parent"], str) and ID_RE.match(r["parent"])):
        errors.append(p + f"parent must be an id like germany-bayern (got {r['parent']!r})")
    if "path" in r and not (isinstance(r["path"], list)
                            and all(isinstance(x, str) and x.strip() for x in r["path"])):
        errors.append(p + "path must be a list of names")
    if "source" in r:
        errors += check_source(p + "source", r["source"])
    if "superseded_by" in r:
        sb = r["superseded_by"]
        if not (isinstance(sb, list) and sb and all(isinstance(x, str) and ID_RE.match(x) for x in sb)
                and len(set(sb)) == len(sb) and rid not in sb):
            errors.append(p + f"superseded_by must be a list of other region ids (got {sb!r})")
    bbox = r.get("bbox")
    if not (isinstance(bbox, list) and len(bbox) == 4 and all(map(is_num, bbox))):
        errors.append(p + "bbox must be [w,s,e,n]")
    else:
        w, s, e, n = bbox
        if not (-180 <= w < e <= 180 and -90 <= s < n <= 90):
            errors.append(p + f"bbox out of range or inverted: {bbox}")
        c = r.get("center")
        if not (isinstance(c, list) and len(c) == 2 and all(map(is_num, c))):
            errors.append(p + "center must be [lon,lat]")
        elif not (w <= c[0] <= e and s <= c[1] <= n):
            errors.append(p + f"center {c} outside bbox")
    if not isinstance(r.get("version"), str) or not VERSION_RE.match(r["version"]):
        errors.append(p + "version must be YYYYMMDD")
    # Optional: the deck ramp-unit scale of the region's flyover tiles; absent on packs built before it.
    if "deck_ramp_units" in r:
        dru = r["deck_ramp_units"]
        if isinstance(dru, bool) or not isinstance(dru, int) or not (1 <= dru <= 10000):
            errors.append(p + f"deck_ramp_units must be a positive integer (got {r['deck_ramp_units']!r})")
    # Optional: entries written before the field have none.
    if "built_at" in r and not (isinstance(r["built_at"], str) and BUILT_AT_RE.match(r["built_at"])
                                and valid_time(r["built_at"])):
        errors.append(p + f"built_at must be a UTC time like 2026-12-06T09:14:00Z (got {r['built_at']!r})")
    files = r.get("files")
    if not isinstance(files, dict) or not set(FILES) <= set(files) <= set(ALL_FILES):
        return errors + [p + f"files must have {sorted(FILES)}, optionally {sorted(OPTIONAL_FILES)}"]
    for kind, pattern in ALL_FILES.items():
        if kind not in files:
            continue
        f = files[kind]
        if not isinstance(f, dict):
            errors.append(p + f"files.{kind} is not an object")
            continue
        if f.get("name") != pattern.format(id=rid):
            errors.append(p + f"files.{kind}.name must be {pattern.format(id=rid)}")
        if not (isinstance(f.get("bytes"), int) and not isinstance(f["bytes"], bool) and f["bytes"] > 0):
            errors.append(p + f"files.{kind}.bytes must be a positive integer")
        if not isinstance(f.get("sha256"), str) or not SHA_RE.match(f["sha256"]):
            errors.append(p + f"files.{kind}.sha256 must be 64 lowercase hex digits")
        if "url" in f:
            errors += check_url(p + f"files.{kind}.url", f["url"], pattern.format(id=rid), f.get("sha256"))
        if "gzip" in f:
            errors += check_variant(p + f"files.{kind}.gzip", f["gzip"], pattern.format(id=rid) + GZIP_SUFFIX)
        if "xz" in f:
            if kind not in XZ_KINDS:
                errors.append(p + f"files.{kind}.xz: only {', '.join(XZ_KINDS)} may have an xz copy")
            errors += check_variant(p + f"files.{kind}.xz", f["xz"], pattern.format(id=rid) + XZ_SUFFIX)
        if "delta" in f:
            if kind != "map":
                errors.append(p + f"files.{kind}.delta: only the map may have a delta")
            errors += check_delta(p + f"files.{kind}.delta", f["delta"], pattern.format(id=rid) + PMD_SUFFIX)
    if "carried_over" in r:
        co = r["carried_over"]
        if not (isinstance(co, list) and co and all(isinstance(k, str) and k in CARRY_KINDS and k in files for k in co)
                and len(set(co)) == len(co)):
            errors.append(p + f"carried_over must list kinds of {', '.join(CARRY_KINDS)} the region has (got {co!r})")
    return errors


def check_source(p, src):
    """Where a region's OSM data came from (optional; see the module doc)."""
    if not isinstance(src, dict):
        return [p + " is not an object"]
    errors = []
    urls = src.get("urls")
    if not (isinstance(urls, list) and urls and all(isinstance(u, str) and URL_RE.match(u) for u in urls)):
        errors.append(p + f".urls must be a list of absolute http(s) URLs (got {urls!r})")
    if not (isinstance(src.get("provider"), str) and src["provider"].strip()):
        errors.append(p + ".provider missing")
    if src.get("clip") not in SOURCE_CLIPS:
        errors.append(p + f".clip must be one of {', '.join(SOURCE_CLIPS)} (got {src.get('clip')!r})")
    if not isinstance(src.get("fallback"), bool):
        errors.append(p + ".fallback must be true or false")
    return errors


def check_variant(p, g, name):
    """A compressed transport copy of a file: its own name, size and checksum."""
    if not isinstance(g, dict):
        return [p + " is not an object"]
    errors = []
    if g.get("name") != name:
        errors.append(p + f".name must be {name}")
    if not (isinstance(g.get("bytes"), int) and not isinstance(g["bytes"], bool) and g["bytes"] > 0):
        errors.append(p + ".bytes must be a positive integer")
    if not isinstance(g.get("sha256"), str) or not SHA_RE.match(g["sha256"]):
        errors.append(p + ".sha256 must be 64 lowercase hex digits")
    if "url" in g:
        errors += check_url(p + ".url", g["url"], name, g.get("sha256"))
    return errors


def check_delta(p, d, name):
    """A map's content-addressed "delta": its own name, size, checksum and (if any) url, like a
    transport copy, plus "base" — the 64-hex SHA-256 of the previous map it rebuilds from."""
    errors = check_variant(p, d, name)
    if isinstance(d, dict) and (not isinstance(d.get("base"), str) or not SHA_RE.match(d["base"])):
        errors.append(p + ".base must be 64 lowercase hex digits (the previous map's sha256)")
    return errors


def check_delta_variant(f, path):
    """The delta blob on disk matches its manifest entry (size and sha256). Applying it to its base
    to verify the rebuild is too heavy for CI, so only the blob's own size and checksum are checked."""
    d = f["delta"]
    errors = []
    size = os.path.getsize(path)
    if size != d["bytes"]:
        errors.append(f"size {size} != manifest {d['bytes']}")
    if sha256(path) != d["sha256"]:
        errors.append("sha256 differs from manifest")
    return errors


def check_url(p, url, name, sha=None):
    """An absolute download URL that ends with the file's own name, or with
    its content_name (the asset the publish job uploads it as)."""
    if not isinstance(url, str) or not URL_RE.match(url):
        return [p + f" must be an absolute http(s) URL (got {url!r})"]
    names = [name]
    if isinstance(sha, str) and SHA_RE.match(sha):
        names.append(content_name(name, sha))
    if not any(url.endswith("/" + n) for n in names):
        return [p + " must end with " + " or ".join("/" + n for n in names)]
    return []


def readable_errors(r):
    """What the apps need to list a region and download its files
    (PackManifest.kt), a much smaller part of the contract than check_region,
    and one that does not change when the contract is tightened: an id, a box
    and centre, a version, and files of known kinds with the region's own file
    names, sizes and sha256 (urls, when present, absolute; gzip and xz copies
    named after their file). merge keeps a published region that passes this, even
    if it fails a check added since, rather than drop it from the manifest."""
    if not isinstance(r, dict):
        return ["region is not an object"]
    rid = r.get("id")
    p = f"region {rid!r}: "
    if not isinstance(rid, str) or not ID_RE.match(rid):
        return [p + "id must be lowercase letters, digits and dashes"]
    errors = []
    bbox, c = r.get("bbox"), r.get("center")
    if not (isinstance(bbox, list) and len(bbox) == 4 and all(map(is_num, bbox))
            and -180 <= bbox[0] < bbox[2] <= 180 and -90 <= bbox[1] < bbox[3] <= 90):
        errors.append(p + "bbox must be [w,s,e,n]")
    if not (isinstance(c, list) and len(c) == 2 and all(map(is_num, c))):
        errors.append(p + "center must be [lon,lat]")
    if not isinstance(r.get("version"), str):
        errors.append(p + "version missing")
    files = r.get("files")
    if not isinstance(files, dict) or "map" not in files:
        return errors + [p + "files missing"]
    for kind, f in files.items():
        if kind not in ALL_FILES:
            continue  # apps ignore kinds they do not know
        name = ALL_FILES[kind].format(id=rid)
        copies = [(f, name)]
        if isinstance(f, dict) and "gzip" in f:
            copies.append((f["gzip"], name + GZIP_SUFFIX))
        if isinstance(f, dict) and "xz" in f:
            copies.append((f["xz"], name + XZ_SUFFIX))
        for d, want in copies:
            if not (isinstance(d, dict) and d.get("name") == want and isinstance(d.get("bytes"), int)
                    and not isinstance(d["bytes"], bool) and d["bytes"] > 0
                    and isinstance(d.get("sha256"), str) and SHA_RE.match(d["sha256"])
                    and ("url" not in d or (isinstance(d["url"], str) and URL_RE.match(d["url"])))):
                errors.append(p + f"files.{kind}: {want} needs bytes, a sha256 and (if any) an absolute url")
    return errors


def cmd_assets(a):
    """Plan the release uploads of freshly built regions (see the module doc)."""
    if a.content_names and not (a.download_base and a.entries_out_dir):
        sys.exit("--content-names needs --download-base and --entries-out-dir")
    published = {}
    published_read = False
    if a.published:
        try:
            published = {r["id"]: r for r in load_json(a.published)["regions"] if isinstance(r, dict) and "id" in r}
            published_read = True
        except (OSError, ValueError, KeyError, TypeError) as e:
            print(f"warning: --published {a.published}: {e}; no region skipped as older", file=sys.stderr)
    download_base = a.download_base if a.download_base.endswith("/") else a.download_base + "/"
    lines, kept, errors = [], [], []
    for path in a.entries:
        entry = load_json(path)
        problems = check_region(entry)
        files = []
        old = published.get(entry.get("id")) if not problems else None
        if old is not None and build_key(old) > build_key(entry):
            print(f"{entry['id']}: skipped ({describe_build(entry)}): the published entry is newer "
                  f"({describe_build(old)})", file=sys.stderr)
            continue
        carried = carried_kinds(entry) if not problems else set()
        if carried:
            if a.published and not published_read:
                problems.append(f"{', '.join(sorted(carried))} is kept as published, but {a.published} could not "
                                "be read to check it")
            else:
                problems += carried_problems(entry, carried, published if a.published else None, a.published)
        if not problems:
            for kind, f in entry["files"].items():
                if kind in carried:
                    print(f"{entry['id']}: {kind} kept as published ({f['name']}, sha256 {f['sha256'][:12]}…): "
                          "not uploaded", file=sys.stderr)
                    continue
                for d in file_and_copies(f):
                    local = os.path.join(a.files_dir, d["name"])
                    if not os.path.isfile(local):
                        problems.append(f"missing {local}")
                        continue
                    size = os.path.getsize(local)
                    if size > a.max_bytes:
                        problems.append(f"{d['name']} is {size / 2 ** 30:.2f} GiB, over GitHub's 2 GiB asset "
                                        "limit (split the region in world_catalog.py: SPLIT where Geofabrik has "
                                        "sub-regions, else OSMFR_SUBSPLITS or BORDER_SPLITS; or GROUPINGS when it "
                                        "only duplicates other regions)")
                    release = a.default_release
                    folder = download_base + release + "/"
                    if "url" in d:
                        m = RELEASE_URL_RE.match(d["url"])
                        if not m:
                            problems.append(f"{d['name']}: url is not a GitHub release download URL: {d['url']}")
                            continue
                        release = m.group(1)
                        folder = d["url"][:d["url"].rindex("/") + 1]
                    asset = d["name"]
                    if a.content_names:
                        asset = content_name(d["name"], d["sha256"])
                        d["url"] = folder + asset
                    files.append((release, local, asset, d["sha256"]))
        if not problems and a.verify:
            problems += verify_files(entry, a.files_dir, skip=carried)
        if not problems and a.content_names:
            problems += check_region(entry)
        if problems:
            errors.append(f"{entry.get('id', path)}: left out, keeps its published files:\n  " + "\n  ".join(problems))
            continue
        if a.entries_out_dir:
            os.makedirs(a.entries_out_dir, exist_ok=True)
            out = os.path.join(a.entries_out_dir, os.path.basename(path))
            entry.pop("carried_over", None)
            write_json(out, entry)
            path = out
        kept.append(path)
        lines += ["\t".join(row) for row in files]
    with open(a.out_tsv, "w", encoding="utf-8") as f:
        f.write("".join(line + "\n" for line in lines))
    with open(a.out_entries, "w", encoding="utf-8") as f:
        f.write("".join(p + "\n" for p in kept))
    for e in errors:
        print("error: " + e, file=sys.stderr)
    print(f"{len(kept)} regions, {len(lines)} assets in {len({ln.split(chr(9))[0] for ln in lines})} releases",
          file=sys.stderr)
    if errors:
        sys.exit(1)


def carried_kinds(entry):
    """The kinds a built entry keeps as published ("carried_over"; check_region has checked it)."""
    return set(entry.get("carried_over") or ())


def carried_problems(entry, kinds, published, published_path):
    """Why a built entry's carried-over files cannot go out as they are: with the published manifest
    (`published`: {id: region}), each must be the published region's entry for its kind exactly, the
    same file (sha256, bytes) at the same url with the same copies. Without one there is nothing to
    compare with here; the manifest step checks that the asset is in its release."""
    if published is None:
        return []
    old = published.get(entry["id"])
    problems = []
    for kind in sorted(kinds):
        mine = entry["files"][kind]
        theirs = ((old or {}).get("files") or {}).get(kind)
        if theirs is None:
            problems.append(f"{kind} is kept as published, but {published_path} has no {kind} file for "
                            f"{entry['id']} any more")
        elif theirs != mine:
            problems.append(f"{kind} is kept as published, but it is not the published one: built with "
                            f"sha256 {mine.get('sha256')} ({mine.get('url', mine.get('name'))}), {published_path} "
                            f"has {theirs.get('sha256')} ({theirs.get('url', theirs.get('name'))})")
    return problems


def verify_files(entry, files_dir, skip=()):
    """Every file and gzip or xz copy of a region entry, checked against the entry
    (size, sha256, format), as "validate --files-dir" checks a manifest. Kinds in
    `skip` (kept as published, not in files_dir) are not checked."""
    errors = []
    for kind, f in entry["files"].items():
        if kind in skip:
            continue
        path = os.path.join(files_dir, f["name"])
        errors += [f"{f['name']}: {e}" for e in check_file(kind, f, path, entry["id"])]
        if f.get("gzip"):
            gz = f["gzip"]
            errors += [f"{gz['name']}: {e}" for e in check_gzip(f, os.path.join(files_dir, gz["name"]))]
        if f.get("xz"):
            xz = f["xz"]
            errors += [f"{xz['name']}: {e}" for e in check_xz(f, os.path.join(files_dir, xz["name"]))]
        if f.get("delta"):
            dl = f["delta"]
            errors += [f"{dl['name']}: {e}" for e in check_delta_variant(f, os.path.join(files_dir, dl["name"]))]
    return errors


def check_file(kind, f, path, rid):
    errors = []
    size = os.path.getsize(path)
    if size != f["bytes"]:
        errors.append(f"size {size} != manifest {f['bytes']}")
    if sha256(path) != f["sha256"]:
        errors.append("sha256 differs from manifest")
    try:
        errors += check_content(kind, path, rid)
    except (OSError, ValueError, tarfile.TarError) as e:
        errors.append(f"unreadable {kind} file: {e}")
    return errors


def check_gzip(f, path):
    """The gzip copy matches its own entry and decompresses to exactly the file
    the manifest describes (the uncompressed size and sha256 the apps verify)."""
    g = f["gzip"]
    errors = []
    size = os.path.getsize(path)
    if size != g["bytes"]:
        errors.append(f"size {size} != manifest {g['bytes']}")
    if sha256(path) != g["sha256"]:
        errors.append("sha256 differs from manifest")
    h = hashlib.sha256()
    n = 0
    try:
        with gzip.open(path, "rb") as fh:
            for chunk in iter(lambda: fh.read(1 << 20), b""):
                h.update(chunk)
                n += len(chunk)
                if n > f["bytes"]:
                    break
    except (OSError, EOFError, zlib.error) as e:
        return errors + [f"not a readable gzip file: {e}"]
    if n != f["bytes"] or h.hexdigest() != f["sha256"]:
        errors.append(f"does not decompress to {f['name']} ({f['bytes']} B, sha256 {f['sha256'][:12]}…)")
    return errors


def check_xz(f, path):
    """The xz copy matches its own entry, is an .xz stream an app can decode within XZ_MEMLIMIT
    bytes, and decompresses to exactly the file the manifest describes."""
    x = f["xz"]
    errors = []
    size = os.path.getsize(path)
    if size != x["bytes"]:
        errors.append(f"size {size} != manifest {x['bytes']}")
    if sha256(path) != x["sha256"]:
        errors.append("sha256 differs from manifest")
    h = hashlib.sha256()
    n = 0
    dec = lzma.LZMADecompressor(format=lzma.FORMAT_XZ, memlimit=XZ_MEMLIMIT)
    try:
        with open(path, "rb") as fh:
            while not dec.eof and n <= f["bytes"]:
                chunk = fh.read(1 << 20) if dec.needs_input else b""
                if dec.needs_input and not chunk:
                    break
                out = dec.decompress(chunk, max_length=1 << 20)
                h.update(out)
                n += len(out)
            trailing = dec.unused_data + fh.read() if dec.eof else b""
    except lzma.LZMAError as e:
        return errors + [f"not a readable xz file (or one that needs over {XZ_MEMLIMIT >> 20} MiB to decode): {e}"]
    if not dec.eof and n <= f["bytes"]:
        errors.append("not a complete xz file")
    elif n != f["bytes"] or h.hexdigest() != f["sha256"] or trailing:
        errors.append(f"does not decompress to {f['name']} ({f['bytes']} B, sha256 {f['sha256'][:12]}…)")
    return errors


def check_search_index(path, expected):
    """The header of a binary search index (packages/search-core/FORMAT.md): magic, format version
    ([expected]), and the length it records (a cut-short file fails here)."""
    with open(path, "rb") as fh:
        head = fh.read(64)
    if len(head) < 64 or head[:8] != SEARCH_INDEX_MAGIC:
        return ["not a binary search index"]
    version = int.from_bytes(head[8:12], "little")
    if version != expected:
        return [f"binary search index version {version} (its kind is version {expected})"]
    length = int.from_bytes(head[16:24], "little")
    size = os.path.getsize(path)
    if length != size:
        return [f"binary search index records {length} bytes but has {size}"]
    return []


def search_row_ok(row, v):
    """[name, kind, lon, lat, rank], then (v2+) a Latin form string, then (v3) a details object."""
    if not (isinstance(row, list) and len(row) >= 5 and isinstance(row[0], str) and isinstance(row[1], str)
            and is_num(row[2]) and is_num(row[3]) and is_num(row[4])):
        return False
    rest = row[5:]
    if rest and v == 3 and isinstance(rest[-1], dict):
        rest = rest[:-1]
    if rest and v >= 2 and isinstance(rest[0], str):
        rest = rest[1:]
    return not rest


def check_content(kind, path, rid):
    """Format checks: what the apps rely on when they open each file."""
    errors = []
    if kind in ("map", "terrain", "contours", "satellite"):
        with open(path, "rb") as fh:
            head = fh.read(8)
        if head[:7] != b"PMTiles" or head[7:8] != b"\x03":
            errors.append("not a PMTiles v3 archive")
    elif kind in SEARCH_INDEX_VERSIONS:
        errors += check_search_index(path, SEARCH_INDEX_VERSIONS[kind])
    elif kind == "search":
        # v1 rows: [name, kind, lon, lat, rank]; v2 adds an optional Latin form (a string);
        # v3 (build_search_index.py) adds an optional details object as the last element,
        # plus top-level "tags" and "loc". The app reads all three.
        d = load_json(path)
        if (not isinstance(d, dict) or d.get("v") not in (1, 2, 3) or d.get("region") != rid
                or not isinstance(d.get("attribution"), str) or not isinstance(d.get("items"), list)):
            errors.append(f'search index must be {{"v":1|2|3,"region":"{rid}","attribution":"…","items":[…]}}')
        elif d["v"] == 3 and (not isinstance(d.get("tags", {}), dict) or not isinstance(d.get("loc", []), list)):
            errors.append('search index v3 "tags" must be an object and "loc" a list')
        else:
            bad = [i for i in d["items"] if not search_row_ok(i, d["v"])]
            if bad:
                errors.append(f"{len(bad)} malformed search items, e.g. {bad[0]!r}")
    elif kind == "features":
        d = load_json(path)
        if not isinstance(d, dict) or d.get("v") != 1 or not isinstance(d.get("items"), list):
            errors.append('features index must be {"v":1,"items":[…]} (optionally with "kinds")')
        else:
            bad = [i for i in d["items"] if not (
                isinstance(i, list) and len(i) == 5 and i[0] in FEATURE_KINDS
                and is_num(i[1]) and is_num(i[2]) and isinstance(i[3], str) and isinstance(i[4], str))]
            if bad:
                errors.append(f"{len(bad)} malformed feature items, e.g. {bad[0]!r}")
    elif kind == "routing":
        # Valhalla reads the extract in place (memory-mapped), so it must be an
        # uncompressed tar that starts with its index, followed by graph tiles.
        with tarfile.open(path, "r:") as t:
            names = t.getnames()
        if not names or names[0] != "index.bin":
            errors.append(f"not a Valhalla tile extract (first member {names[:1]}, expected index.bin)")
        elif not any(n.endswith(".gph") for n in names):
            errors.append("Valhalla tile extract has no graph tiles")
    elif kind == "transit":
        errors += check_transit(path, rid)
    return errors


ORTP_HEADER = struct.Struct("<4sHHI")  # magic, major, minor, section count
ORTP_ENTRY = struct.Struct("<4sIIIIB3x")  # tag, offset, stored length, raw length, crc32, codec


def check_transit(path, rid):
    """An Orbit transit pack (ORTP v1, packages/transit-core/README.md) for this
    region: sound section directory, the sections the router needs, and a META
    section that names the region."""
    with open(path, "rb") as fh:
        data = fh.read()
    if len(data) < ORTP_HEADER.size:
        return ["not an Orbit transit pack (too small)"]
    magic, major, _minor, count = ORTP_HEADER.unpack_from(data)
    if magic != b"ORTP" or major != 1:
        return [f"not an Orbit transit pack v1 (magic {magic!r}, version {major})"]
    if ORTP_HEADER.size + count * ORTP_ENTRY.size > len(data):
        return ["transit pack directory is truncated"]
    sections = {}
    for i in range(count):
        tag, off, stored, raw_len, crc, codec = ORTP_ENTRY.unpack_from(data, ORTP_HEADER.size + i * ORTP_ENTRY.size)
        if off + stored > len(data) or codec not in (0, 1):
            return [f"transit pack section {tag!r} is out of bounds or has an unknown codec"]
        sections[tag] = (off, stored, raw_len, crc, codec)
    missing = [t.decode() for t in (b"META", b"STRS", b"CAL ", b"STOP", b"ROUT", b"PATT", b"XFER") if t not in sections]
    if missing:
        return [f"transit pack lacks sections {missing}"]
    def section(tag):
        off, stored, raw_len, crc, codec = sections[tag]
        raw = data[off:off + stored]
        if codec == 1:
            raw = zlib.decompress(raw)
        if len(raw) != raw_len or zlib.crc32(raw) != crc:
            raise ValueError(f"transit pack {tag.decode().strip()} section is corrupt")
        return raw

    try:
        meta = dict(_meta_pairs(section(b"META")))
    except ValueError as e:
        return [str(e)]
    errors = []
    if meta.get("format") != "orbit-transit":
        errors.append(f"transit pack format is {meta.get('format')!r}, expected 'orbit-transit'")
    if meta.get("region") != rid:
        errors.append(f"transit pack is for region {meta.get('region')!r}, not {rid!r}")
    # Every feed is redistributed under its licence: a feed without one may not be published.
    try:
        n_feeds = int(meta.get("feeds", "0"))
    except ValueError:
        n_feeds = -1
        errors.append(f"transit pack META feeds is {meta.get('feeds')!r}, not a count")
    unlicensed = [meta.get(f"feed.{i}.id") or str(i) for i in range(max(n_feeds, 0)) if not meta.get(f"feed.{i}.license", "").strip()]
    if unlicensed:
        errors.append(f"transit pack has feeds without a licence: {', '.join(unlicensed)}")
    # The app reads every time in META "timezone": an agency whose times are in another
    # zone (one the builder did not convert) would run hours off.
    if b"AGCY" in sections:
        try:
            zones = _agency_zones(section(b"STRS"), section(b"AGCY"))
        except (ValueError, IndexError) as e:
            return errors + [f"transit pack AGCY section is unreadable: {e}"]
        tz = meta.get("timezone", "")
        other = sorted({z for z in zones if z != tz})
        if other:
            errors.append(f"transit pack has agencies whose times are in {', '.join(map(repr, other))}, "
                          f"not in its timezone {tz!r} (not converted)")
    return errors


def _varint(raw, pos):
    """(value, next position) of the unsigned LEB128 varint at raw[pos]."""
    value = shift = 0
    while True:
        b = raw[pos]
        pos += 1
        value |= (b & 0x7F) << shift
        if b < 0x80:
            return value, pos
        shift += 7


def _agency_zones(strs, agcy):
    """The time zone of every agency of a transit pack: AGCY is a count, then per agency
    four string indices (name, url, timezone, id) into STRS (a count, then strings, as
    META's are stored)."""
    if not agcy:
        return []
    strings, pos = [], 0
    if strs:
        count, pos = _varint(strs, 0)
        for _ in range(count):
            n, pos = _varint(strs, pos)
            strings.append(strs[pos:pos + n].decode("utf-8"))
            pos += n
    count, pos = _varint(agcy, 0)
    out = []
    for _ in range(count):
        idx = []
        for _field in range(4):
            v, pos = _varint(agcy, pos)
            idx.append(v)
        if idx[2] >= len(strings):
            raise ValueError("string index out of range")
        out.append(strings[idx[2]])
    return out


def _meta_pairs(raw):
    """META payload: varint count, then (key, value) strings (varint length + UTF-8)."""
    pos = 0

    def varint():
        nonlocal pos
        value = shift = 0
        while True:
            b = raw[pos]
            pos += 1
            value |= (b & 0x7F) << shift
            if b < 0x80:
                return value
            shift += 7

    def string():
        nonlocal pos
        n = varint()
        text = raw[pos:pos + n].decode("utf-8")
        pos += n
        return text

    try:
        for _ in range(varint()):
            yield string(), string()
    except IndexError:
        raise ValueError("transit pack META section is truncated") from None


def load_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def write_manifest(path, m):
    """One region per line: a world manifest (hundreds of regions) stays
    small to download and still diffs and greps well."""
    tmp = path + ".part"
    head = {k: v for k, v in m.items() if k != "regions"}
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(json.dumps(head, ensure_ascii=False, separators=(",", ":"))[:-1] + ',"regions":[\n')
        f.write(",\n".join(json.dumps(r, ensure_ascii=False, separators=(",", ":")) for r in m["regions"]))
        f.write("\n]}\n")
    os.replace(tmp, path)


def write_json(path, obj):
    tmp = path + ".part"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)
        f.write("\n")
    os.replace(tmp, path)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    e = sub.add_parser("entry")
    e.add_argument("--id", required=True)
    e.add_argument("--name", required=True)
    e.add_argument("--bbox", required=True, help="w,s,e,n")
    e.add_argument("--version", required=True, help="YYYYMMDD")
    e.add_argument("--country", default="", help="ISO 3166-1 alpha-2 code, e.g. NL (empty: none)")
    e.add_argument("--transit", action="store_true", help="include <id>-transit.bin")
    e.add_argument("--search-index", action="store_true", help="include <id>-search-v2.bin (binary search index)")
    e.add_argument("--terrain", action="store_true", help="include <id>-terrain.pmtiles and <id>-contours.pmtiles")
    e.add_argument("--satellite", action="store_true", help="include <id>-satellite.pmtiles (offline satellite imagery)")
    e.add_argument("--gzip", action="append", default=[], choices=sorted(ALL_FILES), metavar="KIND",
                   help="also describe <file>.gz, the gzip copy of this kind's file (repeatable)")
    e.add_argument("--xz", action="append", default=[], choices=XZ_KINDS, metavar="KIND",
                   help="also describe <file>.xz, the xz copy of this kind's file (repeatable)")
    e.add_argument("--base-url", default="", help="absolute URL the files are published under (adds \"url\")")
    e.add_argument("--continent", default="", help="world-catalog continent slug, e.g. europe")
    e.add_argument("--parent", default="", help="world-catalog group id, e.g. germany-bayern")
    e.add_argument("--path", default="", help='display names of the group levels, "|"-separated')
    e.add_argument("--countries", default="", help="ISO codes of a region spanning several countries")
    e.add_argument("--source-url", action="append", default=[], metavar="URL",
                   help="an OSM extract the pack was built from (repeatable; adds \"source\")")
    e.add_argument("--source-clip", choices=SOURCE_CLIPS, help="how the region was cut out of it")
    e.add_argument("--source-fallback", action="store_true", help="the region's own extract was not available")
    e.add_argument("--built-at", default="", help="when the files were built, YYYY-MM-DDTHH:MM:SSZ (default: now)")
    e.add_argument("--keep-published", action="append", default=[], choices=CARRY_KINDS, metavar="KIND",
                   help="copy the region's KIND entry from --published as it is (repeatable; transit)")
    e.add_argument("--published", default="", help="the published packs.json (for --keep-published)")
    e.add_argument("--delta-base", default="",
                   help="the PREVIOUS published map .pmtiles on disk; adds a map \"delta\" (pmtiles_delta.py)")
    e.add_argument("--packs-dir", required=True)
    e.add_argument("--out", required=True)
    m = sub.add_parser("merge")
    m.add_argument("--out", required=True)
    m.add_argument("--base")
    m.add_argument("--drop", action="append", default=[], metavar="ID", help="remove this region (repeatable)")
    m.add_argument("--catalog", help="world catalog.json: mark regions it has split \"superseded_by\" their parts")
    m.add_argument("--applied-out", help="write the ids of the entries that went in (not skipped as older)")
    m.add_argument("--origin", default="",
                   help="absolute base URL every file url is published under (adds top-level \"origin\")")
    m.add_argument("--mirror", action="append", default=[], metavar="NAME=BASE_URL",
                   help="a self-hostable mirror of --origin (repeatable; adds top-level \"mirrors\")")
    m.add_argument("entries", nargs="*")
    v = sub.add_parser("validate")
    v.add_argument("manifest")
    v.add_argument("--files-dir")
    v.add_argument("--lenient", action="store_true",
                   help="regions that fail the contract but that the apps can read are warnings")
    i = sub.add_parser("index")
    i.add_argument("--manifest", required=True, help="a packs.json to build the compact index from")
    i.add_argument("--out", required=True, help="where to write region-index.json")
    mi = sub.add_parser("mirrors")
    mi.add_argument("--manifest", required=True, help="a packs.json with a top-level \"origin\"")
    mi.add_argument("--base-url", default="",
                    help="print each file's URL on this mirror base instead of its origin-relative path")
    s = sub.add_parser("assets")
    s.add_argument("--files-dir", required=True)
    s.add_argument("--default-release", required=True, help="release for files without a url, e.g. packs-latest")
    s.add_argument("--out-tsv", required=True)
    s.add_argument("--out-entries", required=True)
    s.add_argument("--max-bytes", type=int, default=MAX_ASSET_BYTES, help=argparse.SUPPRESS)
    s.add_argument("--verify", action="store_true",
                   help="also check each file's size, sha256 and format against its entry")
    s.add_argument("--content-names", action="store_true",
                   help="upload each file under its content_name and point its entry's url at it")
    s.add_argument("--download-base", default="",
                   help="release download base, e.g. https://github.com/o/r/releases/download/ (url of files without one)")
    s.add_argument("--entries-out-dir", help="write the (rewritten) entries here; --out-entries lists them")
    s.add_argument("--published", help="the published packs.json: skip regions it has a newer build of")
    s.add_argument("entries", nargs="*")
    a = ap.parse_args()
    {"entry": cmd_entry, "merge": cmd_merge, "validate": cmd_validate, "assets": cmd_assets,
     "index": cmd_index, "mirrors": cmd_mirrors}[a.cmd](a)


if __name__ == "__main__":
    main()
