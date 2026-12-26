# Sakura — architecture

Technical overview (v0.32.1). See [CHANGELOG.md](CHANGELOG.md) for release history, [BACKLOG.md](BACKLOG.md) for tasks and verification, and [CONTRIBUTING.md](CONTRIBUTING.md) for development guidelines.

## 1. Scope, stack and modules

Native Android reader for light novels and web novels with external plugins, local EPUB/FB2, offline reading and translation. Android only, without KMP or preinstalled online sources.

- Kotlin, Jetpack Compose, Material 3, Compose BOM 2025.06.00.
- minSdk 26, compileSdk/targetSdk 36, Java 17.
- Koin 4.1.0, Coroutines 1.10.2, Navigation Compose 2.9.0.
- OkHttp 4.12.0, Coil 3.2.0, Jsoup 1.18.3, Kotlin Serialization JSON 1.8.1.
- QuickJS-kt 1.0.14; LNReader v3.0.0 contract.
- JSON, SharedPreferences and the file system; no application-owned Room database. WorkManager uses Room internally.

| Path | Purpose |
|---|---|
| app/ | Android application, namespace dev.sakura.app |
| plugin-runtime/ | Android library, namespace dev.sakura.plugin, plugins and networking |
| js-runtime/ | Node build for JavaScript libraries, polyfills and tests |
| plugin-runtime/src/main/assets/js/ | Embedded libs.js and bootstrap.js |
| .github/workflows/ | Independent CI, Release and Plugin tests |

SakuraApp.kt and MainActivity.kt are application entry points. AppModule.kt and PluginRuntimeModule.kt define Koin modules. settings.gradle.kts includes app and plugin-runtime; js-runtime is not a Gradle module.

## 2. UI and navigation

ui/Nav.kt defines NavHost and destinations. Root tabs: History, Library, Feed, Sources and Settings; History is the default. AppThemePrefs stores the order of the five tabs; startup destination is independently configurable.

ui/history, ui/library, ui/plugins, ui/browse, ui/novel, ui/reader, ui/settings, ui/translation and ui/edit contain screens and ViewModels. State is primarily exposed through StateFlow and collectAsStateWithLifecycle.

- ui/Theme.kt — themes and accent colors.
- ui/WindowSystemBars.kt — SakuraDialog, SakuraAlertDialog and system bar colors.
- ui/SakuraTonalButton.kt — shared ordinary secondary action button.
- ui/settings/SettingsOptionDialog.kt — modal choices, SettingsRadioDialog and SettingsRadioRow.
- Standard modal widths adapt to the screen up to 320 dp; full-screen editors and bottom sheets have independent layouts.
- RU/EN resources are in app/src/main/res/values and values-en; Russian UI uses formal address (Вы).

## 3. Library and categories

LibraryRepository stores membership, read flags and progress in filesDir/library.json. The novel key is pluginId|path; chapter keys include the chapter path. HistoryRepository, BookmarkRepository, PositionRepository, OverridesRepository and ReadingStats store separate data. Preferences: ReaderPrefs, NovelPrefs, AppThemePrefs, SourcePrefs, SourceRepos.

CategoryRepository uses filesDir/categories.json for order, assignments, pins, visibility, optional per-category sort and tracking. The fixed, hideable all_library tab represents every library item; its membership is derived, never stored as an assignment. The former uncategorized category is removed on load, while its pins migrate to the global tab and existing user category assignments are retained. The new global tab starts visible even if the old uncategorized tab was hidden. Existing categories inherit the former global sort until independently configured.

- The synthetic all ID was removed in v0.21.0. Old all entries and invalid assignments are filtered during loading.
- LibraryViewModel selects a visible category by ID, falling back to the first visible category. Library tabs are horizontally scrollable text tabs.
- Hidden categories retain assignments; visibility can be restored in Settings. SortFilterDialog provides the same radio-row layout for library, history and novel filters, with independent state. History read actions use the selected translation branch and do not increment reading statistics.
- Removing a category or removing novels from it does not remove library records, local books, downloads or statistics. The explicit whole-library removal flow is unchanged. Bulk category changes apply only touched memberships, with indeterminate checkboxes for mixed selections. CategoryOrderList reorders user categories below the fixed global row. The management screen shows counts and up to three covers; full-screen category editing controls sorting, visibility and automatic tracking.
- Automatic update checks respect existing exclusion rules and additionally require at least one tracked assigned category; unassigned novels remain eligible unless the legacy uncategorized exclusion applies. Manual checks remain unrestricted. The category behavior is independently implemented from the observed Kotatsu-Redo design, without incorporating its GPL-licensed source.
- Obsolete novelType fields were removed from models and serialization. Extra fields in legacy JSON remain readable.

SourceMigrationScreen and LibraryRepository.migrate handle source migration. Chapter matching preserves progress; downloads and translations are not automatically migrated.

