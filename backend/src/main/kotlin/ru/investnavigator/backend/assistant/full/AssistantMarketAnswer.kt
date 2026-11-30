package ru.investnavigator.backend.assistant.full

import java.math.BigDecimal

internal const val ASSISTANT_CANDLE_LIMIT = 7
internal const val MAX_ASSISTANT_CANDLES = 400

internal fun marketDraft(
    id: String,
    quote: AssistantQuote?,
    series: AssistantCandleSeries?,
    focus: AssistantMarketFocus? = null,
    mode: AssistantMode = AssistantMode.BEGINNER,
): AssistantDraft {
    val requestedDate = focus?.sessionDate
    val quoteSection = if (requestedDate == null) quote?.section(id) else null
    val completed = series?.completed(id, focus?.candleLimit ?: ASSISTANT_CANDLE_LIMIT).orEmpty()
    val selected = if (requestedDate == null) completed.lastOrNull() else completed.find { it.sessionDate == requestedDate }
    val sessionSection = if (focus != null && selected != null && series != null) {
        val previous = completed.getOrNull(completed.indexOf(selected) - 1)
        series.session(id, selected, previous, mode)
    } else null
    val chartRange = focus?.range
    val window = when {
        focus == null -> completed
        selected != null && chartRange != null && chartRange != AssistantChartRange.DAY -> {
            val from = selected.sessionDate.minusDays(chartRange.days)
            completed.filter { it.sessionDate > from && it.sessionDate <= selected.sessionDate }
        }
        else -> emptyList()
    }
    val candleSection = if (window.isEmpty()) null else series?.summary(id, window, chartRange)
    val warnings = buildList {
        if (requestedDate == null) {
            if (quoteSection == null) add(quote?.takeIf { it.instrumentId == id }.missingWarning())
            else {
                quote?.source?.freshnessWarning()?.let(::add)
                if ("changePercent" !in checkNotNull(quoteSection.evidence).values) {
                    add("Данных для сравнения котировки за сопоставимый период недостаточно.")
                }
            }
        }
        if (focus != null && sessionSection == null) {
            add(if (requestedDate == null) "Данные последней завершённой сессии недоступны."
                else "Данные завершённой сессии за ${requestedDate} недоступны.")
        } else if (sessionSection != null && "previousClose" !in checkNotNull(sessionSection.evidence).values) {
            add("Для сравнения с предыдущей сессией нужна ещё одна завершённая свеча.")
        }
        if (focus == null && candleSection == null) add("Нет доступной сводки завершённых дневных свечей.")
        if (sessionSection != null || candleSection != null) series?.source?.freshnessWarning()?.let(::add)
    }.distinct()
    val sections = listOfNotNull(sessionSection, quoteSection, candleSection)
    val context = if (sections.isNotEmpty()) {
        "График показывает движение цены. Для объяснения причин нужны проверенные новости или данные о событиях компании и рынка. " +
            "Подключённые новости недоступны."
    } else {
        "Для разбора движения цены нужны проверяемая котировка или завершённые свечи."
    }
    return AssistantDraft(
        sections = sections + AssistantSection("LIMITS", context),
        warnings = warnings,
        questions = when {
            sections.isEmpty() -> listOf("Что такое дневная свеча?")
            mode == AssistantMode.BEGINNER -> listOf("Что означает цена закрытия?", "Что такое дивиденд?")
            else -> listOf("Каков диапазон цены за последнюю завершённую сессию?", "Что такое дивиденд?")
        },
        status = if (warnings.isEmpty()) AssistantAnswerStatus.COMPLETE else AssistantAnswerStatus.DEGRADED,
        providerInputAllowed = true,
    )
}

