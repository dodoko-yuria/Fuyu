# Перенос интерфейса Sakura в Fuyu

Эталон Sakura `708ecdffb9128dcf175a404e3097f60f70d9fa89`. Повторно проверен Fuyu `3a2396ed20d0a6136503cd946edf2cffa7a317ec`. Отчёт описывает изменения версии 0.3.1 и оставшиеся различия.

Пути Sakura указаны относительно `app/src/main/kotlin/dev/sakura/app/ui/`, пути Fuyu относительно `app/src/main/kotlin/dev/fuyu/app/`. В таблицах проверка «К» означает сравнение исходного кода, «С» означает сборку. Эти проверки не подтверждают визуальное совпадение на устройстве.

## A. Оболочка и первый запуск

| Sakura | Fuyu | Расхождение и исправление | Отличие Fuyu | Проверка |
|---|---|---|---|---|
| `Nav.kt / SakuraNav, MainTabs` | `ui/FuyuHome.kt / FuyuHome, MainTabs` | Сверены порядок вкладок, вложенные экраны, сохранение состояния и потребление отступов | Маршруты и входящие ссылки используют навигацию Fuyu | К, С |
| `settings/WelcomeGate.kt / WelcomeGate` | `ui/FuyuOnboarding.kt / FuyuOnboarding, shouldShowOnboarding` | Мастер сохранён для первого запуска. Удалён повторный вход из настроек и его обработчики | Выбор источников, режима читалки и места загрузки использует параметры Fuyu. Флаг завершения не сбрасывается | К, С |
| `settings/SettingsScreen.kt / SettingsScreen` | `ui/FuyuSettings.kt / SettingsHub` | Убраны пункт быстрой настройки и связанный зазор | Остальные группы сохранены | К, С |

## B. Страница тайтла

| Sakura | Fuyu | Расхождение и исправление | Отличие Fuyu | Проверка |
|---|---|---|---|---|
| `novel/NovelScreen.kt / NovelScreen, Header` | `ui/FuyuMangaDetails.kt / FuyuMangaDetails, MangaHeader` | Сверены шапка, меню, обложка, значок источника и однострочная подпись. Назначение категорий в меню недоступно вне библиотеки | Обложка и метаданные приходят из парсера. Ветки и переводы остаются доступны | К, С |
| `novel/NovelScreen.kt / ChapterRow, SelectionTopBar, SelectionBottomBar` | `ui/FuyuMangaDetails.kt / ChapterRow, FuyuMangaDetails` | Сверены состояния загрузки, отметки, выделение и сброс выбора при смене фильтров | Загрузки содержат страницы манги. Удаление подтверждается отдельно | К, С |
| `novel/Translators.kt` | `manga/MangaTitlePreferences.kt`, `ui/FuyuMangaDetails.kt` | Сохраняются сортировка, фильтры, ветка и перевод для каждого тайтла. Состояние прокрутки сохраняется при возврате из читалки | Фильтруются ID глав и группы переводчиков парсера | К, С, Т |
| `ImageViewer.kt / ImageViewer` | `ui/MangaImageViewer.kt / MangaImageViewer` | Сверены полноэкранный просмотр, жесты и сохранение обложки | Используются запрос и заголовки источника Fuyu | К, С |
| `edit/EditNovelScreen.kt / EditNovelScreen` | `ui/FuyuEditManga.kt / FuyuEditManga` | Сверены редактирование полей, сброс и выбор обложки | Изменения хранятся отдельно от снимка парсера | К, С |
| `novel/SourceMigrationScreen.kt / SourceMigrationScreen, matchChapters` | `ui/FuyuMigrationScreen.kt / FuyuMigrationScreen, MigrationTranslators` | Добавлен отдельный выбор переводчика для обеих сторон перед сопоставлением | Сопоставление учитывает ветку и группу перевода манги | К, С, Т |

## C. Библиотека и категории

