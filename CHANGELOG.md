# Changelog

All notable changes to Sakura are documented here. New entries follow the categories in [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Historical entries preserve their original language and verification status. Early release records are incomplete.

## Unreleased

### Changed

- Reorganize project documentation and contributor guidelines; no application behavior changes.

## v0.32.3

### Changed

- Add consistent theme-aware Material icons to settings, including reader, appearance, network, storage, backup, logs, updates, recommendations and translation. Existing behavior and section order are unchanged (#237.16).

## v0.32.2

### Fixed

- Restore Uncategorized and default new favourites to the first user category; hide the tab strip when only one category is visible.
- Protect category visibility and move category previews off the UI thread.
- Persist recommendation results, retain partial catalog results, check selected sources with cancellation, and open uniquely matched novels directly.
- Avoid reparsing already identified local books and reuse edition comparison results.
- Use the commit timestamp for consistent APK version codes and keep the release signing key out of pull-request builds.
- Harden source requests against cleartext credential transmission while retaining public HTTP source support.

## v0.32.1

### Changed

- Use a bar-chart icon for reading statistics and compact library category tabs.
- Replace Uncategorized with the fixed, hideable All favourites tab while preserving independent library membership and existing category assignments.
- Add category cover stacks, novel counts, right-side reorder handles and full-screen editing with per-category sorting, visibility and update tracking.
- Support mixed selections in bulk category editing from history and library. Separate category-only removal from library/download deletion.
- Migrate existing category data and validate the new optional fields in backups.

## v0.32.0

### Added

- Restore the movable and hideable Uncategorized system category, without duplicating novel assignments.
- Add history selection actions, confirmation before marking chapters read, and independent history sorting and filters.
- Adapt Tadami novel recommendation ranking, alias resolution, related-source queries, catalog lookups and 24-hour bounded caching. Personal network queries are opt-in.

### Changed

- Replace category chips with underlined text tabs; keep category drag handles visible.
- Share the library-style sort/filter dialog with history and novel details.
- Retain public catalog fallback and existing recommendation preferences; add optional NovelUpdates, MangaUpdates and installed-source suggestions.
- Keep source update tracking, QuickJS, local book import and both revision modes unchanged.

### Verification

- Partial recommendation port; full multilingual translation and donor-specific metadata/filter/thumbnail features remain pending. Live API and Android verification are pending.

## v0.31.5

### Fixed

- Restrict automatic local-book update candidates to matching embedded UUIDs. Unrelated or unidentified archives are imported as new books; identical file hashes reopen existing entries, including FB2.
- Display the actual resulting chapter count instead of comparing an incoming archive with an unrelated book.

### Added

- Append only new chapters by default, preserving existing contents, order, metadata and user records. Skip possible duplicate or edited chapters; a no-op does not publish a revision.
- Add an unchecked Overwrite completely option to replace the edition using the existing durable revision journal.
- Add Update from file to local novel details, targeting that novel only and warning about missing or different UUIDs.
- Record explicit FB2 section identifiers when available for chapter matching.

## v0.31.4

### Changed

- Replace local EPUB and FB2 editions in place regardless of chapter count, order, metadata or content changes.
- Prefer embedded UUID matches and allow explicit manual replacement when identifiers differ or are missing.
- Preserve the library identity and historical reading time. Reuse unchanged chapter keys, reconcile uniquely matched read flags and bookmarks, retain compatible saved positions and translations, and remove obsolete content.
- Show reductions and unchanged chapter counts in the update dialog; warn before replacing a book without a matching UUID.

### Fixed

- Prevent positional chapter keys from transferring user data to unrelated chapters after deletion or reordering.
- Recover interrupted edition replacement through a durable import journal.

## v0.31.3

### Changed

- Register reading statistics as soon as a novel detail page successfully opens, even before reading a chapter. New entries start at zero time and zero completed chapters.
- Preserve existing statistics and avoid recreating deleted statistics on a refresh of the same novel screen.

## v0.31.2

### Added

- Recognize stable UUIDs in EPUB package metadata and FB2 document-info IDs; persist the normalized UUID separately from the archive hash and library key.
- Register missing identifiers when reimporting an identical original file, and report update eligibility without exposing book contents in logs.

### Fixed

- Match identified editions independently of their title, author, cover and HTML serialization. Keep original chapter files and keys intact, compare the existing chapter text and illustration sequence, and append compatible chapters with image references rebased by content hash.
- Reject conflicting UUIDs, removed or reordered chapters, and incompatible legacy archives. Books without a UUID retain the conservative, confirmed append-only fallback. Existing separate copies are never merged or deleted automatically.

## v0.31.1

### Changed

- Polish statistics actions and local-book update dialogs, including before/after chapter counts and localized plurals.
- Replace the statistics merge target dialog with a full-screen searchable list using cover art and reading time. Preserve selection-screen state when dismissing confirmation and identify ambiguous duplicate titles.

### Fixed

- Remove opaque list backgrounds in the recovery dialog.

CI and Release succeeded; Plugin tests did not pass. On-device visual verification remains pending.

## v0.31.0

### Added

- Update compatible imported EPUB/FB2 editions without changing their novel ID, preserving reading statistics, progress, bookmarks, categories and translations of unchanged chapters. Offer separate import and retain crash recovery; only append-only compatible editions are eligible for in-place updates.
- Merge per-novel reading statistics into an existing novel with confirmation, combining durations and daily activity and deduplicating uniquely matching local chapters.

### Removed

- Hide redundant download actions for imported local chapters while preserving translation and cleanup options.

## v0.30.1

### Added

- Select and copy the novel title and description using the native text-selection menu; preserve description expansion on tap.
- Delete per-novel reading statistics with confirmation.

### Changed

- Clear statistics when removing a novel from history or library, and restore statistics on library undo without discarding newly recorded reading time.
- Keep new completed-chapter statistics separate from reading flags; retain support for legacy statistics.

## v0.30.0 — Stabilization and interface consistency (#221, #222)

### Changed

- Recover reading positions as complete tuples; validate resource ownership and nested translation options. Keep previous covers until replacement metadata is saved, and bound cover/font imports.
- Exclude unfinished local imports from backup export and apply matching export/import size budgets. Stream EPUB extraction and avoid redundant chapter DOM parsing.
- Extend chapter translation cancellation through preparation, response-body reads and illustrations, expose explicit operation phases, return deletion results and invalidate in-memory segment translations when deleting saved translations.
- Guard navigation by entry identity and restore search, category and catalog state without automatically opening restored links. Normalize link and migration chapter identities through the existing shared mechanisms.
- Reuse sanitized WebView content for style changes and patch compatible CSS without reloading the chapter. Wait for custom fonts before restoring scroll position, and preserve separate original and translated content.
- Unify deletion, sorting, filter, category, language and model selection dialogs; apply confirmed choices only on OK. Preserve full catalogs, manual model input and the existing reader sheets.

- Keep private library/history image headers in a separate no-backup vault, persist them before sanitized metadata and prepare legacy files before Android Backup. Exclude WebView sessions and old cache/snapshot remnants from system backup.

- Keep minimal offline chapter catalogs independently of page cache; count reading progress within the selected translator branch and expose chapters without translator labels.
- Recover ready local imports from a private journal, rebase legacy cover/font references during restore, and restore independent valid sections even when another section is damaged. Export only approved nonsecret network settings while retaining existing local proxy/certificate configuration during restore.
- Recover SAF publication across document URI changes using journaled phases, parent location and content hashes. Retire staging directories before cleanup and serialize deletion to prevent duplicate-cleanup crashes.
- Record successful chapter openings before waiting for a chapter list, preserving reading history when leaving the reader immediately.
- Preserve reader volume-key handling through public Activity callbacks and make notification permission checks explicit at delivery.
- Move disk writes outside the repository state monitor, retain consistent export snapshots, keep reads available during storage copying and initialize independent source runtimes without a shared initialization bottleneck.

No dependency or workflow changes. The fork-PR signing proposal (#221.29) remains unimplemented pending separate review. Detailed verification and limitations are recorded in BACKLOG.md.

## v0.29.5 — Separate global and novel prompts (#220)

### Changed

- Apply the enabled global custom translation prompt to every novel without copying it into the novel editor. Merge active per-novel instructions at request time, prioritize them over conflicting global custom rules and include the result in translation fingerprints for both single-chapter and batch translation.
- Preserve named profiles and distinct saved prompts. Separate exact duplicated legacy snapshots when unassigned; keep other settings and existing translations intact. Add Android regression coverage and localized editor titles. No workflow or dependency changes.

## v0.29.4 — Local imports without retained archives (#219)

### Changed

- Import EPUB and FB2 through a temporary file and retain only the existing processed chapters, images and metadata. Clean up the temporary archive on success or failure; do not modify the selected file or retain an extra EPUB/FB2 copy.
- Mark new imports as self-contained; their removal never claims legacy archives. Reimporting an existing EPUB does not recreate a copy. Preserve earlier imports and their deletion logic without migration.

### Fixed

- Fix the inferred private return type of NovelCache.forgetNovel that prevented v0.29.3 from compiling. Add Android regression coverage for new and legacy imports. No workflow or dependency changes.

## v0.29.3 — local book removal and library dialogs (#216–218)

### Changed

- Local source label and disk icon; confirmed local book removal including its imported copy, associated chapters, translations and per-book records. Preserve source files outside Sakura and shared imported copies. Record file identity and reject ambiguous legacy matches.
- Compact Material dialogs for library deletion and batch downloads, including custom chapter count per novel. Network library removal remains reversible. No workflow or dependency changes.

## v0.29.2 — Prompt regression test synchronization (#215a)

### Changed

- Read Sakura's active accessibility window first when checking the reopened custom prompt. Avoid stale window roots on Android 11 while retaining the field visibility and complete-text assertions.
- Keep the reader and translation behavior introduced in v0.29.1 unchanged. No workflow or dependency changes.

## v0.29.1 — Reader scrollbars and novel translation settings (#215)

### Changed

- Hide native WebView and HTML scrollbars in all reading modes while preserving scrolling and page navigation, including AO3 chapters.
- Automatically keep an independent translation configuration for each novel. Use global options as defaults for new configurations and keep API credentials shared.
- Migrate assigned profiles to independent novel snapshots; retain named profiles as reusable templates and select a newly saved profile for its novel automatically. Include novel options in the existing selective backup.

### Removed

- Remove the global-settings caption from chapter translation and let the custom prompt editor collapse to a short preview without losing its text.

### Added

- Add Android regressions for configuration isolation, profile migration, prompt folding and scrolling. No workflow or dependency changes.

## v0.29.0 — Storage moves and audit completion (#214)

### Changed

- Reduce document-provider directory queries during storage moves, hash new source files while copying, and verify destination bytes before switching folders.
- Recover complete records from damaged repository snapshots through a restore preview; rebuild lost download registries from saved file identities where available.
- Stream FB2 sections and binary images through bounded disk staging instead of retaining the entire XML tree in memory.
- Validate nested local books, active plugin generations and chapter identity maps before restoring a backup.
- Capture core repository JSON under a shared mutation/write lock and retain complete export archives for retry after interrupted document publication.
- Preserve nested inline formatting, ruby, superscripts and preformatted whitespace; patch changed WebView translation blocks without reloading compatible documents.
- Keep separate chapter identities for source translation branches that share a path, with stable legacy ownership surviving page-cache deletion and history backups.

### Added

- Add unit and Android regressions for storage, recovery, branch identity, FB2 and reader updates. No dependency or workflow changes.

Storage speed depends on the document provider. Safe backup publication requires document renaming. Legacy files without recoverable identifiers and already mixed historical branch marks cannot always be reconstructed automatically.

## v0.28.0 — Storage and translation reliability (#213)

### Changed

- Edit the translation profile assigned to a novel and keep global API credentials separate from exported options.
- Preserve the last complete translation during a failed replacement, restore older line-break segmentation and save intermediate progress.
- Serialize translation of the same chapter, coordinate provider rate limits and isolate progress notifications.
- Open downloaded chapters without initializing a source and preserve the source URL for offline images.
- Recover interrupted external-storage replacements, reconcile chapter indexes and preserve unreadable repository snapshots.
- Retry failed snapshot/cache writes, bound cache bytes, illustration downloads and source imports.
- Validate backup JSON and preference types, stage archives locally and omit private image headers from exports.
- Validate plugin generations before publication, retain compatible legacy installations and lease a bounded runtime cache.
- Bound source responses and JS execution, scope browser cookies and image credentials to source origins, and queue browser challenges.
- Share chapter pagination, remove duplicate entries, serialize refreshes and report failed background update checks.
- Run app unit tests in CI, add Android data-integrity regressions and verify JS asset reproducibility.

The audit register in BACKLOG.md records remaining device checks and partial mitigations. Large FB2 files still use a bounded XML tree. External document providers determine final archive-publication guarantees.

## v0.27.1 — Android translation initialization hotfix (#212a)

### Changed

- Replace unsupported inline Unicode regex flags with explicit locale-independent case normalization and a Unicode-aware boundary. Preserve translation integrity checks and add regression coverage. No workflow or R8 changes.

## v0.27.0 — Translation Engine Overhaul (#212)

### Changed

- Google Translate removed; explicit provider selection for migration.
- Strict closed XML segments, final response parts, finish reasons and shared validation before caching; no line-based fallback.
- Adaptive character-budget batches, smaller retries and safe whitespace splitting, preserving accepted segments.
- Protected formatting/link/newline markers and versioned cache with source signatures, legacy status and complete-only chapter indicators.
- Mandatory technical prompt, optional draft review and diagnostic excerpts; profiles, user prompts and retry settings retained.
- Regression tests for parser, validation and batching; Android/provider integration and complex HTML still require verification.

## v0.26.6: release build profiling (#211)

### Changed

- Report Gradle release timings in the GitHub Actions summary, including Kotlin compilation, R8, lint, and APK packaging.
- Accept Android SDK licenses through the SDK setup action once per Release job.

## v0.26.5: app performance pass (#210)

### Changed

- Reuse the reader's HTML document for format detection and validation. Reduce temporary allocations for text styling, chapter images and translation progress.
- Reuse library ordering while filtering and skip recomputing history, global search and feed views for progress-only updates.
- Limit translation workers to the configured parallelism. Defer loading the download index until it is needed and read source metadata directly when opening a novel.
- Skip repeated ranking for empty search pages, inactive personalization ranking and redundant navigation preference writes.

## v0.26.4: novel link resolution and search performance (#192c)

### Changed

- Recognize more source path formats. If URL matching fails, check the selected source's first search page and require a matching novel URL.
- Reduce work in typo-tolerant search ranking and chapter page validation. Preserve ranking scores and duplicate-page checks.

## v0.26.3: opening novel links (#192b)

### Changed

- Open RanobeLib book links from Global Search using the same novel identifier as the source catalog. Ignore the `from` and `ui` parameters when matching these links.
- Show the novel after its initial response. Load remaining chapter pages on the novel screen and cache the completed chapter list.

## v0.26.2: повтор перевода и восстановление интерфейса (#207b, #209)

### Changed

- Возвращена кнопка профилей в переводе текущей главы. Сохранены режимы промптов, стили, модификаторы, генерация и динамический контекст; ручной глоссарий остаётся удалённым.
- Автоповтор по умолчанию: 3 дополнительные попытки, задержка 5 секунд, увеличение задержки. Настройки сохраняются в общих настройках и профилях. Повторяются только ещё не принятые абзацы; ошибки HTTP 408/429/5xx и временные сетевые ошибки повторяются с учётом Retry-After. Постоянные HTTP-ошибки не повторяются. Остановка прерывает ожидание.

### Removed

- Удалены эвристики подозрительных фрагментов, их предупреждения и отдельное действие повторного перевода. Сохранена защита полного кешированного перевода от неполной замены.

## v0.26.1: перевод и публикация (#207, #208, #194c)

### Changed

- В читалке незавершённый перевод продолжается кнопкой «Продолжить»; убраны предупреждения о пустых сегментах и число недостающих абзацев. Другие ошибки и эвристики качества сохранены.
- CI и Plugin tests больше не сохраняют артефакты. Release собирает, проверяет и публикует APK непосредственно из одного job.

### Removed

- Убрана кнопка профилей на экране перевода главы. Управление профилями остаётся в общих настройках.
- Удалён глоссарий: настройки, промпты, UI, старые значения и ресурсы. Сохранены контекст и переводы.
- Отмена действий в Snackbar только при удалении из библиотеки, без уведомлений при изменении прочитанности.

## v0.26.0: исправления и оптимизация (#206)

### Changed

- Компактные прозрачные строки выбора состава резервной копии и восстановления.
- Единая безопасная запись JSON, объединение отложенных записей и принудительное сохранение перед экспортом.
- Очередь кеша страниц, индекс файлов и защита очистки.
- Меньше повторных расчётов релевантности и выделений строк библиотеки; защита от повторной загрузки главы, кеширование списка озвучки и корректная отмена просмотра размеров.

### Removed

- Исключение произвольного хранилища плагинов из новых архивов; старые архивы остаются совместимыми.
- Удалены два пустых файла и дублирующиеся реализации записи. Форматы данных, Workflow и зависимости не изменены.

## v0.25.1: глобальный поиск (#192)

### Changed

- Релевантность названий, частичные совпадения и опечатки в локальных результатах.
- Приоритет закреплённых источников и языка устройства, общий прогресс, скрытие пустых групп.
- Подсказки из истории и библиотеки, отмена предыдущего поиска с ожиданием завершения.
- Сохранены поиск по ссылке, повтор отдельного запроса и пагинация.

## v0.25.0 — URL search, undo and selective backups

### Added

- Add undo for manual read/unread changes and library removal (#194).
- Add selective backup export and restore preview with section selection and creation date (#201, #202). Import legacy format 1 archives; new archives use format 2. Preserve unselected data, stage confirmed restores for next startup and retain rollback copies on recovery errors.

### Changed

- Open novels from HTTP(S) URLs in global search (#192). Match installed sources or offer a confirmed installation from configured repositories. URL support depends on the plugin.
- Use active theme colors for in-app snackbars and the theme accent for Android notifications (#194b).
- Preserve dependencies, R8, signing, ABI splits, workflows and the LNReader runtime. Build and device validation pending.

### Removed

- Remove estimated reading time and its chapter-length measurements (#179c). Preserve actual reading statistics and all reading progress.

## v0.24.1 — Reading time hotfix (#179b)

### Changed

- Show a provisional reading-time estimate immediately from the chapter list, even without reading statistics (10,000 characters per chapter and 1,000 characters per minute as defaults).
- Keep the estimate visible on the novel page, clarify default/global estimates, show partial chapter-list estimates during pagination, and recalculate as real measurements arrive.
- Backfill missing chapter lengths from existing local downloads and originals in the translation cache in bounded, cancellable passes. No extra network requests; preserve existing samples and read flags.
- No dependency, R8, signing, ABI or workflow changes. Device validation pending.

## v0.24.0 — Reading estimates, safer content and diagnostics

### Added

- Add completed-novel, category and source exclusions for automatic library updates; keep manual checks available. Persist known novel status without breaking existing library records.
- Add bounded, explicit recommendation availability checks and source-language preferences. Prioritize exact title/alias matches in selected installed sources without treating unchecked novels as unavailable.

### Changed

- Flag suspicious translation segments locally (missing, unchanged, shortened, duplicate and unexpected writing system), and allow targeted retranslation in the reader with matching settings. Report warning counts for batch translations. Protect complete cached translations from incomplete replacements.
- Estimate total and remaining reading time using known original-text lengths, title-specific/global/default speed fallback inspired by Kotatsu-Redo, and branch-specific reading progress. No extra network requests; persistent bounded measurements included in backup.
- Pin installed sources with a long press or menu action.
- Validate novel pages, chapter lists, pagination and chapter content before replacing cached data or committing downloads; reject obvious blank/error responses.
- Record up to five local uncaught Java/Kotlin crash reports, with copy/clear controls. Omit exception messages for privacy and delegate to the original crash handler.
- Preserve dependencies, R8 rules, signing, ABI splits, workflows and plugin compatibility. Build and device validation pending.

## v0.23.1 — Release startup crash hotfix

### Changed

- Preserve the generated WorkManager Room database implementation and reflective constructors with targeted R8 rules to address the startup NoSuchMethodException.
- Preserve reflective WorkManager initializer, input merger and worker construction, including LibraryUpdateWorker.
- Keep R8, resource shrinking, signing, dependencies and workflows enabled and unchanged. No user-data reset or migration required. Release startup verification pending.

## v0.23.0 — Feed, library updates and recommendations

### Added

- Add opt-in scheduled library updates through WorkManager: startup, predefined and custom intervals, Wi-Fi, unmetered network and charging constraints, metadata refresh and new-chapter notifications. Preserve the existing manual update path and network preference.
- Add Feed to bottom navigation, retaining existing tab order and startup preferences. Show recently updated novels and a persistent chronological journal of detected new chapters.
- Add small on-demand AniList and Shikimori novel catalog previews, local genre-based ranking, catalog and genre preferences, read/library exclusions, adult-content filtering and dismissible recommendations. Open the existing global search from recommendation cards. Catalog results remain in memory; no reading history or library is sent to catalog APIs.
- Add WorkManager 2.10.5; preserve signing, R8, ABI splits, workflows and plugin compatibility. Build, catalog API and device validation pending.

### Changed

- Replace cover placeholders with a loading indicator and a neutral background for missing or failed images.
- Display the existing application icon in About, including its monochrome layer with Material You. Use a book catalog icon for Sources and the tab-order editor.

## v0.22.2 — Resource compilation hotfix

### Changed

- Escape the apostrophe in the English browser verification message to fix AAPT2 resource compilation.
- Preserve application behavior, dependencies and build workflows.

## v0.22.1 — Browser verification and shared translation illustrations

### Added

- Add an optional Save illustrations setting for cached translations, including reader and batch translation. Preserve the translated text when an illustration cannot be saved.

### Changed

- Distinguish actual browser verification pages from ordinary HTTP errors and rate limits. Record Retry-After diagnostics without automatically retrying requests. Keep the verification WebView on the original origin and require a loaded page before confirming and flushing cookies. Site-side challenges may still recur.
- Share content-addressed illustration blobs between original downloads and translations, using independent reference manifests. Reuse existing images without another download or a second durable copy, in either order. Keep blobs until neither version references them; count shared storage once.
- Preserve original-download flags, storage migration, existing data formats, network restrictions, signing, R8 and workflows. Build and device validation pending.

## v0.22.0 — Global search and context-aware translation

### Added

- Add a dedicated Global Search screen from the History menu, without changing the History tab or startup navigation. Keep up to 50 submitted queries, local library and reading-history matches, and grouped results from installed sources with per-source pagination, retries, and cancellation of stale searches.
- Add optional context-aware LLM translation to the reader and translation queue. Include bounded excerpts of compatible completed translations from the preceding 1–5 chapters of the same translator branch (2,000–8,000 characters, not an exact token limit). No additional summary calls or source downloads. Hash the context in cache fingerprints; retain the existing glossary as Terminology without deleting user data.

### Changed

- Search all installed target sources during source migration, excluding the current source, using the shared search controller. Keep manual candidate selection, existing chapter-matching safeguards and the current data-migration boundaries.
- Bound global search concurrency and release cold preview QuickJS runtimes. Replay the first page when explicitly paginating after a disposable preview to restore plugin-local pagination state.
- Reduce local search recomputation, move history processing off the main thread, memoize color schemes, limit translation segment-cache memory by character weight, batch translated chapter UI updates, avoid rewriting unchanged translation indexes, and reuse the CSS validation regex. Add HTML parsing/render trace sections and a performance verification guide. Device benchmarks remain pending.
- Preserve signing, R8, resource shrinking, ABI splits, dependencies and independent workflows. Build and device validation pending.

### Removed

- Remove decorative gray horizontal dividers across settings, chapter lists, filters, profiles, migration, downloads, bookmarks, reader menus and logs. Preserve chapter-content dividers and functional element borders.

## v0.21.0 — Library categories, consistent dialogs and storage usage (#139)

### Changed

- Standardize modal widths and radio option rows across appearance, network, tap layout, translation profile assignment, sorting and plugin settings. Keep long option lists scrollable and full-screen editors separate.
- Redesign storage usage with rounded segments, visible minimum widths for small nonzero amounts and exact byte labels. Separate cached novel pages from other cache, avoid mixing internal cache into external-folder usage, and handle unknown free space.
- Keep signing, R8, resource shrinking, dependencies and all workflows unchanged. Static checks only; compilation, UI verification and performance measurements remain pending.

### Removed

- Remove the synthetic All category and the Hidden subtitle. Keep user-created categories, visibility, assignments and ordering. Show unassigned novels when no category is selected; tap the selected category again to return to unassigned novels. If none are unassigned, select the first visible category. Ignore the legacy All identifier when loading existing data.
- Remove obsolete LN/WN metadata from models and JSON serialization while tolerating legacy saved fields. Reuse conflated category writes, avoid redundant state normalization, remove duplicate dialog code and unused subscriptions, and reduce repeated cache lookups in the queue and storage summaries.

## v0.20.8 — Build pipeline optimization (#138)

### Changed

- CI now builds and uploads signed Debug APKs only. The independent Release workflow remains responsible for building, validating and publishing signed Release APKs. Remove the duplicate release build from CI.
- Enable Gradle parallel execution and bound the Kotlin compiler daemon heap to 2 GB, while retaining the existing Gradle heap and build cache.
- Enable Configuration Cache for APK builds. Cross-run configuration-cache persistence requires the optional GRADLE_ENCRYPTION_KEY secret; without it the setup action does not export configuration-cache entries. Keep cache cleanup after successful builds.
- Disable redundant artifact compression for APK uploads. Preserve R8 optimization, resource shrinking, signing, ABI splits, artifact verification, and release publication checks.
- Keep all three workflows independently triggered by pushes to main and manual dispatch. Plugin testing remains unchanged. No application feature or dependency changes.
- Build and timing validation pending. The first run must confirm Configuration Cache compatibility; no measured speedup is claimed.

## v0.20.7 — Source sign-in, page turns and plugin runtime hotfix (#137b)

### Added

- Add a 220 ms horizontal page-turn animation to paged reading. Preserve direct seeking, position restoration and normal vertical reading.
- Implement the LNReader localStorage and sessionStorage bridge. Capture browser storage only when Done is pressed on the installed source's exact HTTPS origin. Keep local snapshots outside backups and session snapshots in process memory. Session-derived plugin storage writes are temporary; existing non-session settings remain intact.

### Changed

- Rename the source sign-in action to "Sign in" (Russian: "Авторизоваться").
- Reload the JS export under the existing plugin mutex when its browser session changes, including for callers holding an existing plugin instance. RanobeLib can read its auth token through the upstream plugin contract; its cached user credential is not written to exported preferences. Source session cleanup also clears browser storage.
- Port LNReader's pluginError module under its MIT license. NovelFire and NovelPhoenix import the missing module; the preceding all-plugin load test reported 371/374 with Komga requiring a user-supplied URL. Preserve the existing test policy and add synthetic regression checks for the module and browser storage bridge.
- Static checks only before push. Android compilation, plugin tests, real RanobeLib sign-in and device animation verification remain pending. No new dependencies or workflow changes.

## v0.20.6 — UI consistency, secure DNS and source sessions (#137)

### Added

- Add system DNS, Cloudflare, Google Public DNS, Quad9, AdGuard DNS and unfiltered AdGuard DNS. Preserve the previous Cloudflare setting on upgrade; isolate DNS requests from website session cookies. The choice applies to the source OkHttp client after app restart, not Android's global DNS or the embedded browser.

### Changed

- Replace ordinary outlined secondary action buttons across the app with a shared filled tonal component. Retain the current accent, button actions, disabled state, and existing primary buttons, filter chips and text fields.
- Reuse the settings selection dialog for network options and remove contrasting list-row backgrounds inside affected dialogs, including translation profiles and storage chapter details.
- Use small, muted secondary text for the network restart note and translation access hint. Apply this rule to future explanatory notes.
- Open category management from the library and Settings through the existing navigation destination rather than a separate full-screen window. Switch between assignment and management within the same assignment window, preserving the draft and list state. Keep category ordering and visibility operations unchanged.
- Keep the shared cookie jar active even when a plugin specifies its own Cookie header. Merge current stored session cookies with additional explicit cookies for the original origin only, without sending explicit cookies to unrelated redirect destinations. Response cookies remain handled by the shared jar.
- Use the most recently observed source-origin User-Agent for embedded login where available; keep login in the embedded browser so that external-browser cookies are not mistaken for Sakura cookies. Existing cookies remain intact. Skip empty cookie writes.
- Static source and resource checks only; Android compilation, on-device category transition and source login verification are pending. Sources that require non-cookie authentication, custom tokens, or separate session mechanisms may still need plugin-specific support. No new dependencies or workflow changes.

## v0.20.5 — System navigation bars and category selection (#136)

### Changed

- Apply the active Sakura theme to system bars in the main activity, dialogs and reader sheets.

### Removed

- Remove the default-category setting. Open All when it is visible, or the first visible category otherwise. Existing category visibility, order and novel assignments are preserved.

## v0.20.4 — Category screen fixes (#135)

### Changed

- Move reorder handles to the left and show separate edit, visibility, and delete buttons . The Edit dialog can also set a visible category as the default.
- Start reordering in a dedicated touch area over the handles so it works independently of list scrolling.
- Match the system navigation bar to the category screen theme, including AMOLED and three-button navigation.

## v0.20.3 — Category management and dialog sizing (#135)

### Changed

- Use lazy lists for category management, assignment, and library tabs. Show default and hidden status on category rows.
- Preview category order while dragging, move neighboring rows, and scroll at the list edges. Save the new order on drop.
- Keep the library tab and its novel list in sync when categories change, and preserve the draft when opening category management from assignment.
- Align the language and download-folder dialogs. Allow the dialog body to scroll when vertical space is limited.

## v0.20.2 — Source updates, sign-in, storage, and navigation (#134b)

### Changed

#### Sources and website sign-in
- Compare installed and available numeric plugin versions. Installed sources show a newer version when the plugin ID, download URL and site match. Update one source from its menu or update all eligible sources together. Local JavaScript imports and ambiguous source origins are not upgraded automatically.
- Preserve installed source identities and user settings. Plugin replacement uses temporary files and restores the previous contents when a write fails; runtime validation of downloaded scripts is not performed by the updater.
- Added a Sign in to website action for HTTPS sources. Sign in directly on the source website in the existing WebView, then select Done to persist the shared cookies. The actual host is displayed during navigation. Sakura does not collect website passwords or claim that sign-in succeeded merely because cookies exist.
- Source sessions use the existing WebView/OkHttp cookie bridge. Sources that require custom token handling or unsupported OAuth flows may still require plugin-specific integration.
- Reduced the source HTTP diagnostic log to the origin, method, status, sizes, timings and exception type. Response previews and full credential-bearing URLs are omitted.

#### Reader
- Reworked paginated WebView documents to use the measured viewport dimensions instead of CSS viewport-height units, and rebuilt the layout when the reader size changes while retaining the current reading fraction. Normal vertical reading remains unchanged.
- The reported single-line pagination issue still requires verification on an Android device, including long paragraphs, illustrations, rotation and restoring position.

#### Library and appearance
- Replaced the small category management and assignment dialogs with full-screen layouts. Category creation, renaming, ordering, visibility, primary category selection, and deletion remain available. Existing novel assignments are retained; the selection panel uses the current background color.
- The Library tab remains in the bottom navigation. Settings opens the shared category manager directly.
- Replaced horizontal language, startup-screen and theme chips with compact selection dialogs. AMOLED, Material You, accent settings and scheduled themes remain available.
- Added a main-screen section editor with draggable handles and animated neighboring rows. The order of History, Library, Sources and Settings is persisted separately from the startup destination. No reset button or additional bottom tab was added.

#### Storage
- Restored app-private chapter storage as the default for new installations. The welcome screen no longer requires an external directory; existing folder preferences remain unchanged.
- Added internal/external storage selection with verified copying of managed chapter files and original EPUB/FB2 imports. Existing copies are retained until the user verifies the destination; newly created copies are removed on migration failure where possible.
- Removed the duplicate Wi-Fi-only switch from Storage; network download policy remains in Network settings.
- Added a storage usage overview for chapter text, translations, illustrations, cache and available capacity. Unknown external-volume capacity is reported as unknown rather than substituting internal free space. Cache stored internally is excluded from the external-volume chart.
- Moved saved-novel and chapter-size management into the Delete data screen. Original chapters and translations can still be deleted separately or together. Added explicit confirmation for clearing cached novel pages and shared source/browser cookies. Clearing cached pages does not remove saved chapters or library entries; clearing cookies may require signing in again.

#### Validation
- Fixed the initial v0.20.2 Release compilation error: expose the shared default source User-Agent to the app module while keeping HTTP implementation details private. The failed build did not publish a release; the version remains v0.20.2. Rebuild pending.
- Russian and English resource keys match. No new dependencies, workflow modifications, or third-party plugin changes.
- Android compilation and device validation remain pending. Plugin and QuickJS tests were not run. Additional specialized cleanup actions shown in the reference design are not included in this version.

## v0.20.1 — Reader, library and network fixes (#132b)

### Added

- Added network preferences for metered downloads, chapter updates and preloading, plus source proxy, DNS over HTTPS, image optimization and certificate settings.

### Changed

- Reordered the chapter translation screen and moved per-title profile selection into translation profiles. Removed the comparison and annotation screens and the two obsolete title menu actions.
- New EPUB and FB2 imports retain the original file under downloads/local_novel in the selected storage folder. Earlier imports require the original file to be selected again to create this copy.

### Removed

- Removed LN/WN detection and the daily reading goal. Added the missing History view icon and pin indicators in the library. The built-in All category can be hidden, and another visible category can be the default.

## v0.20.0 — Novel type badges, reader pagination, and translation tools

### Changed

#### Library, history, and novel details
- Search now replaces the toolbar title in the library, history, and chapter list. Closing search restores the normal toolbar. History includes sorting while preserving date groups.
- Removed repetitive All chips from chapter filters. Tap an active filter again to reset it; positive and negative filters remain mutually exclusive within each category.
- Replaced fixed grid-column buttons with a slider shared by the library and history. The first position selects adaptive columns; the remaining positions select two through six columns.
- Simplified the custom tap-zone preference without removing the nine-zone editor. Moved Reading below Application in Settings.
- Added compact LN and WN badges next to titles using the active theme's primary and onPrimary colors. Recognizes exact explicit source metadata (novelType/type), terminal (LN)/(WN) markers, and exact Type lines in descriptions. No type is guessed from genres or source names; conflicts are suppressed. Source titles and identifiers are unchanged. Optional metadata survives cache and library/history serialization; existing records remain readable.
- Added cover art to source migration and reading statistics. Existing user overrides are used when available.

#### Reader and local books
- Added horizontal, viewport-sized HTML pagination using WebView column layout, replacing simulated page turns by vertical scrolling. Swipes, tap zones, and volume-button navigation can turn pages. The normal native scrolling renderer remains available; paginated mode uses WebView, and exact positions may shift when typography or orientation changes.
- Added an original/translation comparison screen with aligned text blocks, including a warning for partial translations. Comparing saved text does not make network requests.
- Added explicit single-paragraph retranslation. Only the selected text is sent to the current provider, with the segment cache bypassed. A mismatch with the saved translation settings must be resolved before replacing a paragraph.
- Added an export button in the full-screen image viewer. The displayed raster image is saved as PNG through Android's document picker, independent of chapter downloads; animated images are exported as a still frame.
- Local EPUB import still adds the book automatically to the library. New EPUB imports use a deterministic UUID derived from the file contents so reimporting the same file retains the existing library record and reading keys. Pre-existing randomly identified imports are not merged or removed.

#### Translation
- Save, apply, delete, and assign named translation profiles to individual novels. Profiles store provider, model, languages, generation and prompt settings, but not API keys; keys are resolved from current global settings.
- Added a terminology glossary for LLM translation providers. A glossary change affects the translation fingerprint without invalidating old fingerprints for an empty glossary.
- Added a configurable interval of 0–5000 ms between translation HTTP request starts, including concurrent chunks and retries through the shared transport.
- Added persistent token totals per provider based on actual usage metadata in successful responses. No estimates are fabricated for providers that omit usage; Google Translate does not report token counts.

#### Downloads and activity
- Grouped active, failed, and completed download and translation operations by novel and operation type, with expandable chapter rows, cover art, and existing queue controls. Successful operation records persist across restarts. Clearing completed history does not delete chapter files or translations. History starts recording with this update.
- Added Wi-Fi-only network chapter downloads, with cancellable waiting outside the storage lock. Local books do not require Wi-Fi. A download already in progress is not interrupted mid-write.
- Added an action to download the next N chapters in the selected translator branch, skipping chapters already downloaded or queued.
- Added the number of chapters marked read, daily/rolling 7-day/rolling 30-day reading durations, a monthly activity calendar, and a daily reading-time goal. Historical aggregate reading time is preserved; daily statistics are collected from this update onward.
- Added a configurable startup destination (History by default, Library, Sources, Settings, or last tab) and optional day/night theme switching by local hour.

#### Validation and remaining work
- No workflows or third-party plugin files were changed. The optional plugin metadata parser was extended without changing mandatory LNReader fields. Russian and English resources were updated together.
- Android compilation, on-device behavior, plugin compatibility and paginated layout verification are pending. No plugin tests or QuickJS tests were run.
- Automatic read-chapter cleanup, queue priority, temporary cache cleanup, EPUB export, scheduled backups, haptics, animation controls, cover-cache size, launcher shortcuts, widgets, and measured reading-speed/remaining-time estimates are still pending.

## v0.19.1 — Interface refinements (#130b) and next-chapter preloading (#91)

### Added

- Added a shared list/grid layout and column count for library and history, preserving date grouping.
- Added a customizable nine-zone reader layout with separate actions and migration of previous tap presets. Kept at least one zone for reader controls.
- Added a bulk deletion choice for downloads, translations or both, with separate confirmation.
- Added optional in-memory preloading of one next chapter, without adding it to downloads or translating it.
- Added optional screen-sized page turns with horizontal swipes (#89); continuous scrolling is disabled in this mode. This does not re-typeset paragraphs into fixed pages.
- Added chapter notes and selected-text highlights (#92), stored separately from the original and translation. Highlights appear in the native renderer; the notes dialog remains available in WebView.
- Added foreground Android text-to-speech (#93), with language, speed, pause/resume and stop controls. Speech stops when leaving the reader or backgrounding the activity.
- Added source migration (#102) with a chapter match preview, unique title matching and opt-in unique number matching, copying of read marks and bookmarks, category membership and the last matched chapter. Existing target progress is preserved; moving is blocked when source progress or bookmarks are unmatched. Original files, history and notes remain at the source.

### Changed

- Moved library and chapter search into overflow menus; combined sorting and filters, including inverse chapter filters.
- Updated search, import and storage icons. Improved SAF folder labels and moved manual size refresh to a compact icon.
- Stage one (#82–102) is implemented in code, except the cancelled sleep timer (#94). Build and on-device validation are pending. No workflow or dependency changes; plugin tests were not run.

### Removed

- Removed the sleep timer and website-only CSS/JavaScript settings and injection. Chapter renderer customization remains available.

## v0.19.0 — Reader and library improvements (stage 1, part A)

### Added

- Added volume-button scrolling, keep-screen-on, reader brightness and orientation lock, configurable font weight and letter spacing, and optional left/right tap zones.
- Added chapter search (native paragraph navigation and WebView find) and a reader sleep timer.
- Added library search, sorting, download/unread/finished filters, adjustable grid columns and list layout.
- Added chapter search and filters, plus a global bookmark list with direct navigation and removal.

### Changed

- Tasks #82–88, #90, #94–101 are included. #89, #91–93 and #102 remain pending; #103–129 remain approved. Both language resources are updated.
- Android compilation and device verification are pending. No plugin tests were run. Existing saved data and workflows are unchanged.

## v0.18.1 — Performance improvements (#81)

### Changed

- Reduced redundant disk writes for library data, reading history, and reading positions by coalescing pending save requests.
- Improved library pin ordering and history membership lookups with indexed collections.
- Reduced storage index copying and consolidated download-size calculations into a single inventory pass.
- Avoided unnecessary image manifest access for chapters without images and improved translated-chapter size lookups.
- Preserved existing storage formats, UI, translation providers, dependencies, and workflows.

CI and Release succeeded on November 28, 2026. All three ABI-specific APKs are published. On-device performance and behavior remain to be verified; plugin tests were not run.

## v0.18.0 — изменения после исторического среза

Версия подтверждена в Gradle main. Ниже перечислены заявленные изменения патчей; успешная сборка и проверка на устройстве не подтверждены.

### Changed

- №58b, 59, 63: интерфейс переводчика, режимы рендера, перенос публичных сервисов Tadami. Закрытый Gemini-bridge не перенесён.
- №57b, 64–68: дедупликация изображений, выбор папки, дизайн настроек, удаление молнии, расширение языков, английские логи, отдельная страница переводчика.
- №57b, 64, 69–70: отмена GZIP и совместимости старого формата, структура загрузок по источнику и новелле, возвращение пояснений кроме автоопределения, RU/EN.
- №71–79: CSS/JS, индекс размеров, читаемые имена глав, версия 0.18.0, статистика чтения, первый запуск, терминология, отдельный диспетчер загрузок и перевода, импорт EPUB/FB2.

## v0.17.0 — доступный базовый архив

### Changed

- versionName 0.17.0 подтверждён в app/build.gradle.kts.
- В дереве исходников есть категории, загрузки, переводчик, настройки перевода, резервное копирование и инфопанель читалки. Точные версии появления не установлены.
- Настроены ABI splits, Debug и Release с общей подписью.
- Компиляция не подтверждена.

## v0.11.0

### Changed

- Страница романа: режим выделения глав (долгое нажатие). Сверху закрыть, счётчик, инвертировать, выбрать всё. Кнопки у глав и нижняя панель из пяти кнопок. Работают закладки и «прочитано/не прочитано»; «Скачать» и «Перевести» пока заглушки, «Удалить скачанные» неактивна.
- Переводчики: если плагин отдаёт `scanlator` (RanobeLib, Atsumaru, ReZero WebNovel FR), над списком глав появляются чипы «Переводчик – N глав». Выбор запоминается; читалка, список глав и счётчики работают внутри выбранного перевода; «прочитано» тоже по переводу.
- Иллюстрации в главах снова грузятся в исходном размере (откат правки качества); обложка на весь экран открывается в оригинале.
- Логи: переключатели «Вести логи», «Подробные логи», «Сохранять в файл»; «Журнал приложения» (фильтр уровней, копирование, «поделиться») и «Журнал сети». Перехват необработанных падений.
- Линия-разделитель в читалке красится по цвету текста читалки (серая на тёмном фоне).
- Свой цвет вводится кодом (#RGB, #RRGGBB, #AARRGGBB), RGB-ползунки убраны.
- Источники: в приложении больше нет источников и репозиториев по умолчанию. Репозитории добавляются ссылкой на plugins.min.json (меню «+»), плагин можно импортировать из файла .js.

## v0.10.0: настройки и источники по языкам

### Changed

- Подключён `material-icons-extended`: глобус и «открыть в браузере» стали стандартными значками; вкладка «История» с часами.
- Вкладка «Настройки»: «Оформление читалки» и «Журнал сети» (значок ⓘ из «Источников» убран).
- Оформление читалки: размер шрифта, цвет фона и текста (пресеты и «Свой цвет» с ползунками RGB), шрифт (без засечек, с засечками, свой .ttf/.otf с удалением), предпросмотр, «Сбросить».
- Источники: языки раскрываются списком, фильтр ⛃ скрывает языки в «Доступных», у источников есть иконки.

## v0.9.1

### Fixed

- Исправлено: текст и нижняя панель читалки были чёрными (не хватало подложки с цветами темы).

### Changed

- Читалка открывается со скрытым интерфейсом; кнопка «открыть в WebView» заменила меню ⋮ (иконка-глобус нарисована кодом).
- В WebView-экране кнопка «открыть в обычном браузере».
- Иллюстрации и обложки при уменьшении сглаживаются (FilterQuality.Medium), полноэкранный просмотр грузит оригинал.

## v0.9.0: читалка

### Changed

- Запоминает место остановки в главе и открывает с него. Если глава дочитана, следующее открытие начнётся сверху.
- Глава становится прочитанной, когда долистали до конца (а не при открытии). «Продолжить» запоминается сразу при открытии.
- Новый интерфейс: сверху выход и настройки (⋮), снизу предыдущая глава · ползунок · следующая глава · список глав · ⋮ (Открыть в WebView). Кнопки «Назад/Дальше» в конце главы убраны.
- Нажатие по тексту скрывает/показывает панели и системную строку состояния; вместо неё маленькая строка «Гл. 14/27 · 50% 22:02».
- Обложка на странице романа и иллюстрации в главе открываются на весь экран (щипок, двойное нажатие).
- Иконка: картинка кладётся на весь холст как есть (поля задаются самим файлом).

## v0.8.0

### Changed

- Иконка чуть «отдалена» от краёв. Заглушка «Обложки нет» вместо пустой/битой обложки.
- История: выделение долгим нажатием и поштучное удаление (кнопки «очистить всё» нет); на карточке остался счётчик непрочитанных глав и значок ♥ для романов из библиотеки.
- Страница романа: без «обновлено N назад»; «Открыть в веб-браузере» открывает страницу в WebView внутри приложения.
- Вкладка «Источники» подписана «Источники».

## v0.7.0: иконка и новый дизайн

### Changed

- Иконка: цветок сакуры (`branding/sakura-icon.png`, монохромный слой для тем Android 13+ вырезает прожилки).
- Нижняя панель: История · Библиотека · Источники; приложение открывается на «Истории».
- «История»: роман попадает туда, как только открыта глава (даже вне библиотеки). Группы по датам, процент прочитанных глав, кнопка «продолжить чтение», очистка.
- Страница романа: меню ⋮ (Обновить, Изменить, Открыть в веб-браузере, Сортировка), иконка и название источника под обложкой.
- «Изменить»: своя обложка из файла (копируется в хранилище приложения) и своё название. Влияет только на отображение; «Обновить» их не затирает.

## v0.6.0: иконка и обновления поверх

### Changed

- Иконка: `branding/sakura-icon.png` -> `python3 tools/make_icons.py` (адаптивная + монохромная для тем Android 13+).
- Подпись: постоянный ключ (alias `sakura`). Раньше CI создавал новый debug-ключ при каждой сборке, поэтому Android не обновлял
  приложение поверх. С v0.12.0 ключ не лежит в репозитории: CI берёт его из секретов GitHub `SAKURA_KEYSTORE_BASE64` и `SAKURA_KEY_PASSWORD`.
- `versionCode = 1000 + номер запуска CI` — каждая сборка новее предыдущей.
- Переход на новый ключ: один раз удали старую версию (Android не разрешает менять подпись), дальше обновления ставятся поверх.

## v0.5.0: кэш страниц романов

### Changed

- `NovelCache`: память (LRU, 64) + диск (`filesDir/novel_cache`, до 300 файлов), переживает перезапуск.
- Открытие романа: если копия есть — показывается сразу, без обращения к сайту. Срока годности нет.
- Кнопка ⟳ в шапке романа — принудительное обновление (старый список глав остаётся на экране, сверху полоска прогресса).
- Если ручное обновление не удалось (нет сети) — остаётся сохранённое с предупреждением, а не ошибка. Рядом со списком глав: «обновлено N мин назад».

## v0.4.0: библиотека

### Changed

- Нижняя панель: **Библиотека** (стартовый экран) и **Источники**.
- **♥ на странице романа** — добавить/убрать из общей библиотеки (одна для всех источников, как в LNReader).
- Сетка обложек; значок — число непрочитанных глав; недавно читаемые выше.
- **Прогресс чтения**: открытая глава отмечается прочитанной (приглушается в списке), на странице романа кнопка «Продолжить».
- Хранение — один JSON-файл `filesDir/library.json` (запись в фоне, через временный файл). Room/KSP не подключены:
  данных мало, а новая зависимость повышает риск сборки. При росте (поиск, категории, обновления) стоит перейти на Room.
- Kotlin-код этой версии не компилировался локально (нет Android SDK) ; требуется проверка CI.

## v0.3.1: исправления

**JS-слой (проверено на реальных плагинах LNReader):**

### Added

- Добавлен `console` (в QuickJS его нет, а 59 плагинов зовут `console.error` в `catch` перед `throw e` — настоящая ошибка подменялась на
  `ReferenceError: console is not defined`). Вывод идёт в logcat (тег `SakuraPlugin/<id>`).
- Добавлен глобальный `fetch` (его вызывают `rainofsnow` и `ixdzs8`, раньше падали на `fetch is not defined`).

### Changed

- `new Intl.DateTimeFormat()` больше не падает с «not a constructor».
- `TextEncoder`: одиночный суррогат кодируется как U+FFFD, а не невалидными байтами.
- Плагин вернул `undefined` -> нативная сторона получает `null`, а не не-строку; `parseChapter` отдаёт пустую главу вместо строки `"null"`.

**Kotlin:**
- `HttpBridge`: ответ закрывается, если запрос отменили до его прихода (утечка соединения).
- `PluginRepository`: установка через временные файлы + rename (сбой записи не портит рабочий плагин); закрытие QuickJS ждёт текущий вызов.
- `PluginIndexEntry.parseList`: битая запись индекса пропускается, а не роняет весь каталог.
- Навигация: «Готово» на экране проверки сайта (и двойной тап «Назад») снимал сразу два экрана — теперь экран снимается, только если он ещё текущий.
- Читалка: текст главы показывается сразу; если кэша романа нет (процесс убит, главы ещё догружаются, догрузка упала), список глав
  запрашивается заново — раньше пропадали заголовок и «Назад/Дальше».
- `HtmlBlocks`: HTML-сущности в «простом тексте» раскрываются; двойные пробелы на стыке узлов схлопываются.

**Тесты:** `npm test` теперь запускает ещё `test/polyfills.mjs` (не требует клона lnreader-plugins); в `PluginSmokeTest` два новых кейса.
Kotlin-правки этой версии не компилировались локально (нет Android SDK/Maven) ; требуется проверка CI.

## v0.3.0: надёжность плагинов

### Changed

- **Журнал сети** (иконка ⓘ на экране плагинов): статус, время, URL и начало ответа. Кнопка «Копировать».
- **Куки общие с WebView** + экран **«Пройти проверку сайта»**: если сайт отдал Cloudflare/DDoS-Guard (403/503), в ошибке появляется кнопка;
  WebView открывается с тем же User-Agent, что у плагина.
- Понятная ошибка вместо `unexpected token '<'`: `Некорректный JSON от <url> (HTTP <код>): <начало ответа>`.
- `imageRequestInit` (заголовки для картинок) и `parsePage` (постраничные главы).

## v0.2.0

### Changed

- **Плагины** → каталог индекса LNReader, установка/удаление, поиск по названию и языку.
- **Каталог источника** → «популярное» и поиск, сетка обложек, подгрузка страниц.
- **Роман** → обложка, описание, жанры, список глав (порядок можно перевернуть).
- **Читалка** → HTML главы превращается в блоки (абзацы с жирным/курсивом, заголовки, картинки), настройки шрифта, переход к соседним главам.

Пока нет: фильтры источника, загрузки (офлайн), обновления глав, категории библиотеки.

## Historical development notes

### 28.11.2026 — миграция GitHub

- Исходники распакованы в main. Коммит bbb9d9e адаптировал оба Workflow к обычной структуре; подпись, Debug/Release и артефакты сохранены.
- Коммит b560ad4: отключён push в CI; ручной запуск и pull_request сохранены.
- Тесты плагинов отдельно, только ручной запуск. Патчи теперь отправляются непосредственно в GitHub.
- Документация переносится в репозиторий. История ранних версий неполная.


### Задачи 60–62 — выданные изменения, версия не подтверждена

- №60: частичный перенос логики Tadami: GoogleTranslationService, XML-парсер и промпты, вспомогательные модели; в патче есть LICENSE-TADAMI и NOTICE. Сетевые реализации ИИ-провайдеров полностью не перенесены.
- №61: отдельные исправленные ci.yml и plugins.yml на основе пользовательского workflow. Сохранены распаковка ZIP, Debug/Release, подпись и артефакты; отдельный предварительный тест секретов удалён. Тесты плагинов перенесены в ручной workflow.
- №62: ранее выдан патч, заявлено исключение автоматической загрузки оригинала при переводе; требуется проверка поведения.
- Статус: патч и workflow подготовлены ранее, применение в репозитории и успешная сборка не подтверждены.

### Инфраструктура — задача №80

- Добавлен release.yml: только ручной запуск из main. Подписанные Release APK для трёх ABI, проверка файлов и подписей, описание из CHANGELOG.md, публикация через черновик. Существующие теги/релизы не перезаписываются.
- CI и Release используют общий versionCode по времени (секунды с 01.01.2020 UTC), чтобы независимые счётчики Workflow не приводили к понижению versionCode. Локальный fallback — 1000. versionName не изменена.
- Статус (28.11.2026): ручная публикация v0.18.1 успешна, три APK доступны.
