#!/usr/bin/env bash
# Step 3c (MAP_FLYOVER_DECKS=1, config.sh, the default; build-pmtiles.sh runs it):
# adds the raised road bridges of the region's OSM clip as deck polygons, the
# "flyover_deck" layer of the z14 tiles in $PMTILES_OUT, for the style's
# extruded flyover decks (flyover_decks.py; infra/README.md, "Flyover decks").
source "$(dirname "$0")/config.sh"
here="$(dirname "$0")"
[[ -s "$PMTILES_OUT" ]] || die "missing $PMTILES_OUT — run build-pmtiles.sh"
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-region.sh first"
mkdir -p "$DATA_DIR/tmp"
# Bridges first (few ways), then the road classes a flyover carries; the other
# rules (layer, length, width) are flyover_decks.py's.
osmium tags-filter --overwrite -o "/data/tmp/$REGION-bridges.osm.pbf" "/data/osm/$REGION.osm.pbf" w/bridge
osmium tags-filter --overwrite -o "/data/tmp/$REGION-bridge-roads.osm.pbf" "/data/tmp/$REGION-bridges.osm.pbf" \
  w/highway=motorway,motorway_link,trunk,trunk_link,primary,primary_link,secondary,secondary_link,tertiary,tertiary_link
osmium export --overwrite --geometry-types=linestring -f geojsonseq \
  -o "/data/tmp/$REGION-bridges.geojsonseq" "/data/tmp/$REGION-bridge-roads.osm.pbf"
tmp="$DATA_DIR/tmp/$REGION"
python3 -I "$here/flyover_decks.py" add "$PMTILES_OUT" "$tmp-bridges.geojsonseq" "$PMTILES_OUT.decks"
mv -f "$PMTILES_OUT.decks" "$PMTILES_OUT"
rm -f "$tmp-bridges.osm.pbf" "$tmp-bridge-roads.osm.pbf" "$tmp-bridges.geojsonseq"
