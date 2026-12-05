#!/usr/bin/env bash
# QA only (never merged): the same gesture test on the fixed app (e2e-out) and the unfixed app (e2e-before).
set -uo pipefail
mkdir -p apks-after apks-before
cp apks/apk/debug/app-x86_64-debug.apk apks-after/
cp apks/before/app-x86_64-debug.apk apks-before/
find apks -name '*androidTest*.apk' -exec cp {} apks-after/ \; -exec cp {} apks-before/ \;
ls -lR apks-after apks-before
bash apps/android/tools/e2e/run-e2e.sh apks-after e2e-out || echo "after run failed"
bash apps/android/tools/e2e/run-e2e.sh apks-before e2e-before || echo "before run failed"
exit 0
