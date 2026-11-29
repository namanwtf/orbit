#!/usr/bin/env bash
# Step 1: download OpenStreetMap data covering the region (REGION=<profile>).
#
# Default (OSM_SOURCE=auto): the extract named in the region profile
# (OSM_EXTRACT_URL, a Geofabrik one for most profiles). Downloads retry with
# exponential backoff (DOWNLOAD_ATTEMPTS, see config.sh). Some cloud egress
# ranges cannot reach download.geofabrik.de for long stretches, so when the
# extract still cannot be downloaded the fallbacks in OSM_FALLBACK are tried
# in order:
#   parent  the region's parent extract (OSM_PARENT_EXTRACT_URL), only when a
#           verified copy is already on disk; nothing is downloaded.
#   osmfr   OpenStreetMap France's extracts, with the same backoff:
#           hand-written profiles merge the extracts in OSMFR_PATHS;
#           world-catalog profiles take the first of OSMFR_CANDIDATES
#           (smallest first: a same-named sub-region, then the country) whose
#           polygon (openstreetmap.fr's <path>.poly) contains the region's own
#           polygon (OSM_CLIP_POLY), checked before the extract is downloaded,
#           and clip-region.sh then cuts the region out of it along that
#           polygon: the pack covers the same area as from Geofabrik.
# When every source fails the script stops with one message naming them.
# OSM_SOURCE=geofabrik uses the profile's extract only, OSM_SOURCE=osmfr goes
# to openstreetmap.fr straight away (a rerun while Geofabrik refuses the
# machine). Either way the result is $SOURCE_PBF, with what it was made from
# in $SOURCE_PBF.txt (geofabrik = the profile's own extract, parent, osmfr)
# and the URLs used in $SOURCE_PBF.urls (package-region.sh records them in
# the pack's manifest entry).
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
# recorded then (DEST.md5). Geofabrik and openstreetmap.fr republish extracts
# daily, so a file restored from a CI cache never matches today's published
# md5; within the age limit it is used as it is.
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

# record KIND URL… — what $SOURCE_PBF was made from.
record() {
  local kind="$1"
  shift
  echo "$kind" > "$SOURCE_PBF.txt"
  printf '%s\n' "$@" > "$SOURCE_PBF.urls"
}

# Every function below returns 1 on failure (they run in subshells and
# conditions, where `set -e` does not stop them).
from_geofabrik() {
  local f
  f="$SOURCES_DIR/$(source_file "$OSM_EXTRACT_URL")"
  # Subshell: download() exits on failure, which must only end this attempt.
  ( fetch "$OSM_EXTRACT_URL" "$f" ) || return 1
  ln -sf "$(basename "$f")" "$SOURCE_PBF"
  record geofabrik "$OSM_EXTRACT_URL"
}

# from_cached_parent — the region's parent extract (OSM_PARENT_EXTRACT_URL:
# the country of a state, the continent of a country), only when a copy is
# already on disk: it must match the md5 recorded when it was downloaded and,
# with OSM_MAX_AGE_DAYS set, be younger than that (an older parent would
# publish older data than the region's pack has). Nothing is downloaded.
# clip-region.sh then cuts the region out of it (SOURCE_PBF.txt says
# "parent"), along OSM_CLIP_POLY when the profile has one, else its box.
from_cached_parent() {
  local f days="${OSM_MAX_AGE_DAYS:-0}"
  if [[ -z "$OSM_PARENT_EXTRACT_URL" ]]; then
    log "the profile names no parent extract"
    return 1
  fi
  f="$SOURCES_DIR/$(source_file "$OSM_PARENT_EXTRACT_URL")"
  if [[ ! -s "$f" ]]; then
    log "the parent extract $OSM_PARENT_EXTRACT_URL is not on disk ($f)"
    return 1
  fi
  if [[ ! -s "$f.md5" || "$(cut -d' ' -f1 "$f.md5")" != "$(md5sum "$f" | cut -d' ' -f1)" ]]; then
    log "the parent extract $(basename "$f") on disk has no matching checksum ($f.md5): not used"
    return 1
  fi
  if [[ "$days" =~ ^[0-9]+$ && "$days" -gt 0 && -z "$(find "$f" -mtime -"$days" 2>/dev/null)" ]]; then
    log "the parent extract $(basename "$f") on disk is older than $days days: not used"
    return 1
  fi
  log "using the parent extract $(basename "$f") from $(date -u -r "$f" +%Y-%m-%d) (on disk); the region is cut out of it"
  ln -sf "$(basename "$f")" "$SOURCE_PBF"
  record parent "$OSM_PARENT_EXTRACT_URL"
}

