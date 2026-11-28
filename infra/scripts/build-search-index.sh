#!/usr/bin/env bash
# Step 5 (optional): place-search index for instant suggestions in the web app.
# Extracts named places, POIs, stations and roads from the regional clip.
source "$(dirname "$0")/config.sh"
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-ncr.sh first"
mkdir -p "$DATA_DIR/search" "$DATA_DIR/tmp"
log "filtering named features"
osmium tags-filter --overwrite -o "/data/tmp/named.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  n/place,amenity,shop,tourism,historic,railway,station,public_transport,aeroway,office \
  w/place,amenity,shop,tourism,historic,aeroway,leisure,building=retail,building=office,building=commercial \
  w/highway=motorway,trunk,primary,secondary,tertiary,residential,unclassified,living_street \
  r/place,amenity,tourism,leisure,aeroway
osmium export --overwrite -f geojsonseq -o "/data/tmp/named.geojsonseq" "/data/tmp/named.osm.pbf"
python3 -I "$(dirname "$0")/build_search_index.py" "$DATA_DIR/tmp/named.geojsonseq" "$DATA_DIR/search/$REGION.json" "$REGION"
rm -f "$DATA_DIR/tmp/named.osm.pbf" "$DATA_DIR/tmp/named.geojsonseq"
ls -lh "$DATA_DIR/search/$REGION.json" >&2
