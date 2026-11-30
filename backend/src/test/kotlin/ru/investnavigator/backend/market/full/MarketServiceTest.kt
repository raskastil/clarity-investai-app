package ru.investnavigator.backend.market.full

import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.QuoteUnavailableReason
import ru.investnavigator.api.models.SourceKind
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarketServiceTest {
    @Test
    fun marketPreferencesAndIdsAreIndependentOfProviderAvailability() {
        val transport = FixtureHttp { error("Catalog and disabled providers should have no network dependency") }
        val service = service(transport, MarketConfig())
        val markets = service.markets(demo = false)

        assertEquals(listOf("MOEX", "KRAKEN"), markets.map { it.id })
        assertTrue(markets.all { market ->
            market.capabilities?.let { !it.quotes && !it.candles } == true
        })
        assertEquals(listOf(SBER, "MOEX:TQBR:LKOH", "MOEX:TQBR:VTBR", BTC, ETH), service.instruments(false).map { it.id })
        assertEquals("BTC/USD", service.instrument(false, BTC)?.symbol)
        assertNull(service.instrument(false, "DEMOCRYPTO:BTC:USD"))
        assertNull(service.instrument(false, "DEMO:FICTIONAL:BLB"))
        assertNull(service.quote(false, "MOEX:TQTF:DEMOFUND"))
        assertNull(service.quote(false, "SBER"))
        assertNull(service.quantityIncrement(false, SBER))
        assertNull(service.fx(false, "USD", "RUB", LocalDate.parse("2026-11-29")))

        for (id in listOf(SBER, BTC)) {
            val quote = assertNotNull(service.quote(false, id))
            assertEquals(FreshnessStatus.UNAVAILABLE, quote.source.freshness)
            assertEquals(SourceKind.EXCHANGE, quote.source.kind)
            assertEquals(QuoteUnavailableReason.UNSUPPORTED, quote.unavailableReason)
            assertNull(quote.price)
            assertNull(quote.source.fetchedAt)
            assertTrue(assertNotNull(service.candles(false, id, DAY)).candles.isEmpty())
        }
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun moexUsesNamedColumnsAndVerifiesBoardCurrencyAndLot() {
        val transport = FixtureHttp { moexBoard() }
        val service = service(transport, MarketConfig(moexQuotesEnabled = true))
        val quote = assertNotNull(service.quote(false, SBER))

        assertEquals(SBER, quote.instrumentId)
        assertEquals("260", quote.price?.amount)
        assertEquals("RUB", quote.price?.currency)
        assertEquals("254.65", quote.previousClose?.amount)
        assertEquals("2.10", quote.changePercent)
        assertEquals(ChangePeriod.PREVIOUS_CLOSE, quote.changePeriod)
        assertEquals(FreshnessStatus.DELAYED, quote.source.freshness)
        assertEquals(Instant.parse("2026-11-29T20:00:00Z"), quote.source.timestamp.toInstant())
        assertEquals(testTime, quote.source.fetchedAt?.toInstant())
        assertEquals(BigDecimal.TEN, service.quantityIncrement(false, SBER))
        assertEquals("/iss/engines/stock/markets/shares/boards/TQBR/securities/SBER.json",
            transport.requests.single().encodedPath)
        assertTrue(assertNotNull(service.candles(false, SBER, DAY)).candles.isEmpty())
        assertEquals(1, transport.requests.size)

        listOf(moexBoard(currency = "USD"), moexBoard(lot = 0), moexBoard(board = "TQTF")).forEach { payload ->
            val rejected = service(FixtureHttp { payload }, MarketConfig(moexQuotesEnabled = true))
            assertNull(rejected.quantityIncrement(false, SBER))
            assertNull(rejected.quote(false, SBER)?.price)
        }
    }

    @Test
    fun moexHistoryPaginatesAndKeepsOnlyCompleteQualifiedTradingDates() {
        val transport = FixtureHttp { url ->
            when (url.queryParameter("start")) {
                null -> moexBoard()
                "0" -> moexHistoryPage(0, """
                    ["2026-11-27",249,120,"SBER",3,260,"TQBR",261,254,"RUB"],
                    ["2026-11-27",249,75,"SBER",1,255,"TQBR",261,254,"RUB"]
                """.trimIndent())
                "2" -> moexHistoryPage(2, """
                    ["2026-11-25",246,110,"SBER",3,250,"TQBR",252,248,"SUR"],
                    ["2026-11-28",251,140,"SBER",3,260,"WRONG",263,259,"SUR"]
                """.trimIndent())
                else -> error("Unexpected page")
            }
        }
        val service = service(transport, MarketConfig(moexHistoryEnabled = true))
        val series = assertNotNull(service.candles(false, SBER, DAY))

        assertEquals(listOf("2026-11-25", "2026-11-27"), series.candles.map { it.sessionDate.toString() })
        assertEquals(listOf("250", "260"), series.candles.map { it.close })
        assertTrue(series.candles.all { it.complete == true })
        assertEquals(Instant.parse("2026-11-26T21:00:00Z"), series.source.timestamp.toInstant())
        assertEquals(FreshnessStatus.FRESH, series.source.freshness)
        assertEquals(testTime, series.source.fetchedAt?.toInstant())
        assertEquals(listOf("0", "2"), transport.requests.drop(1).map { it.queryParameter("start") })
        assertTrue(transport.requests.drop(1).all {
            it.encodedPath == "/iss/history/engines/stock/markets/shares/boards/TQBR/securities/SBER.json" &&
                it.queryParameter("till") == "2026-11-28"
        })
        assertEquals("securities", transport.requests.first().queryParameter("iss.only"))
        assertEquals("4.00", service.closedDailyComparison(false, SBER)?.changePercent)
        assertEquals(QuoteUnavailableReason.UNSUPPORTED, service.quote(false, SBER)?.unavailableReason)
        assertEquals(FreshnessStatus.UNAVAILABLE, service.candles(false, SBER, HOUR)?.source?.freshness)
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun krakenMapsBothPairsAndNeverUsesTickerOpenForAComparison() {
        val transport = FixtureHttp { url ->
            when (url.pathSegments.last()) {
                "AssetPairs" -> krakenMetadata
                "Ticker" -> when (url.queryParameter("pair")) {
                    "XBTUSD" -> krakenTicker("XXBTZUSD", "90000.10")
                    "ETHUSD" -> krakenTicker("XETHZUSD", "3020.00")
                    else -> error("Unexpected pair")
                }
                else -> error("Unexpected endpoint")
            }
        }
        val service = service(transport)
        val btc = assertNotNull(service.quote(false, BTC))
        val eth = assertNotNull(service.quote(false, ETH))

        assertEquals("90000.1", btc.price?.amount)
        assertEquals("3020", eth.price?.amount)
        assertEquals("USD", eth.price?.currency)
        assertEquals(FreshnessStatus.FRESH, btc.source.freshness)
        assertEquals(testTime, btc.source.timestamp.toInstant())
        assertEquals(btc.source.timestamp, btc.source.fetchedAt)
        assertNull(btc.previousClose)
        assertNull(btc.changePeriod)
        assertNull(btc.changePercent)
        assertEquals(BigDecimal("0.00000001"), service.quantityIncrement(false, BTC))
        assertEquals(BigDecimal("0.000001"), service.quantityIncrement(false, ETH))
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun krakenNormalizesAndBoundsHistoryWhileComparisonUsesOnlyCompletedCandles() {
        val transport = FixtureHttp { url ->
            when (url.pathSegments.last()) {
                "AssetPairs" -> krakenMetadata
                "OHLC" -> krakenDaily(
                    "2026-11-28" to "12",
                    "2026-11-25" to "10",
                    "2026-11-26" to "10",
                    "2026-11-28" to "12",
                    "2026-11-29" to "80"
                )
                else -> error("Unexpected endpoint")
            }
        }
        val service = service(transport, MarketConfig(krakenEnabled = true, candleLimit = 3))
        val series = assertNotNull(service.candles(false, BTC, DAY))
        assertEquals(listOf("2026-11-26", "2026-11-28", "2026-11-29"), series.candles.map { it.sessionDate.toString() })
        assertTrue(series.candles.take(2).all { it.complete == true })
        assertFalse(series.candles.last().complete!!)
        assertEquals("80", series.candles.last().close)
        assertEquals("1440", transport.requests.last().queryParameter("interval"))

        val comparison = assertNotNull(service.closedDailyComparison(false, BTC))
        assertEquals("20.00", comparison.changePercent)
        assertEquals("2026-11-28", comparison.latest.sessionDate.toString())
        assertEquals(comparison.latest.timestamp, comparison.source.timestamp)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun krakenQuoteUsesStaleCachedSourceDuringAnOutageUntilItExpires() {
        val clock = AdjustableClock()
        var available = true
        val transport = FixtureHttp { url ->
            if (url.pathSegments.last() == "AssetPairs") krakenMetadata
            else if (available) krakenTicker("XXBTZUSD", "90000")
            else networkFailure()
        }
        val service = service(transport, clock = clock)
        val good = assertNotNull(service.quote(false, BTC))
        available = false
        clock.advance(22)
        val stale = assertNotNull(service.quote(false, BTC))

        assertEquals(FreshnessStatus.STALE, stale.source.freshness)
        assertEquals(good.source.timestamp, stale.source.timestamp)
        assertEquals(good.source.fetchedAt, stale.source.fetchedAt)
        assertEquals(good.price, stale.price)
        assertEquals(stale, service.quote(false, BTC))
        assertEquals(3, transport.requests.size)
        clock.advance(3600)

        val unavailable = assertNotNull(service.quote(false, BTC))
        assertEquals(QuoteUnavailableReason.PROVIDER_UNAVAILABLE, unavailable.unavailableReason)
        assertEquals(FreshnessStatus.UNAVAILABLE, unavailable.source.freshness)
        assertNull(unavailable.price)
    }

    @Test
    fun corruptedKrakenMetadataCannotAuthorizeAPair() {
        val transport = FixtureHttp {
            krakenMetadata.replace("\"quote\":\"ZUSD\"", "\"quote\":\"ZEUR\"")
        }
        val service = service(transport)
        assertNull(service.quantityIncrement(false, BTC))
        assertEquals(QuoteUnavailableReason.PROVIDER_UNAVAILABLE, service.quote(false, BTC)?.unavailableReason)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun bankOfRussiaUsesPublishedDateNominalAndCurrencyOrientation() {
        val transport = FixtureHttp { cbrXml("27.11.2026") }
        val service = service(transport)
        val request = LocalDate.parse("2026-11-29")
        val direct = assertNotNull(service.fx(false, "USD", "RUB", request))
        val reversed = assertNotNull(service.fx(false, "RUB", "USD", request))
        val cross = assertNotNull(service.fx(false, "USD", "EUR", request))

        assertEquals("29/11/2026", transport.requests.single().queryParameter("date_req"))
        assertEquals("85.05", direct.rate)
        assertEquals("USD", direct.fromCurrency)
        assertEquals("RUB", direct.toCurrency)
        assertEquals("RUB", reversed.fromCurrency)
        assertEquals("USD", reversed.toCurrency)
        assertEquals(fxRate(BigDecimal.ONE, BigDecimal("85.05")), reversed.rate)
        assertEquals(fxRate(BigDecimal("85.05"), BigDecimal("95")), cross.rate)
        assertEquals(FreshnessStatus.DELAYED, direct.source.freshness)
        assertEquals(Instant.parse("2026-11-26T21:00:00Z"), direct.source.timestamp.toInstant())
        assertEquals(testTime, direct.source.fetchedAt?.toInstant())
        assertNull(service.fx(false, "CHF", "RUB", request))
        assertNull(service.fx(false, "usd", "RUB", request))
        assertNull(service.fx(false, "USD", "RUB", request.plusDays(1)))
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun bankOfRussiaFallbackIsBoundedAndRejectsFutureDatesAndExternalEntities() {
        val date = LocalDate.parse("2026-11-29")
        val fallback = FixtureHttp { url ->
            if (url.queryParameter("date_req") == "29/11/2026") cbrXml("29.11.2026", "")
            else cbrXml("28.11.2026")
        }
        assertEquals("85.05", service(fallback).fx(false, "USD", "RUB", date)?.rate)
        assertEquals(2, fallback.requests.size)

        val empty = FixtureHttp { cbrXml("01.01.2026", "") }
        assertNull(service(empty).fx(false, "USD", "RUB", date))
        assertEquals(4, empty.requests.size)

        val future = FixtureHttp { cbrXml("30.11.2026") }
        assertNull(service(future).fx(false, "USD", "RUB", date))
        assertEquals(1, future.requests.size)

        val externalEntity = FixtureHttp {
            """
            <!DOCTYPE ValCurs [<!ENTITY injected SYSTEM "urn:market-test:blocked">]>
            <ValCurs Date="29.11.2026"><Valute><CharCode>USD</CharCode><Nominal>1</Nominal>
            <Value>&injected;</Value></Valute></ValCurs>
            """.trimIndent()
        }
        assertNull(service(externalEntity).fx(false, "USD", "RUB", date))
        assertEquals(1, externalEntity.requests.size)
    }

    private fun service(
        transport: MarketHttp,
        config: MarketConfig = MarketConfig(krakenEnabled = true, bankOfRussiaEnabled = true),
        clock: Clock = Clock.fixed(testTime, ZoneOffset.UTC)
    ) = MarketService(noDemoDatabase(), config, clock, transport)

    companion object {
        const val SBER = "MOEX:TQBR:SBER"
        const val BTC = "KRAKEN:BTC:USD"
        const val ETH = "KRAKEN:ETH:USD"
        val DAY = CandleInterval.entries.first { it.value == "1D" }
        val HOUR = CandleInterval.entries.first { it.value == "1H" }
    }
}
