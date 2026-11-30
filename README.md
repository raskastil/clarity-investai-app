# Clarity

Учебное Android-приложение на русском языке с портфелем, рыночными данными
и ИИ-помощником. Учебные сделки записываются в журнал. При установке поверх
совместимой сборки Android сохраняет данные приложения `ru.investnavigator.app`.

## Скриншоты Clarity

На снимках показан демо-счёт с учебными данными.

<table>
  <tr>
    <td align="center">
      <a href="docs/qa/clarity/01-onboarding-lite.png"><img src="docs/qa/clarity/01-onboarding-lite.png" width="240" alt="Настройка Lite с линейным графиком"></a><br>
      Настройка Lite с линейным графиком
    </td>
    <td align="center">
      <a href="docs/qa/clarity/02-onboarding-pro.png"><img src="docs/qa/clarity/02-onboarding-pro.png" width="240" alt="Настройка Pro со свечным графиком"></a><br>
      Настройка Pro со свечным графиком
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/qa/clarity/03-demo-portfolio.png"><img src="docs/qa/clarity/03-demo-portfolio.png" width="240" alt="Учебный портфель в режиме Lite"></a><br>
      Учебный портфель в режиме Lite
    </td>
    <td align="center">
      <a href="docs/qa/clarity/04-demo-holdings.png"><img src="docs/qa/clarity/04-demo-holdings.png" width="240" alt="Активы учебного портфеля и позиция SBER"></a><br>
      Активы учебного портфеля и позиция SBER
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/qa/clarity/05-sber-chart-lite.png"><img src="docs/qa/clarity/05-sber-chart-lite.png" width="240" alt="Полный линейный график SBER за три месяца"></a><br>
      Полный линейный график SBER за три месяца
    </td>
    <td align="center">
      <a href="docs/qa/clarity/06-sber-context-chat.png"><img src="docs/qa/clarity/06-sber-context-chat.png" width="240" alt="Разбор SBER в чате с контекстом графика"></a><br>
      Разбор SBER в чате с контекстом графика
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/qa/clarity/08-demo-profile.png"><img src="docs/qa/clarity/08-demo-profile.png" width="240" alt="Учебный профиль с повторным онбордингом"></a><br>
      Учебный профиль с повторным онбордингом
    </td>
    <td align="center">
      <a href="docs/qa/clarity/07-sber-chart-pro.png"><img src="docs/qa/clarity/07-sber-chart-pro.png" width="240" alt="Полный свечной график SBER в режиме Pro"></a><br>
      Полный свечной график SBER в режиме Pro
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/qa/clarity/10-sber-demo-order-book.png"><img src="docs/qa/clarity/10-sber-demo-order-book.png" width="240" alt="Учебный стакан SBER с ценами и объёмом"></a><br>
      Учебный стакан SBER с ценами и объёмом
    </td>
    <td align="center">
      <a href="docs/qa/clarity/09-demo-trade-review.png"><img src="docs/qa/clarity/09-demo-trade-review.png" width="240" alt="Проверка учебной продажи 20 акций SBER"></a><br>
      Проверка учебной продажи 20 акций SBER
    </td>
  </tr>
</table>

## Первый запуск

1. Выберите опыт, режим Lite или Pro, уровень риска и предпочтения по рынкам.
   После настройки нажмите «Попробовать демо» или «Войти».
2. В демо откройте «Портфель» → «Мои активы» → SBER. Изучите график и
   нажмите «Спросить ИИ». В диалоге появится вопрос «Что произошло с акциями
   Сбербанка сегодня? Объясни, что показывает график.» Проверьте источники
   ответа.
3. В профиле переключите режим на Pro и вернитесь к SBER для просмотра
   свечей и дополнительных показателей. В режиме Lite график линейный.
4. Продайте 20 акций SBER по 260 ₽ с нулевой комиссией. Проверьте
   100 оставшихся акций, стоимость открытых позиций 243 300 ₽ и
   реализованный результат +400 ₽ в журнале. После перезапуска снова
   откройте портфель и журнал.
5. Для отдельного учебного аккаунта выберите «Войти» → «Зарегистрироваться».
   В локальной установке скопируйте код из Mailpit и подтвердите почту.
   Аккаунт начинает с пустого портфеля. «Забыли пароль?» отправляет новый
   почтовый код для восстановления доступа.
   Отдельный сценарий «Демо-проверка» открывает выбранное фото или учебный
   образец только на устройстве.

