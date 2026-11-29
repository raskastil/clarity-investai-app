package ru.investnavigator.backend.assistant.full

import java.math.BigDecimal

internal const val ASSISTANT_CANDLE_LIMIT = 7

internal fun marketDraft(id: String, quote: AssistantQuote?, series: AssistantCandleSeries?): AssistantDraft {
    val quoteSection = quote?.section(id)
    val candleSection = series?.section(id)
    val warnings = buildList {
        if (quoteSection == null) add("Котировка недоступна или не прошла проверку.")
        else {
            quote?.source?.freshnessWarning()?.let(::add)
            if ("changePercent" !in quoteSection.evidence!!.values) add("Данных для сравнения котировки за сопоставимый период недостаточно.")
        }
        if (candleSection == null) add("Нет доступной сводки завершённых дневных свечей.")
        else series?.source?.freshnessWarning()?.let(::add)
    }.distinct()
    val context = if (quoteSection != null || candleSection != null) {
        "Котировка и свечи описывают движение цены. Для объяснения его причин нужны данные о событиях компании и рынка."
    } else {
        "Для разбора движения цены нужны проверяемая котировка или завершённые свечи."
    }
    return AssistantDraft(
        sections = listOfNotNull(quoteSection, candleSection, AssistantSection("LIMITS", context)),
        warnings = warnings,
        questions = if (quoteSection == null && candleSection == null) listOf("Объяснить, как читать котировку и свечи?") else emptyList(),
        status = if (warnings.isEmpty()) AssistantAnswerStatus.COMPLETE else AssistantAnswerStatus.DEGRADED,
        providerInputAllowed = true,
    )
}

private fun AssistantQuote.section(id: String): AssistantSection? {
    val amount = price ?: return null
    if (instrumentId != id || !source.usable() || !amount.valid(positive = true)) return null
    val baseline = previousClose?.takeIf {
        changePeriod == AssistantChangePeriod.PREVIOUS_CLOSE && it.currency == amount.currency && it.valid(positive = true)
    }
    val movement = changePercent?.takeIf {
        changePeriod != null && it.bounded() && it >= BigDecimal(-100) &&
            (baseline == null || (it - percent(amount.amount - baseline.amount, baseline.amount)).abs() <= BigDecimal("0.02"))
    }
    val values = buildMap {
        put("amount", amount.amount.plain())
        put("currency", amount.currency)
        if (baseline != null) put("previousClose", baseline.amount.plain())
        if (movement != null) put("changePercent", movement.plain())
    }
    val period = if (movement != null || baseline != null) checkNotNull(changePeriod).name else "POINT_IN_TIME"
    val evidence = source.evidence("quote", "QUOTE", period, id, values = values)
    val display = buildString {
        append("Котировка ${id.substringAfterLast(':')} — ${amount.ru()}.")
        if (movement != null) {
            val comparison = when (changePeriod) {
                AssistantChangePeriod.PREVIOUS_CLOSE -> "к предыдущему закрытию"
                AssistantChangePeriod.ROLLING_24H -> "за скользящие сутки"
                null -> error("A change requires a period")
            }
            append(" Изменение ${movement.signedPercent()} ${comparison}.")
        }
        if (baseline != null) append(" Предыдущее закрытие — ${baseline.ru()}.")
    }
    return AssistantSection(
        "QUOTE", display, evidence,
        AssistantCard("QUOTE", "Котировка ${id.substringAfterLast(':')}", amount.ru(), listOf(evidence.id)),
        values + ("period" to period),
    )
}

private fun AssistantCandleSeries.section(id: String): AssistantSection? {
    if (instrumentId != id || !source.usable() || candles.size > ASSISTANT_CANDLE_LIMIT ||
        !AssistantMoney(BigDecimal.ONE, currency).valid()
    ) return null
    val completed = candles.filter { it.complete && it.asOf <= source.timestamp }
        .sortedBy { it.sessionDate }
    if (completed.isEmpty() || completed.zipWithNext().any { (first, second) ->
            first.sessionDate == second.sessionDate || first.asOf >= second.asOf
        } || completed.any {
            !it.low.bounded() || !it.high.bounded() || !it.close.bounded() ||
                it.low.signum() <= 0 || it.close < it.low || it.close > it.high
        }
    ) return null
    val first = completed.first()
    val latest = completed.last()
    val rangeLow = completed.minOf { it.low }
    val rangeHigh = completed.maxOf { it.high }
    val change = if (completed.size > 1) percent(latest.close - first.close, first.close) else null
    val values = buildMap {
        put("low", rangeLow.plain())
        put("high", rangeHigh.plain())
        put("lastClose", latest.close.plain())
        put("currency", currency)
        if (change != null) {
            put("firstClose", first.close.plain())
            put("closeToClosePercent", change.plain())
        }
    }
    val evidence = source.evidence(
        "candles", "CANDLE", "COMPLETED_DAILY_SESSIONS", id,
        latest.asOf, first.sessionDate.toString(), latest.sessionDate.toString(), values,
    )
    val range = "${AssistantMoney(rangeLow, currency).ru()} — ${AssistantMoney(rangeHigh, currency).ru()}"
    val text = if (change == null) {
        "Завершённая дневная свеча за ${latest.sessionDate} показывает диапазон ${range}."
    } else {
        "В завершённых дневных свечах за ${first.sessionDate} — ${latest.sessionDate} диапазон составил " +
            "${range}. Изменение от первого закрытия к последнему — ${change.signedPercent()}."
    }
    return AssistantSection("CANDLES", text, evidence, modelFacts = values + ("period" to evidence.period))
}
