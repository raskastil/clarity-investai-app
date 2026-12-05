# Clarity InvestAI App

<img src="design/assets/clarity_app_mark.svg" width="64" alt="Знак Clarity">

Clarity помогает начинающему инвестору понять, как цена акции и собственная сделка меняют портфель. На Android можно изучить график, обсудить его с ИИ-помощником и проверить свою гипотезу на учебном счёте.

## От первого входа до результата

1. Выберите Lite для линейного графика и коротких пояснений или Pro для свечей и объёмов. Оба режима работают с одним портфелем.
2. Откройте демо-счёт. В портфеле на 248 500 ₽ есть акции Сбербанка и ВТБ, BTC, ETH и вымышленный фонд «Билби».
3. В «Моих активах» выберите SBER. Сравните цену с предыдущим закрытием, откройте стакан и задайте вопрос через «Спросить ИИ». В ответе можно проверить период и источник.
4. Продайте 20 акций по 260 ₽ без комиссии. В журнале появится продажа на 5 200 ₽ с прибылью +400 ₽. Останется 100 акций SBER, а стоимость всех открытых позиций составит 243 300 ₽ при тех же ценах.

## Галерея Android

Опубликованные экраны учебной сборки. Каждый снимок открывается в полном размере.

<table>
  <tr>
    <td align="center"><a href="docs/screenshots/onboarding.png"><img src="docs/screenshots/onboarding.png" width="240" alt="Выбор опыта и режима"></a><br>Выбор опыта и режима</td>
    <td align="center"><a href="docs/screenshots/portfolio.png"><img src="docs/screenshots/portfolio.png" width="240" alt="Учебный портфель"></a><br>Учебный портфель</td>
    <td align="center"><a href="docs/screenshots/chart.png"><img src="docs/screenshots/chart.png" width="240" alt="Полный график инструмента"></a><br>Полный график инструмента</td>
  </tr>
  <tr>
    <td align="center"><a href="docs/screenshots/market-depth.png"><img src="docs/screenshots/market-depth.png" width="240" alt="Учебный биржевой стакан"></a><br>Учебный биржевой стакан</td>
    <td align="center"><a href="docs/screenshots/chat.png"><img src="docs/screenshots/chat.png" width="240" alt="Разбор инструмента в чате"></a><br>Разбор инструмента в чате</td>
    <td align="center"><a href="docs/screenshots/sale-receipt.png"><img src="docs/screenshots/sale-receipt.png" width="240" alt="Результат учебной продажи"></a><br>Результат учебной продажи</td>
  </tr>
</table>

## Как устроен проект

| Часть | Реализация |
| --- | --- |
| Android | Kotlin 2.1.21, Jetpack Compose, Android 9+ |
| График | TradingView Lightweight Charts 5.0.9 в локальном WebView |
| Клиент и API | Retrofit 2.11, общий контракт OpenAPI, Ktor 3.1.3 |
| Хранение | PostgreSQL 18.6, миграции Flyway 11.20.2 |
| Помощник | Сервер выбирает подтверждённые данные для ответа. Подключение совместимой модели настраивает оператор. |

Все сделки учебные. Свечи поступают из набора данных Clarity или подключённого источника. Стакан SBER в демо синтетический. В подключённом режиме подписи источника, времени и задержки помогают оценить актуальность данных. Учётные записи, журнал и история серверного чата хранятся в PostgreSQL.

[Сборка APK, запуск и сценарий защиты](INSTRUCTIONS.md) · [Контракт API](openapi/openapi.yaml) · [Браузерный прототип](design/README.md)