# room_for URL — false when the extract at URL would not fit on the disk: it
# needs twice its size (the extract and the region cut from it) plus
# OSM_DISK_RESERVE_BYTES for the rest of the build. The size comes from a
# HEAD request; an unknown size passes (the download itself then tells).
room_for() {
  local url="$1" bytes avail need
  bytes="$(curl -sfIL --connect-timeout 30 --max-time 120 "$url" 2>/dev/null | tr -d '\r' |
    awk 'tolower($1) == "content-length:" { v = $2 } END { if (v ~ /^[0-9]+$/) print v }')" || bytes=""
  if [[ -z "$bytes" ]]; then
    log "size of $(basename "$url") unknown (no Content-Length)"
    return 0
  fi
  avail="$(df -Pk "$SOURCES_DIR" | awk 'NR == 2 { print $4 }')"
  [[ "$avail" =~ ^[0-9]+$ ]] || return 0
  avail=$((avail * 1024))
  need=$((2 * bytes + OSM_DISK_RESERVE_BYTES))
  log "$(basename "$url"): $((bytes / 1000000)) MB; $((avail / 1000000000)) GB free"
  if ((need > avail)); then
    log "not enough disk for $url: needs $((need / 1000000000)) GB free (twice the extract plus OSM_DISK_RESERVE_BYTES), $((avail / 1000000000)) GB available"
    return 1
  fi
}

# osmfr_choose — prints the first candidate of OSMFR_CANDIDATES (its paths,
# space-separated) whose polygon contains the region's polygon. Candidates
# openstreetmap.fr does not have (no .poly: HTTP 404) are skipped; when
# openstreetmap.fr cannot be reached at all, the search stops.
osmfr_choose() {
  local alts alt path f rc polys
  if [[ -z "$OSM_CLIP_POLY" || ! -s "$OSM_CLIP_POLY" ]]; then
    log "the region's polygon (OSM_CLIP_POLY=${OSM_CLIP_POLY:-}) is missing: rebuild the world catalog (world_catalog.py build)"
    return 1
  fi
  IFS='|' read -ra alts <<< "$OSMFR_CANDIDATES"
  for alt in "${alts[@]}"; do
    polys=()
    for path in $alt; do
      f="$SOURCES_DIR/osmfr-poly-${path//\//_}.poly"
      rc=0
      ( download "$OSMFR_POLY_BASE_URL/$path.poly" "$f" ) || rc=$?
      if [[ "$rc" == 4 ]]; then
        log "openstreetmap.fr: no polygon for $path; trying the next candidate"
        continue 2
      elif [[ "$rc" != 0 ]]; then
        log "openstreetmap.fr cannot be reached either"
        return 1
      fi
      polys+=(--extract "$f")
    done
    if [[ "$OSMFR_CHECK_CONTAINS" == 0 ]]; then
      log "openstreetmap.fr: using $alt without checking that it contains the region (OSMFR_CHECK_CONTAINS=0)"
    elif ! python3 -I "$INFRA_DIR/scripts/world_catalog.py" contains --region "$OSM_CLIP_POLY" "${polys[@]}" \
      --tolerance-km "$OSMFR_CONTAIN_TOLERANCE_KM" \
      --max-outside-fraction "$(if [[ "$alt" == "$OSMFR_COUNTRY_CANDIDATE" ]]; then echo "$OSMFR_COUNTRY_MAX_OUTSIDE_FRACTION"; else echo "$OSMFR_CONTAIN_MAX_OUTSIDE_FRACTION"; fi)"; then
      log "openstreetmap.fr: $alt does not contain the region; trying the next candidate"
      continue
    fi
    log "openstreetmap.fr: using $alt"
    printf '%s\n' "$alt"
    return 0
  done
  log "none of the openstreetmap.fr candidates ($OSMFR_CANDIDATES) contains the region"
  return 1
}

