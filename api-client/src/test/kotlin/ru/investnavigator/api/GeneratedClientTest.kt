package ru.investnavigator.api

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import ru.investnavigator.api.apis.MarketApi
import ru.investnavigator.api.infrastructure.ApiClient
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.FreshnessStatus
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class GeneratedClientTest {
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
