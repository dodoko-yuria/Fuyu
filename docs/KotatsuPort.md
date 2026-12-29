# Перенос Kotatsu-Redo в Fuyu

Исходники Kotatsu-Redo проверены на ревизии
`7f8b37758c2c16ab7f763c10b08bb7c890e36e64`. Пути в таблице указаны
относительно `app/src/main/kotlin/org/koitharu/kotatsu/`. Интерфейс использует
компоненты Fuyu с компоновкой читалки Sakura, ревизия
`871b0e463bd732b09bd932af365cfe49a1e0237a`.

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
| 27 | Внешние каталоги рекомендаций | `MangaRecommendations.kt` | Каталог Shikimori удалён по ТЗ; AniList и MangaUpdates остаются отдельными явными источниками | Настройки рекомендаций и список доступных каталогов |

№9, 10, 17, 24–26, 28–33 не входят в перенос. Комментарии, общие рейтинги и
передача оценки источников сообществу отсутствуют.

## Геометрия длинных страниц Webtoon

В Kotatsu-Redo (`reader/ui/pager/webtoon/item_page_webtoon.xml`) и контейнер,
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

Сборка и тесты запускаются только в GitHub Actions. Workflow Android UI с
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
