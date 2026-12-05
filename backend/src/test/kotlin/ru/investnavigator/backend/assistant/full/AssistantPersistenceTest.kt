package ru.investnavigator.backend.assistant.full

import com.google.gson.JsonParser
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.flywaydb.core.Flyway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.postgresql.ds.PGSimpleDataSource
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class AssistantPersistenceTest {
    @Test
    fun `history is owner scoped and concurrent duplicate returns durable original pair`() = withDatabase { data, _ ->
        runBlocking {
            val owner = data.owner()
            val another = data.owner()
            val conversationId = UUID.randomUUID()
            val context = AssistantContext(AssistantContextKind.INSTRUMENT, SBER)
            val request = AssistantMessageRequest(UUID.randomUUID(), "Почему изменилась цена SBER?")
            val prefetchStarted = CompletableDeferred<Unit>()
            val unblock = CompletableDeferred<Unit>()
            val quoteCalls = AtomicInteger()
            val store = AssistantJdbcStore(data)
            val service = AssistantService(store, object : Fixtures() {
                override suspend fun quote(owner: AssistantOwner, instrumentId: String): AssistantQuote {
                    quoteCalls.incrementAndGet()
                    prefetchStarted.complete(Unit)
                    unblock.await()
                    return fixtureQuote()
                }
            })

            assertTrue(service.history(owner, conversationId).isEmpty())
            val created = service.create(owner, AssistantConversationRequest(conversationId, context, "Разбор SBER"))
            assertEquals(created, service.create(owner, AssistantConversationRequest(conversationId, context, "Разбор SBER")))
            assertTrue(service.conversations(another).isEmpty())

            val original = async { service.send(owner, conversationId, request) }
            withTimeout(1_000) { prefetchStarted.await() }
            val duplicate = async { service.send(owner, conversationId, request) }
            delay(150)
            assertTrue(service.history(owner, conversationId).isEmpty())
            unblock.complete(Unit)
            val pair = original.await()
            assertEquals(pair, duplicate.await())
            val refs = assertNotNull(pair.assistant.evidence).map { it.id }.toSet()
            assertTrue(assertNotNull(pair.assistant.claims).filter { claim -> claim.text.any(Char::isDigit) }
                .all { it.evidenceRefs.isNotEmpty() && refs.containsAll(it.evidenceRefs) })
            assertEquals(1, quoteCalls.get())
            assertEquals(pair, AssistantService(store, Fixtures()).send(owner.copy(mode = AssistantMode.PRO), conversationId, request))
            assertEquals(listOf(pair.user, pair.assistant), service.history(owner, conversationId))
            assertTrue(service.history(another, conversationId).isEmpty())

            val separate = service.send(another, conversationId, request.copy(instrumentId = LKOH))
            assertNotEquals(pair.assistant.id, separate.assistant.id)
            assertEquals(listOf(separate.user, separate.assistant), service.history(another, conversationId))
            assertFault("conflict") { service.send(owner, conversationId, request.copy(text = "Другое сообщение")) }
            assertFault("conflict") { service.create(owner, AssistantConversationRequest(conversationId, context, "Другое название")) }

            data.connection.use { connection ->
                connection.autoCommit = false
                store.clearDemoHistory(connection, owner)
                connection.commit()
            }
            assertTrue(service.history(owner, conversationId).isEmpty())
            assertTrue(service.conversations(owner).isEmpty())
            assertEquals(2, service.history(another, conversationId).size)
        }
    }

    @Test
    fun `expired claim resumes with the same answer id and fences the prior worker`() = withDatabase { data, _ ->
        runBlocking {
            val owner = data.owner()
            val conversation = UUID.randomUUID()
            val request = AssistantMessageRequest(UUID.randomUUID(), "Почему изменилась цена?", SBER)
            val firstStore = AssistantJdbcStore(data)
            val claim = firstStore.reserve(owner, conversation, request, request.initialContext()) as AssistantReservation.Claimed
            val restarted = AssistantJdbcStore(data)
            assertEquals(
                AssistantReservation.Pending,
                restarted.reserve(owner, conversation, request, request.initialContext()),
            )
            data.connection.use { connection ->
                connection.prepareStatement(
                    "UPDATE assistant_turn SET lease_until = clock_timestamp() - INTERVAL '1 second' WHERE owner_id = ? AND message_id = ?",
                ).use {
                    it.setObject(1, owner.id)
                    it.setObject(2, request.id)
                    assertEquals(1, it.executeUpdate())
                }
            }
            val second = restarted.reserve(owner, conversation, request, request.initialContext()) as AssistantReservation.Claimed
            assertEquals(claim.user, second.user)
            assertEquals(claim.answerId, second.answerId)
            assertNotEquals(claim.leaseToken, second.leaseToken)
            val response = AssistantMessage(claim.answerId.toString(), "ASSISTANT", "Ответ", claim.user.timestamp)
            assertFalse(firstStore.complete(owner.id, conversation, claim, response))
            assertTrue(restarted.complete(owner.id, conversation, second, response))
            assertEquals(
                AssistantTurn(claim.user, response),
                AssistantService(firstStore, Fixtures()).send(owner, conversation, request),
            )
        }
    }

    @Test
    fun `legacy V1 history survives migration and repeated legacy message returns original pair`() =
        withDatabase(legacy = true) { data, migrate ->
            runBlocking {
                val owner = data.owner()
                val conversation = UUID.randomUUID()
                val question = AssistantMessageRequest(UUID.randomUUID(), "Почему изменилась цена SBER?", SBER)
                val answerId = UUID.randomUUID()
                data.connection.use { connection ->
                    connection.prepareStatement(
                        """
                        INSERT INTO chat_turn (owner_id, conversation_id, message_id, instrument_id, question, answer_id, answer, mode, observed_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'Исходный ответ', 'BEGINNER', '2026-10-30T15:40:00Z')
                        """.trimIndent(),
                    ).use {
                        listOf(owner.id, conversation, question.id, SBER, question.text, answerId).forEachIndexed { i, value ->
                            it.setObject(i + 1, value)
                        }
                        assertEquals(1, it.executeUpdate())
                    }
                }
                migrate()
                val service = AssistantService(AssistantJdbcStore(data), Fixtures())
                val historic = service.history(owner, conversation)
                assertEquals(2, historic.size)
                val pair = service.send(owner, conversation, question)
                assertEquals(historic, listOf(pair.user, pair.assistant))
                assertEquals("Исходный ответ", pair.assistant.text)
                assertEquals(answerId.toString(), pair.assistant.id)
                assertEquals("DEMO", pair.assistant.label)
            }
        }

    @Test
    fun `routes use injected session owner and bound JSON inputs`() = withDatabase { data, _ ->
        runBlocking {
            val owner = data.owner()
            val another = data.owner(demo = false)
            val service = AssistantService(AssistantJdbcStore(data), Fixtures())
            val server = embeddedServer(Netty, environment = applicationEnvironment(), configure = {
                connector {
                    host = "127.0.0.1"
                    port = 0
                }
                connectionGroupSize = 1
                workerGroupSize = 2
                callGroupSize = 2
            }) {
                routing {
                    assistantRoutes(service, requireOwner = { call ->
                        when (call.request.headers["Authorization"]) {
                            "Bearer test-owner" -> owner
                            "Bearer test-another" -> another
                            else -> throw AssistantException(io.ktor.http.HttpStatusCode.Unauthorized, "unauthorized", "Откройте сессию.")
                        }
                    })
                }
            }.start()
            try {
                val client = HttpClient.newHttpClient()
                val port = server.engine.resolvedConnectors().single().port
                val conversation = UUID.randomUUID()
                val messageId = UUID.randomUUID()
                val path = "/v1/chat/conversations/${conversation}/messages"
                fun send(relative: String, body: String? = null, token: String? = "test-owner"): HttpResponse<String> {
                    val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${port}${relative}"))
                        .timeout(Duration.ofSeconds(5))
                    token?.let { request.header("Authorization", "Bearer ${it}") }
                    if (body != null) request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
                    return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
                }
                assertEquals(401, send(path, token = null).statusCode())
                val payload = """
                    {"id":"${messageId}","text":"Что произошло с акциями Сбербанка сегодня? Объясни, что показывает график.",
                     "context":{"kind":"INSTRUMENT","instrumentId":"${SBER}"},
                     "chartRange":"WEEK","sessionDate":"2026-10-30","mode":"PRO"}
                """.trimIndent()
                val answer = send(path, payload)
                assertEquals(answer.body(), 201, answer.statusCode())
                assertTrue(answer.headers().firstValue("X-Request-ID").isPresent)
                val json = JsonParser.parseString(answer.body()).asJsonObject.getAsJsonObject("assistant")
                assertEquals(json.get("text"), json.get("answerText"))
                assertEquals("DEMO", json.get("label").asString)
                assertEquals("PRO", json.get("mode").asString)
                assertContains(json.get("text").asString, "Цена открытия — 255,10 ₽")
                assertEquals("session", json.getAsJsonArray("evidence")[0].asJsonObject.get("id").asString)
                assertEquals("2026-10-30", json.getAsJsonArray("evidence")[0].asJsonObject.get("through").asString)
                assertEquals(JsonParser.parseString(answer.body()), JsonParser.parseString(send(path, payload).body()))
                assertEquals("[]", send(path, token = "test-another").body())
                assertEquals(409, send(path, payload.replace("WEEK", "MONTH")).statusCode())
                assertEquals(409, send(path, payload.replace("2026-10-30", "2026-10-29")).statusCode())
                assertEquals(409, send(path, payload.replace("PRO", "BEGINNER")).statusCode())
                assertEquals(400, send(path, payload.replace("2026-10-30", "2026-02-30")).statusCode())
                assertEquals(400, send(path, payload.replace("WEEK", "ALL")).statusCode())
                assertEquals(400, send("/v1/chat/conversations/1-1-1-1-1/messages").statusCode())
                assertEquals(400, send(path + "?limit=1000000").statusCode())
                assertEquals(400, send(path, """{"id":"${UUID.randomUUID()}","text":"${"x".repeat(601)}"}""").statusCode())
                assertEquals(400, send(path, " ".repeat(4_097)).statusCode())
            } finally {
                server.stop(0, 1_000)
            }
        }
    }
}

