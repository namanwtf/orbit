#!/usr/bin/env bash
# Builds one region's offline pack: the release-ready files the Android and iOS
# apps download, plus an entry in packs.json (see packs_manifest.py for the
# contract).
#
#   ./infra/scripts/package-region.sh amsterdam [tokyo …]
#
# Output in $PACKS_DIR (default infra/data/packs/):
#   <id>.pmtiles           vector tiles (PMTiles v3, OpenMapTiles schema)
#   <id>-search.json       place-search index
#   <id>-search-v2.bin     the same index in binary form, which the app downloads
#                          instead of the JSON and opens in place
#                          (packages/search-core/FORMAT.md; SEARCH_BINARY=0: none)
#   <id>-features.json     road features (cameras, tolls, services, exits, parking…)
#   <id>-valhalla.tar      Valhalla tile extract for THIS region only
#   <id>-terrain.pmtiles   optional (TERRAIN=1): elevation tiles for the hillshade, and
#   <id>-contours.pmtiles  contour lines, from the Copernicus DEM (build-terrain.sh)
#   <id>-satellite.pmtiles optional (SATELLITE=1): true-colour imagery tiles from open
#                          Copernicus Sentinel-2 L2A scenes (build-satellite.sh)
#   <id>-transit.bin       public transport timetables (only where open GTFS
#                          feeds have service in the region; see below)
#   <id>.region.json       this region's manifest entry (CI merges these)
#   packs.json             manifest of every region packaged here
#   <file>.gz              gzip copies for download of the kinds in PACK_GZIP
#   <file>.xz              xz copies for download of the kinds in PACK_XZ
#                          (default search-index-v2, features, routing; see config.sh)
#
# BUILD controls the region pipeline before packaging:
#   auto (default) run a step only when its output is missing or older than its
#                  inputs (source extract → clip → admins/tiles/indexes; the
#                  region profile for admins and tiles) — right after
#                  build-all.sh only the per-region routing tiles are built
#   1              run every step (download, clip, admins, tiles, indexes)
#   0              package existing outputs only (routing tiles are still built
#                  when the region has none yet)
# The per-region Valhalla tiles are built under $PACKS_WORK_DIR/<id>/, so the
# multi-region dev tileset in infra/data/valhalla/ is never touched. They are
# built with PACK_VALHALLA_CONFIG_ARGS, and the map without the layers in
# MAP_EXCLUDE_LAYERS; with BUILD=auto a change of either setting rebuilds them.
#
# Transit: infra/packs/transit builds <id>-transit.bin from the region's feeds
# in infra/packs/transit/regions.json, clipped to BBOX and to TRANSIT_DAYS of
# service from TRANSIT_START (see config.sh). A region whose feeds have no
# service in its box (or that has no feeds) gets no transit file; that is not
# an error. TRANSIT=0 leaves transit out; TRANSIT_GTFS="a.zip dir/ ..." builds
# from local GTFS instead of the region's feeds (offline tests). With
# BUILD=auto the file is rebuilt when older than 12 hours (timetables change
# upstream, and the window moves); BUILD=0 keeps an existing one. Only feeds
# with an open licence go in, and every time is converted to the region's
# TIMEZONE (its profile). A feed outage fails the pack when the region is
# published with transit (TRANSIT_STRICT=auto and PUBLISHED_MANIFEST, as in
# CI), so the published files stay; elsewhere it only warns.
# PACK_KEEP_TRANSIT="<id> …" (config.sh): those regions build no transit and
# download no feed; their manifest entry keeps the published transit file as
# it is (its entry copied from PUBLISHED_MANIFEST, which must list one), and
# the publish job neither uploads nor removes that file. The other files are
# built and checked as usual.
#
# Data checks: before the manifest entry is merged, region_checks.py checks
# the files: floors on search entries, map and routing tiles; coverage of the
# region (an area with places but no OSM data or routing tiles); and, with
# PUBLISHED_MANIFEST, no file more than CHECK_MAX_SHRINK smaller than the
# published one unless PACK_ALLOW_SHRINK allows it (config.sh). A pack that
# fails is not merged and the script fails.
#
# REGION is a hand-written profile (infra/regions/<id>.env) or a world-catalog
# region ($CATALOG_DIR/regions/<id>.env, written by world_catalog.py build).
# With PACK_URL_BASE set, the manifest entry lists each file's absolute URL in
# the region's release (PACK_RELEASE; see config.sh).
#
# The manifest entry's "source" records the OSM extract(s) the pack was built
# from (the Geofabrik extract, or the openstreetmap.fr fallback and how the
# region was cut out of it; see download-osm.sh and clip-region.sh). Ids, file
# names and URLs do not depend on it.
#
# PACK_VERSION (YYYYMMDD) is the version apps compare. Default: the date of the
# OpenStreetMap data (the extract's replication timestamp, kept in the clip
# header), or today (UTC) when the extract carries none.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"

