# Перенос интерфейса Sakura в Fuyu

Эталон Sakura `708ecdffb9128dcf175a404e3097f60f70d9fa89`. Исходная версия Fuyu `bc2d4fa0b96cd6a63d77ef1c01f2a505743feec8`, тег `v0.3.1`. При подготовке проверены обе ветки main. Исходники Sakura получены через авторизованный GitHub, содержимое 76 файлов UI сверено с Git blob SHA указанной ревизии. Sakura осталась без изменений.

Пути S отсчитываются от `app/src/main/kotlin/dev/sakura/app/ui/`, пути F от `app/src/main/kotlin/dev/fuyu/app/`. В таблицах указаны исходная функция, действующая функция Fuyu, маршрут и причины оставшихся различий. Сравнение исходников и сборка подтверждают структуру кода. Визуальная проверка на устройстве остаётся отдельной задачей.

## v0.3.3 · открытие карточки и проверка на Android

База сравнения — Fuyu v0.3.2 и Sakura 708ecdff. Исходный снимок Sakura в репозиторий не добавлен.

| Sakura | Fuyu | Отличие и изменение | Проверка |
|---|---|---|---|
| `novel/NovelScreen.kt / NovelScreen` | `MangaViewModel.loadManga`, `MangaDetailsLoader.load`, `FuyuMangaDetails` | До проверки сессии прежний экран остаётся видимым. Карточка открывается с полным снимком. При промахе показывается первичная загрузка, при ошибке доступны повтор и сайт. | `MangaDetailsLoaderTest`, `DetailsBaselineUiTest`, задержанный кэш в `DetailsNavigationUiTest` |
| `NovelScreen` | `FuyuMangaDetails`, `MangaScreen` | Обновление сохраняет Scaffold и список. Индикатор наложен сверху. Стабильные ключи и смещение удерживают видимую главу при изменении шапки. | Задержанный принудительный запрос, проверка заголовка и главы во время запроса |
| `NovelScreen` | `MangaViewModel.browserClosed`, `MangaDetailsLoader` | Сессия проверяется до публикации снимка и после запроса. При смене сессии прежние данные убираются. Back отменяет ожидающий переход. Срок свежести 30 минут. Снимки из скачанных глав используются только при совпадении сохранённой сессии. Старые файлы без отпечатка остаются на диске. | Тесты смены сессии, отмены и повторного чтения диска |
| `library/LibraryScreen.kt / LibraryScreen` | `FuyuLibrary` | Категории идут перед закладками после поиска, сортировки и вида. | `libraryAndHistoryActionOrder` |
| `history/HistoryScreen.kt / HistoryScreen` | `FuyuHistory`, `BulkCategoryDialog` | Скачивание, категории, редактирование, миграция, отметки прочтения. Отмена назначения не добавляет записи в библиотеку. | Проверка порядка и доступности действий |
| `library/BookmarksScreen.kt`, `CategoryDialogs.kt`, `LibraryActionDialogs.kt` | `FuyuBookmarks`, `CategoryScreens`, `FuyuLibrary`, `FuyuDownloads` | Сохранены назначение для группы, подтверждение удаления, отмена и восстановление. Категории используют существующие ключи манги. | Порядок меню, существующие тесты категорий и загрузок |
| `search/GlobalSearchScreen.kt / GlobalSearchScreen` | `FuyuGlobalSearch` | При возврате из карточки сохраняются готовые результаты и ошибки отдельных источников. Незавершённые запросы продолжаются. | Повторный вход из поиска в `DetailsNavigationUiTest` |
| `browse/BrowseScreen.kt / BrowseScreen` | `MangaScreen`, `FuyuCatalog` | Позиция сетки принадлежит маршруту и сохраняется при возврате из карточки. | Повторные входы из каталога |
| `feed/FeedScreen.kt / FeedScreen` | `FuyuFeed`, `FuyuRecommendations` | Проверены раскрытие источников, переходы и хранение результатов в `DiscoveryCache`. Обновление остаётся отдельным действием. | Сверка подключённых маршрутов |

### Проверка на эмуляторе

Отдельный workflow `android-ui.yml` запускается для рабочих веток `android-ui/**` и вручную. Он проверяет KVM, загружает чистый Android 16 API 36 x86_64 с обычными системными анимациями, собирает JVM и Android-тесты и выполняет `connectedDebugAndroidTest`. Нулевое число тестов считается ошибкой.

