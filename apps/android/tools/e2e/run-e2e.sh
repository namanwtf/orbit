#!/usr/bin/env bash
# Runs Orbit's emulator end-to-end tests against a booted emulator or device
# (adb on PATH) and collects their output: first the drive test (OrbitE2ETest,
# with the on-device parser tests), then each scenario of ScenarioE2ETest in
# its own instrumentation (a fresh app process): map link, walking, reroute, map styles and borders;
# last, CompactTilesE2ETest (routes over the region's tile tar and over the
# compact tile folder the app keeps must be identical).
#
#   apps/android/tools/e2e/run-e2e.sh APK_DIR OUT_DIR
#
# APK_DIR holds (at any depth) the debug APK for the device's ABI
# (app-<abi>-debug.apk) and the test APK (app-debug-androidTest.apk), e.g.
# apps/android/app/build/outputs/apk after
# `./gradlew assembleDebug assembleDebugAndroidTest`. A pack server must already be
# reachable from the device at $PACKS_URL (default http://10.0.2.2:8000/packs/,
# see e2e_server.py). Output in OUT_DIR:
#   orbit-e2e/screenshots/*.png    screenshots taken during the run
#   orbit-e2e/metrics.json         the drive test's checks and numbers (summary.py turns them into Markdown)
#   orbit-e2e/metrics-<test>.json  the same for each scenario
#   orbit-e2e/route-request.json   the route request body the app sent (online routing only)
#   instrumentation.txt, instrumentation-<test>.txt  test runner output
#   logcat.txt, logcat-<test>.txt  the device log during each instrumentation
#   maplibre.txt, maplibre-<test>.txt  MapLibre's warnings and errors from that log (also in the job log)
#   batterystats.txt, gfxinfo.txt  raw device state after the drive test
#
# Extra `am instrument` arguments can be passed in E2E_ARGS (given to every
# instrumentation), e.g.
#   E2E_ARGS="-e maxIdleFrames 5 -e simSpeed 2"    E2E_ARGS="-e reroute false"
# E2E_SCENARIOS picks the scenarios (ScenarioE2ETest methods, space-separated;
# "none" runs the drive test only). Default: all five.
# On the emulator's ANGLE renderer (-gpu swangle_indirect) the drive test gets
# its one longer limit (-e navDayThemeLimitMs 120000, see E2eArgs.kt and the README).
set -euo pipefail
apks="${1:?usage: run-e2e.sh APK_DIR OUT_DIR}"
out="${2:?usage: run-e2e.sh APK_DIR OUT_DIR}"
PKG="${PKG:-org.orbitmaps.app.debug}"
TEST_PKG="$PKG.test"
PACKS_URL="${PACKS_URL:-http://10.0.2.2:8000/packs/}"
DEVICE_OUT=/sdcard/orbit-e2e
# Where the emulator's GPS says it is: Amsterdam Centraal, the start of the fixture route.
GEO_FIX="${GEO_FIX:-4.90096 52.37743}"
SCENARIO_CLASS=org.orbitmaps.app.e2e.ScenarioE2ETest
COMPACT_CLASS=org.orbitmaps.app.e2e.CompactTilesE2ETest
SCENARIOS="${E2E_SCENARIOS:-placeFromMapLink walkWithTurnCard rerouteOnDevice mapStylesAndBorders mapWorlds}"
[[ "$SCENARIOS" == none ]] && SCENARIOS=""
mkdir -p "$out"

log() { printf '[e2e] %s\n' "$*" >&2; }

# maplibre_lines LOGCAT_FILE OUTPUT_FILE: MapLibre's warnings and errors (tags Mbgl*) and the GL
# driver's (libEGL, EGL_emulation) from one instrumentation's log, each message once with how
# often it came, most frequent first; at most 40 lines of at most 300 characters. Saved to
# OUTPUT_FILE and shown in the job log (the report artifact is not readable everywhere).
maplibre_lines() {
  local file="$1" dest="$2"
  [[ -f "$file" ]] || return 0
  # threadtime: date time pid tid level tag: message
  grep -E '^[0-9-]+ [0-9:.]+ +[0-9]+ +[0-9]+ [WEF] (Mbgl[^ :]*|libEGL|EGL_emulation) *:' "$file" \
    | sed -E 's/^[0-9-]+ [0-9:.]+ +[0-9]+ +[0-9]+ //' | cut -c1-300 \
    | sort | uniq -c | sort -rn | head -n 40 > "$dest" || true
  if [[ -s "$dest" ]]; then
    log "MapLibre and GL warnings/errors in $(basename "$file") (count, level, tag: message):"
    cat "$dest" >&2
  else
    log "no MapLibre or GL warnings/errors in $(basename "$file")"
  fi
  # When each style was asked for and loaded (map/MapTrace), next to the theme checks: the last 30.
  local styles
  styles="$(grep -E 'OrbitMapTrace: @[0-9]+ style|OrbitE2E: check .*theme' "$file" | cut -c1-220 | tail -n 30 || true)"
  [[ -z "$styles" ]] || { log "style loads and theme checks in $(basename "$file"):"; printf '%s\n' "$styles" >&2; }
}

