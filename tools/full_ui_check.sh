#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence/screens
original_size="$(adb shell wm size | tr -d '\r' | sed -n 's/^Override size: //p')"
original_font="$(adb shell settings get system font_scale | tr -d '\r')"
restore_display() {
  if [[ -n "$original_size" ]]; then adb shell wm size "$original_size" || true
  else adb shell wm size reset || true; fi
  if [[ "$original_font" == "null" ]]; then adb shell settings delete system font_scale || true
  else adb shell settings put system font_scale "$original_font" || true; fi
}
finish_evidence() {
  local result=$?
  restore_display
  adb logcat -d -s AndroidRuntime:E > evidence/runtime.log 2>&1 || true
  if (( result != 0 )); then
    adb pull /sdcard/Android/data/dev.fuyu.app/files/full-ui-evidence evidence/failed-screens || true
  fi
}
trap finish_evidence EXIT
adb shell settings put secure immersive_mode_confirmations confirmed
bash ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin \
  :app:assembleDebugAndroidTest --stacktrace | tee evidence/build.log
app=app/build/outputs/apk/debug/app-x86_64-debug.apk
test_apk="$(find app/build/outputs/apk/androidTest -name '*.apk' -print -quit)"
test -s "$app" && test -s "$test_apk"
adb install -r -t "$app"
adb install -r -t "$test_apk"
# Check the gesture recording early, before the longer regression suite.
bash tools/kotatsu_ui_check.sh
for variant in ru-light en-amoled; do
  adb shell pm clear dev.fuyu.app
  if [[ "$variant" == en-amoled ]]; then
    adb shell wm size 300x600
    adb shell settings put system font_scale 1.3
    language=en
  else
    language=ru
  fi
  adb shell am instrument -w -e class dev.fuyu.app.ui.FullUiAuditTest \
    -e fullUiAudit true -e auditVariant "$variant" -e auditLocale "$language" \
    dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee "evidence/$variant-instrumentation.txt"
  grep -Fq 'OK (1 test)' "evidence/$variant-instrumentation.txt"
  ! grep -q 'FAILURES!!!' "evidence/$variant-instrumentation.txt"
  adb pull "/sdcard/Android/data/dev.fuyu.app/files/full-ui-evidence/$variant" "evidence/screens/"
  test "$(find "evidence/screens/$variant" -name '*.png' | wc -l)" -ge 20
done
restore_display
adb shell pm clear dev.fuyu.app
bash ./gradlew :app:connectedDebugAndroidTest --stacktrace | tee evidence/connected.log
python3 tools/summarize_android_ui.py app/build/outputs/androidTest-results/connected | tee evidence/test-counts.txt

# Save screenshots from the production navigation and reader fixtures as well.
adb install -r -t "$app"
adb install -r -t "$test_apk"
run_test() {
  local test_name="$1" output="$2"
  adb shell am instrument -w -e class "$test_name" \
    dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$output"
  grep -Fq 'OK (1 test)' "$output"
  ! grep -q 'FAILURES!!!' "$output"
}
adb shell pm clear dev.fuyu.app
run_test 'dev.fuyu.app.ui.DetailsNavigationUiTest#repeatedNavigationAndIntermediateStates' evidence/details-test.txt
adb pull /sdcard/Android/data/dev.fuyu.app/files/ui-evidence evidence/details-screens
run_test 'dev.fuyu.app.ui.ReaderPerformanceUiTest#gesturesModesAndContrastScreens' evidence/reader-gestures.txt
adb pull /sdcard/Android/data/dev.fuyu.app/files/reader-evidence evidence/reader-screens

bash tools/upgrade_ui_check.sh

# The timing probe lives in a disposable worktree and never enters the release.
probe=/tmp/fuyu-full-ui-reader-probe
git worktree add --detach "$probe" HEAD
python3 tools/reader_probe.py "$probe"
(cd "$probe" && bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --stacktrace) \
  | tee evidence/reader-probe-build.log
probe_test="$(find "$probe/app/build/outputs/apk/androidTest" -name '*.apk' -print -quit)"
adb install -r -t "$probe/app/build/outputs/apk/debug/app-x86_64-debug.apk"
adb install -r -t "$probe_test"
adb logcat -c
run_test 'dev.fuyu.app.ui.ReaderPerformanceUiTest#measureRealTouchToVisiblePanels' evidence/reader-timing.txt
adb logcat -d -s ReaderPerf:I | tee evidence/reader-metrics.txt
adb pull /sdcard/Android/data/dev.fuyu.app/files/reader-evidence evidence/reader-probe
git worktree remove --force "$probe"

# Compare identical anonymized states with the original main on the same AVD.
base_sha=bb99a7febc7e3e36807a0d40dcabbfb5c9849dde
base=/tmp/fuyu-full-ui-baseline
git fetch --depth=1 origin "$base_sha"
git worktree add --detach "$base" "$base_sha"
cp app/src/androidTest/kotlin/dev/fuyu/app/ui/RouteComparisonUiTest.kt \
  "$base/app/src/androidTest/kotlin/dev/fuyu/app/ui/RouteComparisonUiTest.kt"
(cd "$base" && bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --stacktrace) \
  | tee evidence/route-baseline-build.log
compare_routes() {
  local label="$1" apk="$2" tests="$3"
  adb shell pm clear dev.fuyu.app
  adb install -r -t "$apk"
  adb install -r -t "$tests"
  adb shell am instrument -w -e class 'dev.fuyu.app.ui.RouteComparisonUiTest#compareRoutes' \
    -e routeComparison true -e comparison "$label" \
    dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee "evidence/route-$label.txt"
  grep -Fq 'OK (1 test)' "evidence/route-$label.txt"
  ! grep -q 'FAILURES!!!' "evidence/route-$label.txt"
  mkdir -p evidence/route-comparison
  adb pull "/sdcard/Android/data/dev.fuyu.app/files/route-comparison/$label" evidence/route-comparison/
}
base_tests="$(find "$base/app/build/outputs/apk/androidTest" -name '*.apk' -print -quit)"
compare_routes before "$base/app/build/outputs/apk/debug/app-x86_64-debug.apk" "$base_tests"
compare_routes after "$app" "$test_apk"
git worktree remove --force "$base"