Сравнение кадра проверки выполняется на одном эмуляторе с оригинальным Fuyu v0.3.2 и кандидатом. Сценарий дополнительно удерживает ответ кэша, проверяет повторные входы из библиотеки, каталога, истории и поиска, а также обновление в AMOLED и светлой теме. Отдельный проход сохраняет запись и снимки. Проверка дискового снимка использует перезапуск процесса и отключение сети. Результаты, сведения о сети и кадры находятся в артефакте запуска workflow.

Эмулятор не воспроизводит графический драйвер физического POCO. Возврат из реального внешнего сайта и поведение сторонних парсеров требуют отдельной проверки на устройстве.

## Общие компоненты

`tools/audit_sakura_ui.py /путь/к/Sakura` сравнивает десять общих компонентов после замены имён пакетов и бренда. Для ревизии выше совпали `SortFilterDialog`, `ToolbarSearch`, `WindowSystemBars`, `SakuraCheckRow`, `SakuraTonalButton`, `SakuraSnackbar`, `SettingsScaffold`, `SettingsOptionDialog` и `MainTabOrderDialog`. Скрипт выводит только результат сравнения и пути.

## Статистика

| S | F и маршрут | Перенос и различия |
|---|---|---|
| `settings/ReadingStatsPage.kt / ReadingStatsPage` | `ui/FuyuSettings.kt / FuyuSettings → STATS` → `ui/settings/ReadingStatsPage.kt / ReadingStatsPage` | Удалены старые `StatisticsSettings` и `StatRow`. Одна панель и одна прокрутка через `SettingsScaffold`. Общее время, число глав и три периода показаны одновременно. Календарь с переходами по месяцам и подсветкой активности сохраняет месяц при пересоздании. Будущий месяц недоступен. |
| `StatisticsNovelRow` | `StatisticsTitleRow` | Строка с обложкой 48 × 72 dp, радиусом 6 dp, названием и временем. Используется общий `CoverImage`, в том числе при отсутствии обложки. Название и обложка берутся из текущих правок полки. Для удалённой с полки манги сохраняются время и последнее известное название. |
| `StatisticsActionDialog`, `StatisticsActionRow`, `StatisticsMergePicker` | Одноимённые функции в `ui/settings/ReadingStatsPage.kt` | Действия строки открывают выбор цели с поиском, подтверждение объединения и удаление. Самослияние исключено. Объединение переносит дневные суммы. Удаление меняет только статистику. В меню панели сохранена очистка всей статистики с подтверждением. |
| `data/ReadingStats.kt` | `manga/MangaReadingStats.kt`, `MangaViewModel.kt` | Сохраняется формат дневных записей v0.3.1. Миллисекунды суммируются до округления. Периоды включают локальную текущую дату, будущие даты исключены. Главы учитываются при достижении конца, повторное достижение не увеличивает счётчик. Ручные отметки полки не создают события. Для старых счётчиков без идентификаторов известные отмеченные главы используются при первом обращении как консервативная защита от повторного счёта. Различить старые ручные отметки и прочтения невозможно. При объединении идентификатор включает ключ исходника. Резервные копии поддерживают старый формат и новые идентификаторы. |
| Подпись миграции Sakura | `ReadingStatsPage` | В v0.3.1 дневные записи уже существуют. Подпись о переносе старого общего времени не показывается. Точное число просмотренных страниц в статистике не хранится и не выводится. |

## Читалка

| S | F и маршрут | Перенос и различия |
|---|---|---|
| `reader/ReaderScreen.kt / ReaderScreen` | `manga/MangaReaderScreen.kt / MangaReaderScreen` → `ReaderBottomBar.kt / ReaderBottomBar` | Нижняя панель использует `LocalContentColor` из темы, фон `surfaceContainer`, системные отступы и порядок действий Sakura. Предыдущая и следующая главы отключаются независимо. Ползунок, список глав и сайт связаны с действиями Fuyu. Ссылка на сайт видна при наличии HTTP(S) URL. |
| Верхняя панель и шторки `ReaderScreen`, `SheetHandle`, `MenuRow` | `MangaReaderScreen`, `ReaderSheetHandle`, `ReaderMenuRow` | Панель и обе шторки используют данные главы, ветки и переводчика Fuyu. Список прокручивается к текущей главе. Текстовая озвучка и перевод не переносятся. Режимы LTR, RTL, VERTICAL и WEBTOON сохранены. |
| `reader/ReaderInfoBar.kt / ReaderInfoBar` | `ui/reader/ReaderInfoBar.kt` | Сохранена разметка и обход выреза. Белый текст с чёрным контуром и обводка батареи добавлены для читаемости поверх страниц. |
| Просмотр страниц манги | `manga/MangaImageTiles.kt`, `MangaTrimTransformation.kt`, `MangaReaderScreen.kt` | Ограничение запроса 2048 × 4096 могло уменьшать ширину длинных страниц при масштабировании FIT. Для длинных страниц добавлено декодирование участками с ограничением размера текстуры и числа одновременных декодирований. В WEBTOON декодируются видимые участки. Обрезка определяется по ограниченному превью. При неподдерживаемом формате или ориентации используется Coil. Качество исходного ответа конкретного источника без файла страницы проверить не удалось. |

