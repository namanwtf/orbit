#!/usr/bin/env bash
# Routing smoke test on built Valhalla tiles: short drives in each region must
# succeed, on the side of the road the region profile expects (DRIVING_SIDE).
# Catches a missing or misnamed country polygon, which makes Valhalla silently
# switch a whole region to left-hand traffic, and routing tiles that miss part
# of the region.
#
#   VALHALLA_DIR=<dir with valhalla.json + valhalla_tiles.tar> ./check-routing.sh REGION…
#
# The drives (routing_probes.py): from the centre of the region's box (or of
# the largest piece of its polygon, when the box's centre lies outside it), and
# from the region's main places in its search index (data/search/<id>.json),
# when there is one: its cities and towns with the most mapped streets inside
# the region's polygon (OSM_CLIP_POLY) or box, each to the nearest other place
# on the same patch of mapped land (an islet without a road link drives on
# itself). When Valhalla finds no road between a drive's ends although both
# lie on roads ("Impossible route between points": the end is on an island or
# in a car-free quarter too near the start's shore to tell apart, Gulangyu off
# Xiamen), the drive tries its next end (up to MAX_ENDS in routing_probes.py);
# any other error, such as no road within reach, fails the drive at once, and
# so does a drive whose every end is impossible. Every drive from a
# main place must route (ROUTING_CHECK=all, the default), on the expected side;
# the drive from the box's centre must too when there is no main place to try,
# and otherwise may fail (the centre of a country-sized box is often sea or
# desert). ROUTING_CHECK=any passes a region when one drive routes. Every
# drive that fails is logged with its error.
#
# Uses valhalla_service's one-shot mode: no server, no network.
source "$(dirname "$0")/config.sh"
ROUTING_CHECK="${ROUTING_CHECK:-all}"
case "$ROUTING_CHECK" in all | any) ;; *) die "ROUTING_CHECK must be all or any (got $ROUTING_CHECK)" ;; esac
require_docker
[[ $# -gt 0 ]] || die "usage: check-routing.sh REGION…"
[[ -s "$VALHALLA_DIR/valhalla.json" && -s "$VALHALLA_DIR/valhalla_tiles.tar" ]] ||
  die "no valhalla.json + valhalla_tiles.tar in $VALHALLA_DIR"

# route REQUEST — "SIDES METRES", "noroute MESSAGE" (both ends on roads, none between them)
# or "error MESSAGE".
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
    message = d.get("error") or d.get("message") or d.get("code")
    impossible = d.get("code") == "NoRoute" or "Impossible route" in str(message)
    print("noroute" if impossible else "error", message); sys.exit()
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
  mapfile -t drives < <(python3 -I "$(dirname "$0")/routing_probes.py" --bbox="$bbox" --poly "$poly" \
    --search "$DATA_DIR/search/$id.json")
  routed=0
  missed=()   # required drives that do not route
  sides=()    # wrong driving side: "label: side"
  ok_line=""
  for i in "${!drives[@]}"; do
    # The drive, then its other ends: label, request, label, request…
    IFS=$'\t' read -r -a ends <<<"${drives[$i]}"
    for ((j = 0; j < ${#ends[@]}; j += 2)); do
      label="${ends[j]}"
      read -r got metres < <(route "${ends[j + 1]}" </dev/null)
      [[ "$got" == noroute && $((j + 2)) -lt ${#ends[@]} ]] || break
      log "check $id: no route from $label: $metres; trying the drive's next end"
    done
    if [[ "$got" == error || "$got" == noroute ]]; then
      log "check $id: no route from $label: $metres"
      if [[ $j -gt 0 ]]; then
        label="${ends[0]} (and $((j / 2)) other end$([[ $j -eq 2 ]] || echo s))"
      fi
      # The box's centre (the first drive) may be sea or desert when there are main places.
      if [[ "$i" != 0 || ${#drives[@]} -eq 1 ]]; then missed+=("$label"); fi
      continue
    fi
    routed=$((routed + 1))
    if [[ "$side" != any && "$got" != "$side" ]]; then sides+=("$label: $got"); fi
    if [[ -z "$ok_line" ]]; then ok_line="${metres} m drive from ${label}, ${got}-hand traffic"; fi
    if [[ "$ROUTING_CHECK" == any ]]; then break; fi
  done
  if [[ "$routed" == 0 ]]; then
    log "check $id: none of the ${#drives[@]} drives routes (the box's centre and the region's main places): no usable roads near any of them"
    failed+=("$id")
  elif [[ ${#sides[@]} -gt 0 ]]; then
    log "check $id: driving side is '${sides[0]##*: }', the profile says '$side' (country polygon missing or misnamed? see prepare-admins.sh); ${sides[*]}"
    failed+=("$id")
  elif [[ "$ROUTING_CHECK" != any && ${#missed[@]} -gt 0 ]]; then
    log "check $id: ${#missed[@]} of the ${#drives[@]} drives do not route (from ${missed[*]}): routing tiles missing part of the region? (ROUTING_CHECK=any passes a region when one drive routes)"
    failed+=("$id")
  else
    log "check $id: ok — $routed of ${#drives[@]} drives route; ${ok_line}"
  fi
done
[[ ${#failed[@]} -eq 0 ]] || die "routing check failed for: ${failed[*]}"
