# Clarity · сборка, запуск и защита

## Сборка и установка

Клонируйте `https://github.com/raskastil/clarity-investai-app.git`. Выполняйте команды в корне проекта. Нужны JDK 17, Android SDK Platform 35, Build Tools 35.0.0, Platform Tools и принятые лицензии SDK. Укажите `JAVA_HOME` и `ANDROID_HOME` для своей ОС. Gradle Wrapper загружает Gradle 8.11.1. Для локального сервера нужны Docker Compose v2, curl 7.71+ и Python 3. Первичная загрузка зависимостей и образов требует сети.

```bash
./gradlew :api-client:check :backend:check :android-app:testDebugUnitTest :android-app:assembleDebug
adb devices
adb install -r android-app/build/outputs/apk/debug/android-app-debug.apk
```

В Windows PowerShell используйте Windows JDK и SDK.

```powershell
.\gradlew.bat :api-client:check :backend:check :android-app:testDebugUnitTest :android-app:assembleDebug
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& $adb devices
& $adb install -r .\android-app\build\outputs\apk\debug\android-app-debug.apk
```

APK находится в `android-app/build/outputs/apk/debug/android-app-debug.apk`. Для нескольких устройств добавьте `-s СЕРИЙНЫЙ_НОМЕР` перед `install`. Для Windows-эмулятора используйте Windows adb. APK из WSL можно передать как Windows-путь через `wslpath -w`. Пакет приложения — `ru.investnavigator.app`, минимальная версия — Android 9. Установка поверх старой сборки сохраняет данные при совместимой версии и той же подписи. Используйте отдельный AVD для чистого старта.

## Сервер в Bash / WSL

```bash
bash scripts/clarity.sh start
bash scripts/clarity.sh status
bash scripts/clarity.sh logs api
bash scripts/clarity.sh smoke
bash scripts/clarity.sh stop
```

`start` собирает и запускает стек и ждёт Ktor. Успешная готовность — HTTP 200 и `{"status":"ok"}` на `/health/ready` после соединения с БД и миграций. `status` также выводит состояние контейнеров. `logs` принимает имя api, postgres, mailpit или ollama. `smoke` создаёт собственные демо-сессии, проверяет чат, график и запись сделки. Запускайте его на локальном учебном экземпляре. `stop` сохраняет том `postgres-data`. Следующий старт с тем же именем Compose-проекта использует ту же БД. Дополнительный профиль Ollama хранит файлы в `ollama-models`.

| Сервис | Адрес по умолчанию |
| --- | --- |
| API, описание и контракт | `http://127.0.0.1:18080/health/ready`, `/docs`, `/openapi.yaml` |
| PostgreSQL | `127.0.0.1:5432`, база и роль локального стенда `invest` |
| Mailpit | Панель `http://127.0.0.1:8025`, SMTP `127.0.0.1:1025` |

Нативные эквиваленты в PowerShell:

```powershell
docker compose config --quiet
docker compose up --build -d
curl.exe --fail --retry 30 --retry-all-errors --retry-delay 1 http://127.0.0.1:18080/health/ready
docker compose ps --all
docker compose logs --tail 100 api
$env:INVEST_SMOKE_URL = 'http://127.0.0.1:18080'
py -3 scripts/smoke-demo.py
docker compose stop
```

## Как Android находит API

Адрес API входит в сборку. После смены адреса пересоберите APK и установите его с `-r`. Заканчивайте базовый URL символом `/`.

