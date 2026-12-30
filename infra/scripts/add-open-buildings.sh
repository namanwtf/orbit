#!/usr/bin/env bash
# Step 3b (MAP_OPEN_BUILDINGS=1, config.sh; build-pmtiles.sh runs it): adds the
# building footprints OpenStreetMap lacks, from Overture Maps' buildings theme
# (open_buildings.py), to the building layer of the region's z14 tiles in
# $PMTILES_OUT, after the slimming. See infra/README.md, "Open buildings".
# Exit status 3: the footprints are unavailable (the fetch failed or took
# longer than MAP_OPEN_BUILDINGS_TIMEOUT, or no Python with pyarrow); the map
# is left as it is. Any other failure is an error.
source "$(dirname "$0")/config.sh"
here="$(dirname "$0")"
[[ -s "$PMTILES_OUT" ]] || die "missing $PMTILES_OUT — run build-pmtiles.sh"
buildings="$DATA_DIR/tiles/$REGION.buildings.jsonl.gz"
rm -f "$buildings"
unavailable() {
  rm -f "$buildings" "$buildings.part" "$buildings.body.part"
  log "open buildings unavailable ($1); the map has OpenStreetMap's buildings only"
  exit 3
}
py="$(overture_python)" || unavailable "no Python with pyarrow"
mkdir -p "$SOURCES_DIR"
log "fetching open building footprints (at most ${MAP_OPEN_BUILDINGS_TIMEOUT} s)"
status=0
# MAP_ESTIMATE_BUILDING_HEIGHTS=0 leaves footprints without a mapped height
# unestimated (the style's one-storey default applies); on (the default) a
# plausible height is filled from type/class and area (building_heights.py).
estimate_flag="--estimate-heights"
[[ "$MAP_ESTIMATE_BUILDING_HEIGHTS" == 1 ]] || estimate_flag="--no-estimate-heights"
# --bbox=…: a box west of Greenwich starts with "-". The index of the release's
# row groups is kept in sources/, so the next region reads only its own files.
timeout "$MAP_OPEN_BUILDINGS_TIMEOUT" "$py" -I "$here/open_buildings.py" fetch --bbox="$BBOX" \
  --poly "${OSM_CLIP_POLY:-}" --release "$OVERTURE_RELEASE" "$estimate_flag" \
  --index "$SOURCES_DIR/overture-buildings.index.json" "$buildings" || status=$?
if [[ "$status" == 124 ]]; then unavailable "no answer within ${MAP_OPEN_BUILDINGS_TIMEOUT} s"; fi
if [[ "$status" != 0 || ! -s "$buildings" ]]; then unavailable "exit $status"; fi
python3 -I "$here/open_buildings.py" merge "$PMTILES_OUT" "$buildings" "$PMTILES_OUT.buildings" \
  --min-area "$MAP_OPEN_BUILDINGS_MIN_AREA"
mv -f "$PMTILES_OUT.buildings" "$PMTILES_OUT"
rm -f "$buildings"
