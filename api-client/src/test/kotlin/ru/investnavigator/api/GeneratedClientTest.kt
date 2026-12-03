package ru.investnavigator.api

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import ru.investnavigator.api.apis.MarketApi
import ru.investnavigator.api.infrastructure.ApiClient
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.OrderBookAvailability
import ru.investnavigator.api.models.OrderBookSource
import ru.investnavigator.api.models.OrderBookUnavailableReason
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GeneratedClientTest {
    @Test
    fun decodesAvailableAndUnavailableOrderBookSnapshots() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """
                {
                  "instrumentId":"KRAKEN:BTC:USD", "availability":"AVAILABLE",
                  "snapshot":{
                    "symbol":"BTC/USD", "venue":"KRAKEN", "baseAsset":"BTC", "quoteAsset":"USD",
                    "source":"KRAKEN_SPOT_REST", "observedAt":"2026-11-29T20:15:00Z", "freshness":"FRESH",
                    "bids":[{"price":"90000.1", "quantity":"0.00000001"}],
                    "asks":[{"price":"90000.2", "quantity":"0.1"}], "spread":"0.1"
                  }
                }
                """.trimIndent(),
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"instrumentId":"MOEX:TQBR:SBER","availability":"UNAVAILABLE","unavailableReason":"SUBSCRIPTION_REQUIRED"}""",
            ))
            val market = ApiClient(server.url("/").toString(), OkHttpClient.Builder(),
                authName = "DemoBearer", bearerToken = "test-token").createService(MarketApi::class.java)
            val available = assertNotNull(market.getInstrumentOrderBook("KRAKEN:BTC:USD", 1).body())
            assertEquals(OrderBookAvailability.AVAILABLE, available.availability)
            val snapshot = assertNotNull(available.snapshot)
            assertEquals(OrderBookSource.KRAKEN_SPOT_REST, snapshot.source)
            assertEquals(Instant.parse("2026-11-29T20:15:00Z"), snapshot.observedAt.toInstant())
            assertEquals("0.00000001", snapshot.bids.single().quantity)
            assertNull(available.unavailableReason)
            val request = server.takeRequest()
            assertEquals("/v1/instruments/KRAKEN:BTC:USD/order-book?limit=1", request.path)
            assertEquals("Bearer test-token", request.getHeader("Authorization"))

            val unavailable = assertNotNull(market.getInstrumentOrderBook("MOEX:TQBR:SBER").body())
            assertEquals(OrderBookAvailability.UNAVAILABLE, unavailable.availability)
            assertEquals(OrderBookUnavailableReason.SUBSCRIPTION_REQUIRED, unavailable.unavailableReason)
            assertNull(unavailable.snapshot)
        }
    }

    @Test
    fun roundTripsQualifiedInstrumentAndDecodesQuote() = runBlocking {
        MockWebServer().use { server ->
            val requestId = "4d9978b9-ff4a-4507-b15b-b7fe171a17ff"
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setHeader("X-Request-ID", requestId)
                    .setBody(
                        """
                        {
                          "instrumentId": "MOEX:TQBR:SBER",
                          "price": {"amount": "260.00", "currency": "RUB"},
                          "previousClose": {"amount": "254.65", "currency": "RUB"},
                          "changePercent": "2.10",
                          "changePeriod": "PREVIOUS_CLOSE",
                          "source": {
                            "kind": "SYNTHETIC",
                            "name": "Учебные данные ИнвестНавигатора",
                            "timestamp": "2026-10-30T15:40:00Z",
                            "freshness": "SNAPSHOT"
                          }
                        }
                        """.trimIndent()
                    )
            )
            val client = ApiClient(
                server.url("/").toString(), OkHttpClient.Builder(),
                authName = "DemoBearer", bearerToken = "test-token"
            )
            val result = client.createService(MarketApi::class.java).getInstrumentQuote("MOEX:TQBR:SBER")
            val quote = assertNotNull(result.body())
            assertEquals("260.00", quote.price?.amount)
            assertEquals("2.10", quote.changePercent)
            assertEquals(ChangePeriod.PREVIOUS_CLOSE, quote.changePeriod)
            assertEquals(FreshnessStatus.SNAPSHOT, quote.source.freshness)
            assertEquals(Instant.parse("2026-10-30T15:40:00Z"), quote.source.timestamp.toInstant())
            assertEquals(requestId, result.headers()["X-Request-ID"])
            val request = server.takeRequest()
            assertEquals("/v1/instruments/MOEX:TQBR:SBER/quote", request.path)
            assertEquals("Bearer test-token", request.getHeader("Authorization"))
        }
    }
}
