#!/usr/bin/env bash
# Step 2: clip the source extract to the region bounding box (BBOX).
source "$(dirname "$0")/config.sh"
[[ -s "$SOURCE_PBF" ]] || die "missing $SOURCE_PBF — run download-osm.sh first"

mkdir -p "$(dirname "$REGION_PBF")"
log "clipping to $BBOX → $REGION_PBF"
# "smart" keeps complete ways and multipolygons that cross the box edge, so roads
# and landuse are not cut mid-way; boundary relations are completed as well so
# Valhalla can build its admin table (driving side, country access rules).
# The source's data timestamp is kept in the clip header: package-region.sh
# uses it as the pack version.
osmium extract --bbox "$BBOX" --strategy smart -S types=multipolygon,boundary \
  --output-header='osmosis_replication_timestamp!' \
  --overwrite -o "/data/osm/$REGION.osm.pbf" "/data/sources/$(basename "$(readlink -f "$SOURCE_PBF")")"
osmium fileinfo -e "/data/osm/$REGION.osm.pbf" | grep -E "Bounding|Number of (nodes|ways|relations)" >&2 || true
