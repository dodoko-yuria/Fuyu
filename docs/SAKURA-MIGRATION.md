# Карта переноса Sakura → Fuyu

Донор — локальный чистый снимок `dodoko-yuria/Sakura`,
`708ecdffb9128dcf175a404e3097f60f70d9fa89`. Код Fuyu в таблице написан
самостоятельно по изученным потокам и адаптирован под мангу; прямое копирование
исходников Sakura не выполнялось. Статус описывает текущее дерево, а не
прохождение сборки или ручной приёмки. Пути Fuyu в таблице даны относительно
`app/src/main/kotlin/dev/fuyu/app/`, пути Sakura — относительно
`app/src/main/kotlin/dev/sakura/app/`, если не указан другой корень.

| Функция | Sakura: путь в закреплённом SHA | Зависимости | Fuyu | Статус | Проверка / граница |
|---|---|---|---|---|---|
| Холодный запуск и DI | `app/src/main/kotlin/dev/sakura/app/SakuraApp.kt`, `AppModule.kt` | Koin Android, Koin Compose, Android | `FuyuApplication.kt`, `di/AppModule.kt`, три ViewModel | адаптировано | Статически прослежены Application → `startKoin` → используемые singleton/ViewModel; запуск APK не проверен |
| Тема, акцент, системные панели | `ui/Theme.kt`, `ui/WindowSystemBars.kt`, `data/AppThemePrefs.kt` | Compose Material 3, Lifecycle Compose, AndroidX Core | `ui/theme/FuyuTheme.kt`, `ui/theme/WindowSystemBars.kt`, `data/AppThemePrefs.kt`, `domain/theme/ThemeRules.kt` | адаптировано | Добавлены System/Light/Dark/AMOLED, акцентные пресеты и HEX, Material You при API 31+; контраст и цвета на устройстве не проверены |
| Диалоги настроек | `ui/settings/SettingsOptionDialog.kt` | Compose Material 3 | `ui/settings/SettingsScreen.kt` | адаптировано | Радио-выбор режимов/старта и собственный HEX-диалог; семантика selectable group и Back добавлена, UI-тест не выполнялся |
| Нижняя навигация | `ui/Nav.kt`, `data/AppThemePrefs.kt` | Compose Material 3, Lifecycle Compose | `ui/FuyuRoot.kt`, `domain/navigation/NavigationRules.kt`, `ui/model/MainViewModel.kt` | адаптировано | Стабильные ID пяти будущих вкладок, сохранённый порядок, только Library/Settings видимы; повторный выбор меняет ID без добавления экрана, состояние вкладки держит `SaveableStateHolder` |
| Внешний вид библиотеки | `ui/library/LibraryScreen.kt`, `LibraryAppearanceDialog.kt` | Compose Material 3 | `ui/library/LibraryScreen.kt`, `domain/navigation/NavigationRules.kt` | адаптировано | Переключение сетка/список записывается в общие настройки; карточек манги пока нет, поэтому вид карточек и импорт не заявляются |
| Категории | `ui/library/LibraryScreen.kt`, `LibraryViewModel.kt`, `data/CategoryRepository.kt` | Compose, корутины, хранилище | `domain/library/CategoryState.kt`, `data/CategoryRepository.kt`, `data/FuyuDatabase.kt`, `ui/model/LibraryViewModel.kt` | адаптировано | Создать, переименовать, переместить, удалить и выбрать категорию; SQLite хранит список и порядок. Удаление чистой модели сохраняет членство в других категориях; записи манги и таблица связей появятся в F03 |
| Общая кнопка Sakura | `ui/SakuraTonalButton.kt` | Compose Material 3 | — | неприменимо: в F02 нет вторичных действий, которым нужна отдельная кнопка с этой тональностью | Используются штатные кнопки Material 3 в диалогах; визуальная эквивалентность требует ручного просмотра |
| Загрузчик обложек и изображений | `SakuraApp.kt` (Coil), `ui/CoverImage.kt` | Coil и сетевой стек Sakura | — | отложено (F04–F05) | В F02 нет тайтлов, файлов или URL; Coil не добавлялся ради пустого экрана |
| Тайтлы и библиотека | `data/LibraryRepository.kt`, `ui/library/LibraryViewModel.kt` | файловое хранилище и романные модели Sakura | доменные `Source`/`Manga` и SQLite для будущей модели | заменено манга-реализацией; постоянные записи отложены (F03–F04) | F02 задаёт идентичность, но не создаёт фиктивные книги и не импортирует CBZ |
| История и прогресс чтения | `data/HistoryRepository.kt`, `PositionRepository.kt`, `ui/history/` | JSON и текстовая позиция Sakura | `domain/manga/ReadingPosition`; репозиторий не создан | заменено манга-реализацией; хранилище отложено (F03, F09) | Позиция задаёт Manga/ветку/Chapter/page key, индекс-резерв, нормализованное смещение, ревизию и время; записи пока нет |
| Текстовый ридер и TTS | `ui/reader/`, `ChapterWebReader.kt`, `SakuraApp.kt` | WebView, TTS, новелльная пагинация | — | неприменимо: текстовая страница не является страницей манги | Для F05+ нужен отдельный просмотрщик изображений |
| Источники и каталог | `SourcePrefs`, `SourceRepos`, `ui/plugins/`, `ui/browse/` | LNReader/JS runtime, сеть, плагины | `domain/manga/Source`, `PageContentSource` — только доменный контракт | отложено (F11–F12) | Текущая вкладка Sources скрыта; парсеры и сетевые разрешения не добавлялись |
| Лента и фоновые обновления | `ui/feed/`, `RecommendationRepository`, `Update*`, `ChapterDownloads` | сеть, WorkManager, уведомления | — | отложено (F13–F14) | Вкладка Feed скрыта до реального сценария; пустой маршрут не создавался |
| Импорт, резервные копии и удаление | `LocalNovelImporter`, `BackupManager`, `DownloadStorage`, `LocalBookDeletion` | файловые API, архивы, фоновые задачи | — | отложено (F03–F04, F15) | В F02 не показаны неподключённые команды и не запрашиваются широкие разрешения |
| Перевод, плагины и сервисы новелл | соответствующие модули Sakura и полный `AppModule.kt` | QuickJS, TTS, сеть и сторонние интеграции | — | неприменимо для ридера манги | Не переносились и не регистрируются в `FuyuApplication` |

