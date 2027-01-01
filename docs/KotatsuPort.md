# Перенос Kotatsu-Redo в Fuyu

Исходники Kotatsu-Redo проверены на ревизии
`7f8b37758c2c16ab7f763c10b08bb7c890e36e64`. Пути в таблице указаны
относительно `app/src/main/kotlin/org/koitharu/kotatsu/`. Интерфейс использует
компоненты Fuyu с компоновкой читалки Sakura, ревизия
`871b0e463bd732b09bd932af365cfe49a1e0237a`.

## Этап 0.6.0

- Перенесены алгоритмы распознавания жеста, анализа образца и сопоставления изображений из `reader/domain/erase`. Хранение образцов и декодирование адаптированы к Fuyu. Оригинальные файлы не изменяются.
- Перенесены оценка темпа и расчёт кадров автопрокрутки из `reader/domain/pace` и `reader/ui`. Частота запрашивается для поддерживаемых режимов без смены разрешения.
- Пауза очереди сохраняет отдельные паузы. Проверенные страницы хранятся до публикации главы, включая CBZ. Доступ к внешней папке проверяется при копировании.
- В меню глав доступны выбранная ветка и сетка. Настройки доступны через поиск по локализованным названиям и ключевым словам.
- Проверки поведения на устройстве не проводились. Результаты JVM-тестов и сборки указаны в GitHub Actions.

## Исправления интерфейса

| Пункт | Было в Fuyu | Изменение | Проверка |
| --- | --- | --- | --- |
| A1 | Масштаб отдельного элемента Webtoon | Общий масштаб и сдвиг с привязкой к точке жеста | `KotatsuPortTest`, запись и снимки `KotatsuPortEvidenceTest` |
| A2 | Рисунок занимал 74% адаптивного слоя | 68%, пропорциональное уменьшение legacy, обновлены все mipmap | `tools/render_icons.sh`, снимок лаунчера |
| A3 | Постоянное поле поиска | Поиск в верхней панели, локальный фильтр и отдельное состояние прокрутки | `KotatsuPortEvidenceTest` |
| A4 | Диалог настроек источника | Полноэкранный `SettingsScaffold` с доменом, входом и сбросом | `KotatsuPortIntegrationTest`, снимки |
| A5 | Закрепление и отдельный выбор для поиска | Включённость, миграция старого выбора с подтверждением неоднозначностей | `selectionDomainsAndLegacyMigration` |
| A6 | Верхняя строка читалки | Номер главы в выбранном переводе, процент, батарея и часы | `continuousZoomAndProgress`, снимки |
| A7 | Ширина длинных страниц Webtoon | Естественное отношение сторон без минимального порога; веса фрагментов делят всю высоту без округлённых промежутков | Матрица измерений `MangaImageTilesTest`, проверка пикселей `MangaWebtoonGeometryUiTest` |
| Меню ⋮ | Меню читалки | Шторка с действиями главы; настройки открываются отдельной полноэкранной страницей | `KotatsuPortEvidenceTest`, `gesturesModesAndContrastScreens` |

## Функции

В колонке проверки указаны соответствующие автоматические сценарии и материалы
GitHub Actions. Проверки внешних сайтов и учётной записи требуют живых данных.

