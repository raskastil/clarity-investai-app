package ru.investnavigator.backend.auth.full

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.junit.Assume.assumeTrue
import org.postgresql.ds.PGSimpleDataSource
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.Quote
import ru.investnavigator.api.models.SourceKind
import ru.investnavigator.backend.portfolio.full.EligibleInstrument
import ru.investnavigator.backend.portfolio.full.PortfolioMarket
import java.math.BigDecimal
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Connection
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import ru.investnavigator.api.models.DataSource as MarketSource

internal class AccountsTestServer(
    val market: TestMarket = TestMarket(),
    private val educationalMarketMode: Boolean = true,
    schemaVersion: String? = null,
    private val resetHistory: (Connection, UUID) -> Unit = { _, _ -> },
) : AutoCloseable {
    private val databaseUrl = System.getenv("INVEST_ACCOUNTS_TEST_JDBC_URL")
    private val schema = "accounts_" + UUID.randomUUID().toString().replace("-", "")
    val db = PGSimpleDataSource()
    val clock = AccountsTestClock(Instant.parse("2026-11-06T14:10:00Z"))
    val smtp: SmtpTestServer
    private var app: io.ktor.server.engine.EmbeddedServer<io.ktor.server.netty.NettyApplicationEngine, io.ktor.server.netty.NettyApplicationEngine.Configuration>
    private var baseUrl: String
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    init {
        assumeTrue("Set INVEST_ACCOUNTS_TEST_JDBC_URL to run PostgreSQL integration tests", databaseUrl != null)
        db.setURL(requireNotNull(databaseUrl))
        System.getenv("INVEST_ACCOUNTS_TEST_DB_USER")?.let { db.user = it }
        System.getenv("INVEST_ACCOUNTS_TEST_DB_PASSWORD")?.let { db.password = it }
        db.currentSchema = schema
        migrate(schemaVersion)
        smtp = SmtpTestServer()
        app = start()
        baseUrl = baseUrl()
    }

    fun restart() {
        app.stop(0, 2_000)
        migrate(null)
        app = start()
        baseUrl = baseUrl()
    }

    private fun migrate(version: String?) {
        val config = Flyway.configure().dataSource(db).schemas(schema)
        if (version != null) config.target(version)
        config.load().migrate()
    }

    private fun start() = embeddedServer(Netty, host = "127.0.0.1", port = 0) {
        val feature = AccountsFeature(
            db, market.adapter,
            SmtpAccountMailer(SmtpAccountConfig("127.0.0.1", smtp.port, "academy@example.test", SmtpSecurity.PLAIN)),
            clock, educationalMarketMode, resetHistory,
        )
        routing { accountRoutes(feature) }
    }.start(wait = false)

    private fun baseUrl() = "http://127.0.0.1:" + runBlocking { app.engine.resolvedConnectors().single().port }

    fun request(
        path: String,
        method: String = "GET",
        body: String? = null,
        bearer: String? = null,
        requestId: String? = null,
    ): Reply {
        val request = HttpRequest.newBuilder(URI.create("$baseUrl/v1/$path")).timeout(Duration.ofSeconds(15))
        if (bearer != null) request.header("Authorization", "Bearer $bearer")
        if (requestId != null) request.header("X-Request-ID", requestId)
        if (body != null) request.header("Content-Type", "application/json")
        request.method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
        val response = http.send(request.build(), HttpResponse.BodyHandlers.ofString())
        return Reply(response.statusCode(), response.body(), response.headers().firstValue("X-Request-ID").orElseThrow())
    }

    fun demo(mode: String = "BEGINNER"): String = request("demo/sessions", "POST", """{"mode":"$mode"}""")
        .also { assertEquals(201, it.status) }.json.get("accessToken").asString

    fun register(email: String = "learner@example.test", password: String = "initial-complex-password"): Reply =
        request("auth/register", "POST", credentials(email, password))

    fun login(email: String, password: String = "initial-complex-password"): Reply =
        request("auth/login", "POST", credentials(email, password))

    fun verifiedAccount(email: String): JsonObject {
        assertEquals(202, register(email).status)
        val message = smtp.next()
        assertEquals(email, message.recipient)
        assertEquals(204, request("auth/verify-email", "POST", """{"token":"${message.token}"}""").status)
        return login(email).also { assertEquals(200, it.status) }.json
    }

    fun ownerId(bearer: String): UUID =
        UUID.fromString(request("me", bearer = bearer).json.get("id").asString)

    override fun close() {
        app.stop(0, 2_000)
        smtp.close()
        db.connection.use { it.update("DROP SCHEMA \"$schema\" CASCADE") }
    }

    private fun credentials(email: String, password: String) =
        """{"email":"$email","password":"$password"}"""
}

internal class Reply(val status: Int, val body: String, val requestId: String) {
    val json: JsonObject get() = JsonParser.parseString(body).asJsonObject

    fun assertError(expectedStatus: Int, code: String) {
        assertEquals(expectedStatus, status, "Unexpected HTTP status")
        assertEquals(code, json.get("code").asString)
        assertEquals(requestId, json.get("requestId").asString)
        assertTrue(json.get("message").asString.isNotBlank())
    }
}

