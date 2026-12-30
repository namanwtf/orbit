#!/usr/bin/env bash
# Step 2: clip the source extract to the region: along its boundary polygon
# (OSM_CLIP_POLY) when the profile has one, otherwise to its bounding box
# (BBOX). With CLIP=0 (world-catalog profiles: the source extract is the
# region) the region's own extract is used as it is, hard-linked (or copied)
# into place; a fallback source (download-osm.sh: its parent extract, or an
# openstreetmap.fr extract that contains the region) is cut along the
# region's polygon, so the pack covers the same area as its own extract would.
# Writes what the clip was made from to data/osm/<id>.source (fallback=0/1,
# clip=none/polygon/bbox, url=… lines) for package-region.sh. The source the
# profile names as the region's own (OSM_PRIMARY: its Geofabrik extract, or
# openstreetmap.fr's OSMFR_PATHS) is not a fallback.
#
# The clip must hold the region (region_checks.py clip): nodes and ways, whose
# data spans at least CLIP_MIN_COVER of BBOX's width and height. A clip that
# does not is deleted and the step fails: a source extract that misses the
# region, or most of it, never becomes a pack. The region's own extract used
# as it is (clip=none) is only held to nodes and ways inside BBOX: its provider
# cut it along the polygon BBOX comes from, so it cannot miss part of the
# region, and an island country's box is mostly sea (Nauru's data spans 9 % of
# its box west to east).
source "$(dirname "$0")/config.sh"
[[ -s "$SOURCE_PBF" ]] || die "missing $SOURCE_PBF — run download-osm.sh first"

mkdir -p "$(dirname "$REGION_PBF")"
via="$(cat "$SOURCE_PBF.txt" 2>/dev/null || true)"
urls=()
if [[ -s "$SOURCE_PBF.urls" ]]; then mapfile -t urls < "$SOURCE_PBF.urls"; fi
# The region's own extract: downloaded from the profile's URL (also when
# OSM_SOURCE=osmfr fetched the very same file for an openstreetmap.fr region),
# or openstreetmap.fr's extracts when the profile makes them its source
# (OSM_PRIMARY=osmfr: Delhi NCR, which Geofabrik splits across two zones).
own=1
if [[ "$via" == osmfr || "$via" == parent ]]; then
  own=0
  if [[ ${#urls[@]} -eq 1 && "${urls[0]}" == "$OSM_EXTRACT_URL" ]]; then own=1; fi
  if [[ "$via" == osmfr && "$OSM_PRIMARY" == osmfr ]]; then own=1; fi
elif [[ "$via" == geofabrik && "$OSM_PRIMARY" == osmfr ]]; then
  own=0  # the Geofabrik extract, asked for explicitly (OSM_SOURCE=geofabrik)
fi
info="$DATA_DIR/osm/$REGION.source"
src_in="/data/sources/$(basename "$(readlink -f "$SOURCE_PBF")")"
fallback=$((1 - own))

if [[ "$CLIP" == 0 && "$own" == 1 ]]; then
  how=none
elif [[ -n "$OSM_CLIP_POLY" && -s "$OSM_CLIP_POLY" ]]; then
  how=polygon
elif [[ "$CLIP" == 0 && "$via" == osmfr ]]; then
  die "the source is an openstreetmap.fr extract, but the region's polygon (OSM_CLIP_POLY=${OSM_CLIP_POLY:-}) is missing, so it cannot be cut to the region's borders: rebuild the world catalog (world_catalog.py build)"
else
  how=bbox
fi

rm -f "$info"
case "$how" in
  none)
    src="$(readlink -f "$SOURCE_PBF")"
    log "CLIP=0: the source extract is the region → $REGION_PBF"
    rm -f "$REGION_PBF"
    # Same inode (or a copy with the same time): BUILD=auto sees it as up to date.
    ln "$src" "$REGION_PBF" 2>/dev/null || cp -p "$src" "$REGION_PBF"
    ;;
  polygon | bbox)
    if [[ "$CLIP" == 0 ]]; then
      log "the source is a fallback ($via) extract, the region's own could not be downloaded: cutting the region out of it"
    fi
    area=(--bbox "$BBOX")
    if [[ "$how" == polygon ]]; then
      # Under data/ (osmium may run in a container that only sees /data).
      cp -f "$OSM_CLIP_POLY" "$DATA_DIR/osm/$REGION.poly"
      area=(--polygon "/data/osm/$REGION.poly")
      log "clipping to the region's polygon ($(basename "$OSM_CLIP_POLY")) → $REGION_PBF"
    else
      log "clipping to BBOX $BBOX → $REGION_PBF"
    fi
    # "smart" keeps complete ways and multipolygons that cross the edge, so
    # roads and landuse are not cut mid-way; boundary relations are completed
    # as well so Valhalla can build its admin table (driving side, country
    # access rules). The source's data timestamp is kept in the clip header:
    # package-region.sh uses it as the pack version.
    osmium extract "${area[@]}" --strategy smart -S types=multipolygon,boundary \
      --output-header='osmosis_replication_timestamp!' \
      --overwrite -o "/data/osm/$REGION.osm.pbf" "$src_in"
    ;;
esac
{
  echo "fallback=$fallback"
  echo "clip=$how"
  for u in "${urls[@]}"; do echo "url=$u"; done
} > "$info"
if [[ "$fallback" == 1 ]]; then
  log "built from a fallback source ($via: ${urls[*]:-unknown}), clipped by $how"
fi
own_extract=()
if [[ "$how" == none ]]; then own_extract=(--own-extract); fi
if ! osmium fileinfo -e -j "/data/osm/$REGION.osm.pbf" |
  python3 -I "$(dirname "$0")/region_checks.py" clip --bbox="$BBOX" --min-cover "$CLIP_MIN_COVER" "${own_extract[@]}" -; then
  rm -f "$REGION_PBF" "$info"
  die "the clip of $REGION does not hold the region (above): the source extract (${urls[*]:-$via}) misses it or most of it"
fi