| № | Существующая функция Fuyu | Исходник Kotatsu-Redo | Изменение | Проверка |
| --- | --- | --- | --- | --- |
| 1 | Запросы к одному домену | `core/parser/MirrorSwitcher.kt` | Новая ограниченная проверка до трёх объявленных зеркал, блокировка повторов, защита выбранного домена | `mirrorFailuresAndHealth` |
| 2 | Домены из списка | `core/prefs/SourceSettings.kt`, `settings/sources/SourceSettingsExt.kt` | Расширение с проверкой HTTPS-хоста и историей доменов | `canonicalDomains`, `selectionDomainsAndLegacyMigration` |
| 3 | WebView и cookies сайта | `settings/sources/SourceSettingsFragment.kt` | Изолированное по источнику хранение cookies с привязкой к домену, шифрование, выход | `sourceSessionsArePartitioned`; вход на живом сайте не проверен |
| 4 | Настройки парсера | `settings/sources/SourceSettingsViewModel.kt` | Экран реальных ConfigKey, переключатель и сброс | `selectionDomainsAndLegacyMigration`, снимки |
| 5 | Диагностика запросов | `sourcescore/domain/SourceProbeRecorder.kt` | Локальные результаты операций и ручная проверка источника | `mirrorFailuresAndHealth`, `selectionDomainsAndLegacyMigration` |
| 6 | Фильтры каталога | `alternatives/domain/AlternativesSearchOptions.kt` | Расширены поиск по автору и жанрам с учётом возможностей источника | JVM-тесты фильтров, Android UI |
| 7 | Миграция с сопоставлением | `alternatives/domain/AlternativesUseCase.kt`, `MigrateUseCase.kt` | Поиск альтернатив среди включённых источников и переход к подтверждаемой миграции | JVM-тесты миграции, Android UI |
| 8 | Алфавитный список | `sourcescore/domain/SourceRanker.kt`, `ProbeFailureFilter.kt` | Добровольная локальная сортировка, нейтральная оценка без истории | `mirrorFailuresAndHealth` |
| 11 | Непрерывная лента | `reader/domain/ChaptersLoader.kt`, `reader/ui/ReaderViewModel.kt`, `reader/ui/pager/webtoon/WebtoonReaderFragment.kt` | Лента Fuyu подгружает соседние главы и сохраняет текущую позицию/прогресс главы без пересоздания сеанса | `readerContentKeepsChapterAndLocalPagePositions`, `gesturesModesAndContrastScreens` |
| 12 | Щипок и вписывание | `reader/ui/config/ReaderSettings.kt` | Начальное вписывание, предел масштаба, общий масштаб Webtoon | `continuousZoomAndProgress`, видео |
| 13 | Ручной режим чтения | `reader/domain/DetectReaderModeUseCase.kt` | Автовыбор при открытии с ограничением времени, приоритет настройки тайтла | `continuousZoomAndProgress` |
| 14 | Файловый кэш страниц | `reader/ui/PageSaveHelper.kt` | Сохранение исходного файла в галерею через Android API | Android UI, внешняя галерея требует ручной проверки |
| 15 | Оценка оставшегося времени | `reader/ui/ReadingPaceTracker.kt`, `reader/domain/pace/PaceEstimator.kt` | Удалена по ТЗ. Учёт времени чтения для локальной статистики сохранён | Поиск удалённых UI/модели; `readingProgressAndBackupRestore` |
| 16 | История и позиции | Отдельный прямой аналог в проверенных файлах не найден | Инкогнито удалено по ТЗ; обычное чтение продолжает сохранять локальные позиции, историю, статистику и статус глав | `readingProgressAndBackupRestore` |
| 18 | Настройка зон и кнопок громкости | `reader/data/TapGridSettings.kt`, `reader/ui/tapgrid/TapAction.kt` | Дополнительные действия перехода по главам в существующей сетке | `ReaderBehaviorTest`, `ReaderPerformanceUiTest` |
| 19 | Фоновые проверки обновлений и очередь | `download/ui/worker/DownloadWorker.kt`, `DownloadTask.kt` | Автозагрузка только новых глав с ограничениями сети, источников, категорий и места | Android UI; реальная фоновая сеть требует отдельной проверки |
| 20 | Локальные тайтлы отсутствовали | `local/data/input/LocalMangaParser.kt`, `core/image/CbzFetcher.kt` | Импорт ZIP/CBZ через SAF с лимитами и естественной сортировкой | `localArchivesDownloadsAndOfflineDisabledSource`, `naturalOrder` |
| 21 | Папки загрузок | `local/data/output/LocalMangaZipOutput.kt`, `DownloadIntegrity.kt` | Новый формат CBZ для новых загрузок с проверкой архива | `localArchivesDownloadsAndOfflineDisabledSource` |
| 22 | Папки и внешнее хранилище | `local/data/output/LocalMangaDirOutput.kt`, `LocalStorageManager.kt` | Упорядоченные имена и расширения, совместимость со старым индексом, перенос через staging | `localArchivesDownloadsAndOfflineDisabledSource`, Android UI |
| 23 | Ручной экспорт и импорт | `backups/ui/periodical/PeriodicalBackupService.kt`, `PeriodicalBackupSettingsViewModel.kt` | Периодическое резервирование в выбранную папку, проверка и ротация только собственных копий | `readingProgressAndBackupRestore` проверяет формат и восстановление; SAF и JobScheduler требуют проверки на устройстве |
| 27 | Внешние каталоги рекомендаций | `MangaRecommendations.kt` | На третьем этапе возвращён только публичный каталог рекомендаций Shikimori, выключенный по умолчанию | Настройки рекомендаций и список доступных каталогов |

