#!/usr/bin/env bash
# Screenshot tour (UxTourE2ETest) on a booted emulator: APK_DIR OUT_DIR.
set -uo pipefail
apks="${1:?}"; out="${2:?}"
PKG=org.orbitmaps.app.debug
TEST_PKG="$PKG.test"
PACKS_URL="${PACKS_URL:-http://10.0.2.2:8000/packs/}"
DEVICE_OUT=/sdcard/orbit-e2e
mkdir -p "$out"
adb wait-for-device
for _ in $(seq 1 120); do [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break; sleep 2; done
abi="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
app_apk="$(find "$apks" -name "app-$abi-debug.apk" | head -1)"
test_apk="$(find "$apks" -name "*androidTest*.apk" | head -1)"
adb install -r -g "$app_apk"; adb install -r "$test_apk"
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
adb shell cmd locale set-app-locales "$PKG" --locales en-NL >/dev/null 2>&1 || true
adb emu geo fix 4.90096 52.37743 >/dev/null || true
adb shell rm -rf "$DEVICE_OUT"; adb shell mkdir -p "$DEVICE_OUT/screenshots" "$DEVICE_OUT/video"
adb logcat -c || true
adb shell am instrument -w -e class org.orbitmaps.app.e2e.UxTourE2ETest -e packsUrl "$PACKS_URL" -e outDir "$DEVICE_OUT" \
  "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrumentation-ux.txt"
adb logcat -d > "$out/logcat-ux.txt" || true
adb pull "$DEVICE_OUT" "$out/" >/dev/null || true
exit 0
