package ru.investnavigator.app.feature

import java.io.IOException
import java.lang.reflect.Proxy
import java.time.OffsetDateTime
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ru.investnavigator.app.R

class FeatureViewModelTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val at = OffsetDateTime.parse("2026-10-30T15:40:00Z")
    private val demo = Profile(UUID.randomUUID(), ExperienceMode.BEGINNER, true, "RUB")
    private val account = Profile(UUID.randomUUID(), ExperienceMode.PRO, false, "USD", onboardingCompletedAt = at)
    private val local = TestFeatureStorage()
    private val repo = TestRepository(demo, account)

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
        val key = UUID.randomUUID()
        val session = LocalDate.parse("2026-10-30")
        original.send(conversation, " Что изменилось? ", context, key, ChartRange.MONTH, session)
        val expected = checkNotNull(local.pendingMessage(demo.id))
        assertEquals(key, expected.request.id)
        assertEquals(ChartRange.MONTH, expected.request.chartRange)
        assertEquals(session, expected.request.sessionDate)
        assertEquals("Что изменилось?", expected.request.text)
        assertEquals(context, expected.request.context)
        original.changeMode(ExperienceMode.PRO)
        assertEquals(ExperienceMode.PRO, original.state.value.profile?.mode)
        val restored = model()
        restored.send(conversation, "other text", null)
        restored.send(conversation, "duplicate", context, key, ChartRange.MONTH, session)
        assertEquals(listOf(expected, expected), repo.sent)
        assertEquals(2, restored.state.value.messages[conversation]?.value?.size)
        assertNull(local.pendingMessage(demo.id))
    }

    @Test
    fun returningToDemoRestoresItsOwnInterestsAndRoute() = runBlocking {
        local.demoCredentials = Credentials(demo.id, true, "demo")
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

    @Test
    fun onboardingCarriesExperienceOverrideAndIndependentRiskToTheNewDemo() = runBlocking {
        repo.active = null
        val draft = SetupDraft(
            SetupStage.ACCESS, InvestingExperience.OVER_ONE_YEAR, ExperienceMode.BEGINNER,
            RiskProfile.Level.AGGRESSIVE, interests = setOf("MOEX", "NASDAQ"),
        )
        val first = model()
        assertTrue(first.state.value.needsSetup)
        first.saveSetupDraft(draft)
        val restarted = model()
        assertEquals(draft, restarted.state.value.setup)
        assertFalse(restarted.state.value.needsSetup)
        assertNull(restarted.state.value.profile)
        restarted.demo()
        assertEquals(ExperienceMode.BEGINNER, restarted.state.value.profile?.mode)
        assertEquals(InvestingExperience.OVER_ONE_YEAR, restarted.state.value.settings.experience)
        assertEquals(setOf("MOEX", "NASDAQ"), restarted.state.value.settings.interests)
        assertEquals(listOf(RiskAnswers("2", listOf(RiskAnswer("risk_preference", "aggressive")))), repo.assessments)
        assertFalse(restarted.state.value.needsSetup)
        assertTrue(local.read(demo.id).onboardingDone)
    }

    @Test
    fun skipFromFirstStepOpensAndRestoresLiteDemoWithoutAnExperienceOrRisk() = runBlocking {
        repo.active = null
        val first = model()
        first.skipSetup(SetupDraft())
        assertEquals(1, repo.deviceDemoEntries)
        assertEquals(demo.id, first.state.value.profile?.id)
        assertEquals(ExperienceMode.BEGINNER, first.state.value.profile?.mode)
        assertEquals("RUB", first.state.value.profile?.baseCurrency)
        assertTrue(repo.assessments.isEmpty())
        assertFalse(model().state.value.needsSetup)
    }

    @Test
    fun skipForSignedInOwnerKeepsExistingModeCurrencyAndInterests() {
        repo.active = account.copy(onboardingCompletedAt = null, markets = setOf("MOEX"))
        val first = model()
        first.skipSetup(SetupDraft())
        val owner = checkNotNull(first.state.value.profile)
        assertEquals(account.id, owner.id)
        assertEquals(account.mode, owner.mode)
        assertEquals(account.baseCurrency, owner.baseCurrency)
        assertEquals(setOf("MOEX"), owner.markets)
        assertTrue(repo.profileEdits.isEmpty())
        assertFalse(first.state.value.needsSetup)
    }

    @Test
    fun skippedRiskSendsNoAssessmentWhileExistingDemoKeepsItsMode() {
        repo.active = null
        repo.demoProfile = demo.copy(mode = ExperienceMode.PRO)
        local.demoCredentials = Credentials(demo.id, true, "demo")
        val viewModel = model()
        viewModel.saveSetupDraft(SetupDraft(SetupStage.ACCESS, InvestingExperience.NONE))
        viewModel.demo()
        assertEquals(ExperienceMode.PRO, viewModel.state.value.profile?.mode)
        assertTrue(repo.assessments.isEmpty())
        assertFalse(viewModel.state.value.needsSetup)
    }

    @Test
    fun droppingRetakeDraftLeavesSavedChoicesAndSessionUntouched() = runBlocking {
        repo.active = account.copy(experience = InvestingExperience.UNDER_ONE_YEAR, theme = ThemePreference.LIGHT)
        local.records[account.id] = OwnerSettings(selectedRisk = RiskProfile.Level.BALANCED, route = "profile")
        val viewModel = model()
        val before = viewModel.state.value
        val original = before.setupRetake()
        assertEquals(
            SetupRetake(InvestingExperience.UNDER_ONE_YEAR, RiskProfile.Level.BALANCED, ExperienceMode.PRO, ThemePreference.LIGHT),
            original,
        )
        val draft = original.copy(
            experience = InvestingExperience.OVER_ONE_YEAR,
            risk = RiskProfile.Level.AGGRESSIVE,
            mode = ExperienceMode.BEGINNER,
            theme = ThemePreference.DARK,
        )
        assertNotEquals(original, draft)
        assertEquals(before, viewModel.state.value)
        assertEquals(original, model().state.value.setupRetake())
        assertEquals("profile", local.read(account.id).route)
        assertTrue(repo.assessments.isEmpty())
        assertTrue(repo.onboardings.isEmpty())
        assertTrue(repo.profileEdits.isEmpty())
    }

    @Test
    fun savingRetakeUpdatesOwnerPreferencesAndKeepsHoldingsJournalAndChat() = runBlocking {
        val owner = demo.copy(onboardingCompletedAt = at, experience = InvestingExperience.NONE, markets = setOf("MOEX"))
        repo.demoProfile = owner
        repo.active = owner
        repo.riskProfile = RiskProfile(RiskProfile.Level.CONSERVATIVE)
        val instrument = Instrument("MOEX:TQBR:SBER", "SBER", "Сбербанк", "MOEX", InstrumentKind.STOCK, "RUB")
        repo.holdings += Position(instrument, "100", Money("26000", "RUB"), null, null, true)
        val trade = TransactionRequest(UUID.randomUUID(), instrument.id, TradeSide.BUY, "10", Money("260", "RUB"), Money("0", "RUB"))
        repo.tradeReplies += {
            Transaction(trade.id, trade.instrumentId, trade.side, trade.quantity, trade.unitPrice, trade.fee, at)
        }
        val viewModel = model()
        viewModel.submitTrade(trade) {}
        val conversation = UUID.randomUUID()
        val text = "Что изменилось?"
        viewModel.send(conversation, text, null)
        viewModel.send(conversation, text, null)
        viewModel.risk()
        val before = viewModel.state.value
        assertEquals("100", before.portfolio.value?.positions?.single()?.quantity)
        assertEquals(trade.id, before.ledger.value?.single()?.id)
        assertEquals(2, before.messages[conversation]?.value?.size)
        assertEquals(RiskProfile.Level.CONSERVATIVE, before.setupRetake().risk)

        var completed = false
        val draft = SetupRetake(InvestingExperience.OVER_ONE_YEAR, RiskProfile.Level.BALANCED, ExperienceMode.PRO, ThemePreference.DARK)
        viewModel.saveSetupRetake(draft) { completed = true }
        assertTrue(completed)
        val after = viewModel.state.value
        assertEquals(draft, after.setupRetake())
        assertEquals(owner.id, after.profile?.id)
        assertEquals(at, after.profile?.onboardingCompletedAt)
        assertEquals(owner.markets, after.profile?.markets)
        assertEquals(before.setup, after.setup)
        assertEquals(before.portfolio, after.portfolio)
        assertEquals(before.ledger, after.ledger)
        assertEquals(before.messages, after.messages)
        assertEquals(listOf(trade), repo.trades)
        assertEquals(2, repo.sent.size)
        assertEquals(0, repo.demoResets)
        assertEquals(listOf(draft.theme), repo.profileEdits.map { it.theme })
        assertEquals(listOf(Onboarding(draft.mode, at, draft.experience)), repo.onboardings)
        assertEquals(RiskProfile.Level.BALANCED, local.read(owner.id).selectedRisk)
        val restarted = model()
        restarted.risk()
        assertEquals(draft, restarted.state.value.setupRetake())
        restarted.saveSetupRetake(draft) {}
        assertEquals(1, repo.assessments.size)
        assertEquals(1, repo.onboardings.size)
        assertEquals(1, repo.profileEdits.size)
    }

    @Test
    fun recommendationRefreshCoalescesRetainsLastResultAndResetsForAnotherOwner() {
        val viewModel = model()
        viewModel.portfolio()
        val cached = checkNotNull(viewModel.state.value.recommendation)
        val reply = CompletableDeferred<Overview>()
        repo.overviewGate = reply
        viewModel.refreshRecommendations()
        viewModel.refreshRecommendations()
        assertEquals(2, repo.overviewReads)
        assertTrue(viewModel.state.value.portfolio.loading)
        reply.completeExceptionally(IOException())
        assertEquals(R.string.feature_network_error, viewModel.state.value.portfolio.error)
        assertSame(cached, viewModel.state.value.recommendation)
        repo.overviewGate = null
        viewModel.refreshRecommendations()
        assertTrue(viewModel.state.value.sameRecommendationSnapshot)
        viewModel.login("test@example.org", "example password") {}
        assertNull(viewModel.state.value.recommendation)
        assertFalse(viewModel.state.value.sameRecommendationSnapshot)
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
        val onboardings = mutableListOf<Onboarding>()
        val profileEdits = mutableListOf<ProfilePreferences>()
        val holdings = mutableListOf<Position>()
        var riskProfile: RiskProfile? = null
        var nextRisk = RiskProfile(RiskProfile.Level.CONSERVATIVE)
        var deviceDemoEntries = 0
        var demoResets = 0
        var demoProfile = demo
        var active: Profile? = demo

        override suspend fun restore() = active?.let { Credentials(it.id, it.demo, "saved") to it }
        override suspend fun demo(mode: ExperienceMode): Pair<Credentials, Profile> {
            active = demoProfile
            return Credentials(demo.id, true, "demo") to demoProfile
        }
        override suspend fun deviceDemo(mode: ExperienceMode): Pair<Credentials, Profile> {
            deviceDemoEntries++
            active = demoProfile
            return Credentials(demo.id, true, "device-demo") to demoProfile
        }

        override suspend fun login(email: String, password: String): Pair<Credentials, Profile> {
            active = account
            return Credentials(account.id, false, "account") to account
        }

        override suspend fun capabilities() = Capabilities(true, true, true)
        override suspend fun onboard(
            mode: ExperienceMode, experience: InvestingExperience?, completedAt: OffsetDateTime?,
        ): Onboarding {
            val completion = completedAt ?: at
            val profile = checkNotNull(active).copy(mode = mode, onboardingCompletedAt = completion, experience = experience)
            active = profile
            if (profile.demo) demoProfile = profile
            return Onboarding(mode, completion, experience).also(onboardings::add)
        }
        override suspend fun updateProfile(preferences: ProfilePreferences): Profile {
            profileEdits += preferences
            val current = checkNotNull(active)
            val updated = current.copy(
                mode = preferences.mode ?: current.mode, markets = preferences.markets ?: current.markets,
                theme = preferences.theme ?: current.theme,
            )
            active = updated
            if (updated.demo) demoProfile = updated
            return updated
        }
        override suspend fun assess(answers: RiskAnswers): RiskProfile {
            assessments += answers
            val result = if (answers.questionnaireVersion == "2") {
                RiskProfile(RiskProfile.Level.valueOf(answers.answers.single().optionId.uppercase()))
            } else nextRisk
            riskProfile = result
            return result
        }
        override suspend fun risk() = riskProfile ?: throw FeatureFailure(404)
        override suspend fun resetDemo() { demoResets++ }
        override suspend fun ranking() = MonthlyRanking("2026-11", true,
            MonthlyResult(0, "0.00", "0.00", null, null), emptyList(), null)

        var overviewGate: CompletableDeferred<Overview>? = null
        var overviewReads = 0
        override suspend fun overview(): Overview {
            overviewReads++
            overviewGate?.let { return it.await() }
            val zero = Money("0", "RUB")
            return Overview(zero, zero, zero, "0", zero, emptyList(), DataSource(SourceKind.SYNTHETIC, "test", at))
        }
        override suspend fun positions() = holdings.toList()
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

    private companion object {
        fun unexpectedCalls(): FeatureRepository =
            Proxy.newProxyInstance(FeatureRepository::class.java.classLoader, arrayOf(FeatureRepository::class.java)) {
                _, method, _ -> error("Unexpected repository call: ${method.name}")
            } as FeatureRepository
    }
}

internal class TestFeatureStorage : FeatureVault, FeatureSettings {
    val records = mutableMapOf<UUID, OwnerSettings>()
    var draft = SetupDraft()
    var demoCredentials: Credentials? = null
    private val messages = mutableMapOf<UUID, PendingMessage?>()
    private val trades = mutableMapOf<UUID, TransactionRequest?>()
    override suspend fun read(owner: UUID) = records[owner] ?: OwnerSettings()
    override suspend fun active(): Credentials? = null
    override suspend fun demo(): Credentials? = demoCredentials
    override suspend fun activate(credentials: Credentials) = Unit
    override suspend fun signOut(credentials: Credentials) = Unit
    override suspend fun name(owner: UUID, value: String) { records[owner] = read(owner).copy(displayName = value) }
    override suspend fun interests(owner: UUID, value: Set<String>) { records[owner] = read(owner).copy(interests = value) }
    override suspend fun route(owner: UUID, value: String) { records[owner] = read(owner).copy(route = value) }
    override suspend fun finishOnboarding(owner: UUID) {
        records[owner] = read(owner).copy(onboardingDone = true, setupInProgress = false)
    }
    override suspend fun setupDraft() = draft
    override suspend fun saveSetupDraft(draft: SetupDraft) { this.draft = draft }
    override suspend fun setupChoices(owner: UUID, draft: SetupDraft) {
        records[owner] = read(owner).copy(
            interests = draft.interests, selectedRisk = draft.risk, experience = draft.experience, setupInProgress = true,
        )
    }
    override suspend fun selectedRisk(owner: UUID, value: RiskProfile.Level?) {
        records[owner] = read(owner).copy(selectedRisk = value)
    }
    override suspend fun avatar(owner: UUID, value: ProfileAvatar) { records[owner] = read(owner).copy(avatar = value) }
    override suspend fun pendingMessage(owner: UUID) = messages[owner]
    override suspend fun saveMessage(owner: UUID, message: PendingMessage?) { messages[owner] = message }
    override suspend fun pendingTrade(owner: UUID) = trades[owner]
    override suspend fun saveTrade(owner: UUID, request: TransactionRequest?) { trades[owner] = request }
}