На первом этапе №9, 10, 17, 24–26, 28–33 не входили в перенос. Комментарии, общие рейтинги и
передача оценки источников сообществу отсутствуют.

## Геометрия длинных страниц Webtoon

В Kotatsu-Redo (`app/src/main/res/layout/item_page_webtoon.xml`) и контейнер,
и `WebtoonImageView` используют `wrap_content`: высота следует естественному
отношению сторон страницы. В Fuyu нижний предел `0.035` создавал более короткую
рамку, чем требовало изображение; реальный контент затем вписывался в неё с
сохранением пропорций и не доходил до краёв. Это можно измерить на физической
ширине исходника: `600×20000` давало около `514px` контента в `600px` рамке,
`800×40000` — около `457px` в `800px`, `1080×100000` — около `333px` в
`1080px`. Теперь рамка использует точное отношение сторон, а фрагменты делят
высоту весами по исходному диапазону строк.

`MangaImageTilesTest` проверяет фактическую вычисленную ширину контента с
допуском в один физический пиксель и непрерывность диапазонов для матрицы
вплоть до `1080×100000`. `MangaWebtoonGeometryUiTest` декодирует реальные
PNG-фрагменты, проверяет цвет изображения на обоих краях экрана, каждый стык
фрагментов, нижний фрагмент и режим обрезки; снимки теста сохраняются в
`webtoon-geometry`. Это подтверждает геометрию, а не только размер контейнера.

## Проверка и ограничения

Обычная сборка и JVM-тесты доступны локально и в GitHub Actions. Существующий workflow Android UI с
KVM, API 36 и x86_64 запускает `tools/kotatsu_ui_check.sh`, сохраняет снимки
светлой и AMOLED-тем, лаунчера и запись щипка. Видео собирается из снимков
экрана с временными метками во время реальных жестов. Это сохраняет изображение
при сбоях захвата графического слоя эмулятором. Результаты JVM и Android
публикуются в артефакте `android-ui-evidence`. Системные лаунчеры,
доступность сайтов и поведение SAF на физических устройствах требуют
отдельной проверки. Локальные архивы копируются в хранилище приложения,
удаление карточки не удаляет исходный файл пользователя.

`tools/upgrade_ui_check.sh` устанавливает исходную 0.3.5, создаёт данные
старого формата и обновляет APK с сохранением данных. Проверяются позиции,
настройки, библиотека, закладки и скачанные страницы.

## Второй этап

Перенос выполнен с той же ревизии Kotatsu-Redo. Пути Fuyu ниже указаны относительно
`app/src/main/kotlin/dev/fuyu/app/`. Новые строки доступны на русском и английском.
Изменения предназначены для обычной сборки в `main`. Публикация релиза и запуск
проверок интерфейса в этот этап не входят.

