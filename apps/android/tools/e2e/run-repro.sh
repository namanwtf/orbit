#!/usr/bin/env bash
# Runs PackUpdateReproTest's three phases, each in its own app process, with a
# force-stop and a fresh launch before the relaunch phase.
#   run-repro.sh APK_DIR OUT_DIR
set -uo pipefail
apks="${1:?}"; out="${2:?}"
PKG=org.orbitmaps.app.debug
TEST_PKG="$PKG.test"
PACKS_URL="${PACKS_URL:-http://10.0.2.2:8000/packs/}"
REAL_URL="${REAL_URL:-https://github.com/namanwtf/orbit/releases/download/packs-latest/}"
DEVICE_OUT=/sdcard/orbit-e2e
CLASS=org.orbitmaps.app.e2e.PackUpdateReproTest
mkdir -p "$out"
log() { printf '[repro] %s\n' "$*" >&2; }
adb wait-for-device
for _ in $(seq 1 120); do
  [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break
  sleep 2
done
abi="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
app_apk="$(find "$apks" -name "app-$abi-debug.apk" | head -1)"
test_apk="$(find "$apks" -name "*androidTest*.apk" | head -1)"
adb uninstall "$TEST_PKG" >/dev/null 2>&1 || true
adb uninstall "$PKG" >/dev/null 2>&1 || true
adb install -r -g "$app_apk"
adb install -r "$test_apk"
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
adb shell rm -rf "$DEVICE_OUT"
adb shell mkdir -p "$DEVICE_OUT/screenshots"
for t in a1Fresh b1Update c1Relaunch; do
  log "phase $t"
  adb logcat -c || true
  if [[ "$t" == c1Relaunch ]]; then adb shell am force-stop "$PKG"; sleep 3; fi
  adb shell am instrument -w -e class "$CLASS#$t" -e packsUrl "$PACKS_URL" -e realUrl "$REAL_URL" -e outDir "$DEVICE_OUT" \
    "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrumentation-$t.txt"
  adb logcat -d > "$out/logcat-$t.txt" || true
  # Files on the phone after the phase (the app is debuggable).
  adb shell run-as "$PKG" ls -la --full-time files/packs/delhi-ncr > "$out/files-$t.txt" 2>&1 || true
done
adb pull "$DEVICE_OUT" "$out/" >/dev/null || log "nothing to pull"
exit 0