# osmfr_fetch PATH… — download the extracts (with the same backoff and md5
# check as Geofabrik's) and link them, or merge several, into $SOURCE_PBF.
osmfr_fetch() {
  local inputs=() urls=() path f url
  for path in "$@"; do
    url="$OSMFR_BASE_URL/$path.osm.pbf"
    f="$SOURCES_DIR/osmfr-${path//\//_}.osm.pbf"
    if [[ ! -s "$f" ]] && ! room_for "$url"; then return 1; fi
    ( fetch "$url" "$f" ) || return 1
    inputs+=("/data/sources/$(basename "$f")")
    urls+=("$url")
  done
  if [[ ${#inputs[@]} -eq 1 ]]; then
    ln -sf "$(basename "${inputs[0]}")" "$SOURCE_PBF"
    record osmfr "${urls[@]}"
    return 0
  fi
  log "merging ${#inputs[@]} extracts"
  rm -f "$SOURCE_PBF"
  # The extracts overlap at their borders and may come from different days,
  # so the same node can appear in two versions. Merge as a "history" file,
  # then take a snapshot that keeps only the newest version of each object.
  osmium merge --overwrite -o /data/sources/merged.osh.pbf "${inputs[@]}" || return 1
  # Keep a data timestamp in the header (the oldest input's): it becomes the
  # pack version (see clip-region.sh and package-region.sh).
  local ts dates=() header=()
  for f in "${inputs[@]}"; do
    ts="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$f" 2>/dev/null || true)"
    if [[ -n "$ts" ]]; then dates+=("$ts"); fi
  done
  if [[ ${#dates[@]} -gt 0 ]]; then
    header=(--output-header="osmosis_replication_timestamp=$(printf '%s\n' "${dates[@]}" | sort | head -1)")
  fi
  osmium time-filter --overwrite "${header[@]}" -o "/data/sources/$(basename "$SOURCE_PBF")" \
    /data/sources/merged.osh.pbf || return 1
  rm -f "$SOURCES_DIR/merged.osh.pbf"
  record osmfr "${urls[@]}"
}

from_osmfr() {
  local paths
  if [[ -n "$OSMFR_CANDIDATES" ]]; then
    paths="$(osmfr_choose)" || return 1
  elif [[ -n "$OSMFR_PATHS" ]]; then
    paths="$OSMFR_PATHS"
  else
    log "no OSMFR_PATHS in the region profile"
    return 1
  fi
  # shellcheck disable=SC2086  # the paths are space-separated
  osmfr_fetch $paths
}

# fallback — after the profile's extract could not be downloaded (OSM_FALLBACK).
fallback() {
  local fb parent_note=""
  for fb in $OSM_FALLBACK; do
    case "$fb" in
      parent)
        log "could not download $OSM_EXTRACT_URL; looking for its parent extract on disk"
        if from_cached_parent; then return 0; fi
        parent_note=", its parent extract (${OSM_PARENT_EXTRACT_URL:-none}) is not on disk"
        ;;
      osmfr)
        log "Geofabrik unreachable, falling back to openstreetmap.fr"
        if ( from_osmfr ); then return 0; fi
        ;;
    esac
  done
  case " $OSM_FALLBACK " in
    *" osmfr "*)
      die "could not download $OSM_EXTRACT_URL$parent_note, and the openstreetmap.fr fallback (${OSMFR_CANDIDATES:-${OSMFR_PATHS:-none}}) failed too (see above). Run the build again later; OSM_SOURCE=osmfr (the packs workflow's source input) skips Geofabrik."
      ;;
    *" parent "*)
      die "could not download $OSM_EXTRACT_URL, and its parent extract (${OSM_PARENT_EXTRACT_URL:-none}) is not on disk; the profile has no openstreetmap.fr fallback (OSM_FALLBACK=$OSM_FALLBACK). Run the build again later."
      ;;
    *) die "could not download $OSM_EXTRACT_URL (OSM_FALLBACK=${OSM_FALLBACK:-none})" ;;
  esac
}

for fb in $OSM_FALLBACK; do
  case "$fb" in
    osmfr | parent | none) ;;
    *) die "unknown OSM_FALLBACK=$fb (a list of osmfr, parent, none)" ;;
  esac
done
mkdir -p "$SOURCES_DIR"
case "$OSM_SOURCE" in
  geofabrik) from_geofabrik || die "could not download $OSM_EXTRACT_URL (OSM_SOURCE=geofabrik; OSM_SOURCE=osmfr tries openstreetmap.fr)" ;;
  osmfr)     ( from_osmfr ) || die "could not get $REGION from openstreetmap.fr (OSM_SOURCE=osmfr; see above)" ;;
  auto)      from_geofabrik || fallback ;;
  *)         die "unknown OSM_SOURCE=$OSM_SOURCE (auto, geofabrik or osmfr)" ;;
esac
ts="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "/data/sources/$(basename "$(readlink -f "$SOURCE_PBF")")" 2>/dev/null || true)"
log "source extract: $SOURCE_PBF ($(cat "$SOURCE_PBF.txt"): $(paste -sd' ' "$SOURCE_PBF.urls"); data timestamp ${ts:-unknown})"
