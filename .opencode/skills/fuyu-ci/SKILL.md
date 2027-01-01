---
name: Fuyu CI
description: Inspect, trigger, and diagnose GitHub Actions builds and UI checks for dodoko-yuria/Fuyu
---

# Fuyu CI

Fuyu (`dodoko-yuria/Fuyu`) builds and tests only in GitHub Actions. Never run the Gradle wrapper locally on this machine.

## Workflows

- `ci.yml` — on pushes to `main` and pull requests: computes `FUYU_VERSION_CODE` from commit timestamp, prepares signing (optional), runs `./gradlew :app:testDebugUnitTest :app:assembleDebug --configuration-cache --stacktrace`, writes a JVM test summary, checks debug APKs exist.
- `android-ui.yml` — on `workflow_dispatch` and `android-ui/**` branches: boots an API 36 x86_64 emulator, runs `tools/android_ui_check.sh` (or `tools/reader_ui_check.sh` for `android-ui/reader-*`), uploads `android-ui-evidence` artifacts. Timeout 120 minutes.
- `release.yml` — on push to `main` touching `app/build.gradle.kts` or `workflow_dispatch`: `tools/prepare_release.sh`, builds signed release APKs for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and creates a draft GitHub release.
- `inspect-evidence.yml` — historical manual helper for `inspection/v0.3.3`.

## Commands

```sh
gh run list -R dodoko-yuria/Fuyu --limit 10
gh run view <run-id> -R dodoko-yuria/Fuyu
gh run view <run-id> -R dodoko-yuria/Fuyu --log-failed
gh run view <run-id> -R dodoko-yuria/Fuyu --json status,conclusion,jobs
gh run watch <run-id> -R dodoko-yuria/Fuyu
gh pr checks <number> -R dodoko-yuria/Fuyu
gh workflow run ci.yml -R dodoko-yuria/Fuyu
gh workflow run android-ui.yml -R dodoko-yuria/Fuyu --ref <branch>
```

Only trigger or cancel workflow runs when the user explicitly asks.

## Diagnosing failures

1. Map failing job/step to the workflow definitions above.
2. For JVM test failures, download logs or artifacts (`gh run download <run-id> -R dodoko-yuria/Fuyu`) and find `TEST-*.xml` / stack traces.
3. For Android UI failures, check the `android-ui-evidence` artifact (screenshots, `android-runtime.log`, `candidate-build.log`).
4. Common non-code failures: Actions billing/spending limit, missing signing secrets (PR runs intentionally skip signing), Gradle configuration-cache issues.
5. After suggesting a fix, note that verification must happen through a new CI run on GitHub.

## Environment note

This machine is Termux on Android with no JDK/Android SDK; `gh` is authenticated for `dodoko-yuria`.
