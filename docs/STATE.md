# Состояние

Перезапуск на основе Sakura. Подключены каталог, настройки источников,
библиотека, категории, история и читалка с четырьмя режимами. Данные
позиций сохраняются через хранилища Sakura.

Проверка Android и JUnit выполняется в GitHub Actions. Проверка на устройстве
ещё не проводилась.

## Проверка 2026-12-26

Fuyu Android Debug успешно завершился для коммита
e48165612e29b90cf17eefcf58e3c5bebaf8ae0d.
JUnit, компиляция Kotlin и сборка Debug APK прошли.
[Запуск GitHub Actions](https://github.com/dodoko-yuria/Fuyu/actions/runs/51948799158).
Артефакт fuyu-debug содержит APK. Установка и работа источников на устройстве
не проверялись.

## Проверка читалки и WebView

Для коммита db53611debf7d973cff87a26255316dffac0c112
[Fuyu Android Debug](https://github.com/dodoko-yuria/Fuyu/actions/runs/51950236881)
успешно выполнил JUnit и сборку Debug APK.
В артефакте fuyu-debug сохранён APK. Проверка сайтов и входа на устройстве
остаётся открытой.