## Быстрый запуск в WSL или Linux

Понадобятся JDK 17, Docker Compose v2 и Python 3 для проверки API. Для Android
установите SDK Platform 35, Build Tools 35.0.0 и Platform Tools. Укажите
`JAVA_HOME` и `ANDROID_HOME`, либо укажите SDK в `local.properties`.
Минимальная версия Android — 9 (API 28). Gradle Wrapper закрепляет Gradle 8.11.1.
Сборка использует AGP 8.9.2 и Kotlin 2.1.21.

```bash
docker compose config --quiet
docker compose up --build -d
curl --fail --retry 10 --retry-connrefused http://127.0.0.1:18080/health/ready
INVEST_SMOKE_URL=http://127.0.0.1:18080 python3 scripts/smoke-demo.py
./gradlew :api-client:check :backend:check :android-app:testDebugUnitTest :android-app:assembleDebug
```

| Сервис | Адрес на хосте |
| --- | --- |
| Ktor API | `http://127.0.0.1:18080` |
| Swagger UI | `http://127.0.0.1:18080/docs` |
| Контракт OpenAPI | `http://127.0.0.1:18080/openapi.yaml` |
| PostgreSQL 18.6 | `127.0.0.1:5432` |
| Mailpit 1.24.2 | `http://127.0.0.1:8025`, SMTP `127.0.0.1:1025` |

Для эмулятора, запущенного в Linux, выполните
`adb install -r android-app/build/outputs/apk/debug/android-app-debug.apk`.
Эмулятор обращается к API по `http://10.0.2.2:18080/`.

Для WSL-сборки используйте Linux JDK и SDK. Если эмулятор запущен в Windows,
устанавливайте APK через Windows ADB. Для нестандартного расположения SDK укажите путь к adb.exe.

```bash
adb_win="$(wslpath -u "$(powershell.exe -NoProfile -Command '$env:LOCALAPPDATA' | tr -d '\r')")/Android/Sdk/platform-tools/adb.exe"
apk_win=$(wslpath -w "$PWD/android-app/build/outputs/apk/debug/android-app-debug.apk")
"$adb_win" devices
"$adb_win" -s emulator-5554 install -r "$apk_win"
```

Для другого локального порта добавьте при сборке
`-PdemoApiUrl=http://10.0.2.2:18081/` и запустите API с
`INVEST_PORT=18081`. Для устройства с USB-отладкой соберите с
`-PdemoApiUrl=http://127.0.0.1:18080/` и выполните `adb reverse tcp:18080 tcp:18080`
на хосте с доступом к API.

## Быстрый запуск в Windows PowerShell

Используйте JDK 17, Windows Android SDK и Docker Desktop с Linux containers.
Укажите Windows-пути в `JAVA_HOME` и `ANDROID_HOME`. Для сборки из Windows
удобно хранить исходники на диске Windows.

```powershell
docker compose config --quiet
docker compose up --build -d
curl.exe --fail --retry 10 --retry-connrefused http://127.0.0.1:18080/health/ready
$env:INVEST_SMOKE_URL = 'http://127.0.0.1:18080'
py -3 scripts/smoke-demo.py
.\gradlew.bat :api-client:check :backend:check :android-app:testDebugUnitTest :android-app:assembleDebug
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
$apk = (Resolve-Path '.\android-app\build\outputs\apk\debug\android-app-debug.apk').Path
& $adb devices
& $adb -s emulator-5554 install -r $apk
```

В Swagger UI вызовите `POST /v1/demo/sessions` с режимом `BEGINNER` (Lite)
или `PRO`, затем вставьте `accessToken` через **Authorize**. Swagger UI и
TradingView Lightweight Charts используют ресурсы из локальной поставки.

## Локальный API без Docker

Создайте отдельную базу и роль в PostgreSQL. Запустите Mailpit на loopback,
если требуется проверить аккаунты. Следующая команда собирает API без Android SDK.

```bash
./gradlew -PbackendOnly=true :backend:installDist
INVEST_PORT=18080 INVEST_JDBC_URL=jdbc:postgresql://127.0.0.1:55432/invest \
  INVEST_DB_USER=invest INVEST_DB_PASSWORD=invest-local-only \
  INVEST_SMTP_HOST=127.0.0.1 INVEST_SMTP_PORT=1025 \
  INVEST_SMTP_SECURITY=PLAIN INVEST_SMTP_FROM=clarity@example.test \
  backend/build/install/backend/bin/backend
```