if [[ $# -gt 1 ]]; then
  for r in "$@"; do "$here/package-region.sh" "$r"; done
  exit 0
fi
REGION="${1:-${REGION:-}}"
if [[ -z "$REGION" ]]; then
  profiles=("$here"/../regions/*.env)
  profiles=("${profiles[@]##*/}")
  echo "usage: $0 REGION [REGION…]   (profiles: ${profiles[*]%.env}, or a world-catalog id)" >&2
  exit 2
fi
export REGION
source "$here/config.sh"
[[ -n "$REGION_PROFILE" ]] ||
  die "no region profile infra/regions/$REGION.env (or $CATALOG_DIR/regions/$REGION.env from world_catalog.py build)"

BUILD="${BUILD:-auto}"
case "$BUILD" in auto | 0 | 1) ;; *) die "BUILD must be auto, 1 or 0 (got $BUILD)" ;; esac
SEARCH_OUT="$DATA_DIR/search/$REGION.json"
FEATURES_OUT="$DATA_DIR/search/$REGION-features.json"
ROUTING_OUT="$PACKS_DIR/$REGION-valhalla.tar"

# stale OUT [INPUT…] — true when OUT must be (re)built: it is missing, BUILD=1,
# or (BUILD=auto) an input is newer than it.
stale() {
  local out="$1" in
  shift
  [[ "$BUILD" == 1 || ! -s "$out" ]] && return 0
  [[ "$BUILD" == 0 ]] && return 1
  for in in "$@"; do
    [[ -e "$in" && "$in" -nt "$out" ]] && return 0
  done
  return 1
}
# step OUT [INPUT…] — like stale, but never with BUILD=0.
step() { [[ "$BUILD" != 0 ]] && stale "$@"; }
# changed STAMP TEXT — true (except with BUILD=0) when STAMP does not hold TEXT:
# the settings an output is built with changed, or it predates the stamp.
changed() { [[ "$BUILD" != 0 ]] && { [[ ! -f "$1" ]] || [[ "$(cat "$1")" != "$2" ]]; }; }

# put SRC DEST — replace DEST atomically (a new inode, so a hard link to the old
# file elsewhere, e.g. a local test server's directory, keeps its content).
put() {
  cp -f "$1" "$2.part"
  mv -f "$2.part" "$2"
}
# link_or_copy SRC DEST — hard link when possible (same disk, saves space).
link_or_copy() { ln -f "$1" "$2" 2>/dev/null || cp -f "$1" "$2"; }

log "packaging $REGION ($REGION_NAME), BUILD=$BUILD"
if [[ "$BUILD" == 1 ]] || [[ "$BUILD" == auto && ! -s "$REGION_PBF" ]]; then
  "$here/download-osm.sh"
