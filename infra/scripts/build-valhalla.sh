#!/usr/bin/env bash
# Step 4: build Valhalla routing tiles for the region.
#
# Runs the Valhalla tools from the official image directly (rather than the
# image's auto-build entrypoint) so that admins come from the all-India
# boundary extract while the road graph comes from the regional clip.
# Output in $VALHALLA_DIR: valhalla.json, admins.sqlite, timezones.sqlite,
# valhalla_tiles/ and valhalla_tiles.tar. docker compose serves that directory.
source "$(dirname "$0")/config.sh"
require_docker
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-ncr.sh first"
[[ -s "$ADMIN_PBF" ]]  || die "missing $ADMIN_PBF — run prepare-admins.sh first"

mkdir -p "$VALHALLA_DIR"
rm -rf "$VALHALLA_DIR/valhalla_tiles" "$VALHALLA_DIR/valhalla_tiles.tar"
cp "$REGION_PBF" "$VALHALLA_DIR/region.osm.pbf"
cp "$ADMIN_PBF"  "$VALHALLA_DIR/admins.osm.pbf"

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
echo "== admins"; valhalla_build_admins -c valhalla.json admins.osm.pbf
if [ "$BUILD_TIMEZONES" = 1 ]; then
  echo "== timezones (downloads timezone-boundary-builder from GitHub)"
  valhalla_build_timezones > timezones.sqlite
fi
echo "== tiles"; valhalla_build_tiles -c valhalla.json region.osm.pbf
echo "== tar";   valhalla_build_extract -c valhalla.json -v --overwrite
rm -f region.osm.pbf admins.osm.pbf
'
ls -lh "$VALHALLA_DIR" >&2