### v0.3.4 · жесты и контраст читалки

Панели переключаются вместе без переходов. Их отступы учитывают размеры системных панелей независимо от текущей видимости, поэтому анимация системных значков не сдвигает элементы управления. Окно распознавания двойного тапа ограничено 200 мс в читалке. Обычная строка состояния рисуется Android. При открытых панелях Fuyu задаёт ей чёрный фон и светлые системные значки. При закрытых панелях текст и батарея ReaderInfoBar рисуются белыми с чёрным контуром.

Скрипт сравнения закрепляет контрольные суммы исходного и изменённого ReaderInfoBar и сообщает intentional для этого различия. Остальные девять компонентов проверяются на совпадение.

## Навигация и тайтл

| S | F и маршрут | Перенос и различия |
|---|---|---|
| `Nav.kt / SakuraNav, MainTabs` | `ui/FuyuHome.kt / FuyuHome, MainTabs` → `manga/MangaScreen.kt` | Пять вкладок, порядок из настроек, возврат из вложенных экранов и однократное потребление отступов. Fuyu использует состояние маршрута MangaViewModel. |
| `settings/WelcomeGate.kt / WelcomeGate` | `ui/FuyuOnboarding.kt / FuyuOnboarding` → `FuyuHome` | Мастер первого запуска использует источники и режимы манги. Повторный запуск в настройках отсутствует. |
| `novel/NovelScreen.kt / NovelScreen, Header` | `ui/FuyuMangaDetails.kt / FuyuMangaDetails, MangaHeader` → `MangaScreen / DETAILS` | Шапка, меню, обложка, однострочное имя источника, раскрытие описания. Действие продолжения появляется только при подходящей сохранённой позиции в ветке и переводе. Метаданные получает парсер манги. |
| `ChapterRow, SelectionTopBar, SelectionBottomBar` в `novel/NovelScreen.kt` | `FuyuMangaDetails / ChapterRow`, выделение в `FuyuMangaDetails` | Состояния загрузки, закладки и прочтения, действия выделения и подтверждение удаления. Счётчики и ключи относятся к главам манги. Перевод текста отсутствует. |
| `novel/Translators.kt`, диалог сортировки | `manga/MangaTitlePreferences.kt`, `FuyuMangaDetails`, `ui/SortFilterDialog.kt` | Выбор ветки и переводчика, фильтры и порядок сохраняются для тайтла. Ключи и группы берутся из глав парсера. |
| `ImageViewer.kt / ImageViewer` | `ui/MangaImageViewer.kt / MangaImageViewer` → нажатие обложки | Полноэкранный просмотр и жесты. Запрос обложки использует заголовки источника Fuyu. |
| `edit/EditNovelScreen.kt / EditNovelScreen, ActionRow` | `ui/FuyuEditManga.kt / FuyuEditManga, EditAction, EditField` → `EDIT` | Поля, сбросы и выбор обложки. Данные пользовательских правок хранятся отдельно от результата парсера. |
| `novel/SourceMigrationScreen.kt / SourceMigrationScreen` | `ui/FuyuMigrationScreen.kt / FuyuMigrationScreen, MigrationBranches, MigrationTranslators` → `MIGRATE` | Поиск и выбор обеих сторон. Ветки и переводчики нужны для сопоставления глав манги. |

## Библиотека и история

