#!/usr/bin/env bash
# Step 2b: build a small admin-boundary extract (country + state polygons) for
# Valhalla's admin database (driving side, country rules). See ADMIN_SOURCE_URL
# in config.sh; empty means the regional clip is used.
source "$(dirname "$0")/config.sh"
if [[ -n "$ADMIN_SOURCE_URL" ]]; then
  src="$SOURCES_DIR/$(basename "$ADMIN_SOURCE_URL")"
  download "$ADMIN_SOURCE_URL" "$src"
  src_in="/data/sources/$(basename "$src")"
else
  [[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-region.sh first"
  src_in="/data/osm/$REGION.osm.pbf"
fi
mkdir -p "$(dirname "$ADMIN_PBF")"
log "filtering admin_level 2/4 boundaries → $ADMIN_PBF"
# tags-filter keeps the matching relations plus every way/node they reference.
osmium tags-filter --overwrite -o "/data/osm/$(basename "$ADMIN_PBF")" \
  "$src_in" r/admin_level=2,4
ls -lh "$ADMIN_PBF" >&2