## 4. Page cache, reader and downloads

NovelCache uses a 64-entry in-memory LRU and JSON in filesDir/novel_cache (up to 300 files and 128 MiB). Writes use temporary files; lack of TTL does not remove size limits. NovelLoader retrieves novel details, combines chapter pages and respects the selected translator. Novel pages are refreshed manually.

ReaderScreen, ReaderViewModel, HtmlBlocks, ChapterWebReader, ReaderSpeech and ReaderInfoBar handle reading, positions, rendering, speech and reader information. Native blocks and WebView are available. Pagination uses WebView CSS columns with horizontal page turns. ChapterWebView animates turns over 220 ms and records position at the end. Continuous scrolling, position restoration and preloading use separate logic. Changes must preserve position, translation switching and WebView lifecycle behavior.

NovelDownloadStorage in data/DownloadStorage.kt is the shared storage layer for private files and SAF via TreeDownloadStorage. Private files:

| Path relative to filesDir | Purpose |
|---|---|
| Sakura/downloads/novels/ | Downloaded novels |
| Sakura/downloads/local_novel/ | Retained archive copies from legacy imports (before v0.29.4) |
| local_novels/<UUID>/ | Permanent metadata, chapter HTML and illustrations of a local book |
| download_paths_v2.json | Path registry |
| chapter_names.json | Chapter name registry |
| downloads_v2.json | Original chapter index |
| translations_v2.json | Translation index |