fi
if step "$REGION_PBF" "$SOURCE_PBF"; then "$here/clip-region.sh"; fi
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run with BUILD=1 or build-all.sh"
profile="$REGION_PROFILE"
# Admins depend on the profile (country), and on the clip unless the profile
# names a wider admin source.
admin_in=("$profile")
if [[ -z "$ADMIN_SOURCE_URL" ]]; then admin_in+=("$REGION_PBF"); fi
if step "$ADMIN_PBF" "${admin_in[@]}"; then "$here/prepare-admins.sh"; fi
if step "$PMTILES_OUT" "$REGION_PBF" "$profile" || changed "$PMTILES_OUT.options" "$(map_options)"; then
  "$here/build-pmtiles.sh"
fi
if step "$SEARCH_OUT" "$REGION_PBF" || step "$FEATURES_OUT" "$REGION_PBF" ||
  changed "$SEARCH_OUT.options" "$(search_options)"; then
  "$here/build-search-index.sh"
fi
for f in "$PMTILES_OUT" "$SEARCH_OUT" "$FEATURES_OUT" "$ADMIN_PBF"; do
  [[ -s "$f" ]] || die "missing $f — run with BUILD=1"
done

if [[ -z "${PACK_VERSION:-}" ]]; then
  ts="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "/data/osm/$REGION.osm.pbf" 2>/dev/null || true)"
  if [[ "$ts" =~ ^([0-9]{4})-([0-9]{2})-([0-9]{2})T ]]; then
    PACK_VERSION="${BASH_REMATCH[1]}${BASH_REMATCH[2]}${BASH_REMATCH[3]}"
    log "OSM data timestamp $ts → version $PACK_VERSION"
  else
    PACK_VERSION="$(date -u +%Y%m%d)"
    log "the clip has no data timestamp; version $PACK_VERSION (today)"
  fi
fi
[[ "$PACK_VERSION" =~ ^[0-9]{8}$ ]] || die "PACK_VERSION must be YYYYMMDD (got $PACK_VERSION)"

mkdir -p "$PACKS_DIR"
routing_stamp="$PACKS_WORK_DIR/$REGION/routing.options"
routing_options="valhalla_build_config $PACK_VALHALLA_CONFIG_ARGS"
# A changed tag transform (two-wheeler access, config.sh) rebuilds the tiles too.
if [[ -n "${VALHALLA_GRAPH_LUA:-}" ]]; then
  routing_options+=" graph_lua=$(cksum <"$VALHALLA_GRAPH_LUA" | cut -d" " -f1)"
fi
if stale "$ROUTING_OUT" "$REGION_PBF" "$ADMIN_PBF" || changed "$routing_stamp" "$routing_options"; then
  vdir="$PACKS_WORK_DIR/$REGION/valhalla"
  mkdir -p "$vdir" "$SOURCES_DIR"
  # Time zones are the same for every region and need a download from GitHub:
  # reuse a copy from an earlier pack or the dev tileset (CI caches sources/).
  for tz in "$SOURCES_DIR/timezones.sqlite" "$DATA_DIR/valhalla/timezones.sqlite"; do
    if [[ -s "$tz" && ! -s "$vdir/timezones.sqlite" ]]; then link_or_copy "$tz" "$vdir/timezones.sqlite"; fi
  done
  VALHALLA_REGIONS="$REGION" VALHALLA_DIR="$vdir" VALHALLA_CONFIG_ARGS="$PACK_VALHALLA_CONFIG_ARGS" \
    "$here/build-valhalla.sh"
  [[ -s "$vdir/valhalla_tiles.tar" ]] || die "valhalla produced no tile extract in $vdir"
  if [[ -s "$vdir/timezones.sqlite" && ! -s "$SOURCES_DIR/timezones.sqlite" ]]; then
    link_or_copy "$vdir/timezones.sqlite" "$SOURCES_DIR/timezones.sqlite"
  fi
  mv -f "$vdir/valhalla_tiles.tar" "$ROUTING_OUT"
  # The loose tiles duplicate the extract; keep only config + databases.
  rm -rf "$vdir/valhalla_tiles"
  printf '%s\n' "$routing_options" > "$routing_stamp"
else
  log "have $(basename "$ROUTING_OUT") (newer than the region clip and admins, same build settings)"
fi

