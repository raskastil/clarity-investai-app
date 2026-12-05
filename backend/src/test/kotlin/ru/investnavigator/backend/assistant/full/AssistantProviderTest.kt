package ru.investnavigator.backend.assistant.full

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.measureTimeMillis

class AssistantProviderTest {
    @Test
    fun `remote requires server entitlement and profile opt in for sanitized portfolio aggregates`() = withDatabase { data, _ ->
        runBlocking {
            val provider = FakeProvider(AssistantProviderMode.OPENAI_COMPATIBLE) {
                AssistantProviderSelection("ALLOCATION", listOf("allocation"))
            }
            val trackedPortfolioOwners = ConcurrentLinkedQueue<UUID>()
            val trackedRiskOwners = ConcurrentLinkedQueue<UUID>()
            val service = AssistantService(AssistantJdbcStore(data), object : Fixtures() {
                override suspend fun portfolio(ownerId: UUID): AssistantPortfolio {
                    trackedPortfolioOwners.add(ownerId)
                    return fixturePortfolio()
                }
                override suspend fun risk(ownerId: UUID): AssistantRisk {
                    trackedRiskOwners.add(ownerId)
                    return fixtureRisk()
                }
            }, provider)
            val account = data.owner(demo = false)
            val above = "Анна Петрова private@example.test. Какая концентрация моего портфеля?"
            val context = AssistantContext(AssistantContextKind.PORTFOLIO)
            suspend fun answer(owner: AssistantOwner) =
                service.send(owner, UUID.randomUUID(), AssistantMessageRequest(UUID.randomUUID(), above, context = context)).assistant

            assertEquals(AssistantProviderStatus.NOT_ENTITLED, answer(account).providerStatus)
            val entitled = account.copy(remoteModelEntitled = true)
            assertEquals(AssistantProviderStatus.OPT_IN_REQUIRED, answer(entitled).providerStatus)
            assertEquals(AssistantProviderStatus.NOT_ENTITLED, answer(
                entitled.copy(demo = true, portfolioRemoteOptIn = true),
            ).providerStatus)
            assertTrue(provider.calls.isEmpty())

            val allowed = answer(entitled.copy(portfolioRemoteOptIn = true))
            assertEquals(AssistantProviderStatus.READY, allowed.providerStatus)
            assertEquals(AssistantProviderMode.OPENAI_COMPATIBLE, allowed.providerMode)
            assertTrue(assertNotNull(allowed.answerText).startsWith("Распределение"))
            assertEquals("DEMO", allowed.label)
            val input = provider.calls.single()
            assertEquals(mapOf("ALLOCATION" to mapOf("STOCK" to "70", "FUND" to "30")), input.facts)
            assertEquals(setOf("ALLOCATION", "LIMITS"), input.choices.keys)
            val outbound = Gson().toJson(input)
            for (privateText in listOf("Анна", "private@example.test", account.id.toString(), "10000", "2951", SBER, "BALANCED")) {
                assertFalse("Found private input ${privateText}", privateText in outbound)
            }
            assertEquals(List(4) { account.id }, trackedPortfolioOwners.toList())
            assertEquals(List(4) { account.id }, trackedRiskOwners.toList())
        }
    }

    @Test
    fun `fake provider invalid references and timeout fall back to the same grounded explanation`() = withDatabase { data, _ ->
        runBlocking {
            val owner = data.owner()
            val request = AssistantMessageRequest(UUID.randomUUID(), "Почему изменилась цена SBER?", SBER)
            val store = AssistantJdbcStore(data)
            val baseline = AssistantService(store, Fixtures()).send(owner, UUID.randomUUID(), request).assistant
            val unsafe = FakeProvider(AssistantProviderMode.OLLAMA) {
                AssistantProviderSelection("QUOTE", listOf("invented-9000"))
            }
            val fallback = AssistantService(store, Fixtures(), unsafe).send(owner, UUID.randomUUID(), request).assistant
            assertEquals(AssistantProviderStatus.FALLBACK, fallback.providerStatus)
            assertEquals(AssistantProviderMode.DETERMINISTIC, fallback.providerMode)
            assertEquals(baseline.answerText, fallback.answerText)
            assertEquals(baseline.evidence, fallback.evidence)
            assertEquals(baseline.cards, fallback.cards)
            assertEquals(listOf("quote"), unsafe.calls.single().choices["QUOTE"])

            val stalled = FakeProvider(AssistantProviderMode.OLLAMA) {
                delay(30_000)
                error("The provider should have been cancelled")
            }
            val took = measureTimeMillis {
                val timedOut = AssistantService(store, Fixtures(), stalled).send(owner, UUID.randomUUID(), request).assistant
                assertEquals(AssistantProviderStatus.FALLBACK, timedOut.providerStatus)
                assertEquals(baseline.answerText, timedOut.answerText)
            }
            assertTrue("Took ${took} ms", took < 4_000)
        }
    }