- **Эмулятор Android Studio.** Стандартный debug APK обращается к `http://10.0.2.2:18080/`. Откройте в браузере эмулятора `http://10.0.2.2:18080/health/ready`. При использовании WSL проверьте готовность также через Windows `curl.exe` на 127.0.0.1.
- **Телефон по USB.** Включите USB-отладку, подтвердите компьютер на телефоне. Выполните `adb reverse tcp:18080 tcp:18080` и соберите `./gradlew :android-app:assembleDebug -PdemoApiUrl=http://127.0.0.1:18080/`. В браузере телефона откройте `http://127.0.0.1:18080/health/ready`. Для отключения туннеля выполните `adb reverse --remove tcp:18080`.
- **Телефон по Wi-Fi.** На хосте задайте его частный IPv4, например `export CLARITY_API_BIND=192.168.1.24 CLARITY_API_PORT=18080`. Подставьте адрес своего компьютера. Выполните `docker compose up -d api`, `docker compose port api 8080` и `bash scripts/clarity.sh status`. База и почта слушают loopback. Разрешите вход на порт API от телефона в частной сети. Проверьте в браузере телефона `http://192.168.1.24:18080/health/ready`. Соберите `./gradlew :android-app:assembleDebug -PdemoApiUrl=http://192.168.1.24:18080/` и установите этот APK. Чтобы вернуть локальный режим, выполните `unset CLARITY_API_BIND CLARITY_API_PORT`, затем `docker compose up -d api` и удалите временное правило брандмауэра.
- **Размещённый сервер.** Разместите Ktor за HTTPS-прокси с действительным сертификатом. Храните PostgreSQL и SMTP в частной сети. Откройте на телефоне `https://ВАШ-ДОМЕН/health/ready`. Для тестовой установки соберите `./gradlew :android-app:assembleDebug -PdemoApiUrl=https://ВАШ-ДОМЕН/`. Для выпуска выполните `./gradlew :android-app:assembleRelease -PhostedApiUrl=https://ВАШ-ДОМЕН/`, заменив домен действительным именем в ASCII. Подпишите release APK ключом владельца через Android Studio. При доступном размещённом API телефон работает через мобильную сеть или Wi-Fi.
- **Автономная защита.** На первом экране нажмите «Пропустить», чтобы открыть стандартный портфель Lite. Для выбора режима, риска и валюты пройдите шаги и нажмите «Демо без сети». Приложение хранит позиции, сделки, настройки и переписку на устройстве. График и стакан используют учебные данные, ответ ИИ формируется на устройстве. У автономного рейтинга учебные соседи. Синхронизация аккаунта и общий рейтинг требуют сервера.

## Первый вход и пять минут защиты

Для нового демо выберите опыт, посмотрите Lite и Pro, выберите риск и откройте демо-портфель. «Пропустить» ведёт к стандартному демо. Повторный сценарий открывается через «Профиль» → «Пройти онбординг заново». Отмена возвращает сохранённые настройки. Регистрация и восстановление используют почтовый код, на локальном стенде письмо приходит в Mailpit. Для «Демо-проверки» используйте учебный образец.

| Время | Действие | Что показать |
| --- | --- | --- |
| 0:00–0:40 | Выбрать режим, открыть демо | Линия Lite, свечи Pro, один счёт |
| 0:40–1:20 | Портфель → Мои активы → SBER | Пять позиций на 248 500 ₽, 120 акций SBER |
| 1:20–2:10 | Открыть полный график и стакан | Период, предыдущая цена, источник, две стороны учебного стакана |
| 2:10–2:55 | Из SBER нажать «Спросить ИИ» | Вопрос с контекстом, дата и основание ответа |
| 2:55–4:10 | Продать 20 по 260 ₽ без комиссии, открыть журнал, профиль и рейтинг | 5 200 ₽ выручки, +400 ₽ прибыли, 100 акций, открытые позиции на 243 300 ₽ |
| 4:10–5:00 | Перейти в IDE и открыть GitHub | `ClarityApp.kt`, `CandleChart.kt`, `PortfolioStore.kt` и `openapi/openapi.yaml` |

Начните с нового демо. При неизменных ценах продажа уменьшает стоимость открытых позиций на сумму проданных акций. Себестоимость 20 акций составляет 4 800 ₽. Для этой продажи доходность равна 400 / 4 800 × 100 ≈ +8,33 %. Месячная выборка учитывает дату исполнения. Перед показом откройте эти файлы и страницу репозитория в IDE и браузере. В семиминутном слоте остаются две минуты на вопросы.