# --- transit timetables ------------------------------------------------------
TRANSIT_OUT="$PACKS_DIR/$REGION-transit.bin"
transit_dir="$INFRA_DIR/packs/transit"
transit_regions="$transit_dir/regions.json"
has_transit=0

warn() {
  log "warning: $*"
  if [[ -n "${GITHUB_ACTIONS:-}" ]]; then echo "::warning title=$REGION transit::$*"; fi
}
# transit_stale — true when the transit file must be (re)built.
transit_stale() {
  [[ -n "$TRANSIT_GTFS" || "$BUILD" == 1 || ! -s "$TRANSIT_OUT" ]] && return 0
  [[ "$BUILD" == 0 ]] && return 1
  [[ -n "$(find "$TRANSIT_OUT" -mmin +720 2>/dev/null)" || "$profile" -nt "$TRANSIT_OUT" || "$transit_regions" -nt "$TRANSIT_OUT" ]]
}
region_has_feeds() {
  python3 -I -c 'import json, sys; sys.exit(0 if sys.argv[2] in json.load(open(sys.argv[1], encoding="utf-8")) else 1)' \
    "$transit_regions" "$REGION"
}
abspath() { (cd "$(dirname "$1")" && printf '%s/%s\n' "$(pwd)" "$(basename "$1")"); }

[[ "$TRANSIT_DAYS" =~ ^[0-9]+$ && "$TRANSIT_DAYS" -ge 1 ]] || die "TRANSIT_DAYS must be a number of days (got $TRANSIT_DAYS)"
checks="$here/region_checks.py"
# PACK_ALLOW_SHRINK (config.sh): this region may be published smaller than it is now.
allow_shrink=0
case " $PACK_ALLOW_SHRINK " in
  " 1 " | *" all "* | *" $REGION "*) allow_shrink=1 ;;
esac
# Whether the region is published with transit (then a feed outage must not replace it).
published_transit=0
if [[ -n "$PUBLISHED_MANIFEST" ]] &&
  python3 -I "$checks" published --manifest "$PUBLISHED_MANIFEST" --id "$REGION" --kind transit; then
  published_transit=1
fi
case "$TRANSIT_STRICT" in
  1) transit_strict=1 ;;
  0) transit_strict=0 ;;
  auto) transit_strict="$published_transit" ;;
  *) die "TRANSIT_STRICT must be auto, 1 or 0 (got $TRANSIT_STRICT)" ;;
esac
[[ "$TRANSIT_MAX_MB" =~ ^[0-9]+$ ]] || die "TRANSIT_MAX_MB must be a whole number of MB (got $TRANSIT_MAX_MB)"
# PACK_KEEP_TRANSIT (config.sh): this region keeps its published transit file as it is.
keep_transit=0
case " $PACK_KEEP_TRANSIT " in
  *" $REGION "*) keep_transit=1 ;;
esac
if [[ "$keep_transit" == 1 ]]; then
  [[ "$TRANSIT" != 0 && -z "$TRANSIT_GTFS" ]] ||
    die "PACK_KEEP_TRANSIT names $REGION: it cannot go with TRANSIT=0 or TRANSIT_GTFS"
  [[ -n "$PUBLISHED_MANIFEST" && -s "$PUBLISHED_MANIFEST" ]] ||
    die "PACK_KEEP_TRANSIT names $REGION, but there is no published manifest (PUBLISHED_MANIFEST) to keep its transit file from"
  [[ "$published_transit" == 1 ]] ||
    die "PACK_KEEP_TRANSIT names $REGION, but the published manifest $PUBLISHED_MANIFEST has no transit file for it: there is none to keep"
  log "transit: keeping the published $(basename "$TRANSIT_OUT") as it is (PACK_KEEP_TRANSIT); no feed is downloaded"
  rm -f "$TRANSIT_OUT" "$TRANSIT_OUT.gz" "$TRANSIT_OUT.xz"
elif [[ "$TRANSIT" == 0 ]]; then
  log "transit: left out (TRANSIT=0)"
  rm -f "$TRANSIT_OUT"