| № | Исходник Kotatsu-Redo | Файлы Fuyu | Сценарий и ограничения | JVM-проверка |
| --- | --- | --- | --- | --- |
| 9 | `explore/data/SourcePreset.kt`, `SourcePresetsRepository.kt`, `explore/ui/preset/` | `manga/MangaSourceSelection.kt`, `ui/SourceProfilesScreen.kt`, `ui/FuyuSources.kt` | Создание, редактирование, удаление и применение профиля сохраняют языки и идентификаторы источников. Неизвестные идентификаторы остаются в профиле. Данные авторизации не входят в профиль. | `profilesPreserveUnknownAndEmptySelectionsAndDeletingKeepsCurrent` |
| 26 | `widget/recent/RecentWidgetProvider.kt`, `RecentListFactory.kt`, `widget/shelf/ShelfWidgetProvider.kt`, `widget/WidgetUpdater.kt` | `widget/FuyuWidgets.kt`, `WidgetConfigurationActivity.kt`, `res/layout/widget_fuyu*`, `res/xml/widget_*` | Недавние продолжают чтение, библиотека открывает карточку. Настройки независимы для каждого экземпляра. При защите названия и обложки скрываются. Обновление лаунчера требует Android. | `WidgetPolicyTest` |
| 30 | `main/ui/protect/ProtectActivity.kt` | `MainActivity.kt`, `lock/AppLockStore.kt`, `lock/LockUi.kt`, `lock/AccessPolicy.kt` | PIN хранится как зашифрованные проверочные данные Android Keystore. Есть ограничение попыток и необязательная биометрия. Внешнее действие ожидает разблокировки. Системные диалоги требуют проверки на устройстве. | `AccessPolicyTest` |
| 34 | `bookmarks/domain/Bookmark.kt`, `BookmarksRepository.kt`, `backups/data/model/BookmarkBackup.kt` | `manga/MangaBookmarks.kt`, `MangaViewModel.kt`, `MangaReaderScreen.kt`, `MangaBackup.kt`, `MangaMigration.kt` | Закладки страницы сохраняют идентификатор, нулевой индекс и относительное смещение. Старые закладки открывают начало главы. При переносе копии со страницами сохраняют исходную запись, если точное соответствие страницы неизвестно. | `legacyAndPageBookmarksSurviveMergeAndTransfer` |
| 35 | `bookmarks/ui/adapter/BookmarkLargeAD.kt`, `details/ui/pager/bookmarks/` | `manga/BookmarkThumbnails.kt`, `ui/FuyuBookmarks.kt` | Миниатюра Webtoon показывает область возле отметки. Используется уменьшенное декодирование и ограниченный дисковый кэш. При ошибке остаётся строка с заглушкой. | Проверка идентичности закладок в `StageTwoTest`; декодирование Android не проверяется JVM |
| 36 | `details/ui/pager/pages/PagesFragment.kt`, `PagesViewModel.kt`, `PageThumbnailAdapter.kt` | `manga/ReaderGalleryUi.kt`, `MangaReaderScreen.kt`, `MangaReaderSession.kt` | Ленивый список текущей главы поддерживает переход, выбор и сброс. Просмотр миниатюр не меняет прогресс чтения. | `selectionOrderingNamesAndPartialExportRetry`, `webtoonChapterBoundariesAndRelativeOffsets` |
| 37 | `reader/ui/PageSaveHelper.kt`, `details/ui/pager/pages/PagesSavedObserver.kt` | `manga/ReaderGallery.kt`, `ReaderGalleryUi.kt` | Последовательная запись оригиналов с прогрессом, отменой и повтором неудачных страниц. Имена проверяются на совпадения. При ошибке удаляется незавершённая копия. | `selectionOrderingNamesAndPartialExportRetry` |
| 38 | `core/util/ShareHelper.kt`, `image/ui/ImageActivity.kt` | `manga/ReaderGallery.kt`, `ReaderGalleryUi.kt`, `MangaReaderScreen.kt`, `res/xml/shared_image_paths.xml` | Системное меню получает временные content URI отдельных файлов через FileProvider. Для нескольких файлов используется ACTION_SEND_MULTIPLE. Выдача разрешения получателю зависит от Android. | `selectionOrderingNamesAndPartialExportRetry` проверяет общую логику выбора, системное меню требует устройства |
| 40 | `reader/domain/ReaderColorFilter.kt` | `manga/ReaderDisplay.kt`, `MangaTitlePreferences.kt`, `MangaReaderSettingsScreen.kt`, `MangaReaderScreen.kt` | Инверсия для тайтла объединена с яркостью, контрастом и насыщенностью. Матрица сохраняет альфа-канал и применяется к изображениям и плиткам. | `inversionPreservesAlphaAndVolumeDirection` |
| 42 | `reader_navigation_inverted` в настройках читалки Kotatsu-Redo | `manga/MangaReaderPreferences.kt`, `MangaReaderScreen.kt`, `ui/FuyuReaderOptions.kt` | При включённом листании громкостью меняется знак шага. Открытые панели сохраняют системное поведение кнопок. | `inversionPreservesAlphaAndVolumeDirection` |
| 43 | `default_page_save_dir`, `reader/ui/PageSaveHelper.kt` | `manga/ReaderGallery.kt`, `ui/FuyuStorageSettings.kt` | Системная галерея используется по умолчанию. Отдельная папка выбирается через SAF. При потере доступа экспорт завершается ошибкой до повторного подключения. | `selectionOrderingNamesAndPartialExportRetry` |
| 44 | `local/domain/DeleteReadChaptersUseCase.kt`, `settings/userdata/storage/ManageDownloadsViewModel.kt` | `manga/DownloadCleanup.kt`, `MangaDownloads.kt`, `ui/FuyuDownloads.kt` | Ручная очистка использует явный статус прочтения. Перед удалением показываются количество и объём, после него фактический результат. История и закладки сохраняются. | `cleanupUsesExplicitReadStatusAndProtectsLastNAndBookmarks`, `interruptedDeletionCanResumeOnlyWithItsOriginalManifest` |
| 45 | `local/ui/LocalStorageCleanupWorker.kt`, `local/domain/DeleteReadChaptersUseCase.kt` | `manga/DownloadCleanup.kt`, `DownloadCleanupJob.kt`, `MangaDownloads.kt`, `MangaExternalStorage.kt` | Очистка выключена по умолчанию. Один периодический JobScheduler сохраняет последние N прочитанных глав и пропускает закладки, активные операции, импорт и неоднозначные пути. Частичное удаление можно продолжить при сохранённом исходном манифесте. | `cleanupUsesExplicitReadStatusAndProtectsLastNAndBookmarks`, `sharedArchivesAndUnknownSizesAreNeverDoubleCounted`, `interruptedDeletionCanResumeOnlyWithItsOriginalManifest` |
| 46 | `settings/userdata/storage/ManageDownloadsViewModel.kt` | `ui/FuyuDownloads.kt`, `manga/DownloadCleanup.kt`, `MangaDownloads.kt` | Загрузки сгруппированы по тайтлу. Выбор показывает объём без двойного подсчёта общего файла. Неизвестный размер обозначается отдельно. | `sharedArchivesAndUnknownSizesAreNeverDoubleCounted` |

