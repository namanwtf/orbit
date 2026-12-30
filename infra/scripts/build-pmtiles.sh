#!/usr/bin/env bash
# Step 3: build OpenMapTiles-schema vector tiles as a single .pmtiles file.
# Layers in MAP_EXCLUDE_LAYERS (config.sh) are left out; the build stops when an
# app style draws one of them. Planetiler's output is then slimmed to what the
# app styles draw (slim_tiles.py, MAP_SLIM; see infra/README.md, "Pack size").
# With MAP_OPEN_BUILDINGS=1, open building footprints are added to the slimmed
# tiles (add-open-buildings.sh); with MAP_FLYOVER_DECKS=1 (the default), the
# raised road bridges as deck polygons (add-flyover-decks.sh); with
# MAP_ESTIMATE_BUILDING_HEIGHTS=1 (the default), buildings with no mapped height
# get a plausible estimated one (open_buildings.py estimate). The settings the
# tiles were built with go to <id>.pmtiles.options, so package-region.sh
# rebuilds when they change.
source "$(dirname "$0")/config.sh"
require_docker
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-region.sh first"
python3 -I "$(dirname "$0")/map_layers.py" check --exclude "$MAP_EXCLUDE_LAYERS"
case "${MAP_SLIM:-0}" in features | attributes | 0) ;; *) die "MAP_SLIM must be features, attributes or 0 (got $MAP_SLIM)" ;; esac
layer_args=()
if [[ -n "$MAP_EXCLUDE_LAYERS" ]]; then layer_args+=("--exclude_layers=$MAP_EXCLUDE_LAYERS"); fi
# shellcheck disable=SC2206  # flags, split on spaces
layer_args+=($MAP_PLANETILER_FLAGS "--simplify-tolerance-at-max-zoom=$MAP_SIMPLIFY_TOLERANCE_AT_MAX_ZOOM")
slim_rules="none"
if [[ "${MAP_SLIM:-0}" != 0 ]]; then
  slim_rules="$(python3 -I "$(dirname "$0")/slim_tiles.py" rules --hash)"
  if [[ "$slim_rules" == none ]]; then log "map: no app styles in this checkout, the tiles are not slimmed"; fi
fi
planetiler_out="$PMTILES_OUT"
if [[ "$slim_rules" != none ]]; then planetiler_out="$DATA_DIR/tiles/$REGION.planetiler.pmtiles"; fi

download "$WATER_POLYGONS_URL"   "$SOURCES_DIR/water_polygons.parquet"
source_sha256 "$SOURCES_DIR/water_polygons.parquet" "$WATER_POLYGONS_SHA256"

# The full Natural Earth package ships some shapefiles twice (and lots of
# extras); Planetiler wants exactly one copy of each. Repack the shapefiles from
# the canonical {10m,50m,110m}_{cultural,physical} folders into a flat zip.
# Only the repacked zip is needed afterwards (CI caches just that one).
NE_ZIP="$SOURCES_DIR/natural_earth_shapefiles.zip"
if [[ ! -s "$NE_ZIP" ]]; then
  download "$NATURAL_EARTH_URL" "$SOURCES_DIR/natural_earth_vector.zip"
  source_sha256 "$SOURCES_DIR/natural_earth_vector.zip" "$NATURAL_EARTH_SHA256"
  log "repacking Natural Earth shapefiles"
  python3 -I - "$SOURCES_DIR/natural_earth_vector.zip" "$NE_ZIP.part" <<'PY'
import re, sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
keep = re.compile(r"^(?:10m|50m|110m)_(?:cultural|physical)/(ne_[^/]+\.(?:shp|shx|dbf|prj|cpg))$")
seen = set()
with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zout:
    for info in zin.infolist():
        m = keep.match(info.filename)
        if m and m.group(1) not in seen:
            seen.add(m.group(1))
            zout.writestr(m.group(1), zin.read(info))
print(f"kept {len(seen)} files", file=sys.stderr)
PY
  mv "$NE_ZIP.part" "$NE_ZIP"
fi
download "$LAKE_CENTERLINES_URL" "$SOURCES_DIR/lake_centerline.parquet"
source_sha256 "$SOURCES_DIR/lake_centerline.parquet" "$LAKE_CENTERLINES_SHA256"

mkdir -p "$DATA_DIR/tiles" "$DATA_DIR/tmp"
log "running planetiler → $planetiler_out"
# --network none: every input is local. --bounds limits tile generation to the
# region so low-zoom tiles don't carry Natural Earth borders for the whole world
# (see docs/data-sources.md, "India's borders").
docker run --rm --network none -u "$DOCKER_USER" \
  -e JAVA_TOOL_OPTIONS="$PLANETILER_JAVA_OPTS" \
  -v "$DATA_DIR:/data" "$PLANETILER_IMAGE" \
  --osm-path="/data/osm/$REGION.osm.pbf" \
  --water-polygons-path=/data/sources/water_polygons.parquet \
  --natural-earth-path=/data/sources/natural_earth_shapefiles.zip \
  --lake-centerlines-path=/data/sources/lake_centerline.parquet \
  --download=false --fetch-wikidata=false \
  --bounds="$BBOX" \
  --minzoom=0 --maxzoom=14 \
  --languages="$MAP_LANGUAGES" \
  --tmpdir=/data/tmp \
  --output="/data/tiles/$(basename "$planetiler_out")" --force "${layer_args[@]}"
rm -rf "$DATA_DIR/tmp"
if [[ "$planetiler_out" != "$PMTILES_OUT" ]]; then
  keep=()
  if [[ -n "$MAP_SLIM_KEEP_KEYS" ]]; then keep=(--keep-keys "$MAP_SLIM_KEEP_KEYS"); fi
  log "slimming the tiles to what the app styles draw (MAP_SLIM=$MAP_SLIM, rules $slim_rules)"
  python3 -I "$(dirname "$0")/slim_tiles.py" slim "$planetiler_out" "$PMTILES_OUT" --mode "$MAP_SLIM" "${keep[@]}"
  rm -f "$planetiler_out"
fi
options="$(map_options)"
if [[ "$MAP_OPEN_BUILDINGS" == 1 ]]; then
  # A failed fetch is recorded as such, so the next BUILD=auto tries again.
  status=0
  "$(dirname "$0")/add-open-buildings.sh" || status=$?
  case "$status" in
    0) ;;
    3) options="$(printf '%s\n' "$options" | sed 's/^open_buildings=1 .*/open_buildings=unavailable/')" ;;
    *) die "add-open-buildings.sh failed (exit status $status)" ;;
  esac
fi
if [[ "$MAP_FLYOVER_DECKS" == 1 ]]; then
  "$(dirname "$0")/add-flyover-decks.sh"
fi
# Give the tiles' own OpenStreetMap buildings that carry no mapped height a
# plausible one (open_buildings.py estimate, building_heights.py), so a city is
# not a field of identical one-storey slabs. Stdlib only; runs for every region.
if [[ "$MAP_ESTIMATE_BUILDING_HEIGHTS" == 1 ]]; then
  log "estimating building heights where none is mapped"
  python3 -I "$(dirname "$0")/open_buildings.py" estimate "$PMTILES_OUT" "$PMTILES_OUT.est"
  mv -f "$PMTILES_OUT.est" "$PMTILES_OUT"
fi
printf '%s\n' "$options" > "$PMTILES_OUT.options"
ls -lh "$PMTILES_OUT" >&2
