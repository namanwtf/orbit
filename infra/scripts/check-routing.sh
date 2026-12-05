#!/usr/bin/env bash
# Routing smoke test on built Valhalla tiles: a short drive near each region's
# centre must succeed, on the side of the road the region profile expects
# (DRIVING_SIDE). Catches a missing or misnamed country polygon, which makes
# Valhalla silently switch a whole region to left-hand traffic.
#
#   VALHALLA_DIR=<dir with valhalla.json + valhalla_tiles.tar> ./check-routing.sh REGION…
#
# When the centre of the region's box is far from any road (sea, desert, a
# country-sized box), the drive starts at the region's main places from its
# search index instead (data/search/<id>.json), when there is one: its best
# known cities and towns inside the region's polygon (OSM_CLIP_POLY) or box,
# each to the nearest other place. routing_probes.py picks the drives; every
# one that fails is logged with its error.
#
# Uses valhalla_service's one-shot mode: no server, no network.
source "$(dirname "$0")/config.sh"
require_docker
[[ $# -gt 0 ]] || die "usage: check-routing.sh REGION…"
[[ -s "$VALHALLA_DIR/valhalla.json" && -s "$VALHALLA_DIR/valhalla_tiles.tar" ]] ||
  die "no valhalla.json + valhalla_tiles.tar in $VALHALLA_DIR"

# route REQUEST — "SIDES METRES" or "error MESSAGE".
route() {
  local response
  response="$(docker run --rm --network none -u "$DOCKER_USER" -v "$VALHALLA_DIR:/custom_files:ro" \
    --entrypoint valhalla_service "$VALHALLA_IMAGE" /custom_files/valhalla.json route "$1" 2>/dev/null || true)"
  python3 -I -c '
import json, sys
try:
    d = json.loads(sys.stdin.read())
except ValueError:
    print("error no response"); sys.exit()
if d.get("code") != "Ok":
    print("error", d.get("error") or d.get("message") or d.get("code")); sys.exit()
r = d["routes"][0]
sides = sorted({s.get("driving_side") for l in r["legs"] for s in l["steps"]})
print(",".join(map(str, sides)), round(r["distance"]))
' <<<"$response"
}

failed=()
for id in "$@"; do
  profile="$(region_profile "$id" || true)"
  [[ -n "$profile" ]] || { log "check $id: no region profile, skipped"; continue; }
  # Read the profile in a clean shell so one region's settings never leak into the next.
  # OSM_CLIP_POLY is relative to the profile's folder (as config.sh reads it).
  # shellcheck disable=SC2016  # expanded by the inner shell
  IFS=$'\t' read -r bbox side poly < <(env -i bash -c 'source "$1"; p="${OSM_CLIP_POLY:-}"
    if [[ -n "$p" && "$p" != /* ]]; then p="$(dirname "$1")/$p"; fi
    printf "%s\t%s\t%s\n" "$BBOX" "${DRIVING_SIDE:-any}" "${p:--}"' _ "$profile")
  if [[ "$poly" == - ]]; then poly=""; fi
  got=error
  metres=""
  from=""
  tried=0
  while IFS=$'\t' read -r label request; do
    tried=$((tried + 1))
    read -r got metres < <(route "$request" </dev/null)
    if [[ "$got" != error ]]; then
      from="$label"
      break
    fi
    log "check $id: no route from $label: $metres"
  done < <(python3 -I "$(dirname "$0")/routing_probes.py" --bbox="$bbox" --poly "$poly" \
    --search "$DATA_DIR/search/$id.json")
  if [[ "$got" == error ]]; then
    log "check $id: none of the $tried drives routes (the box's centre and the region's main places): no usable roads near any of them"
    failed+=("$id")
  elif [[ "$side" != any && "$got" != "$side" ]]; then
    log "check $id: driving side is '$got', the profile says '$side' (country polygon missing or misnamed? see prepare-admins.sh)"
    failed+=("$id")
  else
    log "check $id: ok — ${metres} m drive from ${from}, ${got}-hand traffic"
  fi
done
[[ ${#failed[@]} -eq 0 ]] || die "routing check failed for: ${failed[*]}"