### Проверка второго этапа

Команды Gradle `:app:testDebugUnitTest` и `:app:assembleDebug` проверяют JVM-логику
и собирают APK. Тесты `StageTwoTest`, `AccessPolicyTest` и `WidgetPolicyTest`
используют изолированные данные. Они не подтверждают работу системных диалогов,
Keystore, SAF, MediaStore, JobScheduler и лаунчера на устройстве. Проверки
интерфейса не запускались. Существующие процессы CI сохранены.

## Третий этап

Сравнение источников, подбор произведений и жизненный цикл ярлыков адаптированы из
Kotatsu-Redo. Изменения касаются только Fuyu. Сборка и JVM-тесты выполняются в GitHub Actions.

| № | Исходник Kotatsu-Redo | Реализация Fuyu |
| --- | --- | --- |
| 27 | Каталоги рекомендаций | Публичный Shikimori, отдельное согласие на передачу названий, сохранение скрытых ключей. Учётные данные по-прежнему очищаются |
| 48 | `search/ui/suggestion/` | Локальные запросы отдельно для глобального поиска и каталогов |
| 49 | `search/ui/suggestion/` | Удаление записи и подтверждение очистки выбранной области |
| 50 | `search/ui/suggestion/SearchSuggestionViewModel.kt` | Локальные подсказки из библиотеки и предыдущей выдачи, отмена устаревших запросов |
| 51 | `search/domain/MangaSearchRepository.kt` | Подсказки авторов и жанров с привязкой к исходному каталогу |
| 52 | `remotelist/ui/RemoteListViewModel.kt` | Случайный тайтл из текущей отфильтрованной выдачи |
| 53 | `details/domain/RelatedMangaUseCase.kt` | Похожие тайтлы источника и локального кэша, ограничение времени и отмена |
| 54 | `suggestions/domain/SuggestionRanking.kt` | Локальный вес жанров, давности и прогресса |
| 55 | `suggestions/domain/WorkResolution.kt` | Сопоставление по общим идентификаторам или названиям с авторами, выбор доступного варианта |
| 56 | `suggestions/domain/SuggestionRanking.kt` | Детерминированное распределение источников и жанров с мягкими ограничениями |
| 57 | `suggestions/ui/SuggestionsWorker.kt` | Проверка активного Wi-Fi, отмена при смене сети, сохранение кэша |
| 58 | `suggestions/ui/SuggestionsWorker.kt` | Отдельный канал и периодическое задание, разрешение, ограничение частоты, одноразовый переход |
| 59 | `alternatives/domain/SourceReplacementPlannerUseCase.kt` | Выбор тайтлов, сравнение и предварительный просмотр перед записью |
| 60 | `alternatives/domain/AlternativesUseCase.kt` | Оценка названий, авторов и глав, выборка до 20 тайтлов, раздельные ошибки |
| 61 | `alternatives/domain/MigrateUseCase.kt` | Несколько назначений, выбор перевода, повторяемое копирование и сохранение оригиналов при неточной позиции |
| 62 | `explore/data/MangaSourcesRepository.kt` | Сравнение полного каталога источников, предложение только новых сайтов, сохранение профилей |
| 63 | `core/os/AppShortcutManager.kt` | Закрепляемый ярлык тайтла и переход через проверку доступа |
| 64 | `core/os/AppShortcutManager.kt` | Ярлык источника с подтверждением включения в текущем профиле |
| 65 | `core/os/AppShortcutManager.kt` | Недавние тайтлы, лимит лаунчера, отключение динамических ярлыков |
| 66 | `core/os/AppShortcutManager.kt` | Исключение взрослого и неизвестного контента, нейтральные ярлыки при защите |

