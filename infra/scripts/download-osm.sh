#!/usr/bin/env bash
# Step 1: download OpenStreetMap data covering the region (REGION=<profile>).
#
# Default: the Geofabrik extract named in the region profile. Some cloud egress
# ranges cannot reach download.geofabrik.de, so with OSM_SOURCE=auto we fall
# back to OpenStreetMap France's extracts (OSMFR_PATHS), merged when there are
# several. Either way the result is $SOURCE_PBF.
source "$(dirname "$0")/config.sh"

# md5_ok FILE URL — true when URL.md5 matches FILE (or no checksum is published).
md5_ok() {
  local remote
  remote="$(curl -fsSL "$2.md5" 2>/dev/null | cut -d' ' -f1)" || return 0
  [[ -z "$remote" ]] && return 0
  [[ "$remote" == "$(md5sum "$1" | cut -d' ' -f1)" ]] || return 1
  log "md5 ok: $(basename "$1")"
}

# recent_ok DEST — true when DEST was downloaded and verified less than
# OSM_MAX_AGE_DAYS days ago (default 0: never) and still matches the checksum
# recorded then (DEST.md5). Geofabrik republishes extracts daily, so a file
# restored from a CI cache never matches today's published md5; within the
# age limit it is used as it is.
recent_ok() {
  local dest="$1" days="${OSM_MAX_AGE_DAYS:-0}"
  [[ "$days" =~ ^[0-9]+$ && "$days" -gt 0 && -s "$dest" && -s "$dest.md5" ]] || return 1
  [[ -n "$(find "$dest" -mtime -"$days" 2>/dev/null)" ]] || return 1
  [[ "$(cut -d' ' -f1 "$dest.md5")" == "$(md5sum "$dest" | cut -d' ' -f1)" ]] || return 1
  log "using $(basename "$dest") from $(date -u -r "$dest" +%Y-%m-%d) (less than $days days old, md5 ok)"
}

# fetch URL DEST — download (or reuse) DEST and check it against the published
# md5. A reused file that no longer matches is an older extract (e.g. restored
# from a CI cache): fetch it again once. The verified md5 is kept in DEST.md5.
fetch() {
  local url="$1" dest="$2"
  recent_ok "$dest" && return 0
  download "$url" "$dest" || return 1
  if ! md5_ok "$dest" "$url"; then
    log "$(basename "$dest") is stale or damaged, downloading again"
    rm -f "$dest"
    download "$url" "$dest" || return 1
    md5_ok "$dest" "$url" || die "md5 mismatch for $dest"
  fi
  md5sum "$dest" > "$dest.md5"
}

# source_file URL — local name of a downloaded extract: its host and path, so
# extracts with the same file name (Geofabrik's georgia-latest.osm.pbf, the
# country, and us/georgia-latest.osm.pbf, the state) never share a file.
source_file() {
  local u="${1#*://}"
  printf 'osm-%s\n' "${u//\//_}"
}

from_geofabrik() {
  local f
  f="$SOURCES_DIR/$(source_file "$OSM_EXTRACT_URL")"
  # Subshell: download() exits on failure, which must only end this attempt.
  ( fetch "$OSM_EXTRACT_URL" "$f" ) || return 1
  ln -sf "$(basename "$f")" "$SOURCE_PBF"
  echo geofabrik > "$SOURCE_PBF.txt"
}

from_osmfr() {
  [[ -n "$OSMFR_PATHS" ]] || die "no OSMFR_PATHS in the region profile"
  local inputs=()
  for path in $OSMFR_PATHS; do
    local f="$SOURCES_DIR/osmfr-${path//\//_}.osm.pbf"
    fetch "$OSMFR_BASE_URL/$path.osm.pbf" "$f"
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
  # Keep a data timestamp in the header (the oldest input's): it becomes the
  # pack version (see clip-region.sh and package-region.sh).
  local f ts dates=() header=()
  for f in "${inputs[@]}"; do
    ts="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$f" 2>/dev/null || true)"
    if [[ -n "$ts" ]]; then dates+=("$ts"); fi
  done
  if [[ ${#dates[@]} -gt 0 ]]; then
    header=(--output-header="osmosis_replication_timestamp=$(printf '%s\n' "${dates[@]}" | sort | head -1)")
  fi
  osmium time-filter --overwrite "${header[@]}" -o "/data/sources/$(basename "$SOURCE_PBF")" /data/sources/merged.osh.pbf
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
ts="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "/data/sources/$(basename "$(readlink -f "$SOURCE_PBF")")" 2>/dev/null || true)"
log "source extract: $SOURCE_PBF ($(cat "$SOURCE_PBF.txt"), data timestamp ${ts:-unknown})"