internal class AccountsTestClock(initial: Instant) : Clock() {
    private val value = AtomicReference(initial)

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = fixed(instant(), zone)

    override fun instant(): Instant = value.get()

    fun advance(duration: Duration) {
        value.updateAndGet { it + duration }
    }
}

internal class TestMarket {
    val stock = Instrument("MOEX:TQBR:SBER", "SBER", "Сбербанк", "MOEX", InstrumentKind.STOCK, "RUB")
    val fund = Instrument("MOEX:TQTF:DEMOFUND", "DF", "Фонд", "MOEX", InstrumentKind.FUND, "RUB")
    val crypto = Instrument("DEMOCRYPTO:BTC:USD", "BTC/USD", "Биткоин", "DEMOCRYPTO", InstrumentKind.CRYPTO, "USD")
    val markDate: LocalDate = LocalDate.parse("2026-11-05")
    val marks = mutableMapOf(stock.id to "125", fund.id to "15", crypto.id to "2000")
    val rates = mutableMapOf<Triple<String, String, LocalDate>, FxEvidence>()
    val observedDatasets = LinkedBlockingQueue<Boolean>()

    val adapter = PortfolioMarket(
        eligibleInstrument = { synthetic, id ->
            observedDatasets.add(synthetic)
            listOf(stock, fund, crypto).firstOrNull { it.id == id }?.let {
                EligibleInstrument(it, if (it.kind == InstrumentKind.CRYPTO) BigDecimal("0.0001") else BigDecimal.ONE)
            }
        },
        quote = { synthetic, id ->
            observedDatasets.add(synthetic)
            listOf(stock, fund, crypto).firstOrNull { it.id == id }?.let { instrument ->
                marks[id]?.let { Quote(id, source(synthetic, markDate), Money(it, instrument.currency)) }
            }
        },
        datedFx = { synthetic, from, to, date ->
            observedDatasets.add(synthetic)
            synchronized(rates) { rates[Triple(from, to, date)] }
        },
        source = { synthetic -> source(synthetic, markDate) },
    )

    fun rate(from: String, to: String, date: String, evidenceFrom: String, evidenceTo: String, amount: String) {
        val day = LocalDate.parse(date)
        synchronized(rates) {
            rates[Triple(from, to, day)] = FxEvidence(evidenceFrom, evidenceTo, amount, source(true, day))
        }
    }

    private fun source(synthetic: Boolean, date: LocalDate) = MarketSource(
        if (synthetic) SourceKind.SYNTHETIC else SourceKind.EXCHANGE,
        if (synthetic) "Test training quotes" else "Test exchange",
        date.atStartOfDay().atOffset(ZoneOffset.UTC),
        freshness = if (synthetic) FreshnessStatus.SNAPSHOT else FreshnessStatus.FRESH,
    )
}

internal class SmtpTestServer : AutoCloseable {
    private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val messages = LinkedBlockingQueue<SmtpMessage>()
    private val rejectNext = AtomicBoolean(false)
    private val service = thread(isDaemon = true, name = "test-smtp") {
        try {
            while (!listener.isClosed) {
                listener.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val output = socket.getOutputStream().bufferedWriter(Charsets.US_ASCII)
                    fun reply(line: String) {
                        output.write("$line\r\n")
                        output.flush()
                    }

                    var recipient: String? = null
                    reply("220 smtp.example.test")
                    while (true) {
                        val line = input.readLine() ?: break
                        when {
                            line.startsWith("EHLO ") -> reply("250-smtp.example.test\r\n250 8BITMIME")
                            line.startsWith("MAIL FROM:") -> reply("250 sender accepted")
                            line.startsWith("RCPT TO:<") -> {
                                recipient = line.substringAfter('<').substringBefore('>')
                                reply("250 recipient accepted")
                            }
                            line == "DATA" -> {
                                reply("354 send message")
                                val body = generateSequence(input::readLine).takeWhile { it != "." }.toList()
                                val rejected = rejectNext.getAndSet(false)
                                reply(if (rejected) "451 temporary failure" else "250 queued")
                                messages.add(SmtpMessage(requireNotNull(recipient), body, rejected))
                            }
                            line == "QUIT" -> {
                                reply("221 closing")
                                break
                            }
                            else -> reply("500 invalid command")
                        }
                    }
                }
            }
        } catch (failure: SocketException) {
            if (!listener.isClosed) throw failure
        }
    }

    val port: Int = listener.localPort

    fun failNextDelivery() = rejectNext.set(true)

    fun next() = checkNotNull(messages.poll(8, TimeUnit.SECONDS)) { "Timed out waiting for SMTP DATA" }

    override fun close() {
        listener.close()
        service.join(2_000)
    }
}

internal class SmtpMessage(val recipient: String, private val lines: List<String>, val rejected: Boolean) {
    val subject: String get() = decode(lines.first { it.startsWith("Subject: =?UTF-8?B?") }
        .removePrefix("Subject: =?UTF-8?B?").removeSuffix("?="))
    val body: String get() = decode(lines.drop(lines.indexOf("") + 1).joinToString(""))
    val token: String get() = body.trimEnd().lineSequence().last()

    private fun decode(value: String) = Base64.getDecoder().decode(value).toString(Charsets.UTF_8)
}
