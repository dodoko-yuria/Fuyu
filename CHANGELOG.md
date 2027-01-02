# Changelog

## Unreleased

- Add global chapter sorting shared across titles and preserved in portable backups.

## 0.8.3

- Migrate app preferences, library/reading/download metadata, and diagnostic logs to Room while preserving existing data and the portable backup format.

## 0.8.2

- Remove Android shortcuts and Fuyu lock (PIN and biometrics) together with their settings sections.

## 0.8.1

- Streamline menus: remove source stability and OPDS entries from Sources and Library, drop shortcut pinning, cover selection and branch download from manga details, add a folder-import icon and restyle the pinned badge.

## 0.8.0

- Replace winter decorations with the standard launcher artwork and a unified color-scheme selector, including a separate custom color.
- Add left-to-right and right-to-left spreads, optional manual Webtoon chapter transitions, E-Ink refresh settings and low-memory image decoding.
- Add alternative cover previews and deduplication, source replacement validation, stale-title notifications and public source scores.
- Open local PDF and EPUB books, browse and download from OPDS catalogs, and filter local files by type.
- Reuse bounded ZIP handles and preserve theme, catalog and reading settings in backups.

## 0.7.1

- Open global search directly from the History toolbar and keep sorting and appearance in its menu.
- Keep winter title snow caps visible while the History menu is open.

## 0.7.0

- Add seven color schemes, including three winter palettes with animated snowfall and snow on top bar titles.
- Add the supplied winter launcher artwork and update the About credits.
- Move fragment hiding to the reader menu with a manual selection editor; remove the scrubbing gesture.

## 0.6.0

- Port Sakura's reader information bar and chapter loading screen, and fix Back on source-language selection.
- Add reader orientation, adaptive refresh rate, animated images, reversible local image hiding and adaptive autoscroll.
- Add resumable chapter downloads, queue pause, translation-branch downloads, settings search and a chapter grid.

## 0.5.0

- Restore the public Shikimori recommendation catalog with explicit opt-in and isolated requests.
- Add scoped search history, local suggestions, random catalog selection, related works and local recommendation ranking.
- Add Wi-Fi-only recommendations and optional recommendation notifications.
- Add batch source replacement with a preview, new source suggestions and privacy-aware Android shortcuts.

## 0.4.0

- Add page bookmarks with Webtoon offsets, cached thumbnails, and transfer and backup support.
- Add a chapter gallery with multi-page original export and Android sharing, a configurable export folder, color inversion, and inverted volume navigation.
- Group downloaded chapters by title and add manual and optional scheduled cleanup with ownership and reading-state checks.
- Add source profiles, optional PIN and biometric app protection, and independent recent and library widgets.

## 0.3.9

- Render long Webtoon pages and every decoded tile at the full available width using the true image ratio; preserve crop and add pixel-edge checks through 100,000 px pages.
- Label the reader menu action “Settings” and the full-screen page “Reader appearance” in English and Russian.

## 0.3.8

- Remove Shikimori tracking and recommendations, private reading and estimated reading time; clear retired tracker credentials.
- Keep adjacent chapters in a continuous Webtoon session and open reader preferences on a full-screen settings page.
- Ignore reader volume-key navigation while a reader panel is open.

## 0.3.7

- Restore access to a previously selected download folder after storage permission loss without moving or deleting existing chapters.
- Align the storage reconnection prompt and its English and Russian strings with Sakura 0.32.4.

## 0.3.6

- Port source selection, scoped sessions, custom domains, mirror checks, discovery filters and alternatives.
- Update continuous Webtoon zoom, progress and reader gestures.
- Add local CBZ/ZIP import, CBZ downloads, automatic chapter downloads and periodic backups.
- Reduce launcher artwork and add Android 16 integration and visual checks. See `docs/KotatsuPort.md`.

## 0.3.5

- Rework settings, update restrictions, grouped downloads, storage and diagnostic screens against Sakura 0.32.4.
- Preserve publication status for update filtering and verify downloaded pages without deleting unavailable files.
- Add structured log filters, configurable file logging and crash history with sensitive data redaction.
- Improve local search results and recommendation filters. Remove double-tap zoom from the reader while retaining pinch zoom.
- Add Android 16 UI coverage and document the interface review.

