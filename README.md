# Fuyu

Android manga reader built with Kotlin and Jetpack Compose.

![Fuyu](icon.png)

## Features

- Built-in Kotatsu-Redo manga sources, catalog search and chapter browsing
- Manga library and reading history
- Left-to-right, right-to-left, vertical and continuous Webtoon reading
- Zoom, pan, double tap, optional border trimming and chapter navigation
- Page preloading, bounded disk cache and saved reading positions
- Material You, AMOLED, Russian and English interfaces

## Build

Use JDK 21 and Android SDK 36. The Gradle wrapper is included.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Release builds can use `FUYU_KEYSTORE_FILE`, `FUYU_KEY_PASSWORD` and
`FUYU_KEY_ALIAS`. The default alias is `sakura` for compatibility with the
original signing key. The GitHub workflows continue to use the existing
`SAKURA_KEYSTORE_BASE64` and `SAKURA_KEY_PASSWORD` secret names.

The application ID is `dev.fuyu.app`. Fuyu installs separately from Sakura.
The old novel database and settings are not imported.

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