| Sakura | Fuyu | Расхождение и исправление | Отличие Fuyu | Проверка |
|---|---|---|---|---|
| `library/LibraryScreen.kt / LibraryScreen, LibraryCard` | `ui/FuyuLibrary.kt / FuyuLibrary, LibraryCard` | Сверены сетка, список, вкладки и действия выделения. Изменения вида отслеживаются между библиотекой и историей | Счётчики относятся к главам манги | К, С |
| `history/HistoryScreen.kt / HistoryScreen, HistoryCard` | `ui/FuyuHistory.kt / FuyuHistory, HistoryCard` | Добавлено наблюдение за настройками сетки и списка, сохранены группы по дням | Фильтр загрузок использует фактические скачанные главы | К, С |
| `library/CategoryDialogs.kt / CategoryManageScreen, CategoryPage, CategoryVisibility, CategoryCoverStack` | `ui/CategoryScreens.kt / CategoryManageScreen, CategoryPage, CategoryCoverStack` | Отдельный заголовок управления, «Нет категории», «Пусто» или «Манга: N». Убрана вторая иконка скрытия системной категории, карандаш контурный. Фон обложки расположен под прозрачной заливкой | Системная категория сохраняет ID. Последнюю видимую категорию скрыть нельзя. Стопка использует реальные обложки и закрепления | К, С |
| `library/CategoryOrderList.kt / CategoryOrderList`, `CategoryDialogs.kt / CategoryEditDialog, CategoryAssignDialog, BulkCategoryDialog` | `ui/CategoryOrderList.kt`, `ui/CategoryScreens.kt`, `ui/FuyuLibrary.kt / BulkCategoryDialog` | Сверены перестановка, создание, удаление и назначение. Диалоги используют общую оболочку Fuyu. Массовое назначение сохраняет смешанное состояние и применяет только выбранные изменения | Назначаются ключи манги. Обложки учитывают пользовательские правки | К, С |
| `library/LibraryAppearanceDialog.kt, LibraryActionDialogs.kt, BookmarksScreen.kt` | `ui/library/LibraryAppearanceDialog.kt`, `ui/FuyuLibrary.kt`, `ui/FuyuBookmarks.kt`, `ui/FuyuDownloads.kt` | Сверены выбор вида, подтверждение удаления, пакетные загрузки и закладки | Операции выполняются над главами и файлами Fuyu | К, С |

Для стопки сохранены размеры 68 × 88 dp, карточки 48 × 70 dp, радиус 5 dp и смещения 9 и 7 dp. Проверка 0, 1, 2 и 3+ тайтлов на двух устройствах остаётся открытой. Русские и английские подписи вынесены в отдельные ресурсы.

## D. Источники и поиск

| Sakura | Fuyu | Расхождение и исправление | Отличие Fuyu | Проверка |
|---|---|---|---|---|
| `plugins/PluginsScreen.kt / PluginsScreen, SourceIcon` | `ui/FuyuSources.kt / FuyuSources, SourceRow, SourceIcon`, `ui/FuyuSourceSettings.kt` | Сверены группы языков, закрепление и настройки источника | Встроенные парсеры используют свои ConfigKey. Установка расширений LNReader отсутствует | К, С |
| `browse/BrowseScreen.kt / BrowseScreen`, `browse/FiltersDialog.kt / FiltersDialog` | `ui/FuyuCatalog.kt / FuyuCatalog`, `ui/FuyuCatalogFilters.kt / CatalogFiltersDialog` | Сверены сетка, сортировка, включение и исключение тегов, загрузка вариантов и повтор при ошибке | Фильтры и порядок ограничены возможностями конкретного парсера и сохраняются по источнику | К, С, Т |
| `search/GlobalSearchScreen.kt / GlobalSearchScreen, SearchSection` | `ui/FuyuDiscovery.kt / FuyuGlobalSearch` | Сверены поиск, секции результатов, история и обработка ошибок | Локальные совпадения и запросы используют ключи Fuyu | К, С |
| `feed/FeedScreen.kt / FeedScreen, FeedHeader` | `ui/FuyuDiscovery.kt / FuyuFeed, FeedHeader`, `ui/FuyuRecommendations.kt` | Сверены вкладки, карточки и раскрытие подборок | Обновления глав и рекомендации используют данные Fuyu | К, С |
| `WebViewScreen.kt / WebViewScreen`, `ChallengeScreen.kt` | `ui/SourceBrowser.kt / SourceBrowser`, `manga/MangaScreen.kt / MangaError` | Сверены панели браузера, повтор и переход на сайт | При закрытии браузера перепроверяется сеанс источника | К, С |

## E. Читалка

| Sakura | Fuyu | Расхождение и исправление | Отличие Fuyu | Проверка |
|---|---|---|---|---|
| `reader/ReaderScreen.kt / ReaderScreen` | `manga/MangaReaderScreen.kt / MangaReaderScreen, PagedReader, WebtoonReader` | Сверены панели, ползунок и переходы. В Webtoon масштаб изменяет выбранную страницу, соседние сохраняют размер | LTR, RTL и вертикальное перелистывание используют постраничный просмотр. Webtoon использует непрерывный список | К, С |
| `reader/ReaderScreen.kt / SheetHandle, MenuRow` | `manga/MangaReaderScreen.kt / ReaderSheetHandle, ReaderMenuRow` | Сверены обе шторки, выделение текущей главы, прокрутка к ней и возврат | Список учитывает ветку и переводчика. Действия управляют закладками и страницами | К, С, Т |
| `settings/TapLayoutSection.kt / TapLayoutSection` | `ui/FuyuReaderOptions.kt / ReaderOptionsSection` | Сетка зон приведена к форме Sakura. Нельзя отключить последнюю зону открытия меню | Действия перелистывают страницы и главы | К, С |

## F. Вложенные настройки

