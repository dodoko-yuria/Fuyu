#!/usr/bin/env bash
set -euo pipefail

mkdir -p evidence
collect_logs() {
  local result=$?
  adb logcat -d -s AndroidRuntime:E > evidence/android-runtime.log 2>&1 || true
  if [ "$result" -ne 0 ]; then
    echo "::group::Android runtime errors"
    tail -150 evidence/android-runtime.log
    echo "::endgroup::"
  fi
}
trap collect_logs EXIT

adb devices -l | tee evidence/device.txt
test "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 36
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
adb shell getprop ro.build.version.release | tee -a evidence/device.txt
adb shell getprop ro.build.version.sdk | tee -a evidence/device.txt
adb shell getprop ro.product.cpu.abi | tee -a evidence/device.txt
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global "$scale" 1
done
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings get global animator_duration_scale | tee -a evidence/device.txt

if [[ "${GITHUB_REF_NAME:-}" == android-ui/full-ui-* ]]; then
  exec bash tools/full_ui_check.sh
fi

bash ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin \
  :app:assembleDebugAndroidTest --stacktrace | tee evidence/candidate-build.log

# Render the original v0.3.2 and candidate checking state on this same emulator.
base=80b8e36479266cf690f589ef066688512978da4a
git fetch --depth=1 origin "$base"
git worktree add --detach /tmp/fuyu-baseline "$base"
mkdir -p /tmp/fuyu-baseline/app/src/androidTest/kotlin/dev/fuyu/app/ui
cp app/src/androidTest/kotlin/dev/fuyu/app/ui/DetailsBaselineUiTest.kt \
  /tmp/fuyu-baseline/app/src/androidTest/kotlin/dev/fuyu/app/ui/
(cd /tmp/fuyu-baseline && bash ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --stacktrace) \
  | tee evidence/baseline-build.log

install_build() {
  local root="$1"
  local app="$root/app/build/outputs/apk/debug/app-x86_64-debug.apk"
  local test_apk
  test_apk="$(find "$root/app/build/outputs/apk/androidTest" -name '*.apk' -print -quit)"
  test -f "$app" && test -f "$test_apk"
  adb install -r -t "$app"
  adb install -r -t "$test_apk"
}
instrument() {
  local klass="$1" expected="$2" log="$3"
  adb shell am instrument -w -e class "$klass" -e expected "$expected" \
    dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$log"
  grep -Fq 'OK (1 test)' "$log"
  ! grep -q 'FAILURES!!!' "$log"
}
baseline_class=dev.fuyu.app.ui.DetailsBaselineUiTest
navigation_class='dev.fuyu.app.ui.DetailsNavigationUiTest#repeatedNavigationAndIntermediateStates'
evidence_dir=/sdcard/Android/data/dev.fuyu.app/files/ui-evidence
install_build /tmp/fuyu-baseline
instrument "$baseline_class" legacy evidence/baseline-instrumentation.txt
adb pull "$evidence_dir/legacy-checking.png" evidence/legacy-checking.png
adb shell am force-stop dev.fuyu.app
adb shell pm clear dev.fuyu.app
install_build "$PWD"

# Exercise the real application startup before running instrumentation.
adb shell am start -W -n dev.fuyu.app/.MainActivity | tee evidence/startup.txt
grep -q 'Status: ok' evidence/startup.txt
adb shell pidof dev.fuyu.app | tee -a evidence/startup.txt
adb exec-out screencap -p > evidence/startup.png
adb shell am force-stop dev.fuyu.app

bash ./gradlew :app:connectedDebugAndroidTest --stacktrace | tee evidence/connected.log
mkdir -p evidence/results
find app/build/outputs/androidTest-results/connected -name '*.xml' -exec cp --parents {} evidence/results/ \;
python3 tools/summarize_android_ui.py evidence/results | tee evidence/test-counts.txt
adb pull /sdcard/Android/data/dev.fuyu.app/files/webtoon-geometry evidence/webtoon-geometry
# Capture reader controls, settings, pinch/scroll frames and their visual regression video.
bash tools/kotatsu_ui_check.sh
install_build "$PWD"
# Verify a persisted snapshot across a process restart with connectivity disabled.
disk_class='dev.fuyu.app.manga.DetailsDiskUiTest#diskCacheAcrossProcess'
for phase in seed read; do
  if [ "$phase" = read ]; then
    adb shell am force-stop dev.fuyu.app
    adb shell cmd connectivity airplane-mode enable || true
    adb shell svc wifi disable || true
    adb shell svc data disable || true
  fi
  adb shell am instrument -w -e class "$disk_class" -e phase "$phase" \
    dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee "evidence/disk-$phase.txt"
  grep -Fq 'OK (1 test)' "evidence/disk-$phase.txt"
done
adb shell cmd connectivity airplane-mode disable || true
adb shell svc wifi enable || true
adb shell svc data enable || true
# Also run a recorded pass so the navigation evidence survives Gradle's device cleanup.
install_build "$PWD"
instrument "$baseline_class" fixed evidence/fixed-instrumentation.txt
adb pull "$evidence_dir/fixed-checking.png" evidence/fixed-checking.png
adb shell screenrecord --time-limit 180 --size 720x1280 --bit-rate 4000000 /sdcard/fuyu-navigation.mp4 \
  > evidence/screenrecord.log 2>&1 &
recorder=$!
set +e
instrument "$navigation_class" fixed evidence/navigation-instrumentation.txt
result=$?
set -e
adb shell pkill -INT screenrecord || true
wait "$recorder" || true
adb pull /sdcard/fuyu-navigation.mp4 evidence/navigation.mp4
adb pull "$evidence_dir" evidence/screens
command -v ffmpeg >/dev/null || { sudo apt-get update && sudo apt-get install -y ffmpeg; }
mkdir -p evidence/frames
ffmpeg -hide_banner -loglevel error -i evidence/navigation.mp4 \
  -vf 'fps=2,scale=144:-1,tile=6x6' -y evidence/frames/frame-%03d.png
test "$result" = 0