elif [[ -z "$TRANSIT_GTFS" ]] && ! region_has_feeds; then
  log "transit: $REGION has no feeds in packs/transit/regions.json — no transit file"
  rm -f "$TRANSIT_OUT"
elif transit_stale; then
  work="$PACKS_WORK_DIR/$REGION/transit.bin"
  mkdir -p "$(dirname "$work")" "$TRANSIT_CACHE_DIR"
  rm -f "$work"
  args=(region "$REGION" -o "$work" --regions-dir "$(dirname "$profile")" --cache "$TRANSIT_CACHE_DIR"
    --start "$TRANSIT_START" --days "$TRANSIT_DAYS" --max-bytes "$((TRANSIT_MAX_MB * 1000000))" -v)
  for g in $TRANSIT_GTFS; do
    [[ -e "$g" ]] || die "TRANSIT_GTFS: no such file or directory: $g"
    args+=(--gtfs "$(abspath "$g")")
  done
  if [[ -n "$TRANSIT_GTFS" && -n "$TRANSIT_GTFS_LICENSE" ]]; then args+=(--gtfs-license "$TRANSIT_GTFS_LICENSE"); fi
  # A feed that fails writes no pack: the region keeps its published transit.
  if [[ "$transit_strict" == 1 ]]; then args+=(--require-all-feeds); fi
  log "transit: building $(basename "$TRANSIT_OUT") ($TRANSIT_DAYS days from $TRANSIT_START, budget $TRANSIT_MAX_MB MB)"
  rc=0
  (cd "$transit_dir" && python3 -m orbit_transit "${args[@]}") || rc=$?
  case "$rc" in
    0)
      mv -f "$work" "$TRANSIT_OUT"
      has_transit=1
      ;;
    3)
      # The feeds loaded, but none with an open licence has service here (left
      # out for its licence, expired, or outside the box). A published region
      # does not lose its transit without PACK_ALLOW_SHRINK.
      if [[ "$published_transit" == 1 && "$transit_strict" == 1 && "$allow_shrink" == 0 ]]; then
        die "transit: no feed with an open licence has scheduled service in $REGION (see above), but the published pack has transit: $REGION is not packaged, so its published files stay (PACK_ALLOW_SHRINK=$REGION publishes it without transit)"
      elif [[ "$published_transit" == 1 ]]; then
        warn "no feed with an open licence has scheduled service in $REGION (see above); the published pack has transit, this one will not"
      else
        log "transit: no feed with an open licence has scheduled service in $REGION — no transit file"
      fi
      rm -f "$TRANSIT_OUT"
      ;;
    4 | 5)
      what="the GTFS feeds could not be loaded"
      if [[ "$transit_strict" == 1 ]]; then what="a GTFS feed or feed list could not be loaded"; fi
      if [[ "$rc" == 5 ]]; then what="the timetables do not fit in $TRANSIT_MAX_MB MB even for one week"; fi
      if [[ "$transit_strict" == 1 ]]; then
        why="TRANSIT_STRICT=$TRANSIT_STRICT"
        if [[ "$published_transit" == 1 ]]; then why="the published $REGION pack has transit; $why"; fi
        die "transit: $what ($why): $REGION is not packaged, so its published files stay"
      fi
      warn "$what; the $REGION pack has no transit file this time"
      rm -f "$TRANSIT_OUT"
      ;;
    *) die "transit: the pack builder failed (exit status $rc)" ;;
  esac
else
  if [[ "$BUILD" == 0 ]]; then why="kept with BUILD=0"; else why="built in the last 12 hours"; fi
  log "have $(basename "$TRANSIT_OUT") ($why)"
  has_transit=1
fi

