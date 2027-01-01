#!/usr/bin/env bash
# Step 2b: build a small admin-boundary extract for Valhalla's admin database,
# which gives every road its country rules: driving side, whether junctions are
# named (Japan), default access (e.g. no bicycles on motorways), country code.
#
# Valhalla only uses complete country polygons, and regional extracts almost
# never have one (the Netherlands, India, Japan, Brazil all reach islands or
# disputed areas outside the extract). Without one, Valhalla 3.9 marks every
# road as LEFT-hand traffic. So when the region profile names its country
# (COUNTRY + COUNTRY_NAME), the extract gets:
#   - state/province polygons (admin_level 4) from the admin source, and
#   - a stand-in country polygon around the region and those states
#     (country_boundary.py), tagged with the ISO code and the English name
#     Valhalla matches its country rules on.
# ADMIN_COUNTRY / ADMIN_COUNTRY_NAME (default: COUNTRY / COUNTRY_NAME) name the
# stand-in's country when it differs from the region's manifest country, e.g.
# one country for an extract of several that drive on the same side.
# Without COUNTRY, real admin_level 2 and 4 polygons are used (only right when
# the admin source contains complete countries).
#
# Admin source (ADMIN_SOURCE_URL in config.sh): empty = the regional clip (the
# default; clip-region.sh completes boundary relations), "source" = the full
# source extract, or a URL of a wider extract.
#
# WORLDVIEW (config.sh) picks which worldview's boundaries the admin database
# represents, so the country attribution Valhalla bakes in agrees with the
# borders the map draws for the same worldview (worldview.py, which shares its
# vocabulary with apps/web/src/map/style.ts). The default, `local`, is the
# boundaries OpenStreetMap records on the ground and leaves this step unchanged.
# A single-country stand-in (ADMIN_COUNTRY) makes a pack one country, so its
# attribution is the same for every worldview. The india/neutral views over
# real, multi-country polygons need country polygons derived from the world
# base, which this step does not build yet (docs/data-sources.md, "Still to do").
#
# With REUSE_ADMINS=1 an existing admin extract is kept as is (handy with a
# multi-GB ADMIN_SOURCE_URL).
source "$(dirname "$0")/config.sh"
wv_py="$(dirname "$0")/worldview.py"
WORLDVIEW="$(python3 -I "$wv_py" normalize "${WORLDVIEW:-}")" || die "set WORLDVIEW to local, india or neutral"
wv_standin=0
[[ -n "$ADMIN_COUNTRY" ]] && wv_standin=1
if [[ "$(python3 -I "$wv_py" plan --worldview "$WORLDVIEW" --standin "$wv_standin" --get supported)" != 1 ]]; then
  die "WORLDVIEW=$WORLDVIEW admin build: $(python3 -I "$wv_py" plan --worldview "$WORLDVIEW" --standin "$wv_standin" --get reason)"
fi
log "worldview: $WORLDVIEW (admin boundary source: $(python3 -I "$wv_py" plan --worldview "$WORLDVIEW" --standin "$wv_standin" --get boundary_source))"
if [[ "${REUSE_ADMINS:-0}" == 1 && -s "$ADMIN_PBF" ]]; then
  log "reusing $(basename "$ADMIN_PBF") (REUSE_ADMINS=1)"
  exit 0
fi
case "$ADMIN_SOURCE_URL" in
  "")
    [[ -s "$REGION_PBF" ]] || die "missing $REGION_PBF — run clip-region.sh first"
    src_in="/data/osm/$REGION.osm.pbf" ;;
  source)
    [[ -s "$SOURCE_PBF" ]] || die "missing $SOURCE_PBF — run download-osm.sh first"
    src_in="/data/sources/$(basename "$(readlink -f "$SOURCE_PBF")")" ;;
  *)
    src="$SOURCES_DIR/$(basename "$ADMIN_SOURCE_URL")"
    download "$ADMIN_SOURCE_URL" "$src"
    src_in="/data/sources/$(basename "$src")" ;;
esac
mkdir -p "$(dirname "$ADMIN_PBF")" "$DATA_DIR/tmp"
states="$REGION-admin-states.osm.pbf"
country="$REGION-admin-country.osm"
if [[ -n "$ADMIN_COUNTRY" ]]; then
  [[ -n "$ADMIN_COUNTRY_NAME" ]] || die "set COUNTRY_NAME (English name, as in Valhalla's admin rules) next to COUNTRY=$ADMIN_COUNTRY"
  levels=4
else
  log "no COUNTRY (or ADMIN_COUNTRY) in the region profile: using real country polygons (Valhalla skips incomplete ones)"
  levels=2,4
fi
log "filtering admin_level $levels boundaries"
# tags-filter keeps the matching relations plus every way/node they reference.
osmium tags-filter --overwrite -o "/data/tmp/$states" "$src_in" "r/admin_level=$levels"
if [[ -n "$ADMIN_COUNTRY" ]]; then
  # Cover the region and every state polygon, so states get the country as
  # their parent (and inherit its driving side).
  boxes=(--bbox="$BBOX")
  extent="$(osmium fileinfo -e -g data.bbox "/data/tmp/$states" | tr -d '()')"
  if [[ "$extent" =~ ^-?[0-9.]+,-?[0-9.]+,-?[0-9.]+,-?[0-9.]+$ ]]; then boxes+=(--bbox="$extent"); fi
  python3 -I "$(dirname "$0")/country_boundary.py" --iso "$ADMIN_COUNTRY" --name "$ADMIN_COUNTRY_NAME" \
    "${boxes[@]}" "$DATA_DIR/tmp/$country"
  osmium merge --overwrite -o "/data/osm/$(basename "$ADMIN_PBF")" "/data/tmp/$states" "/data/tmp/$country"
  rm -f "$DATA_DIR/tmp/$states" "$DATA_DIR/tmp/$country"
else
  mv -f "$DATA_DIR/tmp/$states" "$ADMIN_PBF"
fi
log "admins → $ADMIN_PBF"
ls -lh "$ADMIN_PBF" >&2