| S | F и маршрут | Перенос и различия |
|---|---|---|
| `library/LibraryScreen.kt / LibraryScreen, LibraryCard` | `ui/FuyuLibrary.kt / FuyuLibrary, LibraryCard` → вкладка библиотеки | Категории, сетка и список, бейджи, выделение и меню. Прогресс рассчитывается по главам. |
| `history/HistoryScreen.kt / HistoryScreen, HistoryCard` | `ui/FuyuHistory.kt / FuyuHistory, HistoryCard` → вкладка истории | Группы по локальным дням, фильтры и действия выделения. Даты и прогресс из полки Fuyu. |
| `library/BookmarksScreen.kt / BookmarksScreen` | `ui/FuyuBookmarks.kt / FuyuBookmarks` → меню библиотеки | Закладки глав используют ключи манги. |
| `library/CategoryDialogs.kt / CategoryManageScreen, CategoryPage, CategoryCoverStack` | `ui/CategoryScreens.kt / CategoryManageScreen, CategoryPage, CategoryCoverStack` → настройки библиотеки | Управление категориями, видимость и стопка обложек. Системная категория сохраняет ID. |
| `library/CategoryOrderList.kt / CategoryOrderList` | `ui/CategoryOrderList.kt / CategoryOrderList` → управление категориями | Перестановка категорий использует порядок Fuyu. |
| `CategoryEditDialog, CategoryAssignDialog, BulkCategoryDialog` | `CategoryScreens.kt / CategoryEditDialog, CategoryAssignDialog`, `FuyuLibrary.kt / BulkCategoryDialog` | Создание, редактирование и назначение, в том числе смешанное состояние выделения. |
| `library/LibraryAppearanceDialog.kt, LibraryActionDialogs.kt` | `ui/library/LibraryAppearanceDialog.kt`, `FuyuLibrary.kt`, `FuyuDownloads.kt / BatchDownloadDialog` | Выбор вида и подтверждения удаления или загрузки работают с файлами глав Fuyu. |

## Источники, поиск и лента

| S | F и маршрут | Перенос и различия |
|---|---|---|
| `plugins/PluginsScreen.kt / PluginsScreen, SourceIcon` | `ui/FuyuSources.kt / FuyuSources, SourceRow, SourceIcon` → вкладка источников | Группы языков, закрепление, значки. Настройки открывают `FuyuSourceSettings.kt / SourceSettingsDialog` и используют реальные ConfigKey встроенных парсеров. Установка JS-плагинов отсутствует. |
| `browse/BrowseScreen.kt / BrowseScreen, NovelCard` | `ui/FuyuCatalog.kt / FuyuCatalog, CatalogCard` → `CATALOG` | Панель, поле поиска, адаптивная сетка 110 dp, карточки и догрузка. Ошибки и повтор используют состояние парсера. |
| `browse/FiltersDialog.kt / FiltersDialog` | `ui/FuyuCatalogFilters.kt / CatalogFiltersDialog` → фильтр каталога | Порядок и теги ограничены поддержкой конкретного источника. |
| `search/GlobalSearchScreen.kt / GlobalSearchScreen, SearchSection` | `ui/FuyuDiscovery.kt / FuyuGlobalSearch` → поиск из истории или источников | Поле в панели, результаты по источникам, история и повтор. Используются парсеры Fuyu. |
| `feed/FeedScreen.kt / FeedScreen, FeedHeader, UpdateCard, CatalogCard` | `ui/FuyuDiscovery.kt / FuyuFeed, FeedHeader, FeedShelfCard, DiscoveryCard` → вкладка ленты | Вкладки, раскрытие подборок и обновления глав. Данные и управление обновлениями принадлежат Fuyu. |
| `feed/FeedSettings.kt / UpdateSettingsPage, RecommendationSettingsPage` | `ui/FuyuUpdateSettings.kt / UpdateSettingsPage`, `ui/FuyuRecommendations.kt / RecommendationSettings, RecommendationContent` | Настройки расписания и рекомендаций. Используются ограничения источников и параметры Fuyu. |
| `WebViewScreen.kt / WebViewScreen`, `ChallengeScreen.kt` | `ui/SourceBrowser.kt / SourceBrowser` → действие открытия сайта или проверки источника | Панель с адресом, обновлением и открытием браузера, прогресс и возврат по истории. Сеанс передаётся через общий WebView CookieManager. Отдельное сохранение JS-хранилища LNReader не требуется встроенным парсерам. |

## Настройки и служебные страницы

