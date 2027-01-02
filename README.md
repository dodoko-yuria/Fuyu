# Fuyu

[![AI Slop](https://narusenia.github.io/ai-slop-badge/badges/ai-slop.svg)](https://narusenia.github.io/ai-slop-badge/)
Android manga reader built with Kotlin and Jetpack Compose.

![Fuyu](icon.png)

## Features

- Sakura-inspired navigation with configurable History, Library, Feed, Sources and Settings tabs
- Built-in Kotatsu-Redo sources grouped by language, source pinning, catalog search and source-supported sorting
- Global search across selected sources
- Manga library with categories, category tracking, sorting, filters, pinning and grid/list views
- Reading history, chapter bookmarks and a local library update feed
- Edit manga metadata and covers, or copy and move reading progress between sources using chapter matches
- Offline chapter downloads with a cancellable queue and a download manager
- Left-to-right, right-to-left, vertical and continuous Webtoon reading across chapter boundaries
- Zoom, pan, double tap, optional border trimming and chapter navigation
- Page preloading, bounded disk cache and saved reading positions
- Backup and restore of library, history, categories, bookmarks, reading positions and text edits
- Reading statistics, network settings, diagnostics, Material You, AMOLED, Russian and English interfaces

## Build

Use JDK 21 and Android SDK 36. The Gradle wrapper is included.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

GitHub Actions supports the repository secrets `KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_PASSWORD` and `KEY_ALIAS`. The two passwords may
differ. The earlier `FUYU_*` and `SAKURA_*` signing secrets remain supported.
Fuyu-prefixed secrets take priority when present. Local builds can use
`FUYU_KEYSTORE_FILE`, `FUYU_STORE_PASSWORD`, `FUYU_KEY_PASSWORD` and
`FUYU_KEY_ALIAS`. Release publication requires a configured signing key.

The application ID is `dev.fuyu.app`. Fuyu installs separately from Sakura.
The old novel database and settings are not imported. Existing Fuyu entries without an addition timestamp retain an unknown date. Chapter progress becomes available as manga details are loaded and chapters are read.

## Reader and sources

The parser dependency is pinned to
`com.github.clquwu:kotatsu-parsers-redo:5f2e793e97`, the revision used by
Kotatsu-Redo. Fuyu uses its built-in parsers. Some sources may require a browser
verification or may be unavailable. Remote parser executable bundles and
automatic CAPTCHA resolution are not included.

Reading images are cached within the app cache directory. The cache is bounded
to 256 MiB and 400 files. Explicitly downloaded chapters are stored separately
in app-private files and survive cache clearing. Reading backups exclude image downloads, custom cover files and network credentials. The reader decodes images to bounded dimensions.

## Artwork

`branding/fuyu.svg` is the supplied original. To regenerate launcher assets
and the normal launcher assets, run `tools/render_icons.sh` with Inkscape, ImageMagick and Perl.
The winter artwork is preserved in `branding/fuyu-winter-2027.png`. Run
`tools/render_winter_icons.sh` with ImageMagick to regenerate the winter launcher assets.

## License

GNU GPL version 3. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for upstream
sources and attribution.
