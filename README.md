# Fuyu

Android manga reader built with Kotlin and Jetpack Compose.

![Fuyu](icon.png)

## Features

- Built-in Kotatsu-Redo manga sources, catalog search, source-supported sorting and chapter browsing
- Manga library with categories, per-category sorting, filters, pinned titles and grid/list views
- Reading history with date and title sorting
- Left-to-right, right-to-left, vertical and continuous Webtoon reading
- Zoom, pan, double tap, optional border trimming and chapter navigation
- Page preloading, bounded disk cache and saved reading positions
- Material You, AMOLED, Russian and English interfaces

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

Images are cached within the app cache directory. The cache is bounded to
256 MiB and 400 files. The reader decodes images to bounded dimensions.

## Artwork

`branding/fuyu.svg` is the supplied original. To regenerate launcher assets
and `icon.png`, run `tools/render_icons.sh` with Inkscape, ImageMagick and Perl.

## License

GNU GPL version 3. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for upstream
sources and attribution.
