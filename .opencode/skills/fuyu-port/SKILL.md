---
name: Fuyu porting
description: Port features between Fuyu, Kotatsu-Redo, and Sakura following the repository's conventions and docs
---

# Fuyu porting

Fuyu adapts code from two upstream projects. Follow their pinned revisions and attribution requirements.

## Reference revisions (see NOTICE and docs/)

- Kotatsu-Redo: `7f8b37758c2c16ab7f763c10b08bb7c890e36e64` (https://github.com/Kotatsu-Redo/Kotatsu-Redo)
- Sakura: `871b0e463bd732b09bd932af365cfe49a1e0237a` (0.32.4) and `708ecdffb9128dcf175a404e3097f60f70d9fa89` for earlier shared screens; https://github.com/dodoko-yuria/Sakura
- Parser: `com.github.clquwu:kotatsu-parsers-redo:5f2e793e97` (jitpack, pinned in `settings.gradle.kts`/`app/build.gradle.kts`)

## Documentation to update

- `docs/KotatsuPort.md` — tables of ported functions, original Kotatsu paths, changes in Fuyu, and verification (tests/UI evidence).
- `docs/SakuraUiPort.md` — UI correspondence tables, adaptation notes and evidence.
- Manual verification status must be stated honestly: note when something was not checked on a device.
- `tools/audit_sakura_ui.py` verifies donor revision hashes and exact-file pairs; update it when porting Sakura UI files.

## Conventions

- License `GPL-3.0-only`; SPDX header `// SPDX-License-Identifier: GPL-3.0-only` at the top of Kotlin files.
- Keep upstream attribution and revision notes in `NOTICE`.
- Fuyu deliberately excludes: remote parser executable bundles, automatic CAPTCHA solving, Shikimori tracking (removed), private/incognito reading, estimated reading time, external proxy for images.
- Parser host and network layer are Fuyu-specific (`MangaParserContext`, `SourceNetwork`, `MangaRepository`); adapt, don't copy framework code blindly.
- Add JVM tests under `app/src/test/kotlin/dev/fuyu/app/...` or instrumented tests under `app/src/androidTest/...`; describe verification in the port docs.
- UI strings: Russian default in `res/values/`, English in `res/values-en/` (matching keys).
- Builds/tests run in GitHub Actions only; do not run Gradle locally on Termux.

## Workflow

1. Read the relevant upstream revision file via `gh api repos/<owner>/<repo>/contents/<path>?ref=<sha>` or web fetch if available.
2. Compare against the existing Fuyu implementation; list what to adapt (package names, resources, state holders, storage).
3. Implement focused changes preserving existing Fuyu behavior and data/backup compatibility.
4. Add or update tests and port docs.
5. Verify via CI on GitHub (`gh run list -R dodoko-yuria/Fuyu`); report unverified device-only behavior explicitly.
