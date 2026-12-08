# Clarity InvestAI App

<img src="design/assets/clarity_app_mark.svg" width="64" alt="Знак Clarity">

Clarity помогает начинающему инвестору понять, как цена акции и собственная сделка меняют портфель. На Android можно изучить график, обсудить его с ИИ-помощником и проверить свою гипотезу на учебном счёте.

В автономном демо на Android 9 и новее доступны учебный портфель, рекомендации, графики и сделки. Подключённый режим добавляет серверный счёт и доступные рыночные данные.

[Сценарий защиты и ответы на вопросы](docs/DEFENSE_RU.md)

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
