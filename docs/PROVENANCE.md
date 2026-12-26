# Происхождение исходников

| Компонент | Источник | Ревизия |
| --- | --- | --- |
| Основа приложения, тема, библиотека, история и позиции | Sakura | 708ecdffb9128dcf175a404e3097f60f70d9fa89 |
| Управление страницами и загрузка глав | Kotatsu-Redo, reader/domain и reader/ui/pager | b9fbfc46ab34c1927804f79e22fd76f6eae81d63 |
| Обработка изображений | Kotatsu-Redo, core/parser/BitmapWrapper.kt | b9fbfc46ab34c1927804f79e22fd76f6eae81d63 |
| Парсеры | kotatsu-parsers-redo, зависимость JitPack | 5f2e793e97 |

Sakura опубликована с разрешения автора. Код читалки и парсеры используются
под GPLv3. Исходные уведомления Sakura сохранены в NOTICE, лицензии
LNReader и Tadami сохранены в LICENSE-LNREADER и LICENSE-TADAMI.

В Fuyu добавлены Android-контекст парсеров, экран каталога, настройки
источников и Compose-интерфейс читалки. Код страниц адаптирован к новым
пакетам и хранилищам. Выполнение JavaScript, перехват запросов и вход на
сайты используют WebView. Код перехвата адаптирован из
core/network/webview Kotatsu-Redo.

Предыдущая реализация F02 доступна в истории Git до перезапуска.
