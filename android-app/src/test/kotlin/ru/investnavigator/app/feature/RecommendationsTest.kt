package ru.investnavigator.app.feature

import org.junit.Assert.*
import org.junit.Test
import ru.investnavigator.app.chart.Candle

class RecommendationsTest {
    private val id = "MOEX:TQBR:SBER"
    private val quote = deviceAsset(id).quote()
    private val bar = Candle(fixtureTime.minusDays(1), "250", "262", "248", "255", null, true, null)
    private val history = CandleSeries(id, CandleInterval.DAY, "RUB", deviceSource,
        listOf(bar, bar.copy(timestamp = fixtureTime, open = "255", close = "260")))

    @Test
    fun moveUsesDisplayedEndpointsAndDistinguishesAStaleQuote() {
        val stale = quote.copy(source = quote.source.copy(freshness = FreshnessStatus.STALE))
        val advice = Recommendations.instrument(id, history, stale)
        assertTrue(advice.finding.contains("выросла на 4 %"))
        assertTrue(advice.detail!!.contains("250,00"))
        assertTrue(advice.limitation!!.contains("устарела"))
        val shorter = Recommendations.instrument(id, history.copy(candles = history.candles.takeLast(1)), quote)
        assertTrue(shorter.finding.contains("1,96 %"))
    }

    @Test
    fun missingHistoryAndForeignInstrumentNeverSupplyAMove() {
        for (series in listOf(null, history.copy(candles = emptyList()), history.copy(instrumentId = "DEMO:OTHER:SBER"))) {
            val advice = Recommendations.instrument(id, series, null)
            assertFalse(advice.finding.contains("%"))
            assertNull(advice.detail)
            assertTrue(advice.limitation!!.contains("недоступна"))
        }
    }

    @Test
    fun missingFxNeverSuppliesAPositionWeight() {
        val money = Money("100", "RUB")
        val overview = Overview(money, money, money, "0", money, emptyList(), deviceSource)
        val position = Position(deviceAsset(id).instrument, "1", money, null, null, true)
        val missing = position.copy(instrument = deviceAsset("MOEX:TQBR:VTBR").instrument, value = Money("999", "RUB"),
            valuationStatus = Position.ValuationStatus.MISSING_VALUATION_FX)
        val advice = Recommendations.portfolio(PortfolioData(overview, listOf(missing, position)))
        assertTrue(advice.finding.contains("Сбербанк занимает 100 %"))
        assertTrue(advice.limitation!!.contains("курса"))
    }
}
