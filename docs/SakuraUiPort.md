# Перенос интерфейса Sakura в Fuyu

Эталон Sakura — `871b0e463bd732b09bd932af365cfe49a1e0237a`, версия 0.32.4.
Повторная сверка выполнена на Fuyu `v0.3.6`, `e371ea09262ea63ebf8b1c24357ec11f5adb3a4b`. Рабочее дерево Fuyu было чистым до этого прохода. Sakura проверена на указанном SHA; её рабочее дерево оставлено без изменений.
Предыдущие записи и артефакты ниже считаются историческими и сами по себе не подтверждают эту сверку. Авторство и лицензии указаны в [NOTICE](../NOTICE).

S обозначает `app/src/main/kotlin/dev/sakura/app/ui/` в [эталонной ревизии][sakura].
F обозначает `app/src/main/kotlin/dev/fuyu/app/`. Функции ниже перечислены по реальным входам. Метка «совпадало» означает совпадение структуры и назначения по исходникам, без утверждения о пиксельном совпадении. Метки «перенесено сейчас» и «совпадало» в старых строках — исторические; они не описывают результаты текущего прохода.
Таблицы ниже — ранее созданная карта соответствий. Статусы остальных экранов в этом проходе не перепроверены и не считаются подтверждением приёмки.

## Этап 0.6.0

- `reader/ReaderInfoBar.kt` перенесён из Sakura на указанной выше ревизии. В Fuyu передаётся строка прогресса активной последовательности глав, цвет содержимого задаётся родительским контейнером.
- В `manga/MangaScreen.kt` перенесена компоновка ожидания главы из `ReaderScreen.kt`. Системные панели видимы до готовности сессии, ошибки показывает `MangaError`.
- Системный возврат на экране выбора языков отменяет черновик. Проверка системного жеста на устройстве не проводилась.

## Доказательства

