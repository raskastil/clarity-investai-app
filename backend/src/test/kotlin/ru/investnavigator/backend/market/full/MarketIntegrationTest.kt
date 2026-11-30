package ru.investnavigator.backend.market.full

import org.postgresql.ds.PGSimpleDataSource
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.OrderBookAvailability
import ru.investnavigator.api.models.OrderBookFreshness
import ru.investnavigator.api.models.OrderBookSource
import ru.investnavigator.api.models.OrderBookUnavailableReason
import ru.investnavigator.api.models.QuoteUnavailableReason
import ru.investnavigator.api.models.SourceKind
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.BTC
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.DAY
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.ETH
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.SBER
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarketIntegrationTest {
    @Test
    fun demoUsesTheMigratedSnapshotAndKeepsRealCatalogSeparate() {
        val url = System.getenv("MARKET_TEST_DB_URL") ?: return
        val datasource = PGSimpleDataSource().apply { setUrl(url) }
        val service = MarketService(datasource, http = MarketHttp { error("Demo lookups cannot use an external provider") })
        val demoId = "DEMOCRYPTO:BTC:USD"
        val snapshot = Instant.parse("2026-10-30T15:40:00Z")
        val usdRub = assertNotNull(service.fx(true, "USD", "RUB", LocalDate.parse("2026-11-29")))
        assertEquals("100", usdRub.rate)
        assertEquals(snapshot, usdRub.source.timestamp.toInstant())
        assertEquals(FreshnessStatus.SNAPSHOT, usdRub.source.freshness)
        assertNull(service.fx(true, "USD", "RUB", LocalDate.parse("2026-10-22")))
        assertEquals("0.01", service.fx(true, "RUB", "USD", LocalDate.parse("2026-10-23"))?.rate)

        assertEquals(listOf("MOEX", "DEMO", "DEMOCRYPTO"), service.markets(true).map { it.id })
        assertEquals(setOf(
            SBER, "MOEX:TQBR:LKOH", "MOEX:TQTF:DEMOFUND", "MOEX:TQBR:VTBR", "DEMO:FICTIONAL:BLB",
            demoId, "DEMOCRYPTO:ETH:USD",
        ),
            service.instruments(true).map { it.id }.toSet())
        assertNull(service.instrument(true, BTC))
        assertNull(service.instrument(false, demoId))
        assertEquals(BigDecimal.TEN, service.quantityIncrement(true, SBER))

        val quote = assertNotNull(service.quote(true, SBER))
        assertEquals("260.00", quote.price?.amount)
        assertEquals("254.65", quote.previousClose?.amount)
        assertEquals("2.10", quote.changePercent)
        assertEquals(SourceKind.SYNTHETIC, quote.source.kind)
        assertEquals(FreshnessStatus.SNAPSHOT, quote.source.freshness)
        assertEquals(snapshot, quote.source.timestamp.toInstant())
        assertEquals(snapshot, quote.source.fetchedAt?.toInstant())
        assertNull(service.quote(false, SBER)?.price)

        val series = assertNotNull(service.candles(true, SBER, DAY))
        assertEquals(LocalDate.parse("2025-10-30"), series.candles.first().sessionDate)
        assertEquals(LocalDate.parse("2026-10-30"), series.candles.last().sessionDate)
        val sessionDates = series.candles.map { assertNotNull(it.sessionDate) }
        val expectedDates = sessionDates.first().datesUntil(sessionDates.last().plusDays(1))
            .filter { it.dayOfWeek <= DayOfWeek.FRIDAY }.toList()
        assertEquals(expectedDates, sessionDates)
        val originalSeedCandles = series.candles.takeLast(6)
        assertEquals(listOf(23, 26, 27, 28, 29, 30), originalSeedCandles.map { it.sessionDate?.dayOfMonth })
        assertEquals(listOf("248.90", "251.10", "249.80", "252.75", "254.65", "260.00"),
            originalSeedCandles.map { it.close })
        assertTrue(series.candles.all { it.complete == true })
        assertEquals("2.10", service.closedDailyComparison(true, SBER)?.changePercent)
        for ((id, prices) in mapOf(
            "MOEX:TQBR:VTBR" to listOf("120.00", "122.30"),
            "DEMOCRYPTO:ETH:USD" to listOf("3021.00", "3000.00"),
            demoId to listOf("59000.00", "60000.00"),
            "DEMO:FICTIONAL:BLB" to listOf("16.10", "16.25"),
        )) {
            val instrumentQuote = assertNotNull(service.quote(true, id))
            val instrumentSeries = assertNotNull(service.candles(true, id, DAY))
            assertEquals(prices, listOf(instrumentQuote.previousClose?.amount, instrumentQuote.price?.amount))
            assertEquals(prices, instrumentSeries.candles.takeLast(2).map { it.close })
            val dates = instrumentSeries.candles.map { assertNotNull(it.sessionDate) }
            assertEquals(dates.distinct().sorted(), dates)
            assertEquals(LocalDate.parse("2025-10-30"), dates.first())
            assertEquals(LocalDate.parse("2026-10-30"), dates.last())
            assertTrue(dates.size <= 366)
            assertEquals(FreshnessStatus.SNAPSHOT, instrumentSeries.source.freshness)
        }
    }

    @Test
    fun onlyDemoOwnersGetRepeatableSyntheticSberDepthAndItsUpdatesDoNotRepriceQuotes() {
        val url = System.getenv("MARKET_TEST_DB_URL") ?: return
        val datasource = PGSimpleDataSource().apply { setUrl(url) }
        val clock = AdjustableClock()
        val service = MarketService(datasource, MarketConfig(krakenDepthEnabled = true), clock,
            http = MarketHttp { error("Unexpected market request") })
        val quote = service.quote(true, SBER)
        val first = assertNotNull(service.orderBook(true, true, SBER, 10)?.snapshot)
        assertEquals(OrderBookSource.DEMO_SYNTHETIC, first.source)
        assertEquals(testTime, first.observedAt.toInstant())
        clock.advance(4)
        assertEquals(first, service.orderBook(true, true, SBER, 10)?.snapshot)
        clock.advance(1)
        val second = assertNotNull(service.orderBook(true, true, SBER, 10)?.snapshot)
        assertEquals(testTime.plusSeconds(5), second.observedAt.toInstant())
        assertTrue(first.bids != second.bids && first.asks != second.asks)
        assertEquals(second.bids.first(), service.orderBook(true, true, SBER, 1)?.snapshot?.bids?.single())
        assertEquals(quote, service.quote(true, SBER))
        assertEquals(OrderBookUnavailableReason.SUBSCRIPTION_REQUIRED, service.orderBook(false, true, SBER, 10)?.unavailableReason)
        for (id in listOf("DEMOCRYPTO:BTC:USD", "DEMOCRYPTO:ETH:USD")) {
            assertEquals(OrderBookUnavailableReason.UNSUPPORTED_INSTRUMENT,
                service.orderBook(true, true, id, 10)?.unavailableReason)
        }
        for (id in listOf(BTC, ETH)) {
            assertNull(service.orderBook(true, true, id, 10))
        }
    }

    @Test
    fun optInPublicKrakenOrderBook() {
        if (System.getenv("MARKET_KRAKEN_DEPTH_SMOKE") != "1") return
        val public = PublicMarketHttp()
        val transport = MarketHttp { url ->
            try {
                public.get(url)
            } catch (error: IOException) {
                println("${url.host}${url.encodedPath} ${error.javaClass.simpleName}: ${error.message}")
                throw error
            }
        }
        val service = MarketService(noDemoDatabase(), MarketConfig(krakenDepthEnabled = true), http = transport)
        val book = assertNotNull(service.orderBook(false, false, BTC, 3))
        assertEquals(OrderBookAvailability.AVAILABLE, book.availability, book.unavailableReason?.value)
        val snapshot = assertNotNull(book.snapshot)
        assertEquals(OrderBookSource.KRAKEN_SPOT_REST, snapshot.source)
        assertEquals(OrderBookFreshness.FRESH, snapshot.freshness)
        assertEquals("BTC/USD", snapshot.symbol)
        assertEquals(3, snapshot.bids.size)
        assertEquals(3, snapshot.asks.size)
        val spread = snapshot.asks.first().price.toBigDecimal() - snapshot.bids.first().price.toBigDecimal()
        assertTrue(spread.signum() >= 0)
        assertEquals(spread.text(), snapshot.spread)
        println("$BTC ${snapshot.source} observedAt=${snapshot.observedAt} bids=${snapshot.bids.size} asks=${snapshot.asks.size}")
    }

    @Test
    fun optInPublicAdapters() {
        if (System.getenv("MARKET_PUBLIC_SMOKE") != "1") return
        val public = PublicMarketHttp()
        val transport = MarketHttp { url ->
            try {
                public.get(url)
            } catch (error: IOException) {
                println("${url.host}${url.encodedPath} ${error.javaClass.simpleName}: ${error.message}")
                throw error
            }
        }
        val service = MarketService(noDemoDatabase(), MarketConfig(
            moexQuotesEnabled = true, moexHistoryEnabled = true, krakenEnabled = true, bankOfRussiaEnabled = true,
        ), http = transport)

        val moex = assertNotNull(service.quote(false, SBER))
        val moexHistory = assertNotNull(service.candles(false, SBER, DAY))
        println("$SBER quote ${moex.source.freshness} reason=${moex.unavailableReason} " +
            "asOf=${moex.source.timestamp} fetchedAt=${moex.source.fetchedAt}")
        println("$SBER day ${moexHistory.source.freshness} count=${moexHistory.candles.size}")
        assertEquals(SourceKind.EXCHANGE, moex.source.kind)
        if (moex.price == null) {
            assertTrue(moex.unavailableReason in setOf(QuoteUnavailableReason.NO_DATA, QuoteUnavailableReason.PROVIDER_UNAVAILABLE))
        }

        val cryptoResults = listOf(BTC, ETH).map { id ->
            val quote = assertNotNull(service.quote(false, id))
            val series = assertNotNull(service.candles(false, id, DAY))
            val comparison = service.closedDailyComparison(false, id)
            println("$id quote ${quote.source.freshness} asOf=${quote.source.timestamp} fetchedAt=${quote.source.fetchedAt}")
            println("$id day ${series.source.freshness} asOf=${series.source.timestamp} fetchedAt=${series.source.fetchedAt}" +
                " count=${series.candles.size} mostRecentClosed=${comparison?.latest?.timestamp}")
            quote.price != null && comparison != null && series.candles.lastOrNull()?.complete == false
        }

        val date = LocalDate.parse("2026-11-26")
        val fxResults = listOf("USD", "EUR").map { code ->
            val fx = service.fx(false, code, "RUB", date)
            println("CBR $code/RUB ${fx?.source?.freshness} effective=${fx?.source?.timestamp} " +
                "fetchedAt=${fx?.source?.fetchedAt} rate=${fx?.rate}")
            fx?.rate != null
        }
        assertTrue(cryptoResults.all { it } && fxResults.all { it }, "Check upstream smoke diagnostics")
    }
}