## Рыночные источники и ИИ

`MARKET_DATA_MODE=synthetic` включает учебный набор. Контрольный срез — 30 октября 2026 года, 18:40 МСК. В режиме `live` подключённые аккаунты могут использовать разрешённые источники. Для MOEX отдельно задаются `MARKET_MOEX_QUOTES` и `MARKET_MOEX_HISTORY` при наличии прав. Для криптовалют — `MARKET_KRAKEN`, для курсов Банка России — `MARKET_CBR`. Стакан имеет отдельный маршрут `/v1/instruments/{instrumentId}/order-book`. Учебный стакан SBER синтетический. Для подключённого SBER требуется разрешённый источник глубины. Для поддерживаемых BTC/USD и ETH/USD включается `MARKET_KRAKEN_DEPTH=true`. Смотрите статус и время наблюдения каждого набора.

По умолчанию Ktor формирует ответ по доступным данным. Для внешней модели внесите значения в секреты сервиса **api** в панели хостинга или в игнорируемый Git файл **.env рядом с compose.yaml** на сервере. В Linux ограничьте доступ к файлу через `chmod 600 .env`. В APK вводится только адрес Ktor.

| Переменная | Значение |
| --- | --- |
| `ASSISTANT_PROVIDER` | `openai-compatible` для удалённой модели, `deterministic` для встроенного ответа |
| `ASSISTANT_PROVIDER_BASE_URL` | Совместимый HTTPS-префикс провайдера. Сервер добавляет `chat/completions` |
| `ASSISTANT_PROVIDER_MODEL` | Точный идентификатор доступной аккаунту модели из кабинета провайдера |
| `ASSISTANT_PROVIDER_API_KEY` | Ключ из менеджера секретов провайдера |
| `ASSISTANT_REMOTE_OWNER_IDS` | UUID разрешённых зарегистрированных тестовых аккаунтов, через запятую |
| `ASSISTANT_PROVIDER_TIMEOUT_MS` | Бюджет одного вызова, по умолчанию 1200 мс, допустимы 100–2000 мс |

После настройки выполните `docker compose up -d api`. Демо использует встроенный ответ. Для удалённой модели войдите в разрешённую учётную запись и задайте вопрос о SBER с доступной историей. Для передачи агрегатов портфеля нужно отдельное согласие в профиле. Провайдер выбирает подтверждённую формулировку по ссылкам на данные, русский ответ формирует Ktor. При недоступности модели остаётся детерминированный ответ.

Проверьте режим демо командой `python3 scripts/smoke-assistant.py --demo --url http://127.0.0.1:18080`. На проверенном стенде Ktor вернул русский ответ с `DETERMINISTIC / DISABLED`. Для своего размещённого API выполните `python3 scripts/smoke-assistant.py --url https://ВАШ-ДОМЕН --require-model` и введите в скрытом приглашении токен разрешённой тестовой сессии Clarity. Скрипт проверяет `OPENAI_COMPATIBLE / READY`, выводит режим и наличие русского ответа. Ключ провайдера остаётся на сервере. `FALLBACK` указывает на резервный ответ, `NOT_ENTITLED` — на ограничение доступа, `NO_EVIDENCE` — на отсутствие подтверждающих данных.

В контрольном запуске на выделенном эмуляторе API 37 приложение прошло автономную продажу при отключённых Wi-Fi, мобильной сети и остановленном Ktor. После перезапуска на счёте остались 100 SBER, 243 300 ₽ в открытых позициях и реализованный результат +400 ₽. В отдельной проверке через Ktor Kraken вернул 10 уровней с каждой стороны BTC/USD, подключённый стакан SBER показал отсутствие разрешения на глубину. Временная привязка API к частному IPv4 WSL прошла проверку готовности и была возвращена на `127.0.0.1`. Для показа в аудитории отдельно проверьте доступ с её сети и физического телефона. Для запуска автономного демо достаточно установленного APK.

