#!/usr/bin/env bash
# Routing smoke test on built Valhalla tiles: a short drive near each region's
# centre must succeed, on the side of the road the region profile expects
# (DRIVING_SIDE). Catches a missing or misnamed country polygon, which makes
# Valhalla silently switch a whole region to left-hand traffic.
#
#   VALHALLA_DIR=<dir with valhalla.json + valhalla_tiles.tar> ./check-routing.sh REGION…
#
# When the centre of the region's box is far from any road (sea, desert, a
# country-sized box), the drive starts at the region's main place from its
# search index instead (data/search/<id>.json), when there is one.
#
# Uses valhalla_service's one-shot mode: no server, no network.
source "$(dirname "$0")/config.sh"
require_docker
[[ $# -gt 0 ]] || die "usage: check-routing.sh REGION…"
[[ -s "$VALHALLA_DIR/valhalla.json" && -s "$VALHALLA_DIR/valhalla_tiles.tar" ]] ||
  die "no valhalla.json + valhalla_tiles.tar in $VALHALLA_DIR"

# requests BBOX SEARCH_INDEX — route requests to try, one JSON per line.
requests() {
  python3 -I -c '
import json, os, sys
w, s, e, n = (float(x) for x in sys.argv[1].split(","))
starts = [((w + e) / 2, (s + n) / 2, (e - w) / 10, (n - s) / 10)]
if os.path.isfile(sys.argv[2]):
    try:
        with open(sys.argv[2], encoding="utf-8") as f:
            items = json.load(f).get("items", [])
        places = [i for i in items if isinstance(i, list) and len(i) >= 5 and i[1] == "city"] or items
        best = max(places, key=lambda i: i[4], default=None)
        if best:
            starts.append((best[2], best[3], 0.03, 0.02))
    except (OSError, ValueError, TypeError, IndexError):
        pass
for x, y, dx, dy in starts:
    print(json.dumps({"locations": [{"lon": x, "lat": y}, {"lon": x + dx, "lat": y + dy}],
                      "costing": "auto", "format": "osrm"}))
' "$1" "$2"
}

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
  # shellcheck disable=SC2016  # expanded by the inner shell
  read -r bbox side < <(env -i bash -c 'source "$1"; echo "$BBOX ${DRIVING_SIDE:-any}"' _ "$profile")
  got=error
  metres="no request"
  while read -r request; do
    read -r got metres < <(route "$request")
    [[ "$got" == error ]] || break
  done < <(requests "$bbox" "$DATA_DIR/search/$id.json")
  if [[ "$got" == error ]]; then
    log "check $id: no route near the centre or the main place: $metres"
    failed+=("$id")
  elif [[ "$side" != any && "$got" != "$side" ]]; then
    log "check $id: driving side is '$got', the profile says '$side' (country polygon missing or misnamed? see prepare-admins.sh)"
    failed+=("$id")
  else
    log "check $id: ok — ${metres} m drive, ${got}-hand traffic"
  fi
done
[[ ${#failed[@]} -eq 0 ]] || die "routing check failed for: ${failed[*]}"
