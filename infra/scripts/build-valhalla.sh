#!/usr/bin/env bash
# Step 4: build ONE Valhalla tileset covering every region built so far
# (all data/osm/<region>.osm.pbf clips), so adding a region never needs another
# routing server.
#
# VALHALLA_REGIONS="<id> …" limits the tileset to those regions, and
# VALHALLA_DIR picks the output directory; package-region.sh uses both to build
# one region's offline routing pack without touching the dev tileset.
#
# Runs the Valhalla tools from the official image directly (rather than the
# image's auto-build entrypoint) so that the admin polygons come from
# prepare-admins.sh (states + a country polygon per region) while the road
# graph comes from the regional clips. Ends with check-routing.sh.
# VALHALLA_CONFIG_ARGS adds valhalla_build_config flags (package-region.sh
# passes PACK_VALHALLA_CONFIG_ARGS, see config.sh).
# Output in $VALHALLA_DIR: valhalla.json, admins.sqlite, timezones.sqlite,
# valhalla_tiles/ and valhalla_tiles.tar. docker compose serves that directory.
source "$(dirname "$0")/config.sh"
require_docker
shopt -s nullglob
regions=()
admins=()
if [[ -n "${VALHALLA_REGIONS:-}" ]]; then
  for id in $VALHALLA_REGIONS; do
    [[ -s "$DATA_DIR/osm/$id.osm.pbf" ]] || die "missing $DATA_DIR/osm/$id.osm.pbf — run clip-region.sh for $id"
    [[ -s "$DATA_DIR/osm/$id-admins.osm.pbf" ]] || die "missing $DATA_DIR/osm/$id-admins.osm.pbf — run prepare-admins.sh for $id"
    regions+=("$DATA_DIR/osm/$id.osm.pbf")
    admins+=("$DATA_DIR/osm/$id-admins.osm.pbf")
  done
else
  for f in "$DATA_DIR"/osm/*.osm.pbf; do
    case "$f" in *-admins.osm.pbf) admins+=("$f") ;; *) regions+=("$f") ;; esac
  done
fi
[[ ${#regions[@]} -gt 0 ]] || die "no region clips in $DATA_DIR/osm — run clip-region.sh first"
[[ ${#admins[@]} -gt 0 ]] || die "no admin extracts in $DATA_DIR/osm — run prepare-admins.sh first"
log "regions: $(basename -a "${regions[@]}" | tr '\n' ' ')"

mkdir -p "$VALHALLA_DIR/in"
rm -rf "$VALHALLA_DIR/valhalla_tiles" "$VALHALLA_DIR/valhalla_tiles.tar" "$VALHALLA_DIR"/in/*
for f in "${regions[@]}"; do cp "$f" "$VALHALLA_DIR/in/region-$(basename "$f")"; done
for f in "${admins[@]}"; do cp "$f" "$VALHALLA_DIR/in/$(basename "$f")"; done

BUILD_TIMEZONES="${BUILD_TIMEZONES:-1}"
log "building valhalla tiles in $VALHALLA_DIR"
# shellcheck disable=SC2086
docker run --rm $DOCKER_RUN_ARGS -u "$DOCKER_USER" \
  -e BUILD_TIMEZONES="$BUILD_TIMEZONES" -e THREADS="${VALHALLA_THREADS:-$(nproc)}" \
  -e CONFIG_ARGS="${VALHALLA_CONFIG_ARGS:-}" \
  -v "$VALHALLA_DIR:/custom_files" -w /custom_files \
  --entrypoint /bin/bash "$VALHALLA_IMAGE" -c '
set -euo pipefail
valhalla_build_config \
  --mjolnir-tile-dir /custom_files/valhalla_tiles \
  --mjolnir-tile-extract /custom_files/valhalla_tiles.tar \
  --mjolnir-traffic-extract /custom_files/traffic.tar \
  --mjolnir-admin /custom_files/admins.sqlite \
  --mjolnir-timezone /custom_files/timezones.sqlite \
  --mjolnir-concurrency "$THREADS" \
  --httpd-service-listen "tcp://*:8002" \
  $CONFIG_ARGS \
  > valhalla.json
echo "== admins"; valhalla_build_admins -c valhalla.json in/*-admins.osm.pbf
if [ "$BUILD_TIMEZONES" = 1 ] && [ ! -s timezones.sqlite ]; then
  echo "== timezones (downloads timezone-boundary-builder from GitHub)"
  valhalla_build_timezones > timezones.sqlite
fi
echo "== tiles"; valhalla_build_tiles -c valhalla.json in/region-*.osm.pbf
echo "== tar";   valhalla_build_extract -c valhalla.json -v --overwrite
rm -rf in
'
ls -lh "$VALHALLA_DIR" >&2

# Every region must route, with the driving side its profile expects
# (CHECK_ROUTING=0 skips this).
if [[ "${CHECK_ROUTING:-1}" != 0 ]]; then
  ids=()
  for f in "${regions[@]}"; do ids+=("$(basename "$f" .osm.pbf)"); done
  "$(dirname "$0")/check-routing.sh" "${ids[@]}"
fi