## 0.3.4

- Switch reader panels together without slide or fade transitions.
- Reduce the reader's double-tap window to 200 ms and cancel taps on movement or multi-touch.
- Improve reader status information with white text and black outlines, and keep Android status icons legible when controls are open.
- Calculate neighbouring chapters in one pass and preserve reader window state on exit.
- Add Android touch-to-frame measurements and reader gesture checks.

## 0.3.3

- Keep the previous screen visible until a title session and cached details are verified.
- Keep the title and chapter list visible during refresh, preserving the visible chapter.
- Align library and history actions with Sakura and retain interrupted search results.
- Add Android 16 emulator coverage for navigation and title loading states.

## 0.3.2

- Port Sakura’s statistics screen with a calendar, cover rows and actions to merge or delete reading statistics.
- Restore visible reader toolbar icons and preserve chapter navigation across reader modes.
- Decode long manga pages in regions to preserve detail while limiting bitmap memory.
- Align cover loading, storage usage, source browser and log controls with Sakura.
- Preserve existing reading statistics and keep completed-chapter counts independent of manual read flags.

## 0.3.1

- Correct category management, assignment dialogs and network settings to match Sakura's components.
- Slightly reduce the launcher artwork in adaptive, legacy and themed icons.
- Remove Quick setup from Settings while retaining first-run setup.
- Cache complete title details for 30 minutes across restarts, refresh stale entries in the background and bypass the cache for explicit and scheduled updates.
- Scope title snapshots to source configuration and browser session, and include them in cache clearing.
- Zoom individual Webtoon pages and select translation groups when migrating titles.

## 0.3.0

- Adapt Sakura’s root navigation, welcome screen, title actions and full-screen cover viewer.
- Add resume for the saved chapter in the selected branch and translation.
- Move global search into the toolbar with local suggestions, source expansion and cached results.
- Adapt reader controls, chapter sheet and settings menu while retaining manga gestures and modes.
- Align feed sections and catalog filters; expose recommendation settings from Settings.
- Separate download queue history from stored files and add history title actions and download filtering.

## 0.2.1

- Add optional first-run setup for source pinning, reader mode and scheduled updates.
- Make setup available again from Settings.

## 0.2.0

- Persist chapter order, filters, branches and translators separately for each title.
- Adapt reader gestures, webtoon zoom, tap zones, volume keys, brightness, auto-scroll and per-title reader settings.
- Add source configuration, supported catalog filters and persistent catalog sorting.
- Improve global search with history, pagination and shared links.
- Add scheduled library updates, notifications, exclusions and reading statistics.
- Add download history, retries, network policies and verified transfers to selected storage folders.
- Add configurable recommendations with optional public catalogs and hidden titles.
- Add selective backups including custom covers, library removal undo and category selection improvements.
- Add diagnostic log export and cookie clearing.

## 0.1.3

- Remove the separate Read button from manga details to match Sakura's layout. Chapters remain directly selectable.
- Show source favicons and a single-line, ellipsized source name on manga details.
- Cache source icons and support PNG and Windows ICO images in the source list.

## 0.1.2

- Adapt Sakura's five-tab navigation, library and history cards, category selection, sorting, source grouping, catalog, details and reader controls for manga.
- Restore shared settings pages, global source search, bookmarks, backup and offline chapter downloads.
- Add a local update feed, source recommendations, download queue and diagnostic logs.
- Adapt the metadata editor and source migration screen, including chapter matching and progress transfer.
- Include text edits in backups while keeping custom cover files on the device.

## 0.1.1

- Restore library categories, per-category sorting, filters, pinning and grid/list views.
- Restore grouped settings pages and category management.
- Add history sorting and source-supported catalog sorting.

## 0.1.0

- Rebrand the application as Fuyu with the three-bell launcher icon.
- Remove the novel reader, LNReader plugins, text translation and local novel imports.
- Keep the Kotatsu-Redo parser integration and manga reader.
- Add a manga library and reading history.
