package ru.investnavigator.backend.market.full

import ru.investnavigator.api.models.OrderBookAvailability
import ru.investnavigator.api.models.OrderBookFreshness
import ru.investnavigator.api.models.OrderBookSource
import ru.investnavigator.api.models.OrderBookUnavailableReason
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.BTC
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.ETH
import ru.investnavigator.backend.market.full.MarketServiceTest.Companion.SBER
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrderBookTest {
    @Test
    fun normalizesEachPairAndSharesTheCachedBookAcrossRequestedLimits() {
        val bids = (75..99).joinToString(",") { level(it.toString(), "0.00000001") } + "," + level("99.0", "0.000000010")
        val asks = (125 downTo 101).joinToString(",") { level(it.toString(), "1.050") }
        val http = FixtureHttp { url ->
            when (url.pathSegments.last()) {
                "AssetPairs" -> krakenMetadata
                "Depth" -> when (url.queryParameter("pair")) {
                    "XBTUSD" -> depth(bids = bids, asks = asks)
                    "ETHUSD" -> depth(key = "XETHZUSD", bids = level("2900.1", "8"), asks = level("2900.11", "9"))
                    else -> error("Unexpected pair")
                }
                else -> error("Unexpected path: $url")
            }
        }
        val market = MarketService(noDemoDatabase(), MarketConfig(krakenDepthEnabled = true), AdjustableClock(), http)

        val response = assertNotNull(market.orderBook(false, false, BTC, 20))
        val book = assertNotNull(response.snapshot)
        assertEquals(OrderBookAvailability.AVAILABLE, response.availability)
        assertNull(response.unavailableReason)
        assertEquals(listOf("BTC/USD", "KRAKEN", "BTC", "USD"), listOf(book.symbol, book.venue, book.baseAsset, book.quoteAsset))
        assertEquals(OrderBookSource.KRAKEN_SPOT_REST, book.source)
        assertEquals(testTime.atOffset(ZoneOffset.UTC), book.observedAt)
        assertEquals(OrderBookFreshness.FRESH, book.freshness)
        assertEquals((99 downTo 80).map(Int::toString), book.bids.map { it.price })
        assertEquals((101..120).map(Int::toString), book.asks.map { it.price })
        assertEquals(listOf("0.00000001"), book.bids.map { it.quantity }.distinct())
        assertEquals(listOf("1.05"), book.asks.map { it.quantity }.distinct())
        assertEquals("2", book.spread)

        val shorter = assertNotNull(market.orderBook(false, false, BTC, 1)?.snapshot)
        assertEquals(book.copy(bids = book.bids.take(1), asks = book.asks.take(1)), shorter)
        val eth = assertNotNull(market.orderBook(false, false, ETH, 3)?.snapshot)
        assertEquals("ETH/USD", eth.symbol)
        assertEquals("0.01", eth.spread)
        assertEquals(listOf("AssetPairs", "Depth", "Depth"), http.requests.map { it.pathSegments.last() })
        assertTrue(http.requests.drop(1).all { it.queryParameter("count") == "20" })
    }

    @Test
    fun handlesDelayedThenStaleCacheAndExpiresWithoutInventingLevels() {
        val clock = AdjustableClock()
        val http = FixtureHttp { url ->
            if (url.pathSegments.last() == "AssetPairs") krakenMetadata
            else if (clock.instant() == testTime) depth() else networkFailure()
        }
        val market = MarketService(noDemoDatabase(), MarketConfig(krakenDepthEnabled = true), clock, http)
        val initial = assertNotNull(market.orderBook(false, false, BTC, 10)?.snapshot)
        assertEquals(OrderBookFreshness.FRESH, initial.freshness)
        clock.advance(6)
        assertEquals(initial.copy(freshness = OrderBookFreshness.DELAYED), market.orderBook(false, false, BTC, 1)?.snapshot)
        assertEquals(2, http.requests.size)
        clock.advance(4)
        assertEquals(initial.copy(freshness = OrderBookFreshness.STALE), market.orderBook(false, false, BTC, 1)?.snapshot)
        clock.advance(50)
        val expired = assertNotNull(market.orderBook(false, false, BTC, 1))
        assertEquals(OrderBookAvailability.UNAVAILABLE, expired.availability)
        assertEquals(OrderBookUnavailableReason.PROVIDER_UNAVAILABLE, expired.unavailableReason)
        assertNull(expired.snapshot)
    }

    @Test
    fun failsClosedForWrongPairEmptyCrossedConflictingOrMalformedLevels() {
        val invalid = listOf(
            depth(key = "XETHZUSD"), depth(bids = ""), depth(asks = ""), depth(bids = level("2", "1")),
            depth(bids = level("1", "1") + "," + level("1.0", "2")), depth(asks = level("1.5", "0")),
            depth(asks = level("1E9999", "1")), """{"error":["EQuery:Unknown asset pair"],"result":{}}""",
            """{"error":[],"result":{}}""",
        )
        for (response in invalid) {
            val http = FixtureHttp { url -> if (url.pathSegments.last() == "AssetPairs") krakenMetadata else response }
            val market = MarketService(noDemoDatabase(), MarketConfig(krakenDepthEnabled = true), AdjustableClock(), http)
            val unavailable = assertNotNull(market.orderBook(false, false, BTC, 10))
            assertEquals(OrderBookUnavailableReason.PROVIDER_UNAVAILABLE, unavailable.unavailableReason, response)
            assertNull(unavailable.snapshot)
        }
    }

    @Test
    fun subscriptionsAndSeparateOptInPreventExternalRequests() {
        val http = FixtureHttp { error("Unexpected market request: $it") }
        val market = MarketService(noDemoDatabase(), MarketConfig(
            moexQuotesEnabled = true, moexHistoryEnabled = true, krakenEnabled = true,
        ), AdjustableClock(), http)
        val sber = assertNotNull(market.orderBook(false, false, SBER, 10))
        assertEquals(OrderBookUnavailableReason.SUBSCRIPTION_REQUIRED, sber.unavailableReason)
        assertNull(sber.snapshot)
        assertEquals(OrderBookUnavailableReason.PROVIDER_DISABLED, market.orderBook(false, false, BTC, 10)?.unavailableReason)
        assertNull(market.orderBook(false, false, "MOEX:TQBR:UNKNOWN", 10))
        assertTrue(http.requests.isEmpty())
    }

    private fun level(price: String, amount: String) = """["$price","$amount",1688671659]"""

    private fun depth(key: String = "XXBTZUSD", bids: String = level("1", "1"), asks: String = level("1.5", "1")) =
        """{"error":[],"result":{"$key":{"bids":[$bids],"asks":[$asks]}}}"""
}
