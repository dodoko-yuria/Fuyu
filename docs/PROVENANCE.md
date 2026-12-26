# Происхождение кода, ресурсов и решений

## Sakura

- Ориентир: `dodoko-yuria/Sakura`, SHA
  `708ecdffb9128dcf175a404e3097f60f70d9fa89` (локальный снимок совпал; дерево
  Sakura чистое).
- Владелец разрешил адаптацию принадлежащего ему кода. Fuyu создан как
  отдельный проект; текущая публичная видимость проверена и не меняется. Это
  разрешение не отменяет отдельное согласие на запуск Actions.
- В F01 `ui/theme/FuyuTheme.kt` использовал тональные HSL-значения из
  `ui/Theme.kt` Sakura с временным зимне-синим оттенком 210°. В F02 тема
  переведена на сохранённые акценты/Material You и явные System/Light/Dark/
  AMOLED-режимы; палитра всё ещё использует тональную основу Sakura.
- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties` и
  `app/build.gradle.kts` — минимальная адаптация структуры и версий из
  одноимённых файлов Sakura. Оставлен один модуль; исключены
  `plugin-runtime`, QuickJS, ABI-разбиение, подпись, release-настройки и
  посторонние зависимости.
- `app/src/main/AndroidManifest.xml` и `MainActivity.kt` — минимальная
  самостоятельная точка запуска с учётом структуры Sakura. Разрешения,
  сервисы и настройки резервного копирования Sakura не перенесены.
- F01 `ui/library/LibraryScreen.kt` был собственным пустым экраном. В F02
  экран переписан для постоянных категорий, переключения вида и честного
  пустого состояния; LibraryScreen Sakura использован только как ориентир.
- В F01 не перенесены файлы Sakura с отдельными лицензиями и уведомлениями;
  отдельная лицензия для Fuyu здесь не заявляется.
- F02: потоки Koin startup, Compose-темы/панелей, SharedPreferences, нижней
  навигации и библиотеки изучены в `SakuraApp.kt`, `AppModule.kt`,
  `data/AppThemePrefs.kt`, `ui/Theme.kt`, `ui/WindowSystemBars.kt`, `ui/Nav.kt`,
  `ui/settings/AppearanceSection.kt`, `ui/settings/SettingsOptionDialog.kt`,
  `ui/library/LibraryScreen.kt`, `ui/library/LibraryViewModel.kt`,
  `data/CategoryRepository.kt` и `ui/library/LibraryAppearanceDialog.kt` того
  же SHA. Новые Fuyu-реализации перечислены в
  `docs/SAKURA-MIGRATION.md`; исходники Sakura не копировались.
- `data/FuyuDatabase.kt` — новая SQLite-схема категорий и будущая граница
  единого хранилища тайтлов/прогресса F03; она не является переносом Sakura.
- `domain/library/CategoryState.kt`, `domain/navigation/NavigationRules.kt`,
  `domain/theme/ThemeRules.kt`, `domain/manga/MangaModels.kt` и их JUnit-тесты —
  собственные модели и правила Fuyu.

## Иконка и шрифт

- Оригинал SVG предоставлен владельцем и хранится вне репозитория без изменений
  и метаданных в Git.
  `app/src/main/icon/ic_fuyu.svg` и
  `app/src/main/icon/ic_fuyu_foreground.svg` — очищенные производные источники
  только с нужной геометрией, цветами и символом. Они сохраняют три `use` на
  `#bell`, повороты/масштабы, ветку и знак `冬`, но не содержат исходный C2PA
  блок. Второй SVG помещает весь передний план в safe zone adaptive icon.
- PNG для обычного скруглённого варианта и density-слоёв adaptive icon
  генерируются на GitHub Actions `scripts/render_launcher_icons.sh` через
  `rsvg-convert`. CI устанавливает `fonts-noto-cjk` и проверяет Fontconfig
  match `Noto Sans CJK JP` с Unicode U+51AC. В APK попадут растровые ресурсы, а
  не SVG или шрифт.
- Для рендера используется Noto Sans CJK JP из
  `notofonts/noto-cjk/Sans/LICENSE`, SIL Open Font License 1.1. Копия лицензии:
  `docs/licenses/OFL-1.1-Noto-CJK.txt`. Шрифт не распространяется в Fuyu;
  сам glyph проверяется по font match на runner. Пиксельный результат и вид
  launcher icon до согласованного Actions run/ручной проверки не подтверждены.

- `Kotatsu-Redo/Kotatsu-Redo`, SHA
  `b9fbfc46ab34c1927804f79e22fd76f6eae81d63`: прочитаны
  `reader/ui/ReaderState.kt`, `reader/ui/pager/ReaderPage.kt`,
  `reader/domain/ChaptersLoader.kt` и `core/parser/MangaRepository.kt` только
  для анализа границ данных. Код, GPL-3.0 фрагменты и `kotatsu-parsers-redo`
  в Fuyu не добавлены.
- Compose, AndroidX, Kotlin coroutines, Koin и JUnit подключены как зависимости
  из Maven Central/Google Maven; их исходники в репозиторий не копировались.