# --- optional terrain (hillshade tiles + contour lines) --------------------------
TERRAIN_OUT="$PACKS_DIR/$REGION-terrain.pmtiles"
CONTOURS_OUT="$PACKS_DIR/$REGION-contours.pmtiles"
has_terrain=0
case "$TERRAIN" in
  1)
    if [[ "$BUILD" == 1 || ! -s "$TERRAIN_OUT" || ! -s "$CONTOURS_OUT" ]]; then
      log "terrain: building from the Copernicus GLO-30 DEM (TERRAIN=1)"
      "$here/build-terrain.sh"
    else
      log "have $(basename "$TERRAIN_OUT") and $(basename "$CONTOURS_OUT")"
    fi
    has_terrain=1
    ;;
  0)
    log "terrain: left out (TERRAIN=0)"
    rm -f "$TERRAIN_OUT" "$CONTOURS_OUT"
    ;;
  *) die "TERRAIN must be 0 or 1 (got $TERRAIN)" ;;
esac

# --- optional offline satellite imagery (Sentinel-2 true-colour tiles) -----------
SATELLITE_OUT="$PACKS_DIR/$REGION-satellite.pmtiles"
has_satellite=0
case "$SATELLITE" in
  1)
    if [[ "$BUILD" == 1 || ! -s "$SATELLITE_OUT" ]]; then
      log "satellite: building from open Copernicus Sentinel-2 L2A scenes (SATELLITE=1)"
      "$here/build-satellite.sh"
    else
      log "have $(basename "$SATELLITE_OUT")"
    fi
    has_satellite=1
    ;;
  0)
    log "satellite: left out (SATELLITE=0)"
    rm -f "$SATELLITE_OUT"
    ;;
  *) die "SATELLITE must be 0 or 1 (got $SATELLITE)" ;;
esac

log "copying pack files → $PACKS_DIR"
put "$PMTILES_OUT" "$PACKS_DIR/$REGION.pmtiles"
put "$SEARCH_OUT" "$PACKS_DIR/$REGION-search.json"
put "$FEATURES_OUT" "$PACKS_DIR/$REGION-features.json"

# --- binary search index ------------------------------------------------------
# Written from the search file just copied, by the app's search code
# (build-search-binary.sh): the app downloads it instead of the JSON and maps it
# instead of parsing the JSON and building the index on the phone. Older apps
# ignore it and keep downloading the JSON. The first layout (<id>-search.bin,
# "search-index") is no longer written.
SEARCH_BIN="$PACKS_DIR/$REGION-search-v2.bin"
rm -f "$PACKS_DIR/$REGION-search.bin" "$PACKS_DIR/$REGION-search.bin.gz"
has_search_bin=0
case "$SEARCH_BINARY" in
  1)
    log "binary search index $(basename "$SEARCH_BIN")"
    "$here/build-search-binary.sh" "$PACKS_DIR/$REGION-search.json" "$SEARCH_BIN"
    has_search_bin=1
    ;;
  0) rm -f "$SEARCH_BIN" "$SEARCH_BIN.gz" "$SEARCH_BIN.xz" ;;
  *) die "SEARCH_BINARY must be 0 or 1 (got $SEARCH_BINARY)" ;;
esac

# --- gzip copies for download ----------------------------------------------
# Valhalla memory-maps its tile tar and the apps open the JSON indexes as they
# are, so packs are stored uncompressed; only the download is compressed. A
# copy is (re)made when missing or older than its file.
pack_file() {
  case "$1" in
    map) echo "$REGION.pmtiles" ;;
    search) echo "$REGION-search.json" ;;
    features) echo "$REGION-features.json" ;;
    routing) echo "$REGION-valhalla.tar" ;;
    transit) echo "$REGION-transit.bin" ;;
    search-index-v2) echo "$REGION-search-v2.bin" ;;
    *) return 1 ;;
  esac
}
for kind in $PACK_GZIP; do
  pack_file "$kind" >/dev/null || die "PACK_GZIP: unknown file kind '$kind' (map search features routing transit search-index-v2)"