A selected SAF folder uses novels and local_novel directories. ChapterDownloads stores original HTML and image manifests; shared image files reside in _images. TranslationCache stores translations separately in _translated/*.chapter.json with fingerprints, text segments and optional HTML.

LocalNovelImporter temporarily copies EPUB/FB2 into cacheDir, checks the size and parses the book into a staging directory. A successful import retains only metadata, HTML and illustrations in local_novels/<UUID>; the temporary archive is deleted in finally, including on failure. LocalNovelSource reads chapters without the source file or a persistent SAF grant. New imports set originalRetained=false in novel.json: deletion never searches for or touches external archives. Older imports with retained archives are not migrated and use their existing deletion procedure. Reimporting an identical EPUB or UUID-bearing FB2 preserves the existing Sakura ID and can register a previously missing embedded UUID. See the local book identity section below.

OperationHistory stores operation history. ChapterDownloads and TranslationQueue manage queues, errors, cancellation and network constraints. Translation must not download original chapters automatically, and displaying originals must not remove translations.

DownloadsPage separates the overview and data deletion. StorageUsage.kt displays chapter, translation, illustration, page cache, other cache and available space sizes. No chart is shown if available space is unknown; internal caches are excluded from a separate SAF folder chart. Small segments are visually enlarged while exact values remain in the legend. The chart does not account for all files on the device.

## 5. Plugins, networking and authentication

PluginRepository stores installed JavaScript and JSON metadata in filesDir/plugins. Readers install sources through repositories or JS files. PluginStorage, JsPlugin, PluginModels, NovelSource, HttpBridge, WebViewCookieJar and PluginRuntimeModule are the primary runtime components.

JsPlugin executes JavaScript in QuickJS and serializes calls under a mutex. bootstrap.js provides require, fetch, storage, localStorage/sessionStorage, polyfills and @libs/pluginError. The latter is adapted from LNReader under MIT; see NOTICE and LICENSE-LNREADER. The source and embedded bootstrap must remain identical.

SourceNetwork configures the source client: system DNS, Cloudflare, Google, Quad9, AdGuard and AdGuard Unfiltered. DoH uses a separate client without cookies. It does not change Android's system DNS.

WebViewScreen opens HTTPS sign-in pages. On Done, browser storage is read only for the installed source's exact origin and passed through PluginRepository.saveWebSession.

- localStorage: atomic JSON snapshots in noBackupFilesDir/source_web_sessions by source ID, with origin validation.
- sessionStorage: in process memory.
- JsPlugin reloads its export under the mutex when a snapshot changes. Declared ordinary plugin storage settings persist; undeclared session values remain temporary. RLIB's obsolete user key is excluded from persistent settings.
- WebView and the network client share CookieManager with ordinary cookie-domain rules. Cookie sessions are not fully isolated by source ID.
- sakura_plugin_storage is excluded from the current user ZIP and system backups because arbitrary plugins may store secrets. An allowlist entry alone does not establish that a file is exported.
- AppLog and NetworkLog provide diagnostics. Do not log tokens, response bodies containing secrets or private data.

## 6. Translation

ChapterTranslator, TranslationQueue, TranslationBlocks, TranslationPrompts, TranslationSettings, TranslationPrefs and TranslationCache form the core layer. UI is in ui/translation; adapted services are in data/tadami.

Providers: Gemini, OpenRouter, DeepSeek, Mistral, NVIDIA and Ollama Cloud. NONE is an unselected migration state, not a provider. Consult the current implementation for models, API parameters, prompts, limits and supported languages.

Preserve independent original and translated text, settings fingerprints, cache compatibility and queue behavior. API keys must not be stored in profiles or exported data. Preserve upstream licenses. Chapter content is sent to the selected translation service; consider privacy.

## 7. Backup and restore

BackupManager exports a ZIP of user data through SAF; it is not an application source archive.

- JSON: library, history, bookmarks, positions, overrides, categories, statistics and operation history.
- Directories: covers, fonts, plugins, local_novels and reader_notes, according to the current allowlist. Inclusion does not establish that a separate notes feature exists.
- Preferences: language, theme, library/reader, sources, repositories, profiles and ordinary translation parameters. Plugin storage and translation keys are excluded.
- Downloaded chapters, page cache and logs are not included. Browser authentication snapshots are outside exported directories. The ordinary plugin storage restriction is described above.
- Import filters permitted paths, validates the manifest and prevents files from escaping staging. Restoration requires an application restart.
- Format changes require migration and data preservation checks; do not broaden secret export.

## 8. Performance

ConflatedSnapshotWriter sequentially persists immutable snapshots in the background, coalescing requests and skipping successfully saved states. LibraryRepository, HistoryRepository, PositionRepository, CategoryRepository and other repositories use it.

NovelDownloadStorage maintains a mutable size index under a monitor and exposes stable snapshots. ChapterDownloads calculates sizes in groups; TranslationCache uses direct lookup. v0.21.0 reduced duplicate cache access when constructing queues, redundant storage-screen subscriptions and repeated category normalization. A full instrumented dead-code audit and performance measurements are not confirmed.

## 9. CI/CD

Sources build directly from the repository root, without a ZIP. Java 17, Gradle 9.4.1. ABIs: arm64-v8a, armeabi-v7a and x86_64. Persistent user signing; versionCode is supplied through SAKURA_VERSION_CODE (seconds since 2020-01-01 UTC), with a local fallback of 1000.

| Workflow | Purpose |
|---|---|
| ci.yml | testDebugUnitTest and assembleDebug, verify signed APKs without artifacts; also pull_request |
| release.yml | assembleRelease, R8/shrinkResources, signing, ABI/version/signature checks and Release publication in one job without artifacts |
| plugins.yml | JS Runtime, QuickJS, Erolate, loading all LNReader v3.0.0 plugins and Android instrumented tests |

All three run on pushes to main and workflow_dispatch. CI does not duplicate Release. Release checks that its tag does not exist and obtains notes from CHANGELOG.md. A draft is published after the APK set is verified. Existing tags and releases are not replaced.

Gradle Build Cache and parallel execution are enabled. assembleDebug/assembleRelease use Configuration Cache; Gradle heap is 3 GB and Kotlin daemon heap is 2 GB. Configuration Cache transfer between runners requires the optional GRADLE_ENCRYPTION_KEY; without it, entries are not exported. APKs are published directly as Release assets, without Actions artifacts.

Documentation-only changes do not require a version bump. The [skip ci] marker suppresses automatic push builds for a documentation commit.


## Search, source migration and feed

- History remains a root tab. The Global Search menu action opens the global_search destination. GlobalSearchViewModel combines local history/library results with MultiSourceSearch. SearchHistory stores up to 50 explicitly submitted queries on the device. Search starts on submission, not each text change. Results are grouped by source, with independent pagination and retry. A new search cancels previous tasks; already-running plugin calls may complete later, but their results are discarded.

- SourceMigrationScreen uses the same MultiSourceSearch over installed sources except the original, automatically searching by title on entry. Manual selection, chapter matching and existing migration boundaries are retained. Chapter files, history and translations do not migrate automatically.

- PluginRepository.searchPage limits global concurrency to three operations. A cold first result uses a temporary QuickJS runtime closed in finally; an existing loaded runtime is not closed. Explicit pagination after a temporary preview replays the first page to restore possible plugin state, then uses the normal cached runtime. Compatibility with stateful plugins depends on their implementation.

- UpdatePrefs: sakura_library_updates, interval 0 (disabled), -1 (startup), 1–720 hours. WorkManager 2.10.5 uses unique periodic/startup jobs, network/charging constraints, Wi-Fi via NetworkRequest on API 28+, and an active-network check on every API. Android 26–27 uses a fallback network type and repeat check. Background execution time is not exact. The previous updateUnmetered preference remains a fallback; controls are in Updates, and the unmetered restriction also applies to manual bulk updates.

- NovelLoader.checkUpdates serializes bulk checks, compares chapter paths in the selected branch (or counts when no cache is available), skips local books and records events in AtomicFile library_updates.json (up to 1,000). If metadata refresh is disabled, existing cached details are preserved when available; the chapter count is updated. Overrides, positions, read flags and downloads are untouched. Notifications are issued only for automatically detected new chapters. Manual checks from Library and Feed use the same loader. Refreshing individual novel details does not create a bulk-check event. Android may interrupt a background pass through large libraries.

- FeedScreen keeps update tracking independent of recommendations. RecommendationRepository combines public AniList/Shikimori lists, optional personalized catalog lookups (AniList, Shikimori, NovelUpdates, MangaUpdates) and optional installed-source suggestions. TadamiSuggestions adapts title resolution, weighted ranking, alias deduplication, a bounded 24-hour in-memory cache and tiered novel search fallback. RelatedCatalogs adapts novel-only catalog lookups. Installed-source calls reuse PluginRepository runtime leasing and search permits, with optional relatedNovels capability detection. Two providers run concurrently; requests are bounded and cancellable, with rate-limit backoff and stale-cache fallback. Personal seed queries require explicit consent; unclassified sources and NovelUpdates are excluded when adult content is disabled. Local ranking, hidden items, existing preferences and availability checks remain integrated. This is a partial donor port: the complete multilingual translation/dictionary service, donor-specific metadata resolvers, filters, pagination and thumbnail lookup are not ported. Live endpoints and plugin behavior remain unverified. Novel page caching is unchanged.

- UpdatePrefs stores completed/category/source exclusions. NovelLoader applies them only to automatic checks, with explicit overrides and cached/persisted library status. LibraryItem.status is optional for backwards compatibility. Manual checks remain unrestricted by these filters.

- RecommendationAvailability performs explicit limited first-page searches (6 novels × up to 3 installed sources) and exact normalized title/alias matching. Memory cache capped at 200 entries, refreshed by source signature/language and 30-minute expiry on refresh. Language preference constrains searches and priority, not an assertion of content language. Pin preferences live in SourcePrefs. No automatic mass search.

- NovelLinkResolver handles HTTP(S) links in global search by matching host and path to installed plugins, with source selection on ambiguity. If no source is installed, only connected repositories are checked; installation requires confirmation. LNReader has no inverse resolveUrl contract, so bounded path candidates are checked against the URL and returned metadata. If direct matching fails, the first search page of the selected source is checked for a readable path fragment, with up to 24 new paths. A unique matching URL opens the novel. Arbitrary URLs, redirects and unusual IDs depend on plugin support. URLs are not stored in query history. RanobeLib links use the path identifier and ignore from/ui parameters during matching. For paginated chapter lists, the first response is passed from memory to the details screen, which loads remaining pages. The persistent cache contains the complete list.

- UndoAction supports manual chapter read flags, bulk library actions and removal from the library on both screens. Undo restores only affected paths and removed LibraryItem records, not history, positions or files. Its notification is limited to the current screen and duration; a new action replaces the previous one. Automatic completion marking remains unchanged.

## Reader, statistics and interface

- CoverImage shows a small Coil loading indicator instead of a placeholder; missing URLs and failures retain a neutral background. The calling screen determines card dimensions.

- AppThemePrefs inserts the feed route after library, migrating the previous four-tab order without changing their relative order. History remains the default. Feed is available as a startup destination and in the order editor. Sources uses LibraryBooks. AboutPage shows the current APK icon and its monochrome layer in Material You mode.

- Decorative HorizontalDivider elements were removed from settings, networking, downloads, chapter lists, filters, profiles, migration, bookmarks, logs and reader lists. Block.Divider within chapter content remains.

- SakuraSnackbarHost uses active theme colors. Reader notifications use themed snackbars; system notifications receive the active scheme's primary color, with final presentation controlled by Android.

- ReadingMetrics, chapter-length collection, estimates and their UI were removed. Obsolete reading_metrics.json is cleaned at startup and ignored in legacy backups. ReadingStats, measured reading time, history and flags remain.

TranslationBlocks preserves nested inline markup in protected spans, including ruby/rt, sup/sub, styles and pre. HtmlBlocks reconstructs wrappers and assigns internal data-sakura-block attributes. Legacy signatures match the representation without the new formatting. ChapterWebDocument contains a document shell and per-block HTML. When shell, block set, images and custom script match, ChapterWebView replaces innerHTML only for changed blocks. JavaScript is enabled for native-initiated DOM changes; sanitization, CSP default-src none, navigation blocking and absence of JS interfaces remain. Structural changes trigger a full load.

ChapterIdentity separates the internal key from the plugin's original path. In branch collisions, one branch retains the old path and others receive an encoded branch-aware key; JsPlugin unwraps it for source calls. ChapterIdentityStore atomically stores legacy key owners per novel outside novel_cache, so cache clearing and branch reordering do not change flag ownership. chapter_identities is included in the history backup group. Ambiguous old flags belong to the known previous branch or, failing that, the selected or first branch. Missing historical ownership cannot be reconstructed reliably.

ChapterWebView disables native vertical and horizontal scrollbars; shared CSS hides HTML scrollbars independently of pagination. Overflow is not blocked. CustomPromptEditor collapses only the input field, leaving a bounded preview of the saved text. rememberSaveable retains the expanded state per novel.

- Nav checks the exact NavBackStackEntry. SavedStateHandle stores queries, selected category, filters and loaded page count. A restored URL search does not automatically navigate. During page restoration, the list is not measured on a temporarily incomplete data set.

- ChapterWebContent separates HTML parsing and sanitization from styling. ChapterWebDocument stores separate CSS; a compatible WebView updates CSS and blocks without navigation, restoring relative position on style changes. Structural pagination changes and user-script changes still require a full load.

- Dialogs reuse SakuraAlertDialog, SettingsOptionDialog, SettingsRadioRow and the shared SakuraCheckRow. Cancel/OK actions edit a draft. Reader sheets remain ModalBottomSheet.

- Novel title and description use Compose SelectionContainer; tapping the description still controls expansion.

- ReadingStats retains title, millis and days and adds optional completedChapters for new entries. Historical entries without this array use the novel's existing read flags for chapter counts; new entries count completed chapters. Removing statistics does not change flags or progress.

- History and library use a shared ReadingStats instance. Explicit removal clears statistics by libraryKey; automatic history eviction is not explicit removal. Library undo restores the statistics snapshot, merging any newly recorded time and chapters. Local deletion retains its cleanup transaction. Deleting only downloads does not affect statistics.

- ReadingStats.mergeNovel moves an entry into a selected destination, adds millis/days with saturation and converts legacy counts using available read flags. Uniquely identical local chapters match by title, processed HTML and illustration hashes. Unmatched chapters receive namespaced identifiers containing the source novel key. No permanent groups are created; subsequent reading of the source starts a new entry.

The statistics merge picker is a full-screen state of the existing settings/statistics route. Selection and confirmation state persist; cancellation restores the previous screen and scroll position. Statistics and the picker reuse the novel row. Merging and local book publication use existing repositories and formats.

## Sources and network constraints

- HttpBridge distinguishes explicit browser challenge indicators from ordinary HTTP 403/429/503. A Server header alone is not a challenge; Retry-After on rate limits is recorded in diagnostics, without automatic retries. ChallengeScreen pins the original origin, checks main-frame loading and signs of an unfinished challenge, enables Done after loading and saves cookies via CookieManager. This is heuristic, not a guarantee of access; there is no automated bypass.

- ContentGuard rejects obviously invalid novel/list/chapter responses before updating cache/downloads. This is not a comprehensive semantic integrity checker. Local and translated data formats are retained.

- CrashJournal installs an uncaught-exception handler in attachBaseContext, writes bounded reports in noBackupFilesDir and always delegates to the previous handler. No exception messages to minimize accidental leakage. Does not intercept native crashes, ANRs or guarantee persistence on OOM/early failure. No upload or forced recovery.

Plugins are published in generations under the SHA-256 directory of their identifier. source.json selects a completed JS file. Source handles lease engines for calls. The persistent cache holds up to eight engines; busy old generations are released after their calls finish.

The shared ChapterPages loader validates pages, bounds their count and removes duplicates. NovelCache locks serialize refreshes. Limitations and open defects are tracked in [BACKLOG.md](BACKLOG.md).

## Translation engine

- TranslationContext.kt builds dynamic context from complete saved translations of up to five preceding chapters in the same branch, compatible by base fingerprint. It neither downloads chapters nor calls a separate LLM. Serialized context is limited to 2,000–8,000 characters; disabled by default, with three chapters/6,000 characters when enabled. This is a character limit, not an exact token count. The fingerprint includes a context hash; context itself is not stored in settings. ReaderViewModel and TranslationQueue use it for LLM providers only. Without suitable preceding chapters, translation proceeds normally. Since v0.26.1, the manual glossary and its UI have been removed; old glossary values are cleared during settings load without deleting saved chapters.

- ChapterTranslator retries incomplete responses and typed transient transport failures (HTTP 408/429/5xx, network I/O). Already accepted indices are excluded from retries. Retry parameters are persisted in TranslationSettings/profiles, not fingerprints. Delay is cancellable; Retry-After takes precedence; permanent failures are not retried. The old quality heuristics and targeted repair UI were removed. Preserve earlier complete translation on partial retranslation failure.

Strict closed XML IDs, no plaintext fallback; final text parts are joined without mixing candidates or reasoning. Only normal stops and individually closed segments from token-limit responses may reach validation. TranslationIntegrity checks marker balance, links, conservative shortening/language heuristics and service text. Batches use estimated character budgets accounting for prompt size, with smaller groups on retry and whitespace-safe splitting. No exact model context metadata is assumed. The selected provider remains explicit; old Google settings become unselected. Version 2 chapter records bind validated segments to source signatures; earlier records are not trusted for resume or context. Old records remain on disk until replaced, and index-aligned plausible legacy text can be read with a neutral legacy status. Complete-key index excludes partial records. Native formatting uses protected markers; WebView rebuilds simple leaf text containers, retaining the existing fallback for complex layouts. Optional review of rejected drafts is bounded by the existing retry budget. Diagnostics are metadata-only by default; optional excerpts redact configured API keys and may include narrative text. Real provider behavior, complex WebView layouts, AO3 plugin output and Android integration still require testing.

Translation settings are split into exportable sakura_translation_options and non-backed-up sakura_translation_credentials. Legacy sakura_translate migrates after both parts are written successfully. The profile assigned to a novel determines the displayed and active configuration.

ChapterTranslator owns chapter locks and a provider-wide transport cooldown. Reader and queue save intermediate snapshots between batches. TranslationCache reads previous until replacement completes. Indexes are rebuilt using registries and actual files during migration or interrupted operations.

TranslationPrefs separates global parameters, named templates and independent novel settings. ensureNovelProfile creates a snapshot on opening the translation panel or starting single/batch translation; reading language through settingsFor without editing does not create a profile. Configuration is stored under novel:<pluginId|novelPath> in existing sakura_translate_profiles, cached in memory and published through novelSettings. Editing a novel does not change its template, global parameters or other novels. API keys always come from shared non-backed-up storage. Old assignments are materialized during initialization before a shared template is edited or deleted. Applying a named profile copies parameters into the novel; saving current parameters as a new named profile immediately selects it for that novel. Later edits remain independent. Existing backups include the new string records and validate type and absence of API keys.

The Custom prompt modifier has separate global and novel scopes. Global text stays in global configuration, while individual text is stored in the novel snapshot or explicitly selected template. A new snapshot does not inherit the global text or its enabled flag. translationSettingsFor combines active instructions only for the request and its fingerprint, global first and novel second with precedence in conflicts; the required response protocol is retained. Single and batch translations share this method. Loading a legacy unassigned snapshot removes only an exact copy of the current global text with equivalent activation. Distinct or explicitly assigned prompts are unchanged. customPromptIndependent is stored in existing JSON; no separate backup schema is required.

- TranslationQueue leases a cancellable job for the entire chapter lifecycle, including preparation and images. TranslationPhase distinguishes waiting, preparation, text, saving, images and terminal states. Persistence of already received text remains protected on cancellation. Image downloads use cancellable OkHttp await.

Translation and image cancellation remains connected to the OkHttp Call until response-body reading finishes, not merely until headers arrive. A structured child cancellation observer cancels the Call on parent cancellation and is released after Response.use. Accepted text publication remains NonCancellable.

## Chapter files, local books and SAF

- TranslationSettings.saveIllustrations is an independent switch, disabled by default, used only when saving translations. Available illustrations are saved after successful translation and when an existing complete translation is requeued. Network download policy applies; missing Wi-Fi under the relevant restriction does not delay text persistence. Illustration failures do not cancel the translation. New online images are limited to 20 MiB per file.

- Originals and translations share a per-novel pool at `_images/img-<SHA256>.bin`. Originals retain their embedded/legacy manifest; translations store a separate `_translated/<chapter-key-SHA1>.images.json`. Manifests contain URL hashes and pool references. Existing illustrations for the same chapter are reused without a network request or duplicate file, in both directions. Identical bytes are deduplicated by SHA-256 within a novel.

- ChapterDownloads.imageFiles combines original and translation references. SAF uses the existing bounded cache of temporary local copies. Saving a translation does not add the original to the downloads index. Deleting an original or translation removes its references; image garbage collection considers both manifest types and does not remove files if a manifest cannot be read. Reference publication, deletion and storage migration are serialized by fetchLock.

- Storage usage counts the shared illustration pool once per novel, including translation-only novels. Translation manifests count toward translation size. Existing original and translation formats are unchanged; new manifests and blobs are recognized by storage migration.

- Limitations: different URLs may require a request before matching content; AO3 challenges depend on the site; offline illustration availability depends on successful saving. Real-source and SAF verification remains necessary.

SAF replacement uses a completed temporary file and a backup name. Ordinary reads can use the backup after interruption. Rename support is required for replacement; unsupported operations fail while preserving previous data.

TreeDownloadStorage caches listFiles results only during migration and registry recovery. Entries are updated when documents are created, renamed or removed. Ordinary operation does not use this extended cache so external changes remain visible. Migration inventories once, uses a set of registered files, computes source SHA-256 while copying each new file and separately verifies the saved result. The old folder remains intact; conflicting destinations are not overwritten and rollback removes only new files from the operation. This reduces work, but speedup on a phone has not been measured.

NovelDownloadStorage stores folder identity in .sakura-storage.json. New HTML contains a sakura-key comment and translation records contain a key field. Lost registries are rebuilt from these values, known indexes and cache; manual repair is available in Downloads settings. Legacy files without identifiers are recovered only when matching is unambiguous.

Fb2Reader streams SAX, writes section fragments and encoded images to temporary files, then resolves illustration references. Limits: 20,000 chapters, 4 MiB per fragment and 20 MiB per decoded image; normal fragment boundaries occur earlier. DTDs and external entities are forbidden. Working files are removed in finally. EPUB uses its separate import path.

- EPUB entries are extracted by streaming. HTML budget is checked before DOM construction; the parsed document goes directly to the cleaner without reserialization and reparsing. The archive remains temporary.

- Download/translation deletion returns RemovalResult; deleting translations also invalidates the segment memory cache. DownloadService handles Android 15 onTimeout and cancels jobs owned by the finished queue. Job registration tracks generations so an earlier job cannot unregister a newer job with the same key.

Storage migration stops new download registration and waits for existing changes. Copying and SHA verification run outside the registry monitor and fetchLock; a separate mutex coordinates translation publication and storage switching. Independent reads continue using the old directory until the brief publication of the new tree. Overall speed depends on the SAF provider and has not been measured.

ReadingCounts intersects paths in the selected branch with read paths; library, history, local search and feed subscribe to the shared result. An empty branch key denotes null/empty scanlator, labeled No translator. Available previous chapter lists for known novels are stored in ChapterCatalog before cache deletion or eviction. A list missing before the update cannot be reconstructed from a chapter count without fetching metadata again.

The local_imports journal is written before temporary archive/directory creation. copying/parsing stages are cleaned as incomplete; ready first ensures a valid published directory and then durable library registration. A failure after publication does not delete the completed book. The journal excludes the original user URI; the original file is not deleted.

Library backup export shares the publication mutex with local book import/deletion. It protects consistency between published directories and library entries without blocking ordinary book reading.

- Local updates retain the Sakura UUID and stable chapter keys where content matches. The revision journal allows interrupted publication, repository reconciliation and cleanup to be retried. Automatic import only offers matching embedded UUIDs; manual updates target one selected book. Append is the default and full replacement is explicit. See the local book identity section below.

## Backup, security and consistency

- BackupManager format 2 has six selectable export/restore groups. Format 1 remains readable. Shared library.json is logically split into items and read/progress, preserving unselected fields on restore. Preview shows date and file counts per available group (shared library.json can count in two groups). Unknown/removed files are ignored, paths and sizes are bounded, and manifest, JSON and XML are validated; this does not guarantee all semantic correctness. A confirmed archive is copied to private staging and applied on the next launch before Koin/providers, with a move journal and attempted rollback on errors. Failed restoration leaves a result report; rollback failure retains old copies. Format 2 uses separate sakura-backup-v2.json so earlier versions ignoring the format number cannot import a partial library. Intended for v0.25.0 and newer. The existing export allowlist is retained except for estimate metrics; downloaded online chapters, translations and provider keys are not added. Arbitrary third-party plugin values cannot be assumed free of secrets.

ConflatedSnapshotWriter registers through a weak reference; RepositorySnapshot.monitor protects only a short state capture. Disk writes and export use a separate publication barrier described below. This is a consistent snapshot of primary repositories, not a transaction guarantee for arbitrary plugins, SharedPreferences or external files. JsonRecovery selects complete schema-valid values and merges them with current data, preferring current values. The existing preview and confirmed restart recovery are used; corrupted source files remain in corrupt_snapshots.

BackupContents validates active JS and metadata, local book completeness and chapter_identities before planning restore. BackupPublication keeps a complete ZIP and journal in noBackupFilesDir/backup_exports. Publication reserves a .pending document, writes it, checks SHA-256 and renames it. Interrupted publication is retried at launch or saved to another location selected by the user. SAF rename support is required; unsupported providers do not receive an unverified archive under its final name, and the private completed copy remains available for retry.

- Core JSON, SharedPreferences and local-book formats are retained; no bulk book migration. Private library/history image headers are stored in noBackupFilesDir/image_headers/{library,history}.headers.json (v1). The private snapshot is persisted before public JSON; reads combine public and private data. SakuraBackupAgent prepares legacy files before system export, retaining library and history in backup. Relative resource references, import/SAF journals and offline chapter catalogs preserve compatibility.

- JsonRecovery selects complete reading position records. OwnedResources checks canonical ownership of covers/fonts; ResourceImport copies bounded streams via temporary files and validates content. Cover limits: 20 MiB and 64 million pixels; font limit: 16 MiB. The old cover is removed after the new snapshot is written.

- Translation numeric parameters are validated during backup preparation; invalid local settings are not sent to providers, while other fields are preserved. Export excludes intermediate book directories; entry-count and size budgets are checked before compression and during streaming.

- BackupPublication records phases, document parent, original/temporary/final names and SHA-256. After interruption, locate the document using its known location and validate contents before finishing publication. Preserve the completed private ZIP until publication is confirmed.

- The private import journal stores operation ID, temporary directory, completed book UUID and phase. On restart, finish only confirmed registration or remove temporary data owned by the operation. Do not scan old books for bulk migration or retain EPUB/FB2 archives.

- Minimal offline ChapterCatalog v1 is stored in separate JSON files with source/novel IDs, stable paths, titles, chapter branches and origin. Store only necessary metadata, excluding secret headers. Independent of clearPages and TTL. Use the same branch representation for library, history, search and feed counters.

- covers/fonts references are relative. Safe valid legacy absolute references are read and converted only at restore/save boundaries. No resource reset or bulk local-book migration.

- Lock boundaries: brief registration/snapshot under the shared monitor; individual sequential file writes; storage copying followed by short publication; runtime creation outside the shared lock with generation and active-user tracking.

- Selective restore: common ZIP checks remain mandatory, content validation accounts for group dependencies, and damaged groups are unavailable with an explanation in preview. Only safe network preferences are exported; proxies, certificates and authentication are excluded.

- Private image headers are stored in noBackupFilesDir, with durable secret persistence before exported JSON sanitization. Reads combine public and private data. WebView sessions and old cache are excluded from system Backup; library and history remain. Real cloud Backup has not been run; a separate regression covers header migration.

Repositories mutate immutable states under a short monitor. ConflatedSnapshotWriter captures snapshots and writes under its own monitor behind a separate publication barrier. snapshotFiles captures registered repository states together and blocks concurrent file publication until exported JSON is read. fsync does not hold the state mutation monitor. writeAtomic serializes writes by canonical path using a bounded set of file monitors.

## Hot-path optimization

- Local search and history process data on Default; theme schemes are memoized; translated chapter UI is updated in batches of five results (first and last separately); the segment LRU is bounded to 2,048 entries and one million key/value characters; saving existing translations does not rewrite an unchanged index; the CSS regex is reused per document. Trace sections cover HTML parsing and WebView document generation. See PERFORMANCE.md.

## Local book import and revision modes (v0.31.5)

The optional bookUuid in novel.json is a canonical, non-nil UUID from the EPUB package identifier or FB2 document-info/id. It is independent of the internal Sakura UUID and the archive SHA-256. An identical imported file reopens its existing entry and can register previously missing embedded metadata. Otherwise ordinary imports offer only books with the same non-null UUID, or create a separate book. Update from file in local novel details explicitly targets one book, even when UUIDs differ or are absent. No other book is offered in this flow.

LocalBookReplacement shares chapter comparison, staging and durable publication for two modes. The default append mode retains the existing ordered chapter IDs, metadata, cover and all chapter/user records, and allocates new permanent IDs only for chapters not already represented. Exact processed HTML and illustration hashes, normalized text, unique chapter titles and source identifiers provide matching evidence. Ambiguous possible duplicates or edits are not appended. Appended chapters follow the incoming order at the end of the old list. Only referenced incoming images are copied. No additions means no revision. The archive hash can record an accepted append input, not a claim that the resulting combined edition is byte-identical to it; manual replacement remains available. Manual append with a different UUID preserves the old book identity and hash.

Overwrite replaces the incoming metadata, order, chapters, cover and illustrations, regardless of chapter count. Legacy positional keys remain readable; revised books use the ordered chapterIds array, monotonic nextChapterId and nextImageId counters, and hashed chapterSources (EPUB spine paths or explicit FB2 section IDs and fragment numbers). Unique unchanged chapters retain their keys. Logical matches within an identified book can transfer read flags and bookmarks; edited chapters get fresh keys and stale positions/translations are removed. A manual overwrite with different/missing UUIDs uses exact content matches for existing chapter data. Historical reading time, categories, per-novel preferences, overrides and translation profiles retain the Sakura novel key.

Both modes use hidden staging, a durable local_imports revision plan, fresh content files followed by atomic novel.json publication, and retryable cache/catalog and repository reconciliation. Append updates counts without rewriting existing reading state or removing old files. Full replacement additionally removes obsolete files after reconciliation. Older append and replace journals remain readable. Recorded legacy archive ownership is preserved for safe later cleanup; ambiguous archives and the original SAF-selected file are never deleted automatically.

## Statistics registration

NovelViewModel registers a statistics entry once when valid novel details become visible, using the existing shared ReadingStats singleton. Registration creates zero elapsed time, an empty daily activity map and an empty completed-chapter set. Cached/offline details are eligible, but a failed load without details is not. Existing and legacy statistics remain unchanged. Background catalog updates do not register entries. Local deletion guards prevent stale local destinations from recreating removed records. Reader time and completed chapters continue to use their existing paths.