## Kotatsu-Redo: изученные границы, не перенос исходников

Закреплённый read-only снимок `Kotatsu-Redo/Kotatsu-Redo` —
`b9fbfc46ab34c1927804f79e22fd76f6eae81d63`. В первой колонке пути относительно
`app/src/main/kotlin/org/koitharu/kotatsu/`.

| Функция | Kotatsu-Redo: файл и SHA | Контекст зависимости | Fuyu | Статус | Проверка / граница |
|---|---|---|---|---|---|
| Состояние чтения | `reader/ui/ReaderState.kt` | модели Manga/Chapter/страниц Kotatsu | `domain/manga/MangaModels.kt: ReadingPosition` | адаптировано | Выделены Manga, ветка, Chapter, ключ страницы, резервный индекс и offset; запись отложена до F03/F09 |
| Идентичность страницы | `reader/ui/pager/ReaderPage.kt` | `MangaPage`, `MangaSource`, сериализация Parcelable | `domain/manga/MangaModels.kt: PageId, PageLocation, Page` | адаптировано | ID страницы отделён от URL/URI; внешний стабильный ключ необязателен |
| Загрузка и порядок страниц | `reader/domain/ChaptersLoader.kt` | список страниц парсера и coroutine flow | `PageSequence`, `NaturalPageOrder` | адаптировано | Тестовые фикстуры покрывают `1, 02, 2, 10`, индексы с нуля, стабильный tie-break и пустую главу; тесты ещё не запускались. Kotatsu при скрытии страниц сохраняет в главе одну страницу, Fuyu не превращает пустую главу в непустую |
| Разделение каталога и содержимого | `core/parser/MangaRepository.kt` | типы парсера, источника и repository Kotatsu | `PageContentSource.listPages/openPage` | отложено (F05–F06) | Оставлен только доменный контракт; адаптера парсера, HTTP-клиента, `kotatsu-parsers-redo` и исходников Kotatsu в Fuyu нет |

Это анализ потоков и границ данных, а не перенос исходников: код Kotatsu/GPL не
копировался. Первая реализация источника и ридер остаются последующими этапами.

## Выбор хранилища для F03

Настройки темы, акцента, системных цветов, стартовой вкладки, порядка вкладок и
режима библиотеки принадлежат одному `AppThemePrefs` на `SharedPreferences`.
Категории принадлежат `FuyuDatabase` (`SQLiteOpenHelper`, сейчас схема v1);
источники, тайтлы, главы, позиции, закладки и связи категорий должны перейти в
эту же SQLite-схему, а не в параллельный JSON-репозиторий. Перед записью
пользовательских тайтлов F03 добавит транзакционные таблицы и миграции с
сохранением данных. Удаление категории будет удалять только строки связи, не
строки Manga и не файлы.