    @Test
    fun `failed or slow prefetch degrades without reusing unsupported evidence`() = withDatabase { data, _ ->
        runBlocking {
            val owner = data.owner()
            val request = AssistantMessageRequest(UUID.randomUUID(), "Почему изменилась цена SBER?", SBER)
            val resolverCalls = ConcurrentLinkedQueue<String>()
            val service = AssistantService(AssistantJdbcStore(data), object : Fixtures() {
                override suspend fun quote(owner: AssistantOwner, instrumentId: String): AssistantQuote? {
                    resolverCalls.add(instrumentId)
                    delay(30_000)
                    return fixtureQuote()
                }
                override suspend fun candles(owner: AssistantOwner, instrumentId: String, limit: Int): AssistantCandleSeries? {
                    assertEquals(ASSISTANT_CANDLE_LIMIT, limit)
                    throw IllegalStateException("Fake data source failure")
                }
            })
            val answer = service.send(owner, UUID.randomUUID(), request).assistant
            assertEquals(AssistantAnswerStatus.DEGRADED, answer.status)
            assertTrue(assertNotNull(answer.evidenceRefs).isEmpty())
            assertTrue(assertNotNull(answer.warnings).any { it.contains("Котировка недоступна") })
            assertEquals(listOf(SBER), resolverCalls.toList())

            val ambiguous = service.send(owner, UUID.randomUUID(), request.copy(instrumentId = null)).assistant
            assertEquals(AssistantAnswerStatus.CLARIFICATION_REQUIRED, ambiguous.status)
            assertTrue(assertNotNull(ambiguous.questions).isNotEmpty())
            assertEquals(listOf(SBER), resolverCalls.toList())
        }
    }

    @Test
    fun `controlled configuration and fake Ollama HTTP response validate model output`() {
        val mock = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val received = AtomicReference<String>()
        val content = AtomicReference("""{"lead":"QUOTE","evidenceRefs":["quote"]}""")
        mock.createContext("/api/chat") { call ->
            call.use {
                received.set(it.requestBody.readAllBytes().toString(Charsets.UTF_8))
                val response = Gson().toJson(mapOf("message" to mapOf("content" to content.get()))).toByteArray()
                it.sendResponseHeaders(200, response.size.toLong())
                it.responseBody.write(response)
            }
        }
        mock.start()
        try {
            val provider = AssistantProviderConfig.fromEnvironment(mapOf(
                "ASSISTANT_PROVIDER" to "ollama",
                "ASSISTANT_PROVIDER_BASE_URL" to "http://127.0.0.1:${mock.address.port}",
                "ASSISTANT_PROVIDER_MODEL" to "test-model",
            )::get).createProvider()
            assertEquals(AssistantModeStatus(AssistantProviderMode.OLLAMA, AssistantProviderStatus.CONFIGURED), provider.modeStatus)
            val request = AssistantProviderInput("INSTRUMENT", mapOf("QUOTE" to listOf("quote")), mapOf("QUOTE" to mapOf("amount" to "260")))
            runBlocking {
                assertEquals(AssistantProviderSelection("QUOTE", listOf("quote")), provider.select(request))
                val body = JsonParser.parseString(assertNotNull(received.get())).asJsonObject
                assertEquals("test-model", body.get("model").asString)
                assertFalse(body.get("stream").asBoolean)
                assertEquals(160, body.getAsJsonObject("options").get("num_predict").asInt)
                assertFalse(body.has("tools"))
                content.set("""{"lead":"QUOTE","evidenceRefs":["quote"],"answerText":"Цена 9999"}""")
                assertNull(provider.select(request))
                content.set("x".repeat(20_000))
                assertNull(provider.select(request))
            }
        } finally {
            mock.stop(0)
        }
        val disabled = AssistantProviderConfig().createProvider()
        assertEquals(AssistantProviderStatus.DISABLED, disabled.modeStatus.status)
        val invalid = AssistantProviderConfig(AssistantProviderMode.OPENAI_COMPATIBLE, "http://example.invalid/v1", "test").createProvider()
        assertEquals(AssistantProviderStatus.MISCONFIGURED, invalid.modeStatus.status)
        val remote = AssistantProviderConfig(AssistantProviderMode.OPENAI_COMPATIBLE, "https://example.invalid/v1", "test").createProvider()
        assertEquals(AssistantProviderStatus.MISCONFIGURED, remote.modeStatus.status)
    }

