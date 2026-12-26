# Fuyu

Читалка манги для Android на Kotlin и Jetpack Compose.

- Встроенные источники Kotatsu-Redo, поиск и просмотр глав
- Библиотека и история чтения манги
- Горизонтальное, обратное, вертикальное чтение и вебтун
- Масштабирование, обрезка полей, предзагрузка и сохранение позиции
- Material You, AMOLED, русский и английский языки

Для сборки нужны JDK 21 и Android SDK 36. Gradle запускается через wrapper.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Для подписи в GitHub Actions задайте `FUYU_KEYSTORE_BASE64` и
`FUYU_KEY_PASSWORD`. Если alias отличается от `fuyu`, задайте
`FUYU_KEY_ALIAS`. Прежние `SAKURA_KEYSTORE_BASE64` и
`SAKURA_KEY_PASSWORD` тоже поддерживаются с alias `sakura`.
Приоритет у секретов Fuyu. Для публикации релиза ключ обязателен.

Идентификатор приложения — `dev.fuyu.app`. Fuyu устанавливается отдельно от
Sakura. Данные новелл не переносятся.

Ограничения источников и порядок сборки описаны в [README.md](README.md).
Лицензия и сведения об авторстве находятся в [LICENSE](LICENSE) и
[NOTICE](NOTICE).
