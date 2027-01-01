# Fuyu project instructions

## Build and verification

- Builds and tests run in **GitHub Actions only**. Do not run `./gradlew` locally (this Termux device has no JDK/Android SDK).
- Inspect CI with read-only `gh` commands (`gh run list -R dodoko-yuria/Fuyu`, `gh run view <id> -R dodoko-yuria/Fuyu --log-failed`). Trigger workflows only when the user asks.
- Main CI command: `./gradlew :app:testDebugUnitTest :app:assembleDebug --configuration-cache --stacktrace`.
- Android UI checks run only via `android-ui.yml` on `android-ui/**` branches or `workflow_dispatch`; they use Android API 36 x86_64 emulators and upload evidence artifacts.
- Pushing commits to GitHub is allowed so CI can verify changes. Do not force-push, rewrite history, or push without the user's request.

## Project facts

- Kotlin + Jetpack Compose, single Gradle module `:app`, application ID `dev.fuyu.app`, minSdk 26, compileSdk/targetSdk 36, JDK 21, Gradle wrapper, Kotlin 2.4.x with `kotlin.code.style=official`.
- Source root: `app/src/main/kotlin/dev/fuyu/app/` (`data`, `lock`, `manga`, `manga/opds`, `manga/pdf`, `network`, `reader`, `ui`, `ui/library`, `ui/reader`, `ui/settings`, `widget`).
- JVM tests: `app/src/test/kotlin/...` (JUnit 4 + coroutines-test). Instrumented/UI tests: `app/src/androidTest/kotlin/...`.
- Parser dependency is pinned to `com.github.clquwu:kotatsu-parsers-redo:5f2e793e97` (jitpack). Remote parser bundles and automatic CAPTCHA solving are intentionally excluded.
- License: GPL-3.0-only. New Kotlin files start with `// SPDX-License-Identifier: GPL-3.0-only`. Preserve upstream attribution in `NOTICE`.
- Default Android resources (`app/src/main/res/values/`) are Russian; English translations live in `values-en/`. User-visible strings must be added to both (and any other values-* locale present) with matching keys.
- Porting work from Kotatsu-Redo / Sakura is tracked in `docs/KotatsuPort.md` and `docs/SakuraUiPort.md`; update those tables and verification notes when ports change. `tools/audit_sakura_ui.py` checks pinned revision hashes.
- `versionName` lives in `app/build.gradle.kts`; `versionCode` is derived from commit timestamp in CI — never hardcode/edit it. Release notes come from `CHANGELOG.md` (`## Unreleased` and `## X.Y.Z` sections).
- Generated/binary assets: launcher icons are regenerated with `tools/render_icons.sh` / `tools/render_winter_icons.sh`, not edited by hand.

## Working style

- Answer the user in Russian unless they write in another language; keep code, identifiers, commit messages and CHANGELOG entries in English (workflow comments/docs are Russian).
- Keep changes focused; commit and push changes when asked so CI verifies them.
