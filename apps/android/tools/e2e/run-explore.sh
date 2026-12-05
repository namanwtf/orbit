#!/usr/bin/env bash
# Exploration run (not part of the normal CI): ExploreE2ETest, one instrumentation per test method,
# the app log of each, and the notes and screenshots the tests wrote. Never fails the job.
#   run-explore.sh APK_DIR OUT_DIR
set -uo pipefail
apks="${1:?usage: run-explore.sh APK_DIR OUT_DIR}"
out="${2:?usage: run-explore.sh APK_DIR OUT_DIR}"
PKG="${PKG:-org.orbitmaps.app.debug}"
TEST_PKG="$PKG.test"
PACKS_URL="${PACKS_URL:-http://10.0.2.2:8000/packs/}"
DEVICE_OUT=/sdcard/orbit-explore
GEO_FIX="${GEO_FIX:-4.90096 52.37743}"
CLASS=org.orbitmaps.app.e2e.ExploreE2ETest
TESTS="${E2E_SCENARIOS:-t01_firstRun t02_search t03_links t04_placeCard t05_directions t06_stops t07_navigation t08_launchActions t09_settingsAndPages t10_display t11_denyLocation t12_noNetwork}"
mkdir -p "$out"
log() { printf '[explore] %s\n' "$*" >&2; }

adb wait-for-device
for _ in $(seq 1 120); do
  [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break
  sleep 2
done
abi="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
app_apk="$(find "$apks" -name "app-$abi-debug.apk" | head -1)"
test_apk="$(find "$apks" -name "*androidTest*.apk" | head -1)"
[[ -n "$app_apk" && -n "$test_apk" ]] || { log "need app-$abi-debug.apk and the androidTest APK"; exit 2; }
adb uninstall "$TEST_PKG" >/dev/null 2>&1 || true
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -r -g "$app_apk"
adb install -r "$test_apk"

adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
adb shell cmd locale set-app-locales "$PKG" --locales en-NL >/dev/null 2>&1 || true
adb shell settings put system accelerometer_rotation 0 || true
# shellcheck disable=SC2086
adb emu geo fix $GEO_FIX >/dev/null || true
adb shell rm -rf "$DEVICE_OUT"
adb shell mkdir -p "$DEVICE_OUT/screenshots"

reset_device() {
  adb shell settings put system font_scale 1.0 || true
  adb shell cmd uimode night no || true
  adb shell cmd connectivity airplane-mode disable || true
  adb shell svc wifi enable || true
  adb shell svc data enable || true
  adb shell settings put system user_rotation 0 || true
  # shellcheck disable=SC2086
  adb emu geo fix $GEO_FIX >/dev/null || true
}

for t in $TESTS; do
  log "running $t"
  adb logcat -c || true
  extra=()
  if [[ "$t" == t11_denyLocation ]]; then
    adb shell pm revoke "$PKG" android.permission.ACCESS_FINE_LOCATION || true
    adb shell pm revoke "$PKG" android.permission.ACCESS_COARSE_LOCATION || true
    extra=(-e denyLocation true)
  fi
  timeout 1500 adb shell am instrument -w -e class "$CLASS#$t" -e packsUrl "$PACKS_URL" -e outDir "$DEVICE_OUT" "${extra[@]}" \
    "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" > "$out/instrumentation-$t.txt" 2>&1
  adb logcat -d > "$out/logcat-$t.txt" || true
  tail -n 12 "$out/instrumentation-$t.txt" >&2 || true
  if [[ "$t" == t11_denyLocation ]]; then
    adb shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION || true
    adb shell pm grant "$PKG" android.permission.ACCESS_COARSE_LOCATION || true
  fi
  reset_device
  # Keep the output folder safe from a later test that wipes the app: the files are written by the shell user.
  adb pull "$DEVICE_OUT" "$out/" >/dev/null 2>&1 || true
  # The test's own screenshots (scaled, written by the app) live in its external files folder.
  mkdir -p "$out/orbit-explore/screenshots"
  adb pull "/sdcard/Android/data/$PKG/files/shots/." "$out/orbit-explore/screenshots/" >/dev/null 2>&1 || log "no app screenshots for $t"
  log "screenshots so far: $(ls "$out/orbit-explore/screenshots" | wc -l)"
done

# Cold starts: the app process killed, then started the way a shortcut, the widget, another app's link
# or a share does. Screenshot and screen text at 2 s and 8 s. Logged under cold-*.
cold() {
  local label="$1"; shift
  log "cold start: $label"
  adb shell am force-stop "$PKG" || true
  adb shell input keyevent KEYCODE_HOME || true
  sleep 1
  adb logcat -c || true
  adb shell am start "$@" > "$out/cold-$label-am.txt" 2>&1 || true
  for t in 2 8; do
    sleep $(( t == 2 ? 2 : 6 ))
    adb exec-out screencap -p > "$out/cold-$label-${t}s.png" 2>/dev/null || true
    adb shell uiautomator dump "$DEVICE_OUT/cold-$label-${t}s.xml" >/dev/null 2>&1 || true
  done
  adb logcat -d | grep -E "AndroidRuntime|FATAL|ANR in" | head -20 > "$out/cold-$label-crash.txt" || true
}
if [[ "${E2E_COLD:-1}" == 1 ]]; then
  M="$PKG/org.orbitmaps.app.MainActivity"
  adb shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION || true
  adb shell pm grant "$PKG" android.permission.ACCESS_COARSE_LOCATION || true
  adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
  cold home -n "$M" -a org.orbitmaps.app.action.NAVIGATE_HOME
  cold drive -n "$M" -a org.orbitmaps.app.action.DRIVE
  cold search -n "$M" -a org.orbitmaps.app.action.SEARCH
  cold geo -a android.intent.action.VIEW -d "'geo:52.3600,4.8852?q=52.3600,4.8852(Rijksmuseum)'" "$PKG"
  cold geosearch -a android.intent.action.VIEW -d "'geo:0,0?q=Vondelpark'" "$PKG"
  cold gmaps -a android.intent.action.VIEW -d "'https://www.google.com/maps/place/Vondelpark/@52.3579946,4.8686484,15z'" "$PKG"
  cold short -a android.intent.action.VIEW -d "'https://maps.app.goo.gl/abc123'" "$PKG"
  cold plain -n "$M"
  adb pull "$DEVICE_OUT" "$out/" >/dev/null 2>&1 || true
fi
log "done"
exit 0