private fun AssistantQuote?.missingWarning(): String = when (this?.unavailableReason) {
    AssistantQuoteUnavailableReason.NO_DATA -> "Котировка недоступна. Источник не вернул цену."
    AssistantQuoteUnavailableReason.PROVIDER_UNAVAILABLE -> "Котировка недоступна. Источник не ответил."
    AssistantQuoteUnavailableReason.UNSUPPORTED -> "Котировка недоступна для этого инструмента в подключённом источнике."
    null -> "Котировка недоступна или не прошла проверку."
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

private fun AssistantCandleSeries.completed(id: String, limit: Int): List<AssistantCandle> {
    if (instrumentId != id || !source.usable() || candles.size > limit ||
        !AssistantMoney(BigDecimal.ONE, currency).valid()
    ) return emptyList()
    val completed = candles.filter { it.complete && it.asOf <= source.timestamp }
        .sortedBy { it.sessionDate }
    if (completed.zipWithNext().any { (first, second) ->
            first.sessionDate == second.sessionDate || first.asOf >= second.asOf
        } || completed.any {
            !it.low.bounded() || !it.high.bounded() || !it.close.bounded() ||
                it.low.signum() <= 0 || it.close < it.low || it.close > it.high
        }
    ) return emptyList()
    return completed
}

private fun AssistantCandleSeries.session(
    id: String,
    candle: AssistantCandle,
    previous: AssistantCandle?,
    mode: AssistantMode,
): AssistantSection {
    val ticker = id.substringAfterLast(':')
    val date = candle.sessionDate.toString()
    val close = AssistantMoney(candle.close, currency).ru()
    val low = AssistantMoney(candle.low, currency).ru()
    val high = AssistantMoney(candle.high, currency).ru()
    val open = candle.open?.takeIf { it.bounded() && it >= candle.low && it <= candle.high }
    val change = previous?.let { percent(candle.close - it.close, it.close) }
    val values = buildMap {
        put("lastClose", candle.close.plain())
        put("low", candle.low.plain())
        put("high", candle.high.plain())
        put("currency", currency)
        if (open != null) put("open", open.plain())
        if (previous != null && change != null) {
            put("previousClose", previous.close.plain())
            put("previousSessionDate", previous.sessionDate.toString())
            put("closeToClosePercent", change.plain())
        }
    }
    val evidence = source.evidence("session", "CANDLE", "COMPLETED_DAILY_SESSION", id, candle.asOf, date, date, values)
    val display = buildString {
        append("Завершённая сессия ${ticker} за ${date} закрылась на ${close}.")
        if (previous != null && change != null) {
            val baseline = AssistantMoney(previous.close, currency).ru()
            append(" Изменение к предыдущему закрытию (${baseline}) — ${change.signedPercent()}.")
        }
        append(" Диапазон цен за сессию составил ${low} — ${high}.")
        if (mode == AssistantMode.BEGINNER) {
            append(" Цена закрытия — последняя цена этой дневной свечи. " +
                "На дневном линейном графике точки показывают цены закрытия.")
        } else if (open != null) {
            append(" Цена открытия — ${AssistantMoney(open, currency).ru()}.")
        }
    }
    val cardBody = listOfNotNull(date, close, change?.signedPercent()).joinToString(" · ")
    val modelFacts = values.filterKeys { it != "previousSessionDate" } + ("period" to evidence.period)
    return AssistantSection("SESSION", display, evidence,
        AssistantCard("QUOTE", "Завершённая сессия ${ticker}", cardBody, listOf(evidence.id)), modelFacts)
}

private fun AssistantCandleSeries.summary(
    id: String,
    completed: List<AssistantCandle>,
    chartRange: AssistantChartRange?,
): AssistantSection {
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
        if (chartRange != null) put("chartRange", chartRange.name)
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
        "В доступных завершённых дневных свечах за ${first.sessionDate} — ${latest.sessionDate} диапазон составил " +
            "${range}. Изменение от первого закрытия к последнему — ${change.signedPercent()}."
    }
    val card = if (chartRange == null) null else
        AssistantCard("QUOTE", "Диапазон на графике", range, listOf(evidence.id))
    return AssistantSection("CANDLES", text, evidence, card, modelFacts = values + ("period" to evidence.period))
}
