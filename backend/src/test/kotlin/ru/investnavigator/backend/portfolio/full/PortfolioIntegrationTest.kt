package ru.investnavigator.backend.portfolio.full

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import ru.investnavigator.backend.auth.full.AccountsTestServer
import ru.investnavigator.backend.auth.full.Reply
import ru.investnavigator.backend.auth.full.TestMarket
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortfolioIntegrationTest {
    @Test
    fun rankingUsesPrivateMonthlySalesAndRequiresAnExplicitAliasForPublication() = AccountsTestServer().use { app ->
        val endpoint = "me/monthly-ranking"
        val consent = "me/ranking-participation"
        app.request(endpoint).assertError(401, "unauthorized")
        val viewer = app.account()
        val other = app.verifiedAccount("neighbor@example.test").get("accessToken").asString
        assertEquals(0, app.request(endpoint, bearer = viewer).json.getAsJsonObject("viewer").get("sales").asInt)
        val demo = app.demo()
        assertTrue(app.request(endpoint, bearer = demo).json.get("demo").asBoolean)
        for (bearer in listOf(other, viewer)) {
            assertEquals(201, app.record(bearer, trade("BUY", "10", "100", "10", date = "2026-10-30")).status)
            val sale = trade("SELL", "5", "90", "5", date = "2026-11-02")
            repeat(2) { assertEquals(201, app.record(bearer, sale).status) }
        }
        assertEquals(0, app.request(endpoint, bearer = viewer).json.getAsJsonArray("rows").size())
        assertEquals(200, app.request(consent, "PUT", """{"alias":"Север"}""", other).status)
        app.request(consent, "PUT", """{"alias":"secret@example.test"}""", viewer).assertError(400, "invalid_request")
        val table = app.request(consent, "PUT", """{"alias":"Ирис"}""", viewer).json
        val own = table.getAsJsonObject("viewer")
        assertEquals(1, own.get("sales").asInt)
        assertEquals("450.00", own.get("proceedsRub").asString)
        assertEquals("-60.00", own.get("realizedRub").asString)
        assertEquals("-11.88", own.get("returnPercent").asString)
        val rows = table.getAsJsonArray("rows").map { it.asJsonObject }
        assertEquals(listOf("Ирис", "Север"), rows.map { it.get("alias").asString })
        assertEquals(listOf(1, 1), rows.map { it.get("rank").asInt })
        assertEquals(listOf(true, false), rows.map { it.get("viewer").asBoolean })
        assertEquals(setOf("rank", "alias", "sales", "returnPercent", "viewer"), rows.last().keySet())
        assertEquals(200, app.request(consent, "PUT", """{"alias":null}""", other).status)
        assertEquals(1, app.request(endpoint, bearer = viewer).json.getAsJsonArray("rows").size())
    }

    @Test
    fun monthlyWindowUsesMoscowMidnightAndCarriesEarlierPurchasesIntoCostBasis() = AccountsTestServer().use { app ->
        val email = "calendar@example.test"
        val bearer = app.verifiedAccount(email).get("accessToken").asString
        assertEquals(201, app.record(bearer, trade("BUY", "10", "100", "0", date = "2026-10-01")).status)
        fun sell(at: String) = trade("SELL", "1", "120", "0", date = "2026-10-31")
            .replace("2026-10-31T12:00:00Z", at)
        assertEquals(201, app.record(bearer, sell("2026-10-31T20:59:59Z")).status)
        assertEquals(201, app.record(bearer, sell("2026-10-31T21:00:00Z")).status)
        val result = app.request("me/monthly-ranking", bearer = bearer).json.getAsJsonObject("viewer")
        assertEquals(1, result.get("sales").asInt)
        assertEquals("20.00", result.get("returnPercent").asString)
        app.clock.advance(java.time.Duration.ofDays(30))
        val renewed = app.login(email).json.get("accessToken").asString
        val december = app.request("me/monthly-ranking", bearer = renewed).json
        assertEquals("2026-12", december.get("month").asString)
        assertEquals(0, december.getAsJsonObject("viewer").get("sales").asInt)
        assertFalse(december.getAsJsonObject("viewer").has("rank"))
    }

    @Test
    fun weightedAverageBuyFeesNetSellFeesAndPartialQuoteCoverage() = AccountsTestServer().use { app ->
        val bearer = app.account()
        assertEquals(201, app.record(bearer, trade("BUY", "10", "100", "10", date = "2026-11-01")).status)
        assertEquals(201, app.record(bearer, trade("BUY", "5", "120", "5", date = "2026-11-02")).status)
        val sale = app.record(bearer, trade("SELL", "6", "130", "6", date = "2026-11-03"))
        assertEquals(201, sale.status)
        assertEquals("6", sale.json.getAsJsonObject("fee").get("amount").asString)
        assertEquals("128.00", sale.json.amount("realizedGain"))
        val position = app.positions(bearer).single()
        assertEquals("9", position.get("quantity").asString)
        assertEquals("969.00", position.amount("costBasis"))
        assertEquals("1125.00", position.amount("value"))
        val summary = app.overview(bearer)
        assertEquals("1125.00", summary.amount("openValue"))
        assertEquals("969.00", summary.amount("costBasis"))
        assertEquals("128.00", summary.amount("realizedGain"))
        assertEquals("156.00", summary.amount("unrealizedGain"))
        assertEquals("16.10", summary.get("unrealizedPercent").asString)
        assertEquals(201, app.record(bearer, trade("BUY", "10", "10", "0", id = app.market.fund.id)).status)
        app.market.marks.remove(app.market.fund.id)
        val partial = app.overview(bearer)
        assertEquals("1069.00", partial.amount("costBasis"))
        assertEquals("156.00", partial.amount("unrealizedGain"))
        assertEquals("16.10", partial.get("unrealizedPercent").asString)
        assertEquals(1, partial.getAsJsonObject("coverage").get("pricedPositions").asInt)
        assertEquals(2, partial.getAsJsonObject("coverage").get("totalPositions").asInt)
        assertTrue(partial.insight("missing_quote"))
        assertFalse(partial.has("previousOpenValue"))
        assertFalse(partial.has("dailyGain"))
        assertFalse(partial.has("dailyPercent"))
        assertFalse(partial.has("dailyBasis"))
        assertEquals(
            "MISSING_QUOTE",
            app.positions(bearer).first { it.getAsJsonObject("instrument").get("id").asString == app.market.fund.id }
                .get("valuationStatus").asString,
        )
        app.record(bearer, trade("SELL", "10", "125", "0")).assertError(409, "conflict")
        app.record(bearer, trade("BUY", "1", "125", "0", date = "2026-11-02")).assertError(409, "conflict")
        app.record(bearer, trade("BUY", "0.1", "125", "0")).assertError(400, "invalid_request")
        app.record(bearer, trade("BUY", "1", "125", "0", currency = "USD")).assertError(400, "invalid_request")
        app.record(bearer, trade("BUY", "1", "125", "0", feeCurrency = "USD")).assertError(400, "invalid_request")
        val laterInMicrosecond = trade("BUY", "1", "125", "0", date = "2026-11-04")
            .replace("12:00:00Z", "12:00:00.000000200Z")
        val recorded = app.record(bearer, laterInMicrosecond)
        assertEquals(201, recorded.status)
        assertEquals("2026-11-04T12:00:00.000000200Z", recorded.json.get("timestamp").asString)
        val earlierInMicrosecond = trade("BUY", "1", "125", "0", date = "2026-11-04")
            .replace("12:00:00Z", "12:00:00.000000100Z")
        app.record(bearer, earlierInMicrosecond).assertError(409, "conflict")
    }

    @Test
    fun fractionalFxBothOrientationsBaseChangeStableReplayAndFullClose() {
        val market = TestMarket().apply {
            rate("USD", "RUB", "2026-11-01", "USD", "RUB", "100")
            rate("USD", "RUB", "2026-11-02", "RUB", "USD", "0.008")
            rate("USD", "RUB", "2026-11-05", "RUB", "USD", "0.005")
        }
        AccountsTestServer(market).use { app ->
            val bearer = app.account()
            val id = market.crypto.id
            val buy = app.record(bearer, trade("BUY", "0.01", "1000", "1", id, "USD", date = "2026-11-01"))
            assertEquals(201, buy.status)
            assertEquals("USD", buy.json.getAsJsonObject("fxEvidence").get("fromCurrency").asString)
            val sale = trade("SELL", "0.004", "1200", "0.2", id, "USD", date = "2026-11-02")
            val sold = app.record(bearer, sale)
            assertEquals(201, sold.status)
            assertEquals("RUB", sold.json.getAsJsonObject("fxEvidence").get("fromCurrency").asString)
            assertEquals("135.00", sold.json.amount("realizedGain"))
            val score = app.request("me/monthly-ranking", bearer = bearer).json.getAsJsonObject("viewer")
            assertEquals("600.00", score.get("proceedsRub").asString)
            assertEquals("135.00", score.get("realizedRub").asString)
            market.rate("USD", "RUB", "2026-11-01", "USD", "RUB", "150")
            val holding = app.positions(bearer).single()
            assertEquals("0.006", holding.get("quantity").asString)
            assertEquals("660.00", holding.amount("costBasis"))
            assertEquals("2400.00", holding.amount("value"))
            assertEquals("200", holding.get("fxToBase").asString)
            assertEquals("1740.00", app.overview(bearer).amount("unrealizedGain"))
            assertEquals(200, app.request("me", "PATCH", """{"baseCurrency":"USD"}""", bearer).status)
            val converted = app.overview(bearer)
            assertEquals("6.60", converted.amount("costBasis"))
            assertEquals("12.00", converted.amount("openValue"))
            assertEquals("0.20", converted.amount("realizedGain"))
            assertEquals("5.40", converted.amount("unrealizedGain"))
            assertEquals("USD", converted.getAsJsonObject("costBasis").get("currency").asString)
            val replay = app.record(bearer, sale)
            assertEquals(201, replay.status)
            assertEquals(sold.body, replay.body)
            val saleInBase = JsonParser.parseString(app.request("portfolio/transactions", bearer = bearer).body)
                .asJsonArray.first().asJsonObject
            assertEquals("0.20", saleInBase.amount("realizedGain"))
            val close = app.record(bearer, trade("SELL", "0.006", "1300", "0.3", id, "USD", date = "2026-11-03"))
            assertEquals(201, close.status)
            assertEquals("0.90", close.json.amount("realizedGain"))
            assertTrue(app.positions(bearer).isEmpty())
            assertEquals("1.10", app.overview(bearer).amount("realizedGain"))
        }
    }

    @Test
    fun missingHistoricAndMarkFxAreExplicit() = AccountsTestServer().use { app ->
        val bearer = app.account()
        val cross = trade("BUY", "0.006", "1300", "0.3", app.market.crypto.id, "USD", date = "2026-11-02")
        app.record(bearer, cross).assertError(422, "missing_fx")
        assertEquals(201, app.record(bearer, trade("BUY", "2", "100", "0", date = "2026-11-02")).status)
        assertEquals(200, app.request("me", "PATCH", """{"baseCurrency":"USD"}""", bearer).status)
        val missing = app.overview(bearer)
        assertTrue(missing.insight("missing_valuation_fx"))
        assertTrue(missing.insight("missing_historical_fx"))
        assertEquals(0, missing.getAsJsonObject("coverage").get("pricedPositions").asInt)
        assertFalse(app.positions(bearer).single().get("costBasisAvailable").asBoolean)
        app.market.rate("RUB", "USD", "2026-11-05", "RUB", "USD", "0.01")
        val knownMark = app.overview(bearer)
        assertEquals("2.50", knownMark.amount("openValue"))
        assertEquals("0.00", knownMark.amount("unrealizedGain"))
        assertEquals(1, knownMark.getAsJsonObject("coverage").get("pricedPositions").asInt)
        assertEquals("MISSING_HISTORICAL_FX", app.positions(bearer).single().get("valuationStatus").asString)
        assertTrue(knownMark.insight("missing_historical_fx"))
    }

    @Test
    fun concurrentDuplicateOversellAndOwnerIsolation() = AccountsTestServer().use { app ->
        val first = app.account("first@example.test")
        val second = app.account("second@example.test")
        val key = UUID.randomUUID()
        val purchase = trade("BUY", "10", "100", "0", key = key)
        val duplicateReplies = simultaneous { app.record(first, purchase) } and { app.record(first, purchase) }
        assertEquals(listOf(201, 201), duplicateReplies.map { it.status })
        assertEquals(duplicateReplies[0].body, duplicateReplies[1].body)
        assertEquals("10", app.positions(first).single().get("quantity").asString)
        assertTrue(app.positions(second).isEmpty())
        app.record(first, trade("BUY", "11", "100", "0", key = key)).assertError(409, "conflict")
        assertEquals(201, app.record(second, trade("BUY", "3", "100", "0", key = key)).status)
        val sales = simultaneous { app.record(first, trade("SELL", "7", "130", "0")) } and {
            app.record(first, trade("SELL", "7", "130", "0"))
        }
        assertEquals(listOf(201, 409), sales.map { it.status }.sorted())
        assertEquals("3", app.positions(first).single().get("quantity").asString)
        assertEquals("3", app.positions(second).single().get("quantity").asString)
        assertEquals(2, JsonParser.parseString(app.request("portfolio/transactions", bearer = first).body).asJsonArray.size())
        assertEquals(1, JsonParser.parseString(app.request("portfolio/transactions", bearer = second).body).asJsonArray.size())
    }


    private fun AccountsTestServer.account(email: String = "trade@example.test") =
        verifiedAccount(email).get("accessToken").asString

    private fun AccountsTestServer.record(bearer: String, body: String): Reply =
        request("portfolio/transactions", "POST", body, bearer)

    private fun AccountsTestServer.positions(bearer: String): List<JsonObject> {
        val result = request("portfolio/positions", bearer = bearer)
        assertEquals(200, result.status)
        return JsonParser.parseString(result.body).asJsonArray.map { it.asJsonObject }
    }

    private fun AccountsTestServer.overview(bearer: String): JsonObject =
        request("portfolio/overview", bearer = bearer).also { assertEquals(200, it.status) }.json

    private fun JsonObject.amount(key: String) = getAsJsonObject(key).get("amount").asString

    private fun JsonObject.insight(code: String) = getAsJsonArray("insights").any { it.asJsonObject.get("code").asString == code }

    private fun trade(
        side: String,
        quantity: String,
        price: String,
        fee: String,
        id: String = "MOEX:TQBR:SBER",
        currency: String = "RUB",
        feeCurrency: String = currency,
        date: String? = null,
        key: UUID = UUID.randomUUID(),
    ): String {
        val time = date?.let { """, "executedAt":"${it}T12:00:00Z"""" }.orEmpty()
        return """{
            "id":"$key", "instrumentId":"$id", "side":"$side", "quantity":"$quantity",
            "unitPrice":{"amount":"$price","currency":"$currency"}, "fee":{"amount":"$fee","currency":"$feeCurrency"}$time
        }""".trimIndent()
    }

    private fun simultaneous(first: () -> Reply) = ConcurrentRequest(first)

    private class ConcurrentRequest(private val first: () -> Reply) {
        infix fun and(second: () -> Reply): List<Reply> {
            val workers = Executors.newFixedThreadPool(2)
            val ready = CountDownLatch(2)
            return try {
                val responses = listOf(first, second).map { request ->
                    workers.submit(Callable {
                        ready.countDown()
                        check(ready.await(5, TimeUnit.SECONDS))
                        request()
                    })
                }
                responses.map { it.get(20, TimeUnit.SECONDS) }
            } finally {
                workers.shutdownNow()
            }
        }
    }
}
