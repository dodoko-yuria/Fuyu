# Состояние Fuyu

- **Текущий шаг:** F02 — реализация экранов, моделей, тестов и icon-render workflow в процессе; локальный Gradle не запускать.
- **Рабочая папка:** `~/project/Fuyu`, ветка `main`, база `cbe52f3062eb9ab0e14c5605bc3f8cb9e54658ca`; F02 ещё не закоммичен.
- **GitHub:** `dodoko-yuria/Fuyu` публичный; видимость сохраняется. Sakura не изменялся.
- **Проверенный предыдущий результат:** F01.6 — Actions run `51930836816`, SHA `cbe52f3…`, успешный debug APK. В том запуске тестовых исходников не было.
- **Сейчас в коде:** Koin startup/DI, общие настройки и тема, навигация Library/Settings, категории на SQLite, модели Manga/Chapter/Page/ReadingPosition, 4 набора JUnit-тестов и SVG → PNG pipeline для иконки.
- **Документы:** обновлены карта `docs/SAKURA-MIGRATION.md`, `docs/PROVENANCE.md`; состояние F02 и версия 0.2.0 пока не опубликованы.
- **Проверки:** статический скрипт прошёл: XML, RU/EN, launcher source/manifest, workflow-пути и DI/маршруты; также прошли `bash -n` и `git diff --check`. Gradle, JUnit, raster-render, APK, установка и визуальный вид F02 ещё не проверены.
- **Блокировка:** один конкретный GitHub Actions запуск ожидает отдельного явного согласия владельца. Текущий запуск будет проверять unit tests, иконку и debug APK на точном опубликованном SHA.
- **Следующий шаг:** сверить staged diff и список путей, выполнить обычный commit и проверенный push без CI; затем запросить отдельное согласие на Actions для опубликованного SHA.
