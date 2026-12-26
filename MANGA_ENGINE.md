# Fuyu manga engine — stage 1

This stage adds the manga pipeline alongside Sakura's existing novel reader. It is
accessible from **Sources → Manga sources**. The app ID, branding, navigation tabs,
novel data and existing workflows remain unchanged.

## Dependencies and provenance

- Kotatsu-Redo parsers: the artifact pinned by upstream Kotatsu-Redo itself,
  `com.github.clquwu:kotatsu-parsers-redo:5f2e793e97` (upstream commit
  `5f2e793e97dfb482605c156f1f1c70706df84a2c`). Source:
  https://github.com/Kotatsu-Redo/kotatsu-parsers-redo
- Kotatsu-Redo reader logic: https://github.com/Kotatsu-Redo/Kotatsu-Redo
  commit `7f8b37758c2c16ab7f763c10b08bb7c890e36e64`.
- GPL v3: see `LICENSE` and `NOTICE`. The built-in, pinned parser bundle is used
  exclusively; there is no remote executable bundle updater.

## Pipeline

ParserMangaSource → catalog/details → MangaChapter → MangaPage → parser URL
resolution → source-tagged image request → bounded disk cache → Compose reader.

The reader offers LTR/RTL horizontal paging, vertical paging and a continuous
Webtoon list, zoom/pan, double tap, optional border trimming and chapter controls.
It saves the logical page and last chapter separately from novel progress.
DownloadSlots prioritizes the viewport; preloading schedules three following
pages and one preceding page. The cache is limited to 256 MiB / 400 cached files
and rejects individual image payloads over 64 MiB. Display decoding is bounded.

## Build and verification

With the existing Android SDK/Gradle toolchain, run
`gradle :app:testDebugUnitTest :app:assembleDebug`.
This stage does not invoke external live parser tests, modify workflows, or
release APKs. Unit tests cover page keys, bounded reads, prefetch selection and
slot cancellation/priority.

Still outside this stage: automatic parser update bundles, advanced WebView
request interception, automatic CAPTCHA resolution, offline chapter archives,
unified manga library/history, and full-resolution tiled decoding of enormous
pages. Some sources requiring these capabilities may not work yet. The normal
external browser action opens the existing in-app browser and allows a retry.
