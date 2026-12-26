# Состояние Fuyu

- **Текущий шаг:** F02 — реализация опубликована, технические проверки ждут отдельного согласия на Actions; локальный Gradle не запускать.
- **Рабочая папка:** `~/project/Fuyu`, ветка `main`, F02 commit `928f9db84855231eb745da704721b772f7984cd4`, основан на `cbe52f3062eb9ab0e14c5605bc3f8cb9e54658ca`.
- **GitHub:** `dodoko-yuria/Fuyu` публичный; видимость сохраняется. Sakura не изменялся.
- **Проверенный предыдущий результат:** F01.6 — Actions run `51930836816`, SHA `cbe52f3…`, успешный debug APK. В том запуске тестовых исходников не было.
- **Сейчас в коде:** Koin startup/DI, общие настройки и тема, навигация Library/Settings, категории на SQLite, модели Manga/Chapter/Page/ReadingPosition, 4 набора JUnit-тестов и SVG → PNG pipeline для иконки.
- **Документы:** опубликованы карта `docs/SAKURA-MIGRATION.md`, `docs/PROVENANCE.md`, версия 0.2.0 и changelog.
- **Проверки:** статический скрипт прошёл: XML, RU/EN, launcher source/safe-zone/manifest, workflow-пути, DI и маршруты; также прошли `bash -n` и `git diff --check`. Gradle, JUnit, raster-render, APK, установка и визуальный вид F02 ещё не проверены.
- **Блокировка:** GitHub Actions для `dodoko-yuria/Fuyu`, commit `928f9db84855231eb745da704721b772f7984cd4`, ждёт отдельного явного согласия владельца. Запуск проверит unit tests, иконку и debug APK.
- **Следующий шаг:** запросить отдельное согласие на один ручной Actions run указанного SHA; затем заполнить технический отчёт только по реальным результатам.
