#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence/kotatsu
package=dev.fuyu.app
remote=/sdcard/Android/data/$package/files
runner=$package.test/androidx.test.runner.AndroidJUnitRunner
test_class=dev.fuyu.app.manga.KotatsuPortEvidenceTest#captureSourcesAndContinuousZoom

# Capture the installed icon in the emulator's launcher app drawer.
adb shell input keyevent KEYCODE_HOME
sleep 3
size="$(adb shell wm size | tr -d '\r' | tail -1 | grep -oE '[0-9]+x[0-9]+')"
width="${size%x*}"; height="${size#*x}"
x=$((width / 2)); top=$((height / 4)); bottom=$((height * 85 / 100))
adb shell input swipe "$x" "$bottom" "$x" "$top" 500
sleep 2
found=0
for step in $(seq 1 12); do
  adb shell uiautomator dump /sdcard/fuyu-launcher.xml >/dev/null
  adb exec-out cat /sdcard/fuyu-launcher.xml > /tmp/fuyu-launcher.xml
  if grep -Eq '(text|content-desc)="Fuyu"' /tmp/fuyu-launcher.xml; then
    found=1
    break
  fi
  adb shell input swipe "$x" "$bottom" "$x" "$top" 450
  sleep 1
done
adb exec-out screencap -p > evidence/kotatsu/launcher.png
echo "Fuyu visible in launcher: $found" | tee evidence/kotatsu/launcher-status.txt
test "$found" = 1

for variant in ru-light en-amoled; do
  adb shell pm clear "$package" >/dev/null
  record_pid=
  if [[ "$variant" == ru-light ]]; then
    adb shell screenrecord --time-limit 120 --bit-rate 4000000 /sdcard/fuyu-webtoon.mp4 >/dev/null 2>&1 &
    record_pid=$!
    sleep 2
  fi
  set +e
  adb shell am instrument -w -e class "$test_class" -e kotatsuEvidence true -e portVariant "$variant" "$runner" \
    | tee "evidence/kotatsu/$variant.txt"
  test_result=${PIPESTATUS[0]}
  set -e
  if [[ -n "$record_pid" ]]; then
    adb shell 'pkill -INT screenrecord || true'
    wait "$record_pid" || true
    adb pull /sdcard/fuyu-webtoon.mp4 evidence/kotatsu/webtoon.mp4
    test -s evidence/kotatsu/webtoon.mp4
  fi
  # Preserve partial screenshots if the instrumentation assertion fails.
  adb pull "$remote/kotatsu-evidence/$variant" "evidence/kotatsu/" || true
  test "$test_result" = 0
  grep -Fq 'OK (1 test)' "evidence/kotatsu/$variant.txt"
  ! grep -q 'FAILURES!!!' "evidence/kotatsu/$variant.txt"
  test "$(find "evidence/kotatsu/$variant" -name '*.png' | wc -l)" -ge 7
done
