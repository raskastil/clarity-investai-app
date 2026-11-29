package ru.investnavigator.app.feature

import java.io.IOException
import java.lang.reflect.Proxy
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ru.investnavigator.api.models.*
import ru.investnavigator.app.R

class FeatureViewModelTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val demo = Profile(UUID.randomUUID(), ExperienceMode.BEGINNER, true, "RUB")
    private val account = Profile(UUID.randomUUID(), ExperienceMode.PRO, false, "USD")
    private val local = TestStorage()
    private val repo = TestRepository(demo, account)
    private val at = OffsetDateTime.parse("2026-10-30T15:40:00Z")

    @Test
    fun uncertainTradeKeepsTheExactRequestAcrossRestart() = runBlocking {
        val request = TransactionRequest(UUID.randomUUID(), "MOEX:TQBR:SBER", TradeSide.SELL, "20",
            Money("260", "RUB"), Money("0", "RUB"))
        val result = Transaction(request.id, request.instrumentId, request.side, request.quantity,
            request.unitPrice, request.fee, at, realizedGain = Money("400", "RUB"))
        val original = model()
        repo.tradeReplies += { throw IOException() }
        repo.tradeReplies += { result }
        original.submitTrade(request) { fail("Network failure must leave the request pending") }
        assertEquals(R.string.feature_network_error, original.state.value.error)
        val restored = model()
        assertEquals(request, restored.state.value.pendingTrade)
        var successfulId: UUID? = null
        restored.submitTrade(checkNotNull(restored.state.value.pendingTrade)) { successfulId = it }
        assertEquals(listOf(request, request), repo.trades)
        assertEquals(result.id, successfulId)
        assertNull(local.pendingTrade(demo.id))
        assertEquals(listOf(result), restored.state.value.ledger.value)
    }

    @Test
    fun submittingWhileTradeIsInFlightDoesNotSendASecondRequest() = runBlocking {
        val request = TransactionRequest(UUID.randomUUID(), "MOEX:TQBR:SBER", TradeSide.BUY, "1",
            Money("260", "RUB"), Money("0", "RUB"))
        val reply = CompletableDeferred<Transaction>()
        repo.tradeReplies += { reply.await() }
        val viewModel = model()
        viewModel.submitTrade(request) {}
        viewModel.submitTrade(request.copy(id = UUID.randomUUID())) { fail("Duplicate submission") }
        assertEquals(listOf(request), repo.trades)
        assertTrue(viewModel.state.value.busy)
        reply.complete(Transaction(request.id, request.instrumentId, request.side, request.quantity,
            request.unitPrice, request.fee, at))
        assertFalse(viewModel.state.value.busy)
        assertEquals("ledger/${request.id}", local.read(demo.id).route)
    }

    @Test
    fun messageRetrySurvivesRestartAndReusesTheConversationAndRequestIds() = runBlocking {
        val context = ChatContext(ChatContext.Kind.INSTRUMENT, "MOEX:TQBR:SBER")
        val conversation = UUID.randomUUID()
        val original = model()
        original.send(conversation, " Что изменилось? ", context)
        val expected = checkNotNull(local.pendingMessage(demo.id))
        assertEquals("Что изменилось?", expected.request.text)
        assertEquals(context, expected.request.context)
        val restored = model()
        restored.send(conversation, "other text", null)
        assertEquals(listOf(expected, expected), repo.sent)
        assertEquals(2, restored.state.value.messages[conversation]?.value?.size)
        assertNull(local.pendingMessage(demo.id))
    }

    @Test
    fun returningToDemoRestoresItsOwnInterestsAndRoute() = runBlocking {
        local.records[demo.id] = OwnerSettings(interests = setOf("MOEX"), route = "instrument/MOEX:TQBR:SBER")
        local.records[account.id] = OwnerSettings(interests = setOf("BINANCE"), route = "profile")
        val viewModel = model()
        assertEquals("instrument/MOEX:TQBR:SBER", viewModel.state.value.settings.route)
        viewModel.login("test@example.org", "example password") { fail("Login should succeed") }
        assertEquals(setOf("BINANCE"), viewModel.state.value.settings.interests)
        viewModel.resetDemo()
        assertEquals(0, repo.demoResets)
        viewModel.demo()
        assertEquals(setOf("MOEX"), viewModel.state.value.settings.interests)
        assertEquals("instrument/MOEX:TQBR:SBER", viewModel.state.value.settings.route)
    }

    @Test
    fun quizSendsExactVersionAndDisplaysEachServerResult() = runBlocking {
        val answers = linkedMapOf(
            "liquidity_need" to "flexible",
            "investment_horizon" to "over_five_years",
            "drawdown_tolerance" to "up_to_30_percent",
            "experience" to "over_one_year",
        )
        val viewModel = model()
        viewModel.finishOnboarding {}
        assertTrue(repo.assessments.isEmpty())
        assertTrue(local.read(demo.id).onboardingDone)
        for (level in RiskProfile.Level.entries) {
            repo.nextRisk = RiskProfile(level)
            viewModel.assess(answers) {}
            assertEquals(level, viewModel.state.value.risk.value?.level)
        }
        val expected = RiskAnswers("1", listOf(
            RiskAnswer("experience", "over_one_year"),
            RiskAnswer("drawdown_tolerance", "up_to_30_percent"),
            RiskAnswer("investment_horizon", "over_five_years"),
            RiskAnswer("liquidity_need", "flexible"),
        ))
        assertEquals(List(3) { expected }, repo.assessments)
    }

    private fun model() = FeatureViewModel(repo, local, local, scope)

    private class TestRepository(private val demo: Profile, private val account: Profile) :
        FeatureRepository by unexpectedCalls() {
        private val at = OffsetDateTime.parse("2026-10-30T15:40:00Z")
        private val history = mutableListOf<Transaction>()
        private val messages = mutableMapOf<UUID, List<ChatMessage>>()
        val trades = mutableListOf<TransactionRequest>()
        val tradeReplies = ArrayDeque<suspend () -> Transaction>()
        val sent = mutableListOf<PendingMessage>()
        val assessments = mutableListOf<RiskAnswers>()
        var nextRisk = RiskProfile(RiskProfile.Level.CONSERVATIVE)
        var demoResets = 0

        override suspend fun restore() = demo()
        override suspend fun demo() = Credentials(demo.id, true, "demo") to demo
        override suspend fun login(email: String, password: String) =
            Credentials(account.id, false, "account") to account

        override suspend fun capabilities() = Capabilities(true, true, true, SourceKind.SYNTHETIC)
        override suspend fun onboard(mode: ExperienceMode) = Onboarding(mode, at)
        override suspend fun assess(answers: RiskAnswers): RiskProfile {
            assessments += answers
            return nextRisk
        }
        override suspend fun resetDemo() { demoResets++ }
        override suspend fun overview(): Overview {
            val zero = Money("0", "RUB")
            return Overview(zero, zero, zero, "0", zero, emptyList(), DataSource(SourceKind.SYNTHETIC, "test", at))
        }
        override suspend fun positions() = emptyList<Position>()
        override suspend fun transactions() = history.toList()
        override suspend fun trade(request: TransactionRequest): Transaction {
            trades += request
            return tradeReplies.removeFirst().invoke().also { history += it }
        }

        override suspend fun send(id: UUID, request: ChatRequest): ChatTurn {
            sent += PendingMessage(id, request)
            if (sent.size == 1) throw IOException()
            val user = ChatMessage(request.id, ChatMessage.Role.USER, request.text, at)
            val assistant = ChatMessage(UUID.randomUUID(), ChatMessage.Role.ASSISTANT, "Ответ", at.plusSeconds(1))
            messages[id] = listOf(user, assistant)
            return ChatTurn(user, assistant)
        }

        override suspend fun conversations() = emptyList<Conversation>()
        override suspend fun messages(id: UUID) = messages[id].orEmpty()
    }

    private class TestStorage : FeatureVault, FeatureSettings {
        val records = mutableMapOf<UUID, OwnerSettings>()
        private val messages = mutableMapOf<UUID, PendingMessage?>()
        private val trades = mutableMapOf<UUID, TransactionRequest?>()
        override suspend fun read(owner: UUID) = records[owner] ?: OwnerSettings()
        override suspend fun active(): Credentials? = null
        override suspend fun demo(): Credentials? = null
        override suspend fun activate(credentials: Credentials) = Unit
        override suspend fun signOut(credentials: Credentials) = Unit
        override suspend fun name(owner: UUID, value: String) { records[owner] = read(owner).copy(displayName = value) }
        override suspend fun interests(owner: UUID, value: Set<String>) { records[owner] = read(owner).copy(interests = value) }
        override suspend fun route(owner: UUID, value: String) { records[owner] = read(owner).copy(route = value) }
        override suspend fun finishOnboarding(owner: UUID) { records[owner] = read(owner).copy(onboardingDone = true) }
        override suspend fun pendingMessage(owner: UUID) = messages[owner]
        override suspend fun saveMessage(owner: UUID, message: PendingMessage?) { messages[owner] = message }
        override suspend fun pendingTrade(owner: UUID) = trades[owner]
        override suspend fun saveTrade(owner: UUID, request: TransactionRequest?) { trades[owner] = request }
    }

    private companion object {
        fun unexpectedCalls(): FeatureRepository =
            Proxy.newProxyInstance(FeatureRepository::class.java.classLoader, arrayOf(FeatureRepository::class.java)) {
                _, method, _ -> error("Unexpected repository call: ${method.name}")
            } as FeatureRepository
    }
}