done
[[ "$PACK_GZIP_LEVEL" =~ ^[1-9]$ ]] || die "PACK_GZIP_LEVEL must be 1-9 (got $PACK_GZIP_LEVEL)"
[[ "$PACK_GZIP_MIN_SAVING" =~ ^[0-9]+$ ]] || die "PACK_GZIP_MIN_SAVING must be a whole percentage (got $PACK_GZIP_MIN_SAVING)"
gzip_kinds=()
for kind in map search features routing transit search-index-v2; do
  f="$PACKS_DIR/$(pack_file "$kind")"
  if [[ " $PACK_GZIP " != *" $kind "* || ! -s "$f" ]]; then
    rm -f "$f.gz"
    continue
  fi
  if [[ "$BUILD" == 1 || ! -s "$f.gz" || "$f" -nt "$f.gz" ]]; then
    log "gzip -$PACK_GZIP_LEVEL $(basename "$f")"
    gzip -"$PACK_GZIP_LEVEL" -n -c "$f" > "$f.gz.part"
    mv -f "$f.gz.part" "$f.gz"
  fi
  plain="$(wc -c < "$f")"
  packed="$(wc -c < "$f.gz")"
  if (( packed * 100 > plain * (100 - PACK_GZIP_MIN_SAVING) )); then
    log "$(basename "$f").gz saves less than $PACK_GZIP_MIN_SAVING % ($plain → $packed bytes): not published"
    rm -f "$f.gz"
    continue
  fi
  log "$(basename "$f").gz: $plain → $packed bytes ($(( 100 - packed * 100 / plain )) % smaller download)"
  gzip_kinds+=(--gzip "$kind")
done

# --- xz copies for download ------------------------------------------------
# Smaller than the gzip copy (config.sh PACK_XZ): apps that know "xz" fetch
# this one and decompress it while it streams in, into what the gzip copy
# gives. One block (-T1) with an 8 MiB dictionary, so a phone decodes it in
# about 9 MiB of memory (packs_manifest.py validate refuses more).
for kind in $PACK_XZ; do
  case "$kind" in
    map|features|routing|transit|search-index-v2) ;;
    *) die "PACK_XZ: '$kind' cannot have an xz copy (map features routing transit search-index-v2)" ;;
  esac
done
xz_kinds=()
[[ "$PACK_XZ_MIN_SAVING" =~ ^[0-9]+$ ]] || die "PACK_XZ_MIN_SAVING must be a whole percentage (got $PACK_XZ_MIN_SAVING)"
if [[ -n "${PACK_XZ// /}" ]] && ! command -v xz >/dev/null; then die "PACK_XZ needs xz (xz-utils)"; fi
for kind in map features routing transit search-index-v2; do
  f="$PACKS_DIR/$(pack_file "$kind")"
  if [[ " $PACK_XZ " != *" $kind "* || ! -s "$f" ]]; then
    rm -f "$f.xz"
    continue
  fi
  if [[ "$BUILD" == 1 || ! -s "$f.xz" || "$f" -nt "$f.xz" ]]; then
    log "xz $(basename "$f")"
    xz -c -T1 --lzma2=preset=9e,dict=8MiB "$f" > "$f.xz.part"
    mv -f "$f.xz.part" "$f.xz"
  fi
  # Compared with what apps that do not know "xz" download: the gzip copy, else the file.
  if [[ -s "$f.gz" ]]; then before="$(wc -c < "$f.gz")"; else before="$(wc -c < "$f")"; fi
  packed="$(wc -c < "$f.xz")"
  if (( packed * 100 > before * (100 - PACK_XZ_MIN_SAVING) )); then
    log "$(basename "$f").xz saves less than $PACK_XZ_MIN_SAVING % ($before → $packed bytes): not published"
    rm -f "$f.xz"
    continue
  fi
  log "$(basename "$f").xz: $before → $packed bytes ($(( 100 - packed * 100 / before )) % smaller download)"
  xz_kinds+=(--xz "$kind")
done

