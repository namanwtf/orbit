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
#   logcat-setup.txt               the device log from boot to the first test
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

# ---- The system's "<app> isn't responding" dialogs ---------------------------------------------
# A busy emulator (the map drawn in software on the CPU, packages being installed just after boot)
# can make another app miss a deadline, most often its launcher: "Quickstep isn't responding" then
# covers the screen, Orbit's screens are not seen behind it, and every later wait fails. For the
# run such dialogs are turned off (hide_error_dialogs: an app that stops responding is closed
# without one), the home screen is given time to settle before the first test, and a dialog that
# is up anyway is closed with its Wait button (another app's only). Orbit's own not responding is
# never hidden: without a dialog the system closes the app, which ends its tests ("Process
# crashed"), and an "ANR in <Orbit>" report in a test's log fails that test (orbit_anr). The tests
# do the same on the screen (SystemDialogs.kt): another app's dialog closed, Orbit's a failure.

# focus_window: the window that has the input focus ("mCurrentFocus=Window{… u0 <name>}").
focus_window() {
  adb shell dumpsys window 2>/dev/null | tr -d '\r' | grep -m1 'mCurrentFocus=' | sed -E 's/^ +//' || true
}

# tap_anr_wait: taps Wait on the system's not-responding dialog (resource android:id/aerr_wait of
# package android), found in a dump of the screen; fails when there is none.
tap_anr_wait() {
  local xml node
  xml="$(timeout 30 adb exec-out uiautomator dump /dev/tty 2>/dev/null || true)"
  node="$(printf '%s' "$xml" | grep -oE '<node [^>]*resource-id="android:id/aerr_wait"[^>]*package="android"[^>]*>' | head -n 1 || true)"
  [[ "$node" =~ bounds=\"\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]\" ]] || return 1
  adb shell input tap $(((BASH_REMATCH[1] + BASH_REMATCH[3]) / 2)) $(((BASH_REMATCH[2] + BASH_REMATCH[4]) / 2))
}

# close_other_anr: if another app's not-responding dialog has the focus, closes it (Wait, else the
# system's close-dialogs broadcast). Orbit's own is left on screen for its test to fail on.
close_other_anr() {
  local focus proc
  focus="$(focus_window)"
  [[ "$focus" =~ Application\ Not\ Responding:\ ([A-Za-z0-9_.:]+) ]] || return 0
  proc="${BASH_REMATCH[1]}"
  if [[ "$proc" == "$PKG" || "$proc" == "$PKG:"* ]]; then
    log "::error::the system says Orbit ($proc) is not responding; the dialog stays, the test fails on it"
    return 0
  fi
  log "::warning::system dialog: $proc is not responding (not Orbit); closing it with Wait"
  tap_anr_wait || log "no Wait button found on the dialog"
  sleep 2
  if [[ "$(focus_window)" == *"Not Responding"* ]]; then
    adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
    sleep 2
  fi
  log "focus now: $(focus_window)"
}

# wait_for_home: before the first test, until the broadcasts of the boot and the installs have been
# delivered (the launcher handles the new packages) and the home screen holds the focus with no
# not-responding window, three looks in a row 2 s apart; at most 2 minutes, then the run goes on.
wait_for_home() {
  local home focus ok=0 start=$SECONDS
  home="$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr -d '\r' | tail -n 1 || true)"
  home="${home%%/*}"
  timeout 120 adb shell am wait-for-broadcast-idle >/dev/null 2>&1 || log "broadcasts not idle within 120 s (or not supported here)"
  while ((SECONDS - start < 120)); do
    focus="$(focus_window)"
    if [[ "$focus" == *"Not Responding"* ]]; then
      ok=0
      close_other_anr
    elif [[ "$focus" == *"Window{"* && (-z "$home" || "$focus" == *"$home"*) ]]; then
      ok=$((ok + 1))
      if ((ok >= 3)); then
        log "home screen (${home:-unknown}) settled after $((SECONDS - start)) s"
        return 0
      fi
    else
      ok=0
    fi
    sleep 2
  done
  log "::warning::the home screen did not settle within 120 s (focus: ${focus:-none}); going on"
}

# anr_report LOGCAT_FILE: the system's not-responding reports in one log ("ANR in <process>" and
# the reason), shown in the job log. Exit status 1 when one of them is Orbit's.
anr_report() {
  local file="$1" lines
  [[ -f "$file" ]] || return 0
  lines="$(grep -E ' ActivityManager: (ANR in |Reason: )' "$file" | sed -E 's/^[0-9-]+ [0-9:.]+ +[0-9]+ +[0-9]+ //' | cut -c1-300 || true)"
  [[ -n "$lines" ]] || return 0
  log "system not-responding reports in $(basename "$file"):"
  printf '%s\n' "$lines" >&2
  ! grep -qE " ActivityManager: ANR in ${PKG//./\\.}([: ]|\$)" "$file"
}

# orbit_anr LOGCAT_FILE OUTPUT_FILE: fails the test of OUTPUT_FILE when Orbit was not responding
# during it, whatever its runner reported (no dialog was shown to fail on).
orbit_anr() {
  if ! anr_report "$1"; then
    log "::error::Orbit was not responding during this test (ANR in $PKG, see $(basename "$1"))"
    echo "INSTRUMENTATION_FAILED: Orbit was not responding (ANR in $PKG, see $(basename "$1"))" >> "$2"
  fi
}

adb wait-for-device
for _ in $(seq 1 120); do
  [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break
  sleep 2
done
# No not-responding dialogs for the run (see above); the device's own value is put back at the end.
hide_errors_before="$(adb shell settings get global hide_error_dialogs 2>/dev/null | tr -d '\r' || true)"
adb shell settings put global hide_error_dialogs 1
restore_error_dialogs() {
  if [[ -z "$hide_errors_before" || "$hide_errors_before" == null ]]; then
    adb shell settings delete global hide_error_dialogs >/dev/null 2>&1 || true
  else
    adb shell settings put global hide_error_dialogs "$hide_errors_before" >/dev/null 2>&1 || true
  fi
}
trap restore_error_dialogs EXIT
log "not-responding dialogs off for the run (hide_error_dialogs $(adb shell settings get global hide_error_dialogs | tr -d '\r'), was ${hide_errors_before:-unset})"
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
# The home screen settled (installs handled, no not-responding dialog) before Orbit is started.
wait_for_home
# The log since boot, for what happened before the tests (another app's not-responding reports).
adb logcat -d > "$out/logcat-setup.txt" || true
anr_report "$out/logcat-setup.txt" || true
adb logcat -c || true

failed=()
log "running the drive test (pack server $PACKS_URL)"
close_other_anr
instrument "$out/instrumentation.txt" -e package org.orbitmaps.app.e2e -e notClass "$SCENARIO_CLASS,$COMPACT_CLASS" \
  ${drive_args[@]+"${drive_args[@]}"}
adb logcat -d > "$out/logcat.txt" || true
maplibre_lines "$out/logcat.txt" "$out/maplibre.txt"
orbit_anr "$out/logcat.txt" "$out/instrumentation.txt"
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
  close_other_anr
  instrument "$out/instrumentation-$t.txt" -e class "$SCENARIO_CLASS#$t"
  adb logcat -d > "$out/logcat-$t.txt" || true
  maplibre_lines "$out/logcat-$t.txt" "$out/maplibre-$t.txt"
  orbit_anr "$out/logcat-$t.txt" "$out/instrumentation-$t.txt"
  passed "$out/instrumentation-$t.txt" || failed+=("$t")
done

log "comparing routes over the tile tar and the compact tile folder"
adb logcat -c || true
instrument "$out/instrumentation-compactTiles.txt" -e class "$COMPACT_CLASS"
adb logcat -d > "$out/logcat-compactTiles.txt" || true
orbit_anr "$out/logcat-compactTiles.txt" "$out/instrumentation-compactTiles.txt"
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
