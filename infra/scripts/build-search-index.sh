#!/usr/bin/env bash
# Step 5 (optional): place-search index for instant suggestions in the web app,
# plus a road-features index (speed cameras, tolls, services, exits, parking…).
# Extracts named places, POIs, stations and roads from the regional clip.
source "$(dirname "$0")/config.sh"
[[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-region.sh first"
mkdir -p "$DATA_DIR/search" "$DATA_DIR/tmp"
log "filtering named features"
# Named commercial / office / institutional features and named areas, for nodes,
# ways and relations alike: a business, tech or industrial park, a company HQ or
# a named building is just as often mapped as an area or relation as a node.
# build_search_index.py requires a name (or an address), so unnamed buildings and landuse (the
# bulk of these keys) are dropped there and never reach the index.
osmium tags-filter --overwrite -o "/data/tmp/named.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  nwr/place,amenity,shop,tourism,historic,leisure,office,man_made,healthcare,craft,aeroway,addr:housenumber \
  n/railway,station,public_transport \
  wr/building wr/landuse=commercial,retail,industrial \
  w/highway=motorway,trunk,primary,secondary,tertiary,residential,unclassified,living_street
osmium export --overwrite -f geojsonseq -o "/data/tmp/named.geojsonseq" "/data/tmp/named.osm.pbf"
python3 -I "$(dirname "$0")/build_search_index.py" "$DATA_DIR/tmp/named.geojsonseq" "$DATA_DIR/search/$REGION.json" "$REGION"
rm -f "$DATA_DIR/tmp/named.osm.pbf" "$DATA_DIR/tmp/named.geojsonseq"

log "extracting road features (cameras, tolls, services, exits, parking, fuel, charging, signals, average-speed zones, closed lanes, landmarks, station gates, footbridges and steps, border gateways)"
# Toilets, food, shops and hotels are read only for what a service area offers
# (build_features_index.py keeps those inside one and writes no rows for them).
# Ways with per-lane access (access:lanes, bus:lanes, hov:lanes…: build_features_index.LANE_KEYS)
# become "lane_closed" rows for the lane view's ✕.
osmium tags-filter --overwrite -o "/data/tmp/features.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  n/highway=speed_camera,motorway_junction,traffic_signals n/crossing=traffic_signals nw/barrier=toll_booth n/enforcement=maxspeed,average_speed \
  nwr/highway=services,rest_area nwr/amenity=parking,fuel,charging_station \
  nwr/amenity=toilets,restaurant,fast_food,cafe,food_court nwr/shop nwr/tourism=hotel,motel \
  nwr/amenity=bank,atm,place_of_worship,hospital,school,college,university,police,post_office nwr/railway=station \
  n/railway=subway_entrance,level_crossing,crossing w/highway=steps \
  w/motorcar:lanes w/motor_vehicle:lanes w/vehicle:lanes w/access:lanes w/bus:lanes w/psv:lanes w/hov:lanes \
  w/motorcar:lanes:forward w/motor_vehicle:lanes:forward w/vehicle:lanes:forward w/access:lanes:forward w/bus:lanes:forward w/psv:lanes:forward w/hov:lanes:forward \
  w/motorcar:lanes:backward w/motor_vehicle:lanes:backward w/vehicle:lanes:backward w/access:lanes:backward w/bus:lanes:backward w/psv:lanes:backward w/hov:lanes:backward
osmium export --overwrite -f geojsonseq -o "/data/tmp/features.geojsonseq" "/data/tmp/features.osm.pbf"
# Footbridges and underpasses: footways and paths on a bridge or in a tunnel. tags-filter ORs its
# expressions, so two passes make the AND (a bridge, then a walkway among those).
osmium tags-filter --overwrite -o "/data/tmp/walk-bridges.osm.pbf" "/data/osm/$REGION.osm.pbf" w/bridge w/tunnel
osmium tags-filter --overwrite -o "/data/tmp/walk.osm.pbf" "/data/tmp/walk-bridges.osm.pbf" w/highway=footway,path,pedestrian,cycleway,corridor
osmium export --overwrite -f geojsonseq -o "/data/tmp/walk.geojsonseq" "/data/tmp/walk.osm.pbf"
cat "$DATA_DIR/tmp/walk.geojsonseq" >> "$DATA_DIR/tmp/features.geojsonseq"
# Average-speed check zones are relations (type=enforcement), which osmium export leaves out:
# they go to the builder as OSM XML with their members (from, to, device nodes).
osmium tags-filter --overwrite -o "/data/tmp/enforcement.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  r/type=enforcement
osmium cat --overwrite -f osm -o "/data/tmp/enforcement.osm" "/data/tmp/enforcement.osm.pbf"
# Border gateways (border_gateways.py): where major roads cross the region's boundary, so a trip
# between two downloaded regions can be routed in parts and joined on a road both have. The
# boundary is the region's polygon when the profile has one, else its bounding box.
osmium tags-filter --overwrite -o "/data/tmp/gateway-ways.osm.pbf" "/data/osm/$REGION.osm.pbf" \
  w/highway=motorway,trunk,primary,secondary,tertiary
osmium export --overwrite -f geojsonseq -o "/data/tmp/gateway-ways.geojsonseq" "/data/tmp/gateway-ways.osm.pbf"
python3 -I "$(dirname "$0")/border_gateways.py" "$DATA_DIR/tmp/gateway-ways.geojsonseq" "$DATA_DIR/tmp/gateways.json" \
  --poly "${OSM_CLIP_POLY:-}" --bbox="$BBOX"
python3 -I "$(dirname "$0")/build_features_index.py" "$DATA_DIR/tmp/features.geojsonseq" "$DATA_DIR/search/$REGION-features.json" "$DATA_DIR/tmp/enforcement.osm" "$DATA_DIR/tmp/gateways.json"
rm -f "$DATA_DIR/tmp/walk-bridges.osm.pbf" "$DATA_DIR/tmp/walk.osm.pbf" "$DATA_DIR/tmp/walk.geojsonseq"
rm -f "$DATA_DIR/tmp/features.osm.pbf" "$DATA_DIR/tmp/features.geojsonseq" "$DATA_DIR/tmp/enforcement.osm.pbf" "$DATA_DIR/tmp/enforcement.osm" \
  "$DATA_DIR/tmp/gateway-ways.osm.pbf" "$DATA_DIR/tmp/gateway-ways.geojsonseq" "$DATA_DIR/tmp/gateways.json"
ls -lh "$DATA_DIR/search/" >&2