| S | F и маршрут | Перенос и различия |
|---|---|---|
| `settings/SettingsScreen.kt / SettingsScreen, HubItem, SectionTitle` | `ui/FuyuSettings.kt / SettingsHub, HubItem, SectionTitle` → вкладка настроек | Группы, значки, подписи и отдельные страницы. Настройки перевода текста отсутствуют. |
| `AppearanceSection.kt / AppearanceSection, AccentDot, AppearanceChoice` | `ui/settings/AppearanceSection.kt`, `ColorPickerDialog.kt` → APPEARANCE | Выбор темы, цвета и диалоги. Хранилище темы Fuyu. |
| `ReaderAppearanceScreen.kt`, `TapLayoutSection.kt / TapLayoutSection` | `ui/FuyuSettings.kt / ReaderSettings`, `ui/FuyuReaderOptions.kt / ReaderOptionsSection` → READER | Режимы изображений, яркость, обрезка и зоны касания. Настройки шрифта и текстового движка не применимы. Сохраняется хотя бы одна зона меню. |
| `NetworkPage.kt / NetworkPage, NetworkChoice, CertificateSetting` | `ui/FuyuNetworkSettings.kt / FuyuNetworkSettings` → NETWORK | Прокси, DNS, сертификат и очистка cookies. Очистка инвалидирует снимки тайтлов. |
| `DownloadsPage.kt / DownloadsPage, DownloadQueuePage, OperationGroups` | `ui/FuyuSettings.kt / StorageSettings`, `ui/FuyuDownloads.kt / FuyuDownloads, DownloadInventory` → STORAGE или DOWNLOADS | Папка, очередь, история операций, просмотр и удаление скачанного. Содержимое хранится по страницам манги. |
| `StorageUsage.kt / StorageUsageSummary` | `ui/settings/StorageUsage.kt / StorageUsageSummary` → STORAGE | Полоса и легенда по загрузкам, кэшу и свободному месту. При смешанных папках полоса скрыта, поскольку суммарные данные относятся к разным носителям. Для неизвестного внешнего носителя свободное место не выдумывается. |
| `BackupSection.kt / BackupSection` | `ui/FuyuSettings.kt / BackupSettings` → BACKUP | Выбор групп, импорт, экспорт и подтверждение. Формат копии и группы относятся к Fuyu. |
| `AppLogScreen.kt / AppLogScreen`, `NetworkLogScreen.kt / NetworkLogScreen` | `FuyuSettings.kt / LogSettings, LogPage` → LOGS → APP_LOG или NETWORK_LOG | Действия копирования, отправки и очистки находятся в верхней панели. Записи моноширинные. Структурированные уровни и HTTP-поля Sakura не отображаются, поскольку текущий журнал Fuyu их не хранит. |
| `CrashLogScreen.kt / CrashLogScreen` | `FuyuSettings.kt / CrashPage` → CRASH | Копирование и очистка в верхней панели, подтверждение и моноширинный текст. Fuyu хранит последний сбой. |
| `AboutScreen.kt / AboutPage` | `FuyuSettings.kt / AboutSettings` → ABOUT | Значок, версия, описание, благодарности и уведомление о правах используют бренд и зависимости Fuyu. При Material You применяется монохромный значок. |

## Проверки и ограничения

- Компиляция Android-тестов проверяется отдельно от их запуска. Итоговое число JVM- и Android-тестов, результаты и SHA указаны в журнале workflow `Android UI` для выпускаемого кандидата.
- `DetailsNavigationUiTest` проверяет отложенный кэш, обновление и повторное открытие из библиотеки, каталога, истории и поиска. `ReaderBrowserNavigationUiTest` открывает скачанную локальную главу, сайт в WebView и проверяет возврат в читалку и карточку.
- Запись навигации и снимки проверяются на эмуляторе. Отдельный проход читает сохранённый снимок после остановки процесса с отключёнными Wi-Fi и мобильными данными. Фактическое состояние сети фиксируется в журнале теста.
- Физический POCO, его графический драйвер, жесты и сторонние сайты на устройстве остаются непроверенными. Сэмплирование записи может пропустить отдельный короткий кадр, поэтому дополнительно проверяется задержанное промежуточное состояние Compose.
- Срок свежести кэша 30 минут сохранён. Текстовый движок Sakura, EPUB, озвучка, перевод текста и установка JS-плагинов остаются вне интерфейса Fuyu.
