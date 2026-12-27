#!/usr/bin/env bash
set -euo pipefail
mkdir -p evidence
base=/tmp/fuyu-legacy-upgrade
base_sha=2ff2b482fa82ac464a89d1c9639f1771f75b2af8
git fetch --depth=1 origin "$base_sha"
git worktree add --detach "$base" "$base_sha"
cleanup() { git worktree remove --force "$base" || true; }
trap cleanup EXIT
(cd "$base" && bash ./gradlew :app:assembleDebug --stacktrace) | tee evidence/upgrade-build.log
old="$base/app/build/outputs/apk/debug/app-x86_64-debug.apk"
new=app/build/outputs/apk/debug/app-x86_64-debug.apk
tests="$(find app/build/outputs/apk/androidTest -name '*.apk' -print -quit)"
adb install -r -t "$old"
adb shell pm clear dev.fuyu.app
adb shell am start -W -n dev.fuyu.app/.MainActivity >/dev/null
adb shell am force-stop dev.fuyu.app
adb install -r -t "$tests"
run_upgrade_test() {
  local name="$1" log="$2"
  adb shell am instrument -w -e class "$name" -e upgradeCheck true \
    dev.fuyu.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$log"
  grep -Fq 'OK (1 test)' "$log"
  ! grep -q 'FAILURES!!!' "$log"
}
run_upgrade_test 'dev.fuyu.app.manga.LegacySeedTest#seedLegacy' evidence/upgrade-seed.txt
adb install -r -t "$new"
run_upgrade_test 'dev.fuyu.app.manga.LegacyUpgradeTest#verifyLegacy' evidence/upgrade-verify.txt
