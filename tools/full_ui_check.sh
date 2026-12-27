#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
trap 'adb logcat -d -s AndroidRuntime:E > evidence/runtime.log 2>&1 || true' EXIT
adb shell settings put secure immersive_mode_confirmations confirmed
bash ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin \
  :app:assembleDebugAndroidTest --stacktrace | tee evidence/build.log
app=app/build/outputs/apk/debug/app-x86_64-debug.apk
test_apk="$(find app/build/outputs/apk/androidTest -name '*.apk' -print -quit)"
test -s "$app" && test -s "$test_apk"
adb install -r -t "$app"
adb install -r -t "$test_apk"
adb shell pm clear dev.fuyu.app
adb shell am instrument -w -e class dev.fuyu.app.ui.FullUiAuditTest \
  -e fullUiAudit true dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee evidence/instrumentation.txt
adb pull /sdcard/Android/data/dev.fuyu.app/files/full-ui-evidence evidence/screens || true
grep -Fq 'OK (1 test)' evidence/instrumentation.txt
! grep -q 'FAILURES!!!' evidence/instrumentation.txt
test "$(find evidence/screens -name '*.png' | wc -l)" -ge 20