- Исторические [кадры][baseline] и [Android UI артефакты][ui] относятся к прежнему проходу. Они не использованы как доказательство состояния `e371ea0`.
- Нормализованная побайтовая сверка текущих исходников подтвердила 11 точных пар компонентов; `ReaderInfoBar` сверяется по двум зафиксированным хешам как намеренная адаптация.
- В Sakura между базовым `708ecdff` из старой записи и эталонным `871b0e4` изменены `reader/ReaderViewModel.kt`, `settings/DownloadsPage.kt` и английский/русский `res/values*/strings.xml`. Поведение восстановления SAF и три строки интерфейса перенесены в Fuyu `StorageSettings`/`fuyu_features.xml`; reader-ветка Sakura не применима к постраничному движку манги.
- По требованию проекта сборка и тесты запускаются только в GitHub Actions. Запуски [Android UI](https://github.com/dodoko-yuria/Fuyu/actions/runs/52521679038) и [CI](https://github.com/dodoko-yuria/Fuyu/actions/runs/52521704143) на ветке `android-ui/sakura-port-20261229` GitHub завершил до старта runner: аккаунт сообщил о проблеме оплаты или лимите расходов. Поэтому компиляция, тесты и сравнительные кадры пока не получены. После восстановления Actions billing оба workflow нужно перезапустить.

Файл `tools/audit_sakura_ui.py` теперь проверяет SHA донора и набор точных пар. Сам скрипт в этом shell не запускался из-за отсутствия Python; эквивалентные хеш-сверки выполнены отдельно.

## Входы и общие элементы

| S | F и путь вызова | Состояние, исправление и оставшееся отличие | Проверка |
|---|---|---|---|
| `MainActivity`, `Nav/SakuraNav, MainTabs` | `MainActivity`, `ui/FuyuHome/FuyuHomeContent, MainTabs` | Совпадало пять вкладок и вложенный возврат. Сохранены входящие ссылки и уведомления, выбранная вкладка и отмена незавершённого открытия. | [UI][ui], [переходы][navigation-test] |
| `settings/WelcomeGate/WelcomeGate` | `ui/FuyuOnboarding/FuyuOnboarding` из `FuyuHomeContent` | Перенесено сейчас одно приветствие с языком, темой и выбором папки. SAF остаётся собственным для Fuyu. | [UI][ui], [съёмка][audit-test] |
| `Theme/SakuraTheme`, `WindowSystemBars/ApplyWindowSystemBars, SakuraDialog, SakuraAlertDialog` | `ui/Theme/FuyuTheme`, `WindowSystemBars`, `FuyuAlertDialog` | Совпадало управление темой и системными панелями. Сохранены контраст значков и отдельное оформление читалки. | [UI][ui], [читалка][reader-test] |
| `Common/CoverImage, HeartBadge, FinishedBadge, ErrorBox`, `NovelTitle` | `manga/MangaScreen/CoverImage, MangaCover, MangaError`, `ui/ItemTitle`, `CoverBadges` | Совпадало назначение обложек и значков. Загружаются изображения и локальные правки Fuyu. Название и бейджи используют данные манги. | [UI][ui], [переходы][navigation-test] |
| `ToolbarSearch/ToolbarSearch`, `SortFilterDialog/SortFilterRows, TriStateFilter`, `SakuraCheckRow`, `SakuraTonalButton`, `SakuraSnackbar` | `ui/ToolbarSearch`, `SortFilterDialog`, `FuyuCheckRow`, `FuyuTonalButton`, `FuyuSnackbarHost` | Совпадало применение в поиске, фильтрах и уведомлениях. Состояние выбора хранится у вызывающего экрана. | [UI][ui], [переходы][navigation-test] |

## Настройки и загрузки

| S | F и путь вызова | Состояние, исправление и оставшееся отличие | Проверка |
|---|---|---|---|
| `settings/SettingsScreen/SettingsScreen, HubItem, SectionTitle` | `ui/FuyuSettings/SettingsHub, HubItem, SectionTitle` → дочерние страницы | Перенесено сейчас разделение подписей, иконки, число пользовательских категорий, число доступных глав и состояние логов. Нет пустого перевода текста и быстрой настройки. | [UI][ui], `01` |
| `settings/SettingsScaffold/SettingsScaffold`, `SettingsIcon`, `SettingsOptionDialog/SettingsRadioRow, SettingsRadioDialog`, `SettingsPages/SwitchRow` | `ui/settings/SettingsScaffold, SettingsIcon, SettingsOptionDialog`, `ui/SettingsRows` | Перенесено сейчас общее управление строками и выбором. Нажатие по строке меняет значение один раз. | [настройки][settings-test], [UI][ui] |
| `feed/FeedSettings/UpdateSettingsPage, FeedSwitch, ChoiceSetDialog` | `ui/FuyuUpdateSettings/UpdateSettingsPage, CheckSetting`, `SettingsRows/ChoiceSetDialog` → настройки или лента | Перенесено сейчас периодичность, независимые Wi-Fi, нетарифицируемая сеть и зарядка в одном диалоге, метаданные, уведомления и исключения. Отдельно сохранены пропуск прочитанного и завершённого выпуска. | [настройки][settings-test], [данные][data-test], `02` |
| `settings/DownloadsPage/DownloadQueuePage, OperationGroups` | `ui/FuyuDownloads/FuyuDownloads` → загрузки | Перенесено сейчас раскрытие по ключу тайтла и состоянию, обложка, дата, прогресс, ожидание нетарифицируемой сети, отмена и повтор. Очистка удаляет только завершённые записи истории. Страницы остаются на диске. | [настройки][settings-test], `03` |
| `feed/FeedSettings/RecommendationSettingsPage, ChoiceSetDialog` | `ui/FuyuRecommendations/RecommendationSettings` → настройки или лента | Перенесено сейчас строки с переключателями и выбором в диалогах. Сохранены исключённые жанры, языки и источники. Подключены поддерживаемые каталоги. Передача названий требует отдельного согласия, cookies не передаются. | [UI][ui], `04` |
| `settings/NetworkPage/MobileDownloadPrompt, NetworkPage, NetworkChoice, CertificateSetting` | `ui/FuyuNetworkSettings/FuyuNetworkSettings` → `FuyuReaderOptions/NetworkPolicySettings` | Перенесено сейчас использование тех же сохранённых политик загрузок и предзагрузки страниц. Сохранены прокси, DNS, сертификат и очистка cookies с инвалидированием сеанса. Внешний прокси изображений не включён, поскольку потребовал бы передачи адресов третьей стороне. Проверка TLS остаётся включённой. | [настройки][settings-test], `05` |
| `settings/DownloadsPage.kt: DownloadsPage, DownloadsViewModel.storageFailure`; `res/values*/strings.xml: storage_access_error, storage_reconnect, storage_reconnect_hint`; `settings/StorageUsage/StorageUsageSummary` | `ui/FuyuStorageSettings.kt: StorageSettings` → `ui/settings/StorageUsage/StorageUsageSummary`; `res/values*/fuyu_features.xml`; `manga/MangaDownloads.verifyIndex` | Адаптировано из `871b0e4`: повторный выбор прежней SAF-папки, сохранение файлов на месте и запрет лишнего переноса при переподключении. Название в подсказке заменено на Fuyu. Проверка/восстановление остаются на моделях Fuyu. | Сверка исходного diff; build/UI test не запущены |
| `DataDeleteDialog/DataDeleteDialog`, локальное состояние deletionPage в `DownloadsPage` | `ui/FuyuStorageSettings/DeleteDataSettings` → `ui/FuyuDownloads/DownloadInventory` | Перенесено сейчас отдельная страница удаления, инвентарь глав, подтверждения и очистка кэша. Back возвращает в хранилище. Скачивания не удаляются при очистке кэша. | [UI][ui], `06-storage-delete` |
| `settings/SettingsPages/LogsPage, SwitchRow` | `ui/FuyuSettings/LogSettings`, `manga/MangaDiagnostics` | Перенесено сейчас зависимые строки, уровни, отдельное хранение в памяти и необязательная запись до 1 МБ. Старые записи сохраняют неизвестный уровень. По умолчанию сбор выключен. | [настройки][settings-test], [данные][data-test], `07` |
| `settings/AppLogScreen/AppLogScreen`, `NetworkLogScreen/NetworkLogScreen` | `ui/FuyuLogScreens/LogPage` с отдельным типом журнала | Перенесено сейчас однострочный заголовок, нижняя граница уровня, выделение, миллисекунды и ограниченная трассировка. Копирование и отправка очищают секреты. | [настройки][settings-test], `08-app-log`, `08-network-log` |
| `settings/CrashLogScreen/CrashLogScreen` | `ui/FuyuLogScreens/CrashPage`, `manga/CrashJournal` | Перенесено сейчас до пяти последних сбоев, совместимость с прежней записью и очистка. Стандартный обработчик получает исключение. | [настройки][settings-test], `08-crash-log` |
| `settings/AboutScreen/AboutPage` | `ui/FuyuSettings/AboutSettings` | Перенесено сейчас отдельные записи благодарностей с вкладом и ссылкой. Версия, значок, зависимости и права относятся к Fuyu. | [UI][ui], `09` |
| `settings/BackupSection/BackupSection, BackupGroupRow` | `ui/FuyuSettings/BackupSettings` | Совпадало выбор групп и подтверждение восстановления. Формат и пользовательские обложки принадлежат Fuyu. Скачанные страницы хранятся отдельно. | [UI][ui], исходники экрана |
| `settings/LibrarySection/LibrarySection`, `settings/SettingsPages/AppearancePage, LibraryPage, BackupPage, LogsPage` | `ui/FuyuSettings/SettingsHub`, `CategoryScreens/CategoryManageScreen` и страницы настроек | Совпадало прямой вход в управление категориями. Убраны промежуточные страницы, не имеющие отдельных настроек в Fuyu. | [сравнение][comparison-test], [UI][ui] |
| `settings/AppearanceSection/AppearanceSection, AccentDot, AppearanceChoice`, `settings/MainTabOrderDialog` | `ui/settings/AppearanceSection, MainTabOrderDialog, ColorPickerDialog` | Совпадало темы, Material You, акцент, HEX и порядок вкладок. Язык остаётся в оформлении. | [UI][ui], исходники экрана |
| `settings/ReaderAppearanceScreen/ReaderAppearanceScreen`, `TapLayoutSection`, `ReaderTypography`, `FontUtil` | `ui/FuyuSettings/ReaderSettings`, `ui/FuyuReaderOptions/ReaderOptionsSection` | Совпадало режимы, обрезка, яркость, кнопки и зоны. Только для новелл — шрифты, типографика, HTML и озвучка. | [читалка][reader-test], [UI][ui] |
| `settings/ReadingStatsPage/ReadingStatsPage, StatisticsNovelRow, StatisticsActionDialog, StatisticsMergePicker` | `ui/settings/ReadingStatsPage, StatisticsTitleRow, StatisticsActionDialog, StatisticsMergePicker` | Совпадало календарь, строки с обложками, объединение и удаление. Время и записи относятся к манге. | [UI][ui], [тест настроек](../app/src/androidTest/kotlin/dev/fuyu/app/ui/SakuraPortUiTest.kt) |

## Библиотека и история

| S | F и путь вызова | Состояние, исправление и оставшееся отличие | Проверка |
|---|---|---|---|
| `library/LibraryScreen/LibraryScreen, LibraryCard` | `ui/FuyuLibrary/FuyuLibrary, LibraryCard` | Совпадало сетка и список, категории, поиск, сортировка, закрепление и выбор нескольких тайтлов. Действия работают с ключом источника и тайтла. | [переходы][navigation-test], [сравнение][comparison-test] |
| `library/CategoryDialogs/CategoryManageScreen, CategoryAssignDialog, CategoryEditDialog, BulkCategoryDialog, CategoryCoverStack`, `CategoryOrderList` | `ui/CategoryScreens/CategoryManageScreen, CategoryAssignDialog, BulkCategoryDialog, CategoryCoverStack`, `CategoryOrderList` | Совпадало управление, видимость, порядок и назначение. Системная категория не входит в число пользовательских. | [UI][ui], [переходы][navigation-test] |
| `library/LibraryActionDialogs/LibraryDeleteDialog, BatchDownloadDialog`, `LibraryAppearanceDialog` | `ui/FuyuDownloads/BatchDownloadDialog`, `ui/FuyuLibrary/BulkCategoryDialog`, `ui/library/LibraryAppearanceDialog` | Совпадало подтверждение, массовые операции и вид карточек. Удаление выбирается отдельно от очистки кэша. | [переходы][navigation-test], [сравнение][comparison-test] |
| `library/BookmarksScreen/BookmarksScreen` | `ui/FuyuBookmarks/FuyuBookmarks` → библиотека | Совпадало просмотр и удаление закладок. Закладки ведут к главам манги. | [переходы][navigation-test], исходники экрана |
| `history/HistoryScreen/HistoryScreen, HistoryCard` | `ui/FuyuHistory/FuyuHistory, HistoryCard` | Совпадало группировка по дням, продолжение, фильтры и действия выделения. Сохранены возврат после редактирования и миграции. | [переходы][navigation-test], [сравнение][comparison-test] |
| `library/LocalImportPicker` | — | Только для новелл. Импорт EPUB и FB2 отсутствует. | Сверка исходников |

## Источники, поиск и лента

| S | F и путь вызова | Состояние, исправление и оставшееся отличие | Проверка |
|---|---|---|---|
| `plugins/PluginsScreen/PluginsScreen, SourceIcon`, `plugins/Lang` | `ui/FuyuSources/FuyuSources, SourceRow, SourceIcon, sourceLanguage` | Совпадало группы языков, закрепление, поиск и значки. Настройки открывают `FuyuSourceSettings/SourceSettingsDialog` с реальными ConfigKey. Сохранены встроенные парсеры Kotatsu. | [сравнение][comparison-test], [UI][ui] |
| `browse/BrowseScreen/BrowseScreen, NovelCard`, `browse/FiltersDialog` | `ui/FuyuCatalog/FuyuCatalog, CatalogCard`, `FuyuCatalogFilters/CatalogFiltersDialog` | Совпадало сетка, поиск, догрузка и фильтры. Доступные параметры определяет парсер. Прокрутка сохраняется при возврате. | [переходы][navigation-test], [переходы карточки][navigation-test] |
| `search/GlobalSearchScreen/GlobalSearchScreen, SearchSection, SearchCover`, `MultiSourceSearch`, `SearchRelevance` | `ui/FuyuDiscovery/FuyuGlobalSearch, localSearchSection, FeedShelfCard, DiscoveryCard` | Перенесено сейчас локальные результаты истории и библиотеки после отправки запроса. Подсказки, история запросов, ссылки, группы источников и догрузка используют состояние Fuyu. | [сравнение][comparison-test], [переходы][navigation-test] |
| `feed/FeedScreen/FeedScreen, FeedHeader, UpdatesList, UpdateCard, CatalogCard` | `ui/FuyuDiscovery/FuyuFeed, FeedHeader, DiscoveryCard`, `ui/FuyuRecommendations/RecommendationContent` | Перенесено сейчас фильтры рекомендаций и сохранение выбранного жанра. Обновления и подборки используют данные Fuyu, внешние каталоги включаются явно. | [сравнение][comparison-test], [UI][ui] |
| `WebViewScreen/WebViewScreen`, `ChallengeScreen/ChallengeScreen` | `ui/SourceBrowser/SourceBrowser` → открытие сайта или проверка источника | Перенесено сейчас обработка ошибки главного кадра и повтор. Сохраняются ограничения переходов, возврат в карточку или читалку и cookies Fuyu. Проверку выполняет пользователь на сайте. | [браузер][browser-test] |

## Карточка и читалка

| S | F и путь вызова | Состояние, исправление и оставшееся отличие | Проверка |
|---|---|---|---|
| `novel/NovelScreen/NovelScreen, Header, ChapterRow, SelectionTopBar, SelectionBottomBar` | `manga/MangaScreen` → `ui/FuyuMangaDetails/FuyuMangaDetails, MangaHeader, ChapterRow` | Совпадало сохранение карточки при обновлении, заголовок, раскрытие описания, сортировка, ветки и действия глав. Сохранены исправления сессии, отсутствие вспышки и 30 минут свежести кэша. Продолжение доступно при наличии позиции. | [переходы][navigation-test], `details-screens` |
| `ImageViewer/ImageViewer` | `ui/MangaImageViewer/MangaImageViewer` | Совпадало просмотр обложки с масштабом. Двойной тап сохранён только здесь. | [переходы][navigation-test], исходники экрана |
| `edit/EditNovelScreen/EditNovelScreen, ActionRow` | `ui/FuyuEditManga/FuyuEditManga, EditField, EditAction` | Совпадало редактор названия, авторов, описания, статуса, тегов и обложки. Правки хранятся локально в Fuyu. | [переходы][navigation-test], исходники экрана |
| `novel/SourceMigrationScreen/SourceMigrationScreen` | `ui/FuyuMigrationScreen/FuyuMigrationScreen, MigrationHeading, MigrationBranches, MigrationTranslators` | Совпадало поиск кандидата, сравнение глав и веток, выбор сопоставления и подтверждение. Сопоставление учитывает доступные варианты переводчика глав манги. | Исходники и тесты сопоставления, [переходы][navigation-test] |
| `novel/Translators` | `manga` и `ui/FuyuMangaDetails` | Сознательное отличие манги. Используются ветки и данные переводчика, если парсер их предоставляет. Команда перевода текста не добавлена. | [переходы][navigation-test] |
| `reader/ReaderScreen/ReaderScreen, SheetHandle, MenuRow`, `reader/ReaderInfoBar`, `settings/TapLayoutSection` | `manga/MangaReaderScreen, MangaReaderSettingsScreen, PagedReader, WebtoonReader, MangaPageView`, `ReaderGestures`, `ui/reader/ReaderInfoBar` | Перенесено сейчас одиночные касания без ожидания второго тапа. Щипок, выбранная страница Webtoon, белая информация с чёрной обводкой и контраст системных значков сохранены. Параметры читалки вынесены из шторки на полноэкранную страницу; клавиши громкости игнорируются при открытой панели. | [читалка][reader-test], `reader-screens`, `reader-metrics` |
| `reader/ChapterWebReader`, `HtmlBlocks`, `ReaderSpeech`, `settings/ReaderTypography`, `translation/TranslationPanels, TranslationProfiles, TranslationSheet` | — | Только для новелл. HTML, текстовая типографика, озвучка и перевод не включены в интерфейс манги. | Сверка исходников |

## Ограничения

- Полный набор сетевых ответов сторонних источников, реальное отзывное разрешение SAF на разных провайдерах и физические устройства остаются непроверенными. Проверка недоступной папки не должна удалять файлы или записи.
- Существующие загрузки без достаточных метаданных нельзя восстановить по хешу. Проверка сохраняет такие записи. Срок свежести карточки не менялся.
- Одинаковая плотность и состояние подтверждены для пар Fuyu на одном AVD. Для Sakura использованы исходники и фотографии пользователя. Тесты не доказывают пиксельную идентичность всех состояний.

[sakura]: https://github.com/dodoko-yuria/Sakura/tree/871b0e463bd732b09bd932af365cfe49a1e0237a/app/src/main/kotlin/dev/sakura/app/ui
[baseline]: https://github.com/dodoko-yuria/Fuyu/actions/runs/52168215103/artifacts/17999951783
[ui]: https://github.com/dodoko-yuria/Fuyu/actions/workflows/android-ui.yml?query=branch%3Aandroid-ui%2Ffull-ui-034
[settings-test]: ../app/src/androidTest/kotlin/dev/fuyu/app/ui/SettingsRoutesUiTest.kt
[audit-test]: ../app/src/androidTest/kotlin/dev/fuyu/app/ui/FullUiAuditTest.kt
[data-test]: ../app/src/test/kotlin/dev/fuyu/app/manga/FullUiDataTest.kt
[navigation-test]: ../app/src/androidTest/kotlin/dev/fuyu/app/ui/DetailsNavigationUiTest.kt
[reader-test]: ../app/src/androidTest/kotlin/dev/fuyu/app/ui/ReaderPerformanceUiTest.kt
[browser-test]: ../app/src/androidTest/kotlin/dev/fuyu/app/ui/ReaderBrowserNavigationUiTest.kt
[comparison-test]: ../app/src/androidTest/kotlin/dev/fuyu/app/ui/RouteComparisonUiTest.kt