В PowerShell задайте эти переменные через `$env:ИМЯ = "значение"` и запустите
`backend\build\install\backend\bin\backend.bat`. Flyway применяет миграции
на старте. Без `INVEST_SMTP_HOST` выдача почтовых кодов отключена. При
необходимости укажите `INVEST_HOST` и `INVEST_PORT`. Compose хранит аккаунты,
портфели и диалоги в томе PostgreSQL.

## Источники данных и параметры размещения

`MARKET_DATA_MODE=synthetic` действует по умолчанию для демо и аккаунтов.
Дата среза — 30 октября 2026 в 18:40 МСК (`2026-10-30T15:40:00Z`).
В новом демо пять позиций с общей стоимостью 248 500 ₽ и нереализованным
результатом +24 500 ₽ (+10,94 %).
В API метка `SNAPSHOT` соответствует статусу DEMO и отображается как
«Демо-данные». Другие состояния — `FRESH`, `DELAYED`, `STALE` и
`UNAVAILABLE`. Размер сделки вводится в единицах инструмента. Например,
у учебного SBER шаг 10 акций.

`MARKET_DATA_MODE=live` позволяет подключать источники для аккаунтов. Демо
продолжает использовать учебный срез. При отказе источника API сообщает
состояние данных. Kraken и Банк России включаются отдельно через
`MARKET_KRAKEN=true` и `MARKET_CBR=true`. Возможности MOEX ISS доступны
через `MARKET_MOEX_QUOTES=true` и `MARKET_MOEX_HISTORY=true` при подтверждённом
праве использования и доступе к источнику.

`GET /v1/instruments/{instrumentId}/order-book` возвращает снимок стакана L2.
В демо-сессии SBER получает синтетические уровни, меняющиеся каждые пять секунд.
Для подключённого аккаунта стакан MOEX требует подписки. При
`MARKET_DATA_MODE=live` и `MARKET_KRAKEN_DEPTH=true` доступен публичный
Kraken Spot REST для BTC/USD и ETH/USD. `observedAt` хранит время получения
снимка сервером в UTC. Каждый ответ содержит до 20 уровней с каждой стороны.

Ассистент по умолчанию строит ответы на сервере из проверенных источников.
`ASSISTANT_PROVIDER=ollama` использует локальный Ollama, а
`ASSISTANT_PROVIDER=openai-compatible` использует настроенный HTTPS-адрес.
Для них задаются `ASSISTANT_PROVIDER_MODEL` и `ASSISTANT_PROVIDER_BASE_URL`.
Для удалённого провайдера сервер задаёт `ASSISTANT_REMOTE_OWNER_IDS`, список
UUID с правом на доступ. Передача допустимых агрегатов портфеля требует
согласия в профиле. При сбое модели используется встроенный ответ.

Локальный профиль Compose для Ollama отключён по умолчанию. Чтобы его включить,
скопируйте [`.env.example`](.env.example) в `.env` и задайте следующие значения.

```dotenv
ASSISTANT_PROVIDER=ollama
ASSISTANT_PROVIDER_MODEL=qwen2.5:1.5b
ASSISTANT_PROVIDER_BASE_URL=http://127.0.0.1:11434
```

```sh
docker compose --profile ollama up --build -d
docker compose --profile ollama exec ollama ollama pull qwen2.5:1.5b
```

Этот образ Ollama использует сетевой namespace API. Для обоих контейнеров
модель доступна по `127.0.0.1:11434`. С хоста используйте
`docker compose --profile ollama exec ollama`. Если API также запущен вне
Compose, запустите Ollama на том же хосте с `OLLAMA_HOST=127.0.0.1:11434`.
Модель поддерживает русский язык. [Описание модели](https://ollama.com/library/qwen2.5%3A1.5b).

Для размещения за пределами локальной машины публикуйте API через HTTPS
reverse proxy, задайте отдельные пароли базы и используйте SMTP TLS или
STARTTLS. PostgreSQL и почтовую панель оставьте в закрытой сети. Пароли
в Compose предназначены для локальной разработки. Debug APK использует
локальный HTTP, для размещённого API требуется клиент с HTTPS-конфигурацией.

[Контракт OpenAPI](openapi/openapi.yaml) используется для Kotlin Retrofit и
выдаётся сервером по `/openapi.yaml`. Проверки и ограничения среды описаны
в [журнале реализации](docs/implementation-status.md).
Автономный браузерный прототип доступен в [каталоге design](design/README.md).
