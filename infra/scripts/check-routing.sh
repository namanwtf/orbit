#!/usr/bin/env bash
# Routing smoke test on built Valhalla tiles: a short drive near each region's
# centre must succeed, on the side of the road the region profile expects
# (DRIVING_SIDE). Catches a missing or misnamed country polygon, which makes
# Valhalla silently switch a whole region to left-hand traffic.
#
#   VALHALLA_DIR=<dir with valhalla.json + valhalla_tiles.tar> ./check-routing.sh REGION…
#
# Uses valhalla_service's one-shot mode: no server, no network.
source "$(dirname "$0")/config.sh"
require_docker
[[ $# -gt 0 ]] || die "usage: check-routing.sh REGION…"
[[ -s "$VALHALLA_DIR/valhalla.json" && -s "$VALHALLA_DIR/valhalla_tiles.tar" ]] ||
  die "no valhalla.json + valhalla_tiles.tar in $VALHALLA_DIR"

failed=()
for id in "$@"; do
  profile="$INFRA_DIR/regions/$id.env"
  [[ -f "$profile" ]] || { log "check $id: no region profile, skipped"; continue; }
  # Read the profile in a clean shell so one region's settings never leak into the next.
  # shellcheck disable=SC2016  # expanded by the inner shell
  read -r bbox side < <(env -i bash -c 'source "$1"; echo "$BBOX ${DRIVING_SIDE:-any}"' _ "$profile")
  request="$(python3 -I - "$bbox" <<'PY'
import json, sys
w, s, e, n = (float(x) for x in sys.argv[1].split(","))
cx, cy = (w + e) / 2, (s + n) / 2
dx, dy = (e - w) / 10, (n - s) / 10
print(json.dumps({"locations": [{"lon": cx, "lat": cy}, {"lon": cx + dx, "lat": cy + dy}],
                  "costing": "auto", "format": "osrm"}))
PY
)"
  response="$(docker run --rm --network none -u "$DOCKER_USER" -v "$VALHALLA_DIR:/custom_files:ro" \
    --entrypoint valhalla_service "$VALHALLA_IMAGE" /custom_files/valhalla.json route "$request" 2>/dev/null || true)"
  result="$(python3 -I -c '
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
' <<<"$response")"
  read -r got metres <<<"$result"
  if [[ "$got" == error ]]; then
    log "check $id: no route near the centre: $metres"
    failed+=("$id")
  elif [[ "$side" != any && "$got" != "$side" ]]; then
    log "check $id: driving side is '$got', the profile says '$side' (country polygon missing or misnamed? see prepare-admins.sh)"
    failed+=("$id")
  else
    log "check $id: ok — ${metres} m drive, ${got}-hand traffic"
  fi
done
[[ ${#failed[@]} -eq 0 ]] || die "routing check failed for: ${failed[*]}"
