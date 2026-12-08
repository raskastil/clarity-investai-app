package ru.investnavigator.app.feature

import java.math.BigDecimal

internal data class Recommendation(
    val finding: String,
    val detail: String?,
    val limitation: String?,
)

internal object Recommendations {
    private fun percent(part: BigDecimal, total: BigDecimal): String =
        decimalText(percentOf(part, total))

    fun portfolio(data: PortfolioData): Recommendation {
        val overview = data.overview
        val priced = data.positions.filter {
            it.value.currency == overview.openValue.currency &&
                it.valuationStatus != Position.ValuationStatus.MISSING_QUOTE &&
                it.valuationStatus != Position.ValuationStatus.MISSING_VALUATION_FX
        }
        val largest = priced.maxByOrNull { it.value.amount.toBigDecimal() }
        val total = priced.sumOf { it.value.amount.toBigDecimal() }
        val limit = overview.insights.orEmpty().firstOrNull { it.code != "concentration" }?.text
            ?: if (priced.size < data.positions.size) "Для части позиций нет цены или курса. Доли рассчитаны по оценённым позициям." else null
        if (largest == null || total.signum() <= 0) {
            return Recommendation(if (data.positions.isEmpty()) "Пока нет открытых позиций для оценки концентрации."
                else "Недостаточно данных для оценки долей.", null, limit)
        }
        val share = percent(largest.value.amount.toBigDecimal(), total)
        val finding = "${largest.instrument.name} занимает $share % стоимости оценённых позиций. " +
            "Чем больше эта доля, тем заметнее для портфеля движение цены."
        return Recommendation(finding, "${largest.instrument.id} · ${decimalText(largest.quantity)} ед. · " +
            "${moneyText(largest.value)} из ${moneyText(Money(total.toPlainString(), overview.openValue.currency))}.", limit)
    }

    fun instrument(id: String, series: CandleSeries?, quote: Quote?): Recommendation {
        val history = series?.takeIf { it.instrumentId == id }
        val points = history?.candles.orEmpty()
        val open = points.firstOrNull()?.open?.toBigDecimalOrNull()
        val close = points.lastOrNull()?.close?.toBigDecimalOrNull()
        val limit = buildList {
            when {
                quote?.price == null || quote.source.freshness == FreshnessStatus.UNAVAILABLE -> add("Текущая цена недоступна.")
                quote.source.freshness == FreshnessStatus.STALE -> add("Котировка устарела. Проверьте цену в форме сделки.")
                quote.source.freshness == FreshnessStatus.DELAYED -> add("Котировка поступает с задержкой.")
            }
            if (history?.source?.freshness in listOf(FreshnessStatus.STALE, FreshnessStatus.DELAYED)) {
                add("Свечи приведены по последнему доступному срезу.")
            }
        }.joinToString(" ").ifEmpty { null }
        if (history == null || history.source.freshness == FreshnessStatus.UNAVAILABLE ||
            open == null || open.signum() <= 0 || close == null || close.signum() <= 0) {
            return Recommendation("Для выбранного периода недостаточно цен открытия и закрытия.", null, limit)
        }
        val move = close - open
        val change = when (move.signum()) {
            1 -> "выросла на ${percent(move, open)} %"
            -1 -> "снизилась на ${percent(move.abs(), open)} %"
            else -> "осталась прежней"
        }
        val detail = "${points.size} свеч. · от ${moneyText(Money(open.toPlainString(), history.currency))} " +
            "до ${moneyText(Money(close.toPlainString(), history.currency))}. " +
            "${marketDateText(points.first().timestamp)} — ${marketDateText(points.last().timestamp)}."
        return Recommendation("За показанные свечи цена $change относительно первого открытия. " +
            "Перед сделкой сравните её с текущей котировкой.", detail, limit)
    }
}
