# Clarity InvestAI App

<img src="design/assets/clarity_app_mark.svg" width="64" alt="Знак Clarity">

Clarity помогает начинающему инвестору понять, как цена акции и собственная сделка меняют портфель. На Android можно изучить график, обсудить его с ИИ-помощником и проверить свою гипотезу на учебном счёте.

[Запустить демо на Android](#offline) · [Сценарий защиты и ответы на вопросы](docs/DEFENSE_RU.md)

## Что нужно для запуска

| Где показывать | Что подготовить | Как начать |
| --- | --- | --- |
| POCO X3 Pro или другой телефон с Android 9+ | Установленный доверенный APK Clarity 0.2.0 | Включите авиарежим, откройте Clarity и нажмите «Пропустить» на первом экране |
| Эмулятор Android Studio | Виртуальное устройство с API 28 или новее и тот же APK | Выберите «Пропустить» или пройдите настройку до «Демо без сети» |
| Своя сборка из исходников | JDK 17, Android SDK Platform 35, Build Tools 35.0.0 и Platform Tools | Соберите debug APK по командам ниже. Для первой загрузки зависимостей нужен интернет |
| Подключённый счёт | Запущенный сервис Clarity, доступный устройству, и сборка с его адресом | Войдите в счёт. Рыночные источники, общий рейтинг и внешняя модель зависят от конфигурации сервиса |

<a id="offline"></a>

## Запустить демо на Android

На чистой установке нажмите **значок Clarity**, затем **«Пропустить»**. Откроется портфель Lite с пятью учебными позициями. При выборе режима вручную завершите настройку кнопкой «Демо без сети». Графики, стакан, журнал, учебный рейтинг и встроенный ответ работают в авиарежиме при остановленном сервере. GitHub хранит исходный код приложения.

Для сборки скачайте и распакуйте исходники. В Android Studio через SDK Manager установите компоненты из таблицы и примите лицензии. Укажите каталог SDK в `ANDROID_HOME`, а JDK 17 в `JAVA_HOME`. Откройте терминал в папке с `gradlew`. Для установки по USB включите отладку и подтвердите компьютер на экране телефона.

**Windows PowerShell**

```powershell
.\gradlew.bat :api-client:check :android-app:testDebugUnitTest :android-app:assembleDebug
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& $adb devices
& $adb install -r .\android-app\build\outputs\apk\debug\android-app-debug.apk
```

**Bash**

```bash
bash gradlew :api-client:check :android-app:testDebugUnitTest :android-app:assembleDebug
"$ANDROID_HOME/platform-tools/adb" devices
"$ANDROID_HOME/platform-tools/adb" install -r android-app/build/outputs/apk/debug/android-app-debug.apk
```

Результат сборки — `android-app/build/outputs/apk/debug/android-app-debug.apk` (пакет `ru.investnavigator.app`, версия 0.2.0, код 2). Для установки из файла проверьте его контрольную сумму по памятке поставщика, откройте APK через «Файлы» и разрешите установку из этого источника на время установки. Если Android сообщает о несовместимой подписи, сохраните установленное приложение с его данными. Для обновления нужен APK с прежней подписью. Для репетиции своей сборки подойдёт отдельный эмулятор.

### Что показать в приложении

1. В портфеле найдите «Рекомендации ИИ» → «Что стоит проверить». Нажмите «Обновить рекомендации» и сверьте долю и дату оценки. На том же срезе появится отметка о прежних данных. Через «Разобрать портфель» задайте уточняющий вопрос.
2. Через «Мои активы» откройте Сбербанк и полный график SBER. Смените период и нажмите «Рекомендации» на полном графике. Перед покупкой и продажей можно открыть «Что проверить перед сделкой». На экране стакана сравните лучшие цены покупки и продажи и проследите за количеством заявок без касания экрана. Уровни SBER в автономном показе учебные.
3. На свежем счёте продайте 20 из 120 акций SBER по 260 ₽ с нулевой комиссией. Откройте журнал, закройте и снова запустите приложение в авиарежиме. Сверьте квитанцию (+400 ₽), остаток (100 акций) и стоимость открытых позиций (243 300 ₽ при тех же учебных ценах).

## Галерея Android

Снимки сделаны в Clarity 0.2.0 на Android-эмуляторе с учебным счётом. Каждый снимок открывается в полном размере.

<table>
  <tr>
    <td align="center"><a href="docs/screenshots/onboarding.png"><img src="docs/screenshots/onboarding.png" width="240" alt="Выбор Pro в онбординге. Под переключателем видны учебные свечи и аналитика."></a><br>Выбор режима Pro</td>
    <td align="center"><a href="docs/screenshots/portfolio.png"><img src="docs/screenshots/portfolio.png" width="240" alt="Демо-счёт Lite на 248 500 ₽ с распределением стоимости по типам активов."></a><br>Портфель Lite</td>
    <td align="center"><a href="docs/screenshots/chart.png"><img src="docs/screenshots/chart.png" width="240" alt="Полный график SBER в тёмном Pro с выбранным периодом, свечами и объёмом."></a><br>Свечной график SBER</td>
  </tr>
  <tr>
    <td align="center"><a href="docs/screenshots/market-depth.png"><img src="docs/screenshots/market-depth.png" width="240" alt="Учебный стакан SBER с продажами и покупками, спредом и временем наблюдения."></a><br>Учебный стакан SBER</td>
    <td align="center"><a href="docs/screenshots/chat.png"><img src="docs/screenshots/chat.png" width="240" alt="Разбор графика SBER на MOEX со встроенным ответом и полем ввода."></a><br>Вопрос о SBER</td>
    <td align="center"><a href="docs/screenshots/sale-receipt.png"><img src="docs/screenshots/sale-receipt.png" width="240" alt="Продажа 20 акций SBER по 260 ₽. Выручка 5 200 ₽ и реализованный результат +400 ₽."></a><br>Квитанция о продаже</td>
  </tr>
</table>

## Как устроен проект

Android-клиент написан на Kotlin и Jetpack Compose. График рисует TradingView Lightweight Charts 5.0.9 в локальном WebView. На устройстве журнал демо-сделок и переписка сохраняются в Preferences DataStore. Для подключённого режима Android использует Retrofit и модели из контракта OpenAPI.

[Технический разбор и навигация по коду](docs/DEFENSE_RU.md)
