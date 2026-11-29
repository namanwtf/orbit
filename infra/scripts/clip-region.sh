#!/usr/bin/env bash
# Step 2: clip the source extract to the region bounding box (BBOX).
# With CLIP=0 (world-catalog profiles: the source extract is the region) the
# extract is used as it is, hard-linked (or copied) into place.
source "$(dirname "$0")/config.sh"
[[ -s "$SOURCE_PBF" ]] || die "missing $SOURCE_PBF — run download-osm.sh first"

mkdir -p "$(dirname "$REGION_PBF")"
# download-osm.sh fell back to the region's parent extract (world-catalog
# regions whose own extract could not be downloaded): cut the box out of it.
if [[ "$CLIP" == 0 && "$(cat "$SOURCE_PBF.txt" 2>/dev/null || true)" == parent ]]; then
  log "the source is the region's parent extract (its own could not be downloaded): clipping to BBOX"
  CLIP=1
fi
if [[ "$CLIP" == 0 ]]; then
  src="$(readlink -f "$SOURCE_PBF")"
  log "CLIP=0: the source extract is the region → $REGION_PBF"
  rm -f "$REGION_PBF"
  # Same inode (or a copy with the same time): BUILD=auto sees it as up to date.
  ln "$src" "$REGION_PBF" 2>/dev/null || cp -p "$src" "$REGION_PBF"
  osmium fileinfo -e "/data/osm/$REGION.osm.pbf" | grep -E "Bounding|Number of (nodes|ways|relations)" >&2 || true
  exit 0
fi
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
