#!/usr/bin/env bash
# World base: the small world map, world search index and region borders the
# apps bundle, so the map is never blank (first start, offline, Private mode).
# Natural Earth (public domain) and OpenStreetMap's simplified water polygons
# only: no planet download, ~10 minutes on a laptop.
#
#   ./infra/scripts/build-world-base.sh
#
# Output in $DATA_DIR/world-base/ (infra/README.md, "World base"):
#   world.pmtiles          vector tiles, OpenMapTiles layers, z0-$WORLD_MAXZOOM
#   world-search.json(.gz) world search index (search-core format)
#   world-borders.json(.gz) region borders ("which region am I in", "Near you")
#   world-base.json        name, bytes, sha256 of each file, built_at, maxzoom
#   build-notes.txt        what the build had to do to fit the size budget
#
# Settings (environment):
#   WORLD_NE              Natural Earth: the full package zip, the repacked flat
#                         zip build-pmtiles.sh makes, or a directory (default:
#                         $SOURCES_DIR/natural_earth_shapefiles.zip when present,
#                         else the full package, downloaded once)
#   WORLD_WATER_URL       simplified water polygons (EPSG:3857 shapefile zip)
#   WORLD_MAXZOOM         highest zoom (default 7), lowered one step at a time
#                         down to WORLD_MIN_MAXZOOM (default 5) while the files
#                         are over WORLD_BASE_BUDGET_MB (default 15, download size)
#   WORLD_CATALOG, WORLD_GEOFABRIK_INDEX, WORLD_POLYS
#                         world catalogue (world_catalog.py build), Geofabrik's
#                         index-v1.json and .poly directory: borders of the
#                         catalogue's regions. Without them (or when they have no
#                         polygons) Natural Earth's countries and states.
#   WORLD_BORDERS_TOLERANCE  border simplification in degrees (default 0.01)
#   WORLD_URL_BASE        URL the files are published under (world-base.json "url")
#   WORLD_VERSION         version in world-base.json (default: the build date, YYYYMMDD)
#
# The world base is not tied to a region profile.
REGION="${REGION:-world}"
BBOX="${BBOX:--180,-85.06,180,85.06}"
OSM_EXTRACT_URL="${OSM_EXTRACT_URL:-none}"
source "$(dirname "$0")/config.sh"
require_docker

SCRIPTS="$INFRA_DIR/scripts"
SCHEMA_DIR="$INFRA_DIR/world-base"
WORK="$DATA_DIR/world"
OUT="$DATA_DIR/world-base"
WORLD_WATER_URL="${WORLD_WATER_URL:-https://osmdata.openstreetmap.de/download/simplified-water-polygons-split-3857.zip}"
WORLD_MAXZOOM="${WORLD_MAXZOOM:-7}"
WORLD_MIN_MAXZOOM="${WORLD_MIN_MAXZOOM:-5}"
WORLD_BASE_BUDGET_MB="${WORLD_BASE_BUDGET_MB:-15}"
WORLD_BORDERS_TOLERANCE="${WORLD_BORDERS_TOLERANCE:-0.01}"
WORLD_URL_BASE="${WORLD_URL_BASE:-}"
WORLD_VERSION="${WORLD_VERSION:-$(date -u +%Y%m%d)}"

wb() { python3 -I "$SCRIPTS/world_base.py" "$@"; }

planetiler() {
  # --hostname: the container has no DNS (network none); log4j looks its name up.
  docker run --rm --network none --hostname localhost -u "$DOCKER_USER" \
    -e JAVA_TOOL_OPTIONS="$PLANETILER_JAVA_OPTS" \
    -v "$DATA_DIR:/data" -v "$SCHEMA_DIR:/schema:ro" "$PLANETILER_IMAGE" "$@"
}

# Natural Earth.
if [[ -z "${WORLD_NE:-}" ]]; then
  if [[ -s "$SOURCES_DIR/natural_earth_shapefiles.zip" ]]; then
    WORLD_NE="$SOURCES_DIR/natural_earth_shapefiles.zip"
  else
    download "$NATURAL_EARTH_URL" "$SOURCES_DIR/natural_earth_vector.zip"
    source_sha256 "$SOURCES_DIR/natural_earth_vector.zip" "$NATURAL_EARTH_SHA256"
    WORLD_NE="$SOURCES_DIR/natural_earth_vector.zip"
  fi
fi
[[ -e "$WORLD_NE" ]] || die "no Natural Earth at $WORLD_NE"
water="$SOURCES_DIR/$(basename "$WORLD_WATER_URL")"
download "$WORLD_WATER_URL" "$water"

rm -rf "$WORK" "$OUT" "$DATA_DIR/tmp-world"
mkdir -p "$WORK/ne" "$OUT"
log "Natural Earth: $WORLD_NE"
wb extract --natural-earth "$WORLD_NE" --out "$WORK/ne"

log "checking the map schema against its examples"
planetiler verify /schema/world-base.yml

log "world search index"
wb index --natural-earth "$WORLD_NE" --out "$OUT/world-search.json"

log "region borders"
borders=(--natural-earth "$WORLD_NE" --tolerance "$WORLD_BORDERS_TOLERANCE")
if [[ -n "${WORLD_CATALOG:-}" && -n "${WORLD_GEOFABRIK_INDEX:-}" ]]; then
  borders+=(--catalog "$WORLD_CATALOG" --geofabrik-index "$WORLD_GEOFABRIK_INDEX")
  if [[ -n "${WORLD_POLYS:-}" ]]; then borders+=(--polys "$WORLD_POLYS"); fi
fi
wb borders "${borders[@]}" --out "$OUT/world-borders.json"
wb gzip "$OUT/world-search.json" "$OUT/world-borders.json"

: > "$OUT/build-notes.txt"
z="$WORLD_MAXZOOM"
while :; do
  log "borders and places for z0-$z"
  wb prepare --natural-earth "$WORLD_NE" --maxzoom "$z" --out "$WORK/political.geojson"
  log "running planetiler → world.pmtiles (z0-$z)"
  planetiler /schema/world-base.yml \
    --maxzoom="$z" \
    --ne_dir=/data/world/ne \
    --water_path="/data/sources/$(basename "$water")" \
    --political_path=/data/world/political.geojson \
    --tmpdir=/data/tmp-world \
    --output=/data/world-base/world.pmtiles --force
  rm -rf "$DATA_DIR/tmp-world"
  manifest=(--files-dir "$OUT" --out "$OUT/world-base.json" --maxzoom "$z" --version "$WORLD_VERSION")
  if [[ -n "$WORLD_URL_BASE" ]]; then manifest+=(--url-base "$WORLD_URL_BASE"); fi
  wb manifest "${manifest[@]}"
  rc=0
  wb budget --manifest "$OUT/world-base.json" --max-mb "$WORLD_BASE_BUDGET_MB" || rc=$?
  if [[ "$rc" == 0 ]]; then
    break
  elif [[ "$rc" == 3 && "$z" -gt "$WORLD_MIN_MAXZOOM" ]]; then
    echo "Over the ${WORLD_BASE_BUDGET_MB} MB budget at z0-$z: max zoom lowered to $((z - 1))." | tee -a "$OUT/build-notes.txt" >&2
    z=$((z - 1))
  else
    die "the world base does not fit ${WORLD_BASE_BUDGET_MB} MB even at z0-$z (raise WORLD_BORDERS_TOLERANCE or the budget)"
  fi
done
echo "Max zoom $z (the app overzooms beyond it)." >> "$OUT/build-notes.txt"
ls -l "$OUT" >&2
