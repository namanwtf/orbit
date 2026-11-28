#!/usr/bin/env bash
# Step 1: download OpenStreetMap data covering the region (REGION=<profile>).
#
# Default: the Geofabrik extract named in the region profile. Some cloud egress
# ranges cannot reach download.geofabrik.de, so with OSM_SOURCE=auto we fall
# back to OpenStreetMap France's extracts (OSMFR_PATHS), merged when there are
# several. Either way the result is $SOURCE_PBF.
source "$(dirname "$0")/config.sh"

verify_md5() { # file url
  local remote
  remote="$(curl -fsSL "$2.md5" 2>/dev/null | cut -d' ' -f1)" || return 0
  [[ -z "$remote" ]] && return 0
  [[ "$remote" == "$(md5sum "$1" | cut -d' ' -f1)" ]] || die "md5 mismatch for $1 (delete it and re-run)"
  log "md5 ok: $(basename "$1")"
}

from_geofabrik() {
  local f
  f="$SOURCES_DIR/$(basename "$OSM_EXTRACT_URL")"
  ( download "$OSM_EXTRACT_URL" "$f" ) || return 1
  verify_md5 "$f" "$OSM_EXTRACT_URL"
  ln -sf "$(basename "$f")" "$SOURCE_PBF"
  echo geofabrik > "$SOURCE_PBF.txt"
}

from_osmfr() {
  [[ -n "$OSMFR_PATHS" ]] || die "no OSMFR_PATHS in the region profile"
  local inputs=()
  for path in $OSMFR_PATHS; do
    local f="$SOURCES_DIR/osmfr-${path//\//_}.osm.pbf"
    download "$OSMFR_BASE_URL/$path.osm.pbf" "$f"
    verify_md5 "$f" "$OSMFR_BASE_URL/$path.osm.pbf"
    inputs+=("/data/sources/$(basename "$f")")
  done
  if [[ ${#inputs[@]} -eq 1 ]]; then
    ln -sf "$(basename "${inputs[0]}")" "$SOURCE_PBF"
    echo osmfr > "$SOURCE_PBF.txt"
    return
  fi
  log "merging ${#inputs[@]} extracts"
  rm -f "$SOURCE_PBF"
  # The state extracts overlap at their borders and may come from different
  # days, so the same node can appear in two versions. Merge as a "history"
  # file, then take a snapshot that keeps only the newest version of each object.
  osmium merge --overwrite -o /data/sources/merged.osh.pbf "${inputs[@]}"
  osmium time-filter --overwrite -o "/data/sources/$(basename "$SOURCE_PBF")" /data/sources/merged.osh.pbf
  rm -f "$SOURCES_DIR/merged.osh.pbf"
  echo osmfr > "$SOURCE_PBF.txt"
}

mkdir -p "$SOURCES_DIR"
case "$OSM_SOURCE" in
  geofabrik) from_geofabrik || die "Geofabrik download failed (try OSM_SOURCE=osmfr)" ;;
  osmfr)     from_osmfr ;;
  auto)      from_geofabrik || { log "Geofabrik unreachable, falling back to openstreetmap.fr"; from_osmfr; } ;;
  *)         die "unknown OSM_SOURCE=$OSM_SOURCE" ;;
esac
log "source extract: $SOURCE_PBF ($(cat "$SOURCE_PBF.txt"))"
