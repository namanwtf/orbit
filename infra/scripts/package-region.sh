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
#   <id>-features.json     road features (cameras, tolls, services, exits, parking…)
#   <id>-valhalla.tar      Valhalla tile extract for THIS region only
#   <id>.region.json       this region's manifest entry (CI merges these)
#   packs.json             manifest of every region packaged here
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
# multi-region dev tileset in infra/data/valhalla/ is never touched.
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
  echo "usage: $0 REGION [REGION…]   (profiles: ${profiles[*]%.env})" >&2
  exit 2
fi
[[ -f "$here/../regions/$REGION.env" ]] || { echo "no region profile infra/regions/$REGION.env" >&2; exit 2; }
export REGION
source "$here/config.sh"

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
profile="$INFRA_DIR/regions/$REGION.env"
# Admins depend on the profile (country), and on the clip unless the profile
# names a wider admin source.
admin_in=("$profile")
if [[ -z "$ADMIN_SOURCE_URL" ]]; then admin_in+=("$REGION_PBF"); fi
if step "$ADMIN_PBF" "${admin_in[@]}"; then "$here/prepare-admins.sh"; fi
if step "$PMTILES_OUT" "$REGION_PBF" "$profile"; then "$here/build-pmtiles.sh"; fi
if step "$SEARCH_OUT" "$REGION_PBF" || step "$FEATURES_OUT" "$REGION_PBF"; then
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
if stale "$ROUTING_OUT" "$REGION_PBF" "$ADMIN_PBF"; then
  vdir="$PACKS_WORK_DIR/$REGION/valhalla"
  mkdir -p "$vdir" "$SOURCES_DIR"
  # Time zones are the same for every region and need a download from GitHub:
  # reuse a copy from an earlier pack or the dev tileset (CI caches sources/).
  for tz in "$SOURCES_DIR/timezones.sqlite" "$DATA_DIR/valhalla/timezones.sqlite"; do
    if [[ -s "$tz" && ! -s "$vdir/timezones.sqlite" ]]; then link_or_copy "$tz" "$vdir/timezones.sqlite"; fi
  done
  VALHALLA_REGIONS="$REGION" VALHALLA_DIR="$vdir" "$here/build-valhalla.sh"
  [[ -s "$vdir/valhalla_tiles.tar" ]] || die "valhalla produced no tile extract in $vdir"
  if [[ -s "$vdir/timezones.sqlite" && ! -s "$SOURCES_DIR/timezones.sqlite" ]]; then
    link_or_copy "$vdir/timezones.sqlite" "$SOURCES_DIR/timezones.sqlite"
  fi
  mv -f "$vdir/valhalla_tiles.tar" "$ROUTING_OUT"
  # The loose tiles duplicate the extract; keep only config + databases.
  rm -rf "$vdir/valhalla_tiles"
else
  log "have $(basename "$ROUTING_OUT") (newer than the region clip and admins)"
fi

log "copying pack files → $PACKS_DIR"
put "$PMTILES_OUT" "$PACKS_DIR/$REGION.pmtiles"
put "$SEARCH_OUT" "$PACKS_DIR/$REGION-search.json"
put "$FEATURES_OUT" "$PACKS_DIR/$REGION-features.json"

manifest="$here/packs_manifest.py"
python3 -I "$manifest" entry --id "$REGION" --name "$REGION_NAME" --bbox="$BBOX" \
  --version "$PACK_VERSION" --packs-dir "$PACKS_DIR" --out "$PACKS_DIR/$REGION.region.json"
python3 -I "$manifest" merge --base "$PACKS_DIR/packs.json" --out "$PACKS_DIR/packs.json" \
  "$PACKS_DIR/$REGION.region.json"
python3 -I "$manifest" validate "$PACKS_DIR/packs.json" --files-dir "$PACKS_DIR"
ls -lh "$PACKS_DIR"/"$REGION"* >&2