manifest="$here/packs_manifest.py"
optional=("${gzip_kinds[@]}" "${xz_kinds[@]}")
if [[ "$has_transit" == 1 ]]; then optional+=(--transit); fi
if [[ "$keep_transit" == 1 ]]; then optional+=(--keep-published transit --published "$PUBLISHED_MANIFEST"); fi
if [[ "$has_search_bin" == 1 ]]; then optional+=(--search-index); fi
if [[ "$has_terrain" == 1 ]]; then optional+=(--terrain); fi
if [[ "$has_satellite" == 1 ]]; then optional+=(--satellite); fi
# Absolute file URLs (CI), and where the region sits in the world catalog.
if [[ -n "$PACK_URL_BASE" ]]; then optional+=(--base-url "${PACK_URL_BASE%/}/$PACK_RELEASE/"); fi
if [[ -n "${REGION_CONTINENT:-}" ]]; then optional+=(--continent "$REGION_CONTINENT"); fi
if [[ -n "${REGION_PARENT:-}" ]]; then optional+=(--parent "$REGION_PARENT"); fi
if [[ -n "${REGION_PATH:-}" ]]; then optional+=(--path "$REGION_PATH"); fi
if [[ -z "$COUNTRY" && -n "${REGION_COUNTRIES:-}" ]]; then optional+=(--countries "$REGION_COUNTRIES"); fi
# Where the OSM data came from (clip-region.sh: the extract URL(s) used, a
# fallback or not, how the region was cut out), when it describes this clip.
source_info="$DATA_DIR/osm/$REGION.source"
if [[ -s "$source_info" && ! "$REGION_PBF" -nt "$source_info" ]]; then
  while IFS='=' read -r key value; do
    case "$key" in
      fallback) if [[ "$value" == 1 ]]; then optional+=(--source-fallback); fi ;;
      clip) optional+=(--source-clip "$value") ;;
      url) optional+=(--source-url "$value") ;;
    esac
  done < "$source_info"
fi
python3 -I "$manifest" entry --id "$REGION" --name "$REGION_NAME" --country "$COUNTRY" --bbox="$BBOX" \
  --version "$PACK_VERSION" "${optional[@]}" --packs-dir "$PACKS_DIR" --out "$PACKS_DIR/$REGION.region.json"

# --- data checks (region_checks.py; config.sh CHECK_*) ----------------------------
max_gap="$CHECK_MAX_GAP"
if [[ -z "$max_gap" ]]; then
  max_gap=0.5
  if [[ "$profile" == "$INFRA_DIR/regions/"* ]]; then max_gap=0.25; fi
fi
check_args=(--id "$REGION" --packs-dir "$PACKS_DIR" --bbox="$BBOX" --poly "${OSM_CLIP_POLY:-}"
  --min-search "$CHECK_MIN_SEARCH" --min-features "$CHECK_MIN_FEATURES" --min-map-tiles "$CHECK_MIN_MAP_TILES"
  --min-routing-tiles "$CHECK_MIN_ROUTING_TILES" --max-gap "$max_gap" --max-shrink "$CHECK_MAX_SHRINK"
  --shrink-min-bytes "$CHECK_SHRINK_MIN_BYTES")
if [[ -n "$PUBLISHED_MANIFEST" ]]; then
  if [[ -s "$PUBLISHED_MANIFEST" ]]; then
    check_args+=(--published "$PUBLISHED_MANIFEST")
  else
    log "warning: PUBLISHED_MANIFEST=$PUBLISHED_MANIFEST is missing; the files are not compared with the published ones"
  fi
fi
if [[ "$allow_shrink" == 1 ]]; then check_args+=(--allow-shrink); fi
if ! python3 -I "$checks" pack "${check_args[@]}"; then
  rm -f "$PACKS_DIR/$REGION.region.json"
  die "$REGION failed its data checks (above); it is not added to packs.json"
fi
python3 -I "$manifest" merge --base "$PACKS_DIR/packs.json" --out "$PACKS_DIR/packs.json" \
  "$PACKS_DIR/$REGION.region.json"
python3 -I "$manifest" validate "$PACKS_DIR/packs.json" --files-dir "$PACKS_DIR"
ls -lh "$PACKS_DIR"/"$REGION"* >&2