# instrument OUTPUT_FILE ARGS...: one `am instrument` run, shown in the job log and saved to OUTPUT_FILE.
instrument() {
  local file="$1"
  shift
  set +e
  # shellcheck disable=SC2086  # E2E_ARGS is a list of -e pairs
  adb shell am instrument -w "$@" -e packsUrl "$PACKS_URL" -e outDir "$DEVICE_OUT" ${E2E_ARGS:-} \
    "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee "$file"
  set -e
}

# passed OUTPUT_FILE: the runner reported OK and nothing crashed.
passed() {
  grep -q "^OK (" "$1" && ! grep -qE "FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed|INSTRUMENTATION_ABORTED" "$1"
}

adb wait-for-device
for _ in $(seq 1 120); do
  [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break
  sleep 2
done
abi="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
log "device: $(adb shell getprop ro.product.model | tr -d '\r'), API $(adb shell getprop ro.build.version.sdk | tr -d '\r'), $abi"
# The GL driver the map renders with (on the emulator: the -gpu mode's translator).
gles="$(adb shell dumpsys SurfaceFlinger 2>/dev/null | tr -d '\r' | grep -m1 '^GLES:' || true)"
log "${gles:-GLES: unknown}"
# ANGLE on SwiftShader draws every map symbol but slowly (0.1 to 0.2 map frames a second or fewer
# while navigating): after the drive's switch from the night to the day theme, the light map may
# take up to 120 s to reach the screen there instead of 19 s. Slow software frames on the emulator,
# not a slow app: the app's own switch (its map style) is still checked within 19 s.
drive_args=()
if [[ "$gles" == *ANGLE* ]]; then
  drive_args=(-e navDayThemeLimitMs 120000)
  log "ANGLE renderer: the light map may take up to 120 s to be drawn after the drive's night-to-day switch"
fi

app_apk="$(find "$apks" -name "app-$abi-debug.apk" | head -1)"
test_apk="$(find "$apks" -name "*androidTest*.apk" | head -1)"
[[ -n "$app_apk" && -n "$test_apk" ]] || { log "need app-$abi-debug.apk and the androidTest APK in $apks"; ls -l "$apks" >&2; exit 2; }

log "installing $(basename "$app_apk") and $(basename "$test_apk")"
adb uninstall "$TEST_PKG" >/dev/null 2>&1 || true
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -r -g "$app_apk"
adb install -r "$test_apk"

# Screen on and unlocked for the whole run; the app keeps it on only while navigating.
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
# Regional formats for the test region (units, 24-hour clock), as a Dutch
# user would have them. Best effort: per-app locales need Android 13.
adb shell cmd locale set-app-locales "$PKG" --locales en-NL >/dev/null 2>&1 || log "per-app locale not supported; device locale is used"
# shellcheck disable=SC2086  # "lon lat"
adb emu geo fix $GEO_FIX >/dev/null || log "could not set the emulator position"
# Battery stats as on battery power, from a clean slate (raw file for reference).
adb shell dumpsys battery unplug || true
adb shell dumpsys batterystats --reset >/dev/null || true

adb shell rm -rf "$DEVICE_OUT"
adb shell mkdir -p "$DEVICE_OUT/screenshots"
adb logcat -c || true

failed=()
log "running the drive test (pack server $PACKS_URL)"
instrument "$out/instrumentation.txt" -e package org.orbitmaps.app.e2e -e notClass "$SCENARIO_CLASS,$COMPACT_CLASS" \
  ${drive_args[@]+"${drive_args[@]}"}
adb logcat -d > "$out/logcat.txt" || true
maplibre_lines "$out/logcat.txt" "$out/maplibre.txt"
adb shell dumpsys batterystats "$PKG" > "$out/batterystats.txt" 2>&1 || true
adb shell dumpsys gfxinfo "$PKG" > "$out/gfxinfo.txt" 2>&1 || true
passed "$out/instrumentation.txt" || failed+=(offlineDriveEndToEnd)

# Each scenario on its own: a fresh app process, the same installed app (and region, if the
# drive test installed it; otherwise the scenario installs it itself).
for t in $SCENARIOS; do
  log "running scenario $t"
  adb logcat -c || true
  # shellcheck disable=SC2086  # "lon lat"
  adb emu geo fix $GEO_FIX >/dev/null || log "could not set the emulator position"
  instrument "$out/instrumentation-$t.txt" -e class "$SCENARIO_CLASS#$t"
  adb logcat -d > "$out/logcat-$t.txt" || true
  maplibre_lines "$out/logcat-$t.txt" "$out/maplibre-$t.txt"
  passed "$out/instrumentation-$t.txt" || failed+=("$t")
done

log "comparing routes over the tile tar and the compact tile folder"
instrument "$out/instrumentation-compactTiles.txt" -e class "$COMPACT_CLASS"
passed "$out/instrumentation-compactTiles.txt" || failed+=(compactTiles)

log "collecting results"
adb pull "$DEVICE_OUT" "$out/" >/dev/null || log "nothing to pull from $DEVICE_OUT"
adb shell dumpsys battery reset || true

if [[ ${#failed[@]} -eq 0 ]]; then
  log "passed"
else
  log "FAILED: ${failed[*]} (see instrumentation*.txt and orbit-e2e/metrics*.json)"
  exit 1
fi
