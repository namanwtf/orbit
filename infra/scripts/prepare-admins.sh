#!/usr/bin/env bash
# Step 2b: build a small admin-boundary extract (country + state polygons) for
# Valhalla's admin database. See ADMIN_SOURCE_URL in config.sh for why.
source "$(dirname "$0")/config.sh"
src="$SOURCES_DIR/$(basename "$ADMIN_SOURCE_URL")"
download "$ADMIN_SOURCE_URL" "$src"
mkdir -p "$(dirname "$ADMIN_PBF")"
log "filtering admin_level 2/4 boundaries → $ADMIN_PBF"
# tags-filter keeps the matching relations plus every way/node they reference.
osmium tags-filter --overwrite -o "/data/osm/$(basename "$ADMIN_PBF")" \
  "/data/sources/$(basename "$src")" r/admin_level=2,4
ls -lh "$ADMIN_PBF" >&2
