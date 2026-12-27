#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
trap 'adb logcat -d -s AndroidRuntime:E ReaderPerf:I > evidence/reader-logcat.txt 2>&1 || true' EXIT
adb devices -l | tee evidence/device.txt
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 36
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global "$scale" 1
done
# Dismiss the emulator's one-time immersive-mode tutorial before measuring.
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings get global animator_duration_scale | tee -a evidence/device.txt
git fetch --depth=1 origin refs/tags/v0.3.3:refs/tags/v0.3.3
if git diff --quiet v0.3.3 -- app/src/main; then
  candidate_changed=false
else
  candidate_changed=true
fi
base=/tmp/fuyu-reader-baseline
git worktree add --detach "$base" v0.3.3
mkdir -p "$base/app/src/androidTest/kotlin/dev/fuyu/app/ui"
cp app/src/androidTest/kotlin/dev/fuyu/app/ui/ReaderPerformanceUiTest.kt \
  "$base/app/src/androidTest/kotlin/dev/fuyu/app/ui/"
python3 tools/reader_probe.py "$base"
python3 tools/reader_probe.py "$PWD"

run_pass() {
  local root="$1" label="$2"
  (cd "$root" && bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --stacktrace) \
    | tee "evidence/$label-build.log"
  local apk="$root/app/build/outputs/apk/debug/app-x86_64-debug.apk"
  local test_apk
  test_apk="$(find "$root/app/build/outputs/apk/androidTest" -name '*.apk' -print -quit)"
  test -s "$apk" && test -s "$test_apk"
  adb shell pm clear dev.fuyu.app || true
  adb install -r -t "$apk"
  adb install -r -t "$test_apk"
  adb logcat -c
  adb shell screenrecord --time-limit 180 --size 720x1280 --bit-rate 4000000 \
    "/sdcard/reader-$label.mp4" > "evidence/$label-screenrecord.log" 2>&1 &
  local recorder=$!
  local test_class=dev.fuyu.app.ui.ReaderPerformanceUiTest
  adb shell am instrument -w -e class "$test_class#measureRealTouchToVisiblePanels" \
    -e label "$label" dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner \
    | tee "evidence/$label-timing.txt"
  grep -Fq 'OK (1 test)' "evidence/$label-timing.txt"
  adb shell am instrument -w -e class "$test_class#measureChapterLookupCost" \
    -e label "$label" dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner \
    | tee "evidence/$label-lookup.txt"
  grep -Fq 'OK (1 test)' "evidence/$label-lookup.txt"
  set +e
  adb shell am instrument -w -e class "$test_class#gesturesModesAndContrastScreens" \
    -e label "$label" dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner \
    | tee "evidence/$label-gestures.txt"
  local result=${PIPESTATUS[0]}
  set -e
  adb shell pkill -INT screenrecord || true
  wait "$recorder" || true
  adb pull "/sdcard/reader-$label.mp4" "evidence/$label.mp4"
  adb pull "/sdcard/Android/data/dev.fuyu.app/files/reader-evidence" "evidence/$label-screens" || true
  adb logcat -d -s ReaderPerf:I | tee "evidence/$label-metrics.txt"
  if [ "$label" = candidate ]; then
    test "$result" = 0
    grep -Fq 'OK (1 test)' "evidence/$label-gestures.txt"
    ! grep -q 'FAILURES!!!' "evidence/$label-gestures.txt"
  elif ! grep -Fq 'OK (1 test)' "evidence/$label-gestures.txt"; then
    echo "::warning::Baseline gesture scenario failed; see evidence."
  fi
}
run_pass "$base" baseline
if [ "$candidate_changed" = true ]; then
  run_pass "$PWD" candidate
  # The probes are only for measuring. Run the normal build and full test suite too.
  git restore app/src/main/kotlin/dev/fuyu/app/manga/MangaReaderScreen.kt
  rm -f app/src/debug/kotlin/dev/fuyu/app/manga/ReaderPerfProbe.kt
  bash ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin \
    :app:connectedDebugAndroidTest --stacktrace | tee evidence/normal-tests.log
  mkdir -p evidence/test-results
  find app/build/outputs/androidTest-results/connected -name '*.xml' -exec cp --parents {} evidence/test-results/ \;
else
  echo 'Baseline only, production reader unchanged.'
fi