internal open class Fixtures : AssistantResolvers {
    override suspend fun quote(owner: AssistantOwner, instrumentId: String): AssistantQuote? =
        fixtureQuote().takeIf { instrumentId == SBER }
    override suspend fun candles(owner: AssistantOwner, instrumentId: String, limit: Int): AssistantCandleSeries? =
        fixtureCandles().takeIf { instrumentId == SBER }
    override suspend fun portfolio(ownerId: UUID): AssistantPortfolio? = fixturePortfolio()
    override suspend fun risk(ownerId: UUID): AssistantRisk? = fixtureRisk()
}

internal fun withDatabase(legacy: Boolean = false, test: (PGSimpleDataSource, () -> Unit) -> Unit) {
    val port = System.getenv("ASSISTANT_TEST_DB_PORT")?.toIntOrNull()
    assumeTrue("Set ASSISTANT_TEST_DB_PORT to the isolated PostgreSQL fixture port", port != null)
    require(port != null && port in 1_024..65_535 && port != 55_432)
    val schema = "assistant_test_" + UUID.randomUUID().toString().replace("-", "")
    val url = "jdbc:postgresql://127.0.0.1:${port}/assistant_test"
    val data = PGSimpleDataSource().apply {
        setURL(url)
        user = "assistant_test"
        System.getenv("ASSISTANT_TEST_DB_PASSWORD")?.let { password = it }
        currentSchema = schema
        connectTimeout = 2
        socketTimeout = 5
    }
    val flyway = Flyway.configure().dataSource(data).schemas(schema).defaultSchema(schema)
    try {
        if (legacy) Flyway.configure().dataSource(data).schemas(schema).defaultSchema(schema).target("2").load().migrate()
        else flyway.load().migrate()
        test(data) { flyway.load().migrate() }
    } finally {
        data.connection.use { connection ->
            connection.createStatement().use { it.execute("DROP SCHEMA IF EXISTS ${schema} CASCADE") }
        }
    }
}

internal fun PGSimpleDataSource.owner(demo: Boolean = true): AssistantOwner {
    val owner = AssistantOwner(UUID.randomUUID(), AssistantMode.BEGINNER, demo)
    connection.use { connection ->
        connection.prepareStatement("INSERT INTO demo_owner (id, token_hash, mode) VALUES (?, ?, 'BEGINNER')").use {
            it.setObject(1, owner.id)
            it.setBytes(2, java.security.MessageDigest.getInstance("SHA-256").digest(owner.id.toString().toByteArray()))
            assertEquals(1, it.executeUpdate())
        }
    }
    return owner
}

internal suspend fun assertFault(code: String, block: suspend () -> Unit) {
    try {
        block()
        fail("Expected assistant failure ${code}")
    } catch (failure: AssistantException) {
        assertEquals(code, failure.code)
    }
}
