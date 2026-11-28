#!/usr/bin/env bash
# Step 4: build ONE Valhalla tileset covering every region built so far
# (all data/osm/<region>.osm.pbf clips), so adding a region never needs another
# routing server.
#
# Runs the Valhalla tools from the official image directly (rather than the
# image's auto-build entrypoint) so that admins can come from a wider extract
# (e.g. all of India) while the road graph comes from the regional clips.
# Output in $VALHALLA_DIR: valhalla.json, admins.sqlite, timezones.sqlite,
# valhalla_tiles/ and valhalla_tiles.tar. docker compose serves that directory.
source "$(dirname "$0")/config.sh"
require_docker
shopt -s nullglob
regions=()
admins=()
for f in "$DATA_DIR"/osm/*.osm.pbf; do
  case "$f" in *-admins.osm.pbf) admins+=("$f") ;; *) regions+=("$f") ;; esac
done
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