| Sakura | Fuyu | Расхождение и исправление | Отличие Fuyu | Проверка |
|---|---|---|---|---|
| `settings/SettingsScreen.kt / SettingsScreen, HubItem`, `SettingsScaffold.kt` | `ui/FuyuSettings.kt / SettingsHub`, `ui/settings/SettingsScaffold.kt` | Удалён повторный запуск мастера, сохранены группы и вложенная навигация | Настройки относятся к манге | К, С |
| `settings/AppearanceSection.kt / AppearanceSection`, `SettingsPages.kt` | `ui/settings/AppearanceSection.kt`, `ui/settings/ColorPickerDialog.kt` | Сверены выбор темы, цветов и диалоги | Используются темы Fuyu | К, С |
| `settings/ReaderAppearanceScreen.kt`, `TapLayoutSection.kt` | `ui/FuyuSettings.kt / ReaderSettings`, `ui/FuyuReaderOptions.kt` | Добавлены значки строк и защита зоны меню | Вместо шрифтов и оформления текста доступны режимы изображений, обрезка и яркость | К, С |
| `settings/NetworkPage.kt / NetworkPage, NetworkChoice, CertificateSetting` | `ui/FuyuNetworkSettings.kt / FuyuNetworkSettings`, `ui/settings/SettingsOptionDialog.kt / SettingsRadioDialog` | Диалоги прокси и cookies используют FuyuAlertDialog, выбор DNS использует общий диалог радиокнопок | Очистка cookies инвалидирует снимки тайтлов | К, С |
| `settings/DownloadsPage.kt / DownloadsPage, DownloadQueuePage`, `StorageUsage.kt / StorageUsageSummary` | `ui/FuyuDownloads.kt`, `ui/FuyuSettings.kt / StorageSettings` | Сверены очередь, история операций, очистка и выбор хранилища. Новый кэш входит в размер и очистку | Очистка кэша сохраняет загрузки, библиотеку, прогресс и обложки | К, С, Т |
| `settings/ReadingStatsPage.kt / ReadingStatsPage` | `ui/FuyuSettings.kt / StatisticsSettings` | Сверены периоды, сводка и разбивка по дням | Статистика использует главы и время чтения манги | К, С |
| `settings/BackupSection.kt / BackupSection` | `ui/FuyuSettings.kt / BackupSettings` | Сверены выбор групп, импорт, экспорт и подтверждение | Формат и группы принадлежат Fuyu | К, С |
| `settings/AppLogScreen.kt`, `CrashLogScreen.kt`, `AboutScreen.kt / AboutPage` | `ui/FuyuSettings.kt / LogSettings, LogPage, CrashPage, AboutSettings` | Сверены переходы и отображение журналов и сведений | Источники записей и сведения о приложении относятся к Fuyu | К, С |

## Снимки тайтлов

`manga/MangaDetailsCache.kt` хранит полные результаты парсера в памяти и на диске по источнику и ID. Свежесть составляет 30 минут. Устаревший снимок показывается сразу, обновление выполняется в фоне. Явное обновление и плановая проверка обходят срок свежести. Одновременные запросы объединяются, отмена последнего ожидающего останавливает запрос. Ошибка и неполный ответ не продлевают срок и не заменяют полный снимок.

Снимок содержит версию формата, время получения, метаданные и главы с URL, ID, веткой, переводчиком и датой. Отпечаток сеанса учитывает домен, настройки и cookies. Значения cookies и настроек в снимок не записываются. Очевидные секреты в URL исключают запись на диск. Источник восстанавливается из действующего списка парсеров. Запись атомарная, общий бюджет 32 МиБ, отдельный снимок ограничен 8 МиБ. Повреждённые записи удаляются.

Локальные правки, прогресс, закладки и загрузки накладываются отдельно. При отсутствии сети используется снимок, затем резервные сведения загрузок. Наличие списка глав не гарантирует доступность изображений офлайн.

## Значок и проверки

Передний план значка уменьшен с 78 до 74 процентов. Пересозданы адаптивные, монохромные и обычные ресурсы. Фон и размеры значков интерфейса источников не менялись. Круглая, скруглённая и тематическая маски просмотрены локально.

Проверки включают `:app:testDebugUnitTest` и `:app:assembleDebug`. Тесты кэша используют управляемое время и поддельную загрузку, проверяют перезапуск, срок, объединение, отмену, смену сеанса, повреждение, очистку и ограничения размера.

## Остаётся проверить на устройстве

Эмулятор и подключённое устройство при проверке отсутствовали. Парные скриншоты при одинаковой плотности, языке и теме AMOLED не получены. Не проверены визуально системные отступы, шторки, клавиатура и Back, категории с 0–3+ тайтлами, все режимы жестов, первый запуск и обновление поверх 0.3.0, работа сайтов с авторизацией и загрузка изображений. Полная визуальная идентичность Sakura не подтверждена. Текстовый движок, озвучка и перевод текста не переносятся.
