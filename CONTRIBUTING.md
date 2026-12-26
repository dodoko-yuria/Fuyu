# Contributing to Sakura

## Development environment

Use JDK 17, Gradle 9.4.1 and Android SDK 36. See [README](README.md) for the build command and [ARCHITECTURE](ARCHITECTURE.md) for the implementation details.

## Contributions

- Keep changes focused. Verify affected call sites, resource keys (RU/EN), saved-data compatibility and relevant tests.
- Use concise English commit messages, such as `fix: restore reader scroll position` or `docs: update installation instructions`.
- Do not rewrite published history or tags. Do not commit generated build files, credentials, signing keys or local configuration.
- Report reproducible defects with application and Android versions, steps, and sanitized diagnostic logs. Never include API keys, cookies or personal information.
- Record user-visible changes in [CHANGELOG](CHANGELOG.md) using Added, Changed, Fixed, Removed and Security where applicable. Keep stable task IDs and verification status in [BACKLOG](BACKLOG.md).
- For documentation and comment-only commits, `[skip ci]` avoids unnecessary push builds. Do not bypass verification of executable changes.
- Coordinate expensive or network-dependent compatibility tests separately from application compilation.

## Architecture and compatibility

- Android only, minSdk 26; light novels, web novels, EPUB and FB2. Kotlin, Jetpack Compose, Material 3, Koin, OkHttp, Coil and QuickJS. Application data uses JSON, SharedPreferences and files; WorkManager maintains its own Room database for scheduled library updates.
- Online sources are installed by the reader via repository URLs or JavaScript files. Do not bundle sources. Preserve LNReader v3.0.0 compatibility and keep `js-runtime/src/bootstrap.js` synchronized with the embedded asset.
- Novel page cache has no TTL; its size is bounded. Updates are manual unless automatic library checks are enabled. Automatic checks are disabled by default.
- Read status is independent for source translation branches. Store original and translated chapters separately. Translation must not automatically download originals; displaying an original must not delete its translation.
- No synthetic All category. Unassigned novels appear without an active category; deleting a category does not remove its novels.
- History is the default start screen. Preserve configurable startup and the order of the five navigation tabs (History, Library, Feed, Sources and Settings).
- Preserve library, history, bookmarks, positions, settings, downloads, translations and local imports. Incompatible persistence changes require migrations.
- Exclude credentials, cookies and browser storage from exported data and logs. Preserve exact-origin restrictions for source sessions; CookieManager follows domain rules rather than per-plugin isolation. Plugin storage may contain arbitrary secrets and is excluded from backup. Keep newly introduced secrets outside exported preferences.
- When adapting code from other projects, preserve attribution, license notices and upstream behavior. See [NOTICE](NOTICE).

## UI conventions

- Support light, dark and AMOLED themes, Material You and custom accent colors. Keep Russian and English resources synchronized; Russian UI addresses the reader as «Вы».
- Use SakuraTonalButton for ordinary secondary actions, while retaining the distinct semantics of primary buttons, input fields and chips.
- Use bodySmall and onSurfaceVariant for secondary explanations. Maintain sufficient contrast.
- Reuse SakuraAlertDialog, SettingsOptionDialog, SettingsRadioDialog and SettingsRadioRow for modal choices. Standard modal width is adaptive up to 320 dp, with scrollable content when needed. Full-screen editors and reader sheets use their own layouts.
- Avoid opaque list backgrounds in dialogs, mismatched system bars and unnecessary decorative dividers. Retain functional boundaries and chapter-content dividers.
- Storage charts show distinct rounded segments and exact sizes in the legend. If small segments are enlarged visually, explain this; do not combine internal cache with an unrelated external volume.

## Performance and reliability

- Avoid unnecessary recomposition, subscriptions, sorting, network calls, file scans, writes and main-thread blocking.
- Reuse existing indexes and ConflatedSnapshotWriter; respect WebView and QuickJS lifecycles.
- Check reflection and consumer R8 rules before changing dependencies. WorkManager requires the appropriate RoomDatabase, InputMerger, ListenableWorker and initializer names and constructors.
- Check Koin, reflection, serialization, manifests, JavaScript and tests before removing apparently unused code. Do not infer measured speedups from static inspection.
- Keep refactoring narrowly scoped and avoid unnecessary dependencies. See [PERFORMANCE.md](PERFORMANCE.md) for measurement procedures.

## Build and release

- Sources are stored directly in Git. CI compiles and tests the Debug app; Release builds signed APKs with R8 and resource shrinking; Plugin tests verifies JS/QuickJS/LNReader and Android instrumented tests independently.
- Preserve the existing push and manual triggers, ABI splits, signing, release validation, Gradle build/configuration caches and parallel execution. Release APKs are published directly without intermediate APK artifacts. Do not duplicate the Release build in CI.
- Keep signing keys outside the repository. Do not export configuration cache entries containing secrets without encryption.
- Use PATCH for fixes, MINOR for larger compatible updates, MAJOR for incompatible releases. Check existing tags, update versionName for application releases and preserve the common versionCode mechanism. Never replace published tags or releases.
- Documentation-only commits do not require a version bump. The Release workflow rejects an already published version; use `[skip ci]` for documentation and comment-only changes rather than altering the workflow.

## Verification

Successful compilation is not proof of on-device behavior. Record actual verification and known limitations. Test signed Release startup separately when R8 or reflection-sensitive code changes.
