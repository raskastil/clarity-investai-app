package ru.investnavigator.app.feature

import java.time.OffsetDateTime
import java.util.UUID

internal fun deviceAnswer(
    context: ChatContext, request: ChatRequest, mode: ExperienceMode, overview: Overview, now: OffsetDateTime,
    candles: CandleSeries?,
): ChatMessage {
    val evidence = mutableListOf<ChatEvidence>()
    val card: ChatCard
    val question: String
    val explanation: String
    if (context.kind == ChatContext.Kind.INSTRUMENT) {
        val asset = deviceAsset(context.instrumentId ?: throw FeatureFailure(400))
        val symbol = asset.instrument.symbol
        val quote = asset.quote()
        val previous = asset.previous.ru()
        val currency = if (asset.instrument.currency == "RUB") "₽" else "$"
        val pct = requireNotNull(quote.changePercent)
        val change = if (pct.toBigDecimal().signum() > 0) "+${pct.ru()}" else pct.ru()
        val window = if (asset.period == ChangePeriod.PREVIOUS_CLOSE) "к предыдущему закрытию" else "за 24 часа"
        val facts = "${asset.price.ru()} $currency, $change % $window"
        val day = fixtureTime.toLocalDate()
        evidence += ChatEvidence("quote", ChatEvidence.Kind.QUOTE, deviceSource,
            if (asset.period == ChangePeriod.PREVIOUS_CLOSE) ChatEvidence.Period.PREVIOUS_CLOSE else ChatEvidence.Period.ROLLING_24H,
            asset.instrument.id, day.minusDays(1), day, mapOf("price" to asset.price, "previous" to asset.previous))
        val until = request.sessionDate ?: day
        val range = request.chartRange ?: ChartRange.DAY
        val points = candles?.candles.orEmpty().filter {
            val date = it.sessionDate ?: it.timestamp.toLocalDate()
            date <= until && date > until.minusDays(range.days)
        }
        val chart = if (points.isEmpty()) "За выбранный период на устройстве нет свечей." else {
            val first = points.first()
            val last = points.last()
            evidence += ChatEvidence("chart", ChatEvidence.Kind.CANDLE, candles!!.source, ChatEvidence.Period.POINT_IN_TIME,
                asset.instrument.id, first.sessionDate, last.sessionDate, mapOf("open" to first.open, "close" to last.close))
            "На выбранном графике первая цена открытия — ${first.open.ru()} $currency, последняя цена закрытия — ${last.close.ru()} $currency."
        }
        val delay = request.text.contains("задерж", true) || request.text.contains("источник", true)
        explanation = when {
            delay -> "На устройстве сохранён учебный срез от 30 октября 2026 года. $symbol: $facts. Новые биржевые котировки требуют подключения."
            mode == ExperienceMode.PRO -> "$symbol · $facts. База сравнения — $previous $currency. $chart По этому срезу причину движения установить нельзя."
            else -> "$symbol · $facts. $chart График показывает изменение цены. Причину движения по одному графику установить нельзя."
        }
        card = ChatCard(ChatCard.Kind.QUOTE, "$symbol · ${asset.instrument.marketId}", facts, listOf("quote"))
        question = if (delay) "Объясни дневное изменение" else "Почему я вижу задержку?"
    } else {
        val value = overview.openValue
        val largest = overview.insights?.firstOrNull()?.text ?: "Открытых позиций пока нет."
        val facts = "Стоимость открытых позиций — ${value.amount.ru()} ${value.currency}."
        explanation = if (mode == ExperienceMode.PRO) "$facts $largest Реализованный результат — ${overview.realizedGain.amount.ru()} ${value.currency}."
            else "$facts $largest Чем выше доля одной позиции, тем сильнее её колебания влияют на портфель."
        evidence += ChatEvidence("portfolio", ChatEvidence.Kind.PORTFOLIO, deviceSource, ChatEvidence.Period.PRICED_ALLOCATION,
            null, null, null, mapOf("value" to value.amount, "currency" to value.currency))
        card = ChatCard(ChatCard.Kind.PORTFOLIO, "Основной портфель", facts, listOf("portfolio"))
        question = "Какая позиция сильнее всего влияет на портфель?"
    }
    return ChatMessage(UUID.randomUUID(), ChatMessage.Role.ASSISTANT, explanation, now, deviceSource, evidence,
        listOf(card), listOf("Встроенное объяснение · учебные данные на устройстве."), explanation, listOf(question))
}

private fun String.ru() = replace('.', ',').replace('-', '−')