Системные диалоги закрепления, обновление сохранённых лаунчером копий, разрешение уведомлений и
реальная работа сайтов требуют проверки на устройстве. Статистика №67–73 в этот этап не входит.

## Fuyu 0.8.0

Перенос выполнен по ревизии Kotatsu-Redo `7f8b37758c2c16ab7f763c10b08bb7c890e36e64`.
Сохранены экраны и хранилища Fuyu. Сезонное оформление удалено, палитры и
акцент объединены в один выбор схемы. Старые настройки и резервные копии
обрабатываются с сохранением пользовательского цвета.

| № | Состояние в Fuyu |
| --- | --- |
| 68 | Ограничено декодирование невидимых страниц, качество восстанавливается при возвращении |
| 69–70 | Развороты в обоих направлениях, обложка, широкие и последние страницы используют исходные индексы |
| 71 | Ручной переход между главами Webtoon включается отдельно, с порогом и отменой жеста |
| 72 | Существующий зазор 0–48 dp сохранён |
| 73–74 | Опциональная программная вспышка E-Ink с цветом, длительностью и интервалом |
| 76 | Сетка 3×3 сохранена, показ и переключение меню разделены |
| 77 | Высокое качество по умолчанию, экономичный формат для совместимых изображений |
| 78–80 | Поиск обложек, визуальная дедупликация, просмотр и локальное сохранение |
| 81–82 | Проверка списка глав и страницы с сессией источника, предварительное сопоставление и сохранение оригинала при неопределённости |
| 83–84 | StaleTrackPolicy в проверке обновлений, предупреждения с недельным ограничением |
| 85–86 | Публичные агрегаты SourceRank, кэш и отметка популярных источников без передачи истории чтения |
| 87–88 | PDF через SAF, постраничный рендер, навигация и чтение оглавления |
| 89 | EPUB с порядком spine, оглавлением, локальными ресурсами и сохранением позиции |
| 93 | OPDS-каталоги, навигация и загрузка с отменой и проверкой перед импортом |
| 94 | Фильтр локальной библиотеки по типу из индекса |
| 95 | Ограниченный пул ZIP с защитой активных чтений и инвалидированием |

Для PDF без читаемого оглавления доступна обычная постраничная навигация.
У разных источников соответствие страниц не гарантируется. При сомнении
перемещение с удалением оригинала блокируется, доступно копирование с ручным
выбором страницы в новой главе. Программная вспышка не управляет аппаратной
очисткой дисплея E-Ink.

JVM-тесты покрывают миграцию палитр, геометрию, развороты, зоны, интервалы,
политику обновлений, оценку источников, обложки, OPDS, ZIP и чтение PDF-оглавления.
Системные диалоги, жесты на устройстве, реальный рендер PDF и EPUB и работа
отдельных сетевых источников требуют проверки на устройстве. Проверки интерфейса
не запускаются.