    @Test
    fun `openai compatible provider exchanges bounded selections with an intercepted test endpoint`() = runBlocking {
        val selection = AtomicReference("""{"lead":"ALLOCATION","evidenceRefs":["allocation"]}""")
        val captured = AtomicReference<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            captured.set(request)
            val envelope = Gson().toJson(mapOf("choices" to listOf(mapOf("message" to mapOf("content" to selection.get())))))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(envelope.toResponseBody()).build()
        }
        val provider = AssistantProviderConfig.fromEnvironment(mapOf(
            "ASSISTANT_PROVIDER" to "openai_compatible",
            "ASSISTANT_PROVIDER_BASE_URL" to "https://assistant.example.invalid/v1",
            "ASSISTANT_PROVIDER_MODEL" to "test-model",
            "ASSISTANT_PROVIDER_API_KEY" to "test-only",
        )::get).createProvider(http)
        val input = AssistantProviderInput(
            "PORTFOLIO", mapOf("ALLOCATION" to listOf("allocation")),
            mapOf("ALLOCATION" to mapOf("STOCK" to "70", "FUND" to "30")),
        )
        assertEquals(AssistantModeStatus(AssistantProviderMode.OPENAI_COMPATIBLE, AssistantProviderStatus.CONFIGURED), provider.modeStatus)
        assertEquals(AssistantProviderSelection("ALLOCATION", listOf("allocation")), provider.select(input))
        val request = assertNotNull(captured.get())
        assertEquals("POST", request.method)
        assertEquals("https://assistant.example.invalid/v1/chat/completions", request.url.toString())
        assertEquals("Bearer test-only", request.header("Authorization"))
        val buffer = Buffer()
        assertNotNull(request.body).writeTo(buffer)
        val body = JsonParser.parseString(buffer.readUtf8()).asJsonObject
        assertEquals("test-model", body.get("model").asString)
        assertEquals(160, body.get("max_tokens").asInt)
        assertFalse(body.get("stream").asBoolean)
        assertFalse(body.has("tools"))
        val payload = JsonParser.parseString(body.getAsJsonArray("messages")[1].asJsonObject.get("content").asString)
            .asJsonObject.getAsJsonObject("facts")
        assertEquals("""{"ALLOCATION":{"STOCK":"70","FUND":"30"}}""", payload.toString())
        selection.set("""{"lead":"ALLOCATION","evidenceRefs":["allocation"],"answerText":"Выдуманная цена"}""")
        assertNull(provider.select(input))
    }
}

private class FakeProvider(
    mode: AssistantProviderMode,
    private val reply: suspend (AssistantProviderInput) -> AssistantProviderSelection?,
) : AssistantProvider {
    override val modeStatus = AssistantModeStatus(mode, AssistantProviderStatus.CONFIGURED)
    val calls = ConcurrentLinkedQueue<AssistantProviderInput>()

    override suspend fun select(input: AssistantProviderInput): AssistantProviderSelection? {
        calls.add(input)
        return reply(input)
    }
}
