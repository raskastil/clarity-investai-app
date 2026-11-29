# ИнвестНавигатор

Учебное Android-приложение на русском языке. Демо открывает портфель из четырёх
позиций. В карточке SBER доступны график и вопрос учебному ассистенту. Котировка,
дневные свечи и ответ используют синтетический снимок от
`2026-10-30T15:40:00Z` (18:40 МСК). Режим «Новичок» показывает линию цен
закрытия, а «Профи» показывает дневные свечи. Режим оформления соответствует
настройке системы. Под графиком можно раскрыть текстовые данные.

## Подготовка

- JDK 17. Проверено на Zulu 17.0.15+6. В CI и образе закреплён Temurin 17.0.15+6.
- Gradle Wrapper 8.11.1, Android Gradle Plugin 8.9.2 и Kotlin 2.1.21.
- Android SDK Platform 35 и Build Tools 35.0.0. Укажите `ANDROID_HOME` либо
  локальный `sdk.dir` в `local.properties`. Минимальная версия Android — 9 (API 28).
- Docker Compose для локального стека либо отдельный PostgreSQL 18 для запуска API
  без контейнеров.

## API и база данных

```bash
docker compose up --build -d
curl --fail --retry 10 --retry-connrefused http://127.0.0.1:8080/health/ready
python3 scripts/smoke-demo.py
```

| Сервис | Адрес на хосте |
| --- | --- |
| Ktor API | `http://127.0.0.1:8080` |
| Интерактивный Swagger UI | `http://127.0.0.1:8080/docs` |
| Исходный контракт | `http://127.0.0.1:8080/openapi.yaml` |
| PostgreSQL | `127.0.0.1:5432` |
| Mailpit | `http://127.0.0.1:8025` (SMTP `127.0.0.1:1025`) |

В Swagger UI вызовите `POST /v1/demo/sessions` с режимом `BEGINNER` или `PRO`,
затем вставьте `accessToken` через **Authorize**. Документация и TradingView
Lightweight Charts загружают JS из локальной поставки. В демо сетевые вызовы
Android идут к локальному API. Ссылка атрибуции TradingView открывается
в системном браузере по нажатию.

Без Docker создайте базу и роль в своём локальном PostgreSQL, затем запустите API:

```bash
./gradlew -PbackendOnly=true :backend:installDist
INVEST_JDBC_URL=jdbc:postgresql://127.0.0.1:55432/invest \
  INVEST_DB_USER=invest INVEST_DB_PASSWORD=invest-local-only \
  backend/build/install/backend/bin/backend
```

Миграции Flyway выполняются при запуске. Проба `/health/ready` проверяет
подключение и наличие начальных данных. Используйте `INVEST_PORT`, чтобы
изменить порт API. Compose по умолчанию сохраняет сессии, портфели и диалоги
в именованном томе PostgreSQL. Mailpit подготовлен для этапа регистрации.

## Android и установка

```bash
./gradlew :api-client:check :backend:check :android-app:assembleDebug
adb install -r android-app/build/outputs/apk/debug/android-app-debug.apk
```

Эмулятор использует `http://10.0.2.2:8080/` для обращения к loopback хоста.
Для устройства с USB-отладкой соберите APK для loopback устройства и настройте
перенаправление через тот же хост, на котором доступен API:

```bash
./gradlew -PdemoApiUrl=http://127.0.0.1:8080/ :android-app:assembleDebug
adb reverse tcp:8080 tcp:8080
adb install -r android-app/build/outputs/apk/debug/android-app-debug.apk
```

В WSL для Linux-сборки укажите Linux JDK 17 и Linux SDK. Windows SDK содержит
другие исполняемые файлы. Для установленного в Windows эмулятора используйте
Windows ADB по полному пути. Локальный скрипт запуска API использует IPv4,
чтобы WSL перенаправляла `127.0.0.1:8080` в Windows.

```bash
adb_win="$(wslpath -u "$(powershell.exe -NoProfile -Command '$env:LOCALAPPDATA' | tr -d '\r')")/Android/Sdk/platform-tools/adb.exe"
apk_win=$(wslpath -w "$PWD/android-app/build/outputs/apk/debug/android-app-debug.apk")
"$adb_win" devices
"$adb_win" -s emulator-5554 install -r "$apk_win"
```

Для сборки в Windows используйте `gradlew.bat`, Windows SDK
(`C:\Users\Artem Vekshin\AppData\Local\Android\Sdk`) и JDK 17 как Gradle JDK.
Установленный JBR 25 в `C:\Program Files\Android\Android Studio\jbr`
слишком новый для Gradle 8.11.1.

## Контракт и границы

Источником для Retrofit-клиента и выдачи `/openapi.yaml` служит один и тот же
[контракт OpenAPI](openapi/openapi.yaml). Даты API используют UTC,
валюты — ISO 4217, денежные суммы, курсы и количества передаются десятичными
строками. Ответы содержат `X-Request-ID`. Демо-токен ограничен своим владельцем.

Профили, каталог, портфель, ассистент и Android имеют отдельные пакеты. Состояние
реализации и проверки записаны в [журнале](docs/implementation-status.md).
Зарезервированные операции помечены `x-implementation-status: planned`
и возвращают `501` после требуемой проверки токена.

- [Документация генератора Kotlin](https://openapi-generator.tech/docs/generators/kotlin/).
- [TradingView Lightweight Charts 5.0](https://tradingview.github.io/lightweight-charts/docs/5.0).
