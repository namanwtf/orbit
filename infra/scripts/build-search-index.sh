#!/usr/bin/env bash
# Step 5 (optional): place-search index for instant suggestions in the web app,
# plus a road-features index (speed cameras, tolls, services, exits, parking…).
# Extracts named places, POIs, stations and roads from the regional clip.
source "$(dirname "$0")/config.sh"
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-region.sh first"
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

log "extracting road features (cameras, tolls, services, exits, parking, fuel, charging, signals, average-speed zones)"
# Toilets, food, shops and hotels are read only for what a service area offers
# (build_features_index.py keeps those inside one and writes no rows for them).
osmium tags-filter --overwrite -o "/data/tmp/features.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  n/highway=speed_camera,motorway_junction,traffic_signals n/crossing=traffic_signals nw/barrier=toll_booth n/enforcement=maxspeed,average_speed \
  nwr/highway=services,rest_area nwr/amenity=parking,fuel,charging_station \
  nwr/amenity=toilets,restaurant,fast_food,cafe,food_court nwr/shop nwr/tourism=hotel,motel
osmium export --overwrite -f geojsonseq -o "/data/tmp/features.geojsonseq" "/data/tmp/features.osm.pbf"
# Average-speed check zones are relations (type=enforcement), which osmium export leaves out:
# they go to the builder as OSM XML with their members (from, to, device nodes).
osmium tags-filter --overwrite -o "/data/tmp/enforcement.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  r/type=enforcement
osmium cat --overwrite -f osm -o "/data/tmp/enforcement.osm" "/data/tmp/enforcement.osm.pbf"
python3 -I "$(dirname "$0")/build_features_index.py" "$DATA_DIR/tmp/features.geojsonseq" "$DATA_DIR/search/$REGION-features.json" "$DATA_DIR/tmp/enforcement.osm"
rm -f "$DATA_DIR/tmp/features.osm.pbf" "$DATA_DIR/tmp/features.geojsonseq" "$DATA_DIR/tmp/enforcement.osm.pbf" "$DATA_DIR/tmp/enforcement.osm"
ls -lh "$DATA_DIR/search/" >&2
