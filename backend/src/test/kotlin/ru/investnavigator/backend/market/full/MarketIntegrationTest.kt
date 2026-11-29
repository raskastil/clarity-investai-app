package ru.investnavigator.backend.market.full

import org.postgresql.ds.PGSimpleDataSource
import ru.investnavigator.api.models.FreshnessStatus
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

        assertEquals(listOf("MOEX", "DEMOCRYPTO"), service.markets(true).map { it.id })
        assertEquals(setOf(SBER, "MOEX:TQBR:LKOH", "MOEX:TQTF:DEMOFUND", demoId),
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
        assertEquals("60000.00", service.quote(true, demoId)?.price?.amount)
        assertEquals(FreshnessStatus.UNAVAILABLE, service.candles(true, demoId, DAY)?.source?.freshness)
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
        val service = MarketService(noDemoDatabase(), MarketConfig(moexQuotesEnabled = true), http = transport)

        val moex = assertNotNull(service.quote(false, SBER))
        println("$SBER quote ${moex.source.freshness} asOf=${moex.source.timestamp} fetchedAt=${moex.source.fetchedAt}")
        assertEquals(SourceKind.EXCHANGE, moex.source.kind)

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
