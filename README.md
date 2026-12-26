<p align="center">
  <img src="icon.png" width="128" alt="Sakura">
</p>

<h1 align="center">Sakura</h1>

<p align="center">
  <strong>A light novel and web novel reader for Android</strong><br>
  Extensible sources · Offline reading · Built-in translation
</p>

[Русский](README.ru.md)

[Download APK](https://github.com/dodoko-yuria/Sakura/releases/latest) · [Changelog](CHANGELOG.md) · [Report an issue](https://github.com/dodoko-yuria/Sakura/issues)

Sakura is a native Android reader for light novels and web novels, with extensible sources, local books, and chapter translation. No online sources are preinstalled, and the application does not distribute novels.

## Features

- Reader: vertical scrolling, page turns, auto-scroll, text-to-speech, bookmarks, custom fonts, and saved positions.
- Library: categories, history, reading statistics, and independent read status for source translation branches.
- Sources: LNReader v3.0.0-compatible plugins, global search, URL resolution, and source migration.
- EPUB and FB2: local import, UUID-based or targeted manual updates, append or full replacement, and statistics merging.
- Offline reading: download chapters and illustrations; store originals and translations independently.
- Translation: Gemini, OpenRouter, DeepSeek, Mistral, NVIDIA, and Ollama Cloud; queues, profiles, global and per-novel prompts, and partial translations.
- Library updates and recommendations from AniList and Shikimori, with optional personalized catalog and installed-source suggestions; automatic update checks are disabled by default.
- Light, dark, and AMOLED themes, Material You, customizable accent and navigation; English and Russian interfaces.
- Selective backups, recovery, storage management, and diagnostics.

## Installation

Android 8.0 (API 26) or later is required. Download the matching APK from [Releases](https://github.com/dodoko-yuria/Sakura/releases).

| APK | Devices |
| --- | --- |
| arm64-v8a | Most modern phones and tablets |
| armeabi-v7a | 32-bit ARM devices |
| x86_64 | x86-64 devices and emulators |

Install updates over an existing installation using the same signing key.

## Getting started

In Sources, add a compatible repository URL or import a JS plugin. Local EPUB and FB2 books can be imported from the library. URL resolution and source compatibility depend on the installed plugin.

Select a translation provider and configure its credentials. Chapter text is sent to the selected service, which may impose usage limits or charges. Retries consume provider quota.

Data and settings backups do not include downloaded online chapters or translations. Keep these files separately.

## Build

Requirements: JDK 17, Gradle 9.4.1, and Android SDK 36. A Gradle wrapper is not included.

```bash
gradle :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/`. Official Release APKs use R8. A local build signed with a different key cannot update an officially signed installation.

## Modules and documentation

| Module | Purpose |
| --- | --- |
| [app](app/) | Kotlin, Jetpack Compose, Material 3, Koin; library, reader, and translation |
| [plugin-runtime](plugin-runtime/) | QuickJS, LNReader plugins, OkHttp |
| [js-runtime](js-runtime/) | JavaScript libraries, bootstrap, and tests |

Local data uses JSON, SharedPreferences, and files; WorkManager schedules library updates.

[Architecture](ARCHITECTURE.md) · [Backlog](BACKLOG.md) · [Contributing](CONTRIBUTING.md) · [Performance](PERFORMANCE.md)

## Acknowledgements and licenses

- [LNReader](https://github.com/LNReader/lnreader) and [LNReader Plugins](https://github.com/LNReader/lnreader-plugins) — source plugin ecosystem.
- [Tadami-Aniyomi-fork](https://github.com/andarcanum/Tadami-Aniyomi-fork) — adapted translation and recommendation components.
- Aniyomi, Mihon, Tachiyomi — UI inspiration.

Third-party license notices: [NOTICE](NOTICE), [LICENSE-LNREADER](LICENSE-LNREADER), [LICENSE-TADAMI](LICENSE-TADAMI).