## Проверка тестовой записи в PostgreSQL

Работайте в приватном терминале на хосте. Возьмите UUID собственного тестового владельца из `GET /v1/me` (в новом демо также из `profile.id` ответа на создание сессии). Для проверки регистрации до первого входа можно найти UUID по адресу **только своего тестового ящика**. Откройте psql:

```bash
docker compose exec postgres psql -X -v ON_ERROR_STOP=1 -U invest -d invest
```

```sql
BEGIN READ ONLY;
\set test_email 'clarity-rehearsal@example.test'
SELECT id, owner_type, created_at, email_verified_at IS NOT NULL AS verified
FROM demo_owner
WHERE owner_type = 'REGISTERED' AND email = :'test_email';
ROLLBACK;
```

Ноль строк означает, что записи по указанному адресу нет. Для проверки конкретного портфеля подставьте его UUID вместо примера. Текущие количества восстанавливаются по журналу. Таблица стартовых позиций описывает исходный набор.

```sql
BEGIN READ ONLY;
SET LOCAL TIME ZONE 'UTC';
\set test_owner '00000000-0000-4000-8000-000000000001'
SELECT id, owner_type, mode, base_currency, created_at
FROM demo_owner WHERE id = :'test_owner'::uuid;

SELECT instrument_id,
       SUM(CASE side WHEN 'BUY' THEN quantity ELSE -quantity END) AS units
FROM portfolio_transaction WHERE owner_id = :'test_owner'::uuid
GROUP BY instrument_id
HAVING SUM(CASE side WHEN 'BUY' THEN quantity ELSE -quantity END) > 0
ORDER BY instrument_id;

SELECT instrument_id, side, quantity, unit_price, currency, fee,
       executed_at, original_response #>> '{realizedGain,amount}' AS result,
       original_response #>> '{realizedGain,currency}' AS result_currency
FROM portfolio_transaction
WHERE owner_id = :'test_owner'::uuid AND side = 'SELL'
ORDER BY executed_at DESC, executed_submicro DESC, ledger_order DESC
LIMIT 5;
ROLLBACK;
```

Контрольная продажа даёт `MOEX:TQBR:SBER | SELL | 20 | 260 | RUB | 0`, время исполнения в UTC и результат из сохранённого ответа API — `400.00 RUB`. После одного такого исполнения остаток SBER равен 100. В `logs api` видны версия миграций Flyway, запуск Ktor и внутренний адрес прослушивания. Принятую сделку подтверждают журнал и запрос по владельцу. Для разбора ошибки API сохраните HTTP-код и `X-Request-ID`. Оставляйте токены, почтовые коды и личные данные в приватном терминале.

## Если показ прервался

| Симптом | Проверка и восстановление |
| --- | --- |
| API недоступен | Проверьте `status`, затем `logs api` и `logs postgres`. Включите Docker Desktop и интеграцию нужного дистрибутива WSL. |
| Порт занят | Проверьте `docker compose ps` и `docker compose port api 8080`. Используйте свободный порт хоста, тот же порт в APK и адресе проверки. |
| Телефон не видит Ktor | Проверьте готовность по выбранному маршруту в браузере телефона. У USB посмотрите `adb reverse --list`. У Wi-Fi проверьте интерфейс привязки и доступ из сети телефона. |
| Почта или вход | В локальном Mailpit проверьте последнее письмо на свой тестовый адрес. Подтвердите почту или запросите новый код восстановления. Проверьте адрес API сборки. |
| Пропущен первый вход | Откройте «Профиль» → «Пройти онбординг заново». |
| Нет нового графика или уровней | Проверьте площадку, период, источник и время наблюдения. Дневная история учебного набора фиксирована. При недоступной подписке MOEX для показа глубины откройте учебный SBER. |
| Нет ответа внешней модели | Сверьте статус ответа, разрешение UUID, согласие для портфеля, фактическое имя модели, квоту и тайм-аут. После исправления перезапустите сервис api с новым окружением. |
