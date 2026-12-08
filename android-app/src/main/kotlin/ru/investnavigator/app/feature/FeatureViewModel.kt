package ru.investnavigator.app.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.investnavigator.app.R

internal data class ResultState<T>(
    val value: T? = null,
    val loading: Boolean = false,
    val error: Int? = null,
)

internal data class PortfolioData(val overview: Overview, val positions: List<Position>)
internal data class Catalog(val markets: List<Market>, val instruments: List<Instrument>)
internal data class InstrumentData(val instrument: Instrument, val quote: ResultState<Quote>)
internal data class ChartKey(val id: String, val range: ChartRange)

internal data class FeatureState(
    val starting: Boolean = true,
    val profile: Profile? = null,
    val capabilities: Capabilities? = null,
    val settings: OwnerSettings = OwnerSettings(),
    val setup: SetupDraft = SetupDraft(),
    val setupCurrencyUnavailable: Boolean = false,
    val busy: Boolean = false,
    val error: Int? = null,
    val portfolio: ResultState<PortfolioData> = ResultState(),
    val recommendation: Recommendation? = null,
    val sameRecommendationSnapshot: Boolean = false,
    val catalog: ResultState<Catalog> = ResultState(),
    val ledger: ResultState<List<Transaction>> = ResultState(),
    val risk: ResultState<RiskProfile> = ResultState(),
    val ranking: ResultState<MonthlyRanking> = ResultState(),
    val instruments: Map<String, ResultState<InstrumentData>> = emptyMap(),
    val charts: Map<ChartKey, ResultState<CandleSeries>> = emptyMap(),
    val conversations: ResultState<List<Conversation>> = ResultState(),
    val messages: Map<UUID, ResultState<List<ChatMessage>>> = emptyMap(),
    val pendingTrade: TransactionRequest? = null,
    val pendingMessage: PendingMessage? = null,
) {
    val needsSetup: Boolean
        get() = profile?.let {
            settings.setupInProgress || (!it.demo && it.onboardingCompletedAt == null && !settings.onboardingDone)
        } ?: (setup.stage != SetupStage.ACCESS)
}

internal fun Throwable.featureError(): Int = when (this) {
    is IOException -> R.string.feature_network_error
    is FeatureFailure -> when (code) {
        "email_not_verified", "email_unverified" -> R.string.feature_email_unverified
        "invalid_credentials" -> R.string.feature_invalid_credentials
        "invalid_token", "token_expired", "invalid_code" -> R.string.feature_invalid_code
        "insufficient_quantity", "insufficient_position" -> R.string.feature_sell_more_than_owned
        else -> when (status) {
            400 -> R.string.feature_invalid_request
            401 -> R.string.feature_session_or_credentials
            403 -> R.string.feature_forbidden
            404 -> R.string.feature_not_found
            409 -> R.string.feature_conflict
            422 -> R.string.feature_unavailable_context
            429 -> R.string.feature_try_later
            501 -> R.string.feature_feature_unavailable
            else -> R.string.feature_service_error
        }
    }
    else -> R.string.feature_service_error
}

internal class FeatureViewModel(
    private val repo: FeatureRepository,
    private val settings: FeatureSettings,
    private val vault: FeatureVault,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val workScope = scope ?: viewModelScope
    private val mutable = MutableStateFlow(FeatureState())
    val state = mutable.asStateFlow()
    private val loads = mutableMapOf<String, Job>()
    private val instrumentChartRequest = Mutex()
    private val depthFeeds = mutableMapOf<String, DepthFeed>()
    private val chartDisplays = mutableMapOf<String, ChartDisplayState>()
    private val conversationIds = mutableMapOf<ChatContext, UUID>()
    private var startup: Job? = null

    init { start() }

    fun start() {
        if (startup?.isActive == true || mutable.value.busy) return
        startup = workScope.launch {
            mutable.update { it.copy(starting = true, error = null) }
            try {
                mutable.update { it.copy(setup = settings.setupDraft()) }
                val restored = repo.restore()
                if (restored != null) {
                    open(restored.second)
                    if (!mutable.value.needsSetup) clearSetupDraft()
                }
                mutable.update { it.copy(capabilities = repo.capabilities()) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutable.update { it.copy(error = error.featureError()) }
            } finally {
                mutable.update { it.copy(starting = false) }
            }
        }
    }

    private suspend fun open(profile: Profile) {
        cancelLoads()
        val owner = profile.id
        val saved = settings.read(owner)
        mutable.value = FeatureState(
            starting = false, profile = profile, capabilities = mutable.value.capabilities,
            settings = saved.copy(
                displayName = if (saved.hasLocalName) saved.displayName
                else saved.displayName.ifBlank { listOfNotNull(profile.firstName, profile.lastName).joinToString(" ") },
                interests = saved.interests.ifEmpty { profile.markets.orEmpty() },
                experience = profile.experience ?: saved.experience,
            ),
            setup = mutable.value.setup, busy = mutable.value.busy,
            pendingTrade = vault.pendingTrade(owner), pendingMessage = vault.pendingMessage(owner),
        )
    }

    private fun cancelLoads() {
        loads.values.forEach(Job::cancel)
        loads.clear()
        depthFeeds.clear()
        chartDisplays.clear()
        conversationIds.clear()
    }

    fun clearError() { mutable.update { it.copy(error = null) } }

    private fun action(block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        workScope.launch {
            try {
                block()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutable.update { it.copy(error = error.featureError()) }
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun saveSetupDraft(draft: SetupDraft) = action {
        settings.saveSetupDraft(draft)
        mutable.update { it.copy(setup = draft) }
    }

    private suspend fun clearSetupDraft() {
        val entry = SetupDraft(stage = SetupStage.ACCESS)
        if (mutable.value.setup != entry) {
            settings.saveSetupDraft(entry)
            mutable.update { it.copy(setup = entry) }
        }
    }

    fun demo() = action { openDemo(mutable.value.setup, onDevice = false) }
    fun deviceDemo() = action { openDemo(mutable.value.setup, onDevice = true) }

    fun skipSetup(draft: SetupDraft) = action {
        val existing = mutable.value.profile ?: vault.active()?.let { repo.restore()?.second }
        if (existing == null) {
            openDemo(draft.copy(stage = SetupStage.ACCESS), onDevice = true)
        } else {
            if (mutable.value.profile == null) open(existing)
            val completed = repo.onboard(existing.mode, existing.experience, existing.onboardingCompletedAt)
            settings.finishOnboarding(existing.id)
            clearSetupDraft()
            mutable.update { it.copy(
                profile = existing.copy(onboardingCompletedAt = completed.completedAt),
                settings = it.settings.copy(onboardingDone = true, setupInProgress = false),
            ) }
        }
    }

    private suspend fun openDemo(draft: SetupDraft, onDevice: Boolean) {
        val existing = (if (onDevice) vault.deviceDemo() else vault.demo())?.owner
        val profile = (if (onDevice) repo.deviceDemo(draft.mode) else repo.demo(draft.mode)).second
        if (profile.id != existing && profile.onboardingCompletedAt == null) settings.setupChoices(profile.id, draft)
        open(profile)
        if (mutable.value.needsSetup) completeSetup(draft) else clearSetupDraft()
    }

    fun login(email: String, password: String, rejected: (Int) -> Unit) = action {
        val profile = try {
            repo.login(email, password).second
        } catch (error: FeatureFailure) {
            rejected(error.featureError())
            throw error
        }
        open(profile)
        val draft = mutable.value.setup
        if (mutable.value.needsSetup && draft.stage == SetupStage.ACCESS) completeSetup(draft)
        else if (!mutable.value.needsSetup) clearSetupDraft()
    }

    fun register(email: String, password: String, details: RegistrationDetails, done: () -> Unit) = action {
        repo.register(email, password, details)
        done()
    }

    fun verify(code: String, done: () -> Unit) = action { repo.verify(code); done() }
    fun resend(email: String, done: () -> Unit) = action { repo.resend(email); done() }
    fun forgot(email: String, done: () -> Unit) = action { repo.forgot(email); done() }
    fun resetPassword(code: String, password: String, done: () -> Unit) = action {
        repo.resetPassword(code, password)
        done()
    }

    fun signOut() = action {
        clearSetupDraft()
        repo.signOut()
        cancelLoads()
        mutable.value = FeatureState(starting = false, capabilities = mutable.value.capabilities, setup = mutable.value.setup)
    }

    fun resetDemo() = action {
        val profile = mutable.value.profile?.takeIf { it.demo } ?: return@action
        repo.resetDemo()
        vault.saveMessage(profile.id, null)
        vault.saveTrade(profile.id, null)
        open(profile)
        portfolio(true)
        ledger(true)
        conversations(true)
    }

    fun saveRoute(owner: UUID, route: String) {
        workScope.launch {
            if (mutable.value.profile?.id != owner) return@launch
            try {
                settings.route(owner, route)
                mutable.update { if (it.profile?.id == owner) it.copy(settings = it.settings.copy(route = route)) else it }
            } catch (error: IOException) {
                mutable.update { it.copy(error = error.featureError()) }
            }
        }
    }

    fun saveName(name: String) = action {
        val owner = mutable.value.profile?.id ?: return@action
        settings.name(owner, name)
        mutable.update { it.copy(settings = it.settings.copy(displayName = name, hasLocalName = true)) }
    }

    fun saveMarkets(ids: Set<String>, done: () -> Unit = {}) = action {
        val owner = mutable.value.profile?.id ?: return@action
        val profile = repo.updateProfile(ProfilePreferences(markets = ids.toSortedSet()))
        settings.interests(owner, ids)
        val matches = ids.forCatalog(mutable.value.catalog.value?.markets.orEmpty())
        mutable.update { it.copy(profile = profile, settings = it.settings.copy(interests = matches)) }
        done()
    }

    private suspend fun applySelectedRisk(owner: UUID, level: RiskProfile.Level) {
        val result = repo.assess(level.toRiskAnswers())
        settings.selectedRisk(owner, level)
        loads.remove("risk")?.cancel()
        mutable.update { it.copy(settings = it.settings.copy(selectedRisk = level), risk = ResultState(value = result)) }
    }

    fun saveSelectedRisk(level: RiskProfile.Level, done: () -> Unit) = action {
        val owner = mutable.value.profile?.id ?: return@action
        applySelectedRisk(owner, level)
        done()
    }

    fun saveSetupRetake(
        draft: SetupRetake, currency: String? = null, interests: Set<String>? = null, done: () -> Unit,
    ) = action {
        val before = mutable.value
        val owner = before.profile ?: return@action
        val current = before.setupRetake()
        if (draft.risk != null && draft.risk != current.risk) {
            applySelectedRisk(owner.id, draft.risk)
        }
        val selectedCurrency = currency?.takeUnless { it == owner.baseCurrency }
        val selectedMarkets = interests?.takeUnless { it == before.settings.interests }
        val theme = draft.theme.takeUnless { it == current.theme }
        if (theme != null || selectedCurrency != null || selectedMarkets != null) {
            val profile = repo.updateProfile(ProfilePreferences(
                theme = theme, baseCurrency = selectedCurrency, markets = selectedMarkets,
            ))
            if (selectedMarkets != null) settings.interests(owner.id, selectedMarkets)
            mutable.update { it.copy(profile = profile, settings = it.settings.copy(
                interests = selectedMarkets ?: it.settings.interests,
            )) }
            if (selectedCurrency != null) portfolio(true)
        }
        if (draft.mode != current.mode || draft.experience != current.experience) {
            val updated = repo.onboard(draft.mode, draft.experience, owner.onboardingCompletedAt)
            mutable.update {
                it.copy(
                    profile = it.profile?.copy(
                        mode = updated.mode,
                        experience = updated.experience,
                        onboardingCompletedAt = updated.completedAt,
                    ),
                    settings = it.settings.copy(experience = updated.experience),
                )
            }
        }
        done()
    }

    fun saveExperience(experience: InvestingExperience, done: () -> Unit) = action {
        val profile = mutable.value.profile ?: return@action
        val result = repo.onboard(profile.mode, experience, profile.onboardingCompletedAt)
        mutable.update {
            it.copy(profile = profile.copy(experience = result.experience), settings = it.settings.copy(experience = experience))
        }
        done()
    }

    fun saveAvatar(avatar: ProfileAvatar) = action {
        val owner = mutable.value.profile?.id ?: return@action
        settings.avatar(owner, avatar)
        mutable.update { it.copy(settings = it.settings.copy(avatar = avatar)) }
    }

    fun preferences(preferences: ProfilePreferences, done: () -> Unit = {}) = action {
        val before = mutable.value.profile ?: return@action
        val profile = repo.updateProfile(preferences)
        mutable.update { it.copy(profile = profile) }
        if (profile.baseCurrency != before.baseCurrency) portfolio(true)
        done()
    }

    fun changeMode(mode: ExperienceMode? = null) {
        val current = mutable.value.profile?.mode ?: return
        val selected = mode ?: if (current == ExperienceMode.PRO) ExperienceMode.BEGINNER else ExperienceMode.PRO
        if (selected != current) preferences(ProfilePreferences(mode = selected))
    }

    fun finishOnboarding(done: () -> Unit) = action {
        val profile = mutable.value.profile ?: return@action
        val completed = repo.onboard(profile.mode)
        settings.finishOnboarding(profile.id)
        mutable.update {
            it.copy(
                profile = profile.copy(mode = completed.mode, onboardingCompletedAt = completed.completedAt),
                settings = it.settings.copy(onboardingDone = true),
            )
        }
        done()
    }

    fun finishSetup(draft: SetupDraft) = action {
        settings.saveSetupDraft(draft)
        mutable.update { it.copy(setup = draft) }
        completeSetup(draft)
    }

    private suspend fun completeSetup(draft: SetupDraft) {
        val profile = mutable.value.profile ?: return
        settings.setupChoices(profile.id, draft)
        mutable.update { it.copy(settings = it.settings.copy(setupInProgress = true)) }
        val markets = if (draft.currency == "RUB") emptyList() else repo.markets()
        val instruments = if (profile.demo && markets.any { it.capabilities?.fx == true }) repo.instruments() else emptyList()
        val currency = draft.currency.takeIf { it in supportedSetupCurrencies(markets, instruments, profile.demo) }
        val updated = repo.updateProfile(ProfilePreferences(
            baseCurrency = currency?.takeUnless { it == profile.baseCurrency },
            markets = draft.interests.toSortedSet(),
        ))
        val risk = draft.risk?.let { repo.assess(it.toRiskAnswers()) }
        val completed = repo.onboard(draft.mode, draft.experience)
        settings.finishOnboarding(profile.id)
        clearSetupDraft()
        mutable.update {
            it.copy(
                profile = updated.copy(
                    mode = completed.mode, onboardingCompletedAt = completed.completedAt, experience = completed.experience,
                ),
                settings = it.settings.copy(
                    onboardingDone = true, setupInProgress = false, experience = draft.experience,
                    interests = draft.interests.forCatalog(markets), selectedRisk = draft.risk,
                ),
                setupCurrencyUnavailable = currency == null,
                risk = ResultState(value = risk),
            )
        }
    }

    fun consumeSetupCurrencyNotice() { mutable.update { it.copy(setupCurrencyUnavailable = false) } }

    fun assess(answers: Map<String, String>, done: () -> Unit) = action {
        val response = repo.assess(RiskAnswers("1", riskQuestions.map { question ->
            val option = answers[question.id]
            if (question.options.none { it.first == option }) throw FeatureFailure(400)
            RiskAnswer(question.id, checkNotNull(option))
        }))
        loads.remove("risk")?.cancel()
        mutable.update { it.copy(risk = ResultState(value = response)) }
        done()
    }

    private fun <T> load(
        key: String,
        force: Boolean,
        current: (FeatureState) -> ResultState<T>,
        apply: (FeatureState, ResultState<T>) -> FeatureState,
        fetch: suspend () -> T?,
    ) {
        val initial = current(mutable.value)
        if (!force && (initial.loading || initial.value != null || initial.error != null)) return
        val owner = mutable.value.profile?.id ?: return
        loads.remove(key)?.cancel()
        mutable.update { apply(it, initial.copy(loading = true, error = null)) }
        loads[key] = workScope.launch {
            try {
                val result = fetch()
                coroutineContext.ensureActive()
                mutable.update { if (it.profile?.id == owner) apply(it, ResultState(value = result)) else it }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                coroutineContext.ensureActive()
                mutable.update {
                    if (it.profile?.id == owner) apply(it, initial.copy(loading = false, error = error.featureError())) else it
                }
            }
        }
    }

    fun refreshRecommendations() {
        if (!mutable.value.portfolio.loading) fetchPortfolio(force = true, manualRefresh = true)
    }

    fun portfolio(force: Boolean = false) = fetchPortfolio(force, manualRefresh = false)

    private fun fetchPortfolio(force: Boolean, manualRefresh: Boolean) = load("portfolio", force, FeatureState::portfolio,
        { state, result ->
            val snapshot = result.value
            val unchanged = state.portfolio.value == snapshot && state.recommendation != null
            state.copy(
                portfolio = result,
                recommendation = if (snapshot == null || unchanged) state.recommendation else Recommendations.portfolio(snapshot),
                sameRecommendationSnapshot = manualRefresh && unchanged && !result.loading && result.error == null,
            )
        }) {
        coroutineScope {
            val positions = async { repo.positions() }
            PortfolioData(repo.overview(), positions.await())
        }
    }

    fun catalog(force: Boolean = false) = load("catalog", force, FeatureState::catalog,
        { s, result -> s.copy(
            catalog = result,
            settings = s.settings.copy(interests = s.settings.interests.forCatalog(result.value?.markets.orEmpty())),
        ) }) {
        coroutineScope {
            val instruments = async { repo.instruments() }
            Catalog(repo.markets(), instruments.await())
        }
    }

    fun ledger(force: Boolean = false) = load("ledger", force, FeatureState::ledger,
        { s, result -> s.copy(ledger = result) }, repo::transactions)

    fun ranking(force: Boolean = false) = load("ranking", force, FeatureState::ranking,
        { s, result -> s.copy(ranking = result) }, repo::ranking)

    fun rankingParticipation(alias: String?) = action {
        val updated = repo.rankingParticipation(alias)
        loads.remove("ranking")?.cancel()
        mutable.update { it.copy(ranking = ResultState(value = updated)) }
    }

    fun risk(force: Boolean = false) = load("risk", force, FeatureState::risk,
        { s, result -> s.copy(risk = result) }) {
        try {
            repo.risk()
        } catch (error: FeatureFailure) {
            if (error.status == 404) null else throw error
        }
    }

    fun instrument(id: String, force: Boolean = false) = load("instrument/$id", force,
        { it.instruments[id] ?: ResultState() },
        { s, result -> s.copy(instruments = s.instruments + (id to result)) }) {
        coroutineScope {
            val quote = async {
                try {
                    ResultState(value = repo.quote(id))
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    ResultState<Quote>(error = error.featureError())
                }
            }
            InstrumentData(repo.instrument(id), quote.await())
        }
    }

    fun chartDisplay(id: String) = chartDisplays.getOrPut(id, ::ChartDisplayState)

    suspend fun refreshInstrumentChart(key: ChartKey) = instrumentChartRequest.withLock {
        val owner = mutable.value.profile?.id ?: return@withLock
        coroutineScope {
            launch { refreshInstrumentQuote(key.id, owner) }
            refreshChart(key, owner)
        }
    }

    private suspend fun refreshInstrumentQuote(id: String, owner: UUID) {
        loads["instrument/$id"]?.join()
        if (mutable.value.profile?.id != owner) return
        val previous = mutable.value.instruments[id] ?: ResultState()
        fun publish(result: ResultState<InstrumentData>) {
            mutable.update { state ->
                if (state.profile?.id == owner) state.copy(instruments = state.instruments + (id to result)) else state
            }
        }
        if (previous.value == null) publish(previous.copy(loading = true, error = null))
        try {
            val instrument = previous.value?.instrument ?: repo.instrument(id)
            val lastQuote = previous.value?.quote?.value
            val quote = try {
                val fetched = repo.quote(id)
                val value = if (fetched.unavailableReason == QuoteUnavailableReason.PROVIDER_UNAVAILABLE && lastQuote?.price != null) {
                    lastQuote.copy(source = lastQuote.source.copy(freshness = FreshnessStatus.STALE))
                } else fetched
                ResultState(value = value)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val stale = lastQuote?.copy(source = lastQuote.source.copy(freshness = FreshnessStatus.STALE))
                ResultState(value = stale, error = error.featureError())
            }
            coroutineContext.ensureActive()
            publish(ResultState(value = InstrumentData(instrument, quote)))
        } catch (error: CancellationException) {
            publish(previous)
            throw error
        } catch (error: Exception) {
            publish(previous.copy(error = error.featureError()))
        }
    }

    private suspend fun refreshChart(key: ChartKey, owner: UUID) {
        val previous = mutable.value.charts[key] ?: ResultState()
        fun publish(result: ResultState<CandleSeries>) {
            mutable.update { state ->
                if (state.profile?.id == owner) state.copy(charts = state.charts + (key to result)) else state
            }
        }
        if (previous.value == null) publish(previous.copy(loading = true, error = null))
        try {
            val requested = repo.candles(key.id, key.range.interval)
            val series = if (requested.candles.isEmpty() && requested.interval != CandleInterval.DAY) {
                repo.candles(key.id, CandleInterval.DAY)
            } else requested
            val sorted = series.candles.sortedBy { it.timestamp.toInstant() }
            val cutoff = sorted.lastOrNull()?.timestamp?.minusDays(key.range.days)
            val lastSeries = previous.value
            val value = if (sorted.isEmpty() && series.source.freshness == FreshnessStatus.UNAVAILABLE &&
                lastSeries != null && lastSeries.candles.isNotEmpty()
            ) {
                lastSeries.copy(source = lastSeries.source.copy(freshness = FreshnessStatus.STALE))
            } else {
                series.copy(candles = sorted.filter { cutoff == null || it.timestamp.isAfter(cutoff) })
            }
            coroutineContext.ensureActive()
            publish(ResultState(value = value))
        } catch (error: CancellationException) {
            publish(previous)
            throw error
        } catch (error: Exception) {
            val stale = previous.value?.let { it.copy(source = it.source.copy(freshness = FreshnessStatus.STALE)) }
            publish(ResultState(value = stale, error = error.featureError()))
        }
    }

    fun depthFeed(id: String) = depthFeeds.getOrPut(id) {
        DepthFeed(fetch = { repo.marketDepth(id) })
    }

    fun submitTrade(proposed: TransactionRequest, done: (UUID) -> Unit) = action {
        val owner = mutable.value.profile?.id ?: return@action
        val request = mutable.value.pendingTrade ?: proposed
        if (request.id != proposed.id) throw FeatureFailure(409)
        vault.saveTrade(owner, request)
        mutable.update { it.copy(pendingTrade = request) }
        val transaction = try {
            repo.trade(request)
        } catch (error: FeatureFailure) {
            if (error.status in listOf(400, 403, 404, 409, 422, 501)) {
                vault.saveTrade(owner, null)
                mutable.update { it.copy(pendingTrade = null) }
            }
            throw error
        }
        settings.route(owner, "ledger/${transaction.id}")
        vault.saveTrade(owner, null)
        mutable.update { it.copy(pendingTrade = null, portfolio = ResultState(), recommendation = null, sameRecommendationSnapshot = false) }
        portfolio(true)
        ledger(true)
        ranking(true)
        done(transaction.id)
    }

    fun conversations(force: Boolean = false) = load("conversations", force, FeatureState::conversations,
        { s, result -> s.copy(conversations = result) }, repo::conversations)

    fun createConversation(context: ChatContext, done: (UUID) -> Unit) = action {
        val id = conversationIds.getOrPut(context, UUID::randomUUID)
        val conversation = repo.conversation(ConversationRequest(id = id, context = context))
        conversationIds.remove(context)
        loads.remove("conversations")?.cancel()
        mutable.update {
            val listed = (listOf(conversation) + it.conversations.value.orEmpty()).distinctBy(Conversation::id)
            it.copy(conversations = ResultState(value = listed))
        }
        conversations(true)
        done(conversation.id)
    }

    fun messages(id: UUID, force: Boolean = false) = load("messages/$id", force,
        { it.messages[id] ?: ResultState() },
        { s, result -> s.copy(messages = s.messages + (id to result)) }) {
        repo.messages(id)
    }

    fun send(
        id: UUID,
        text: String,
        context: ChatContext?,
        requestId: UUID? = null,
        chartRange: ChartRange? = null,
        sessionDate: LocalDate? = null,
        done: () -> Unit = {},
    ) = action {
        val profile = mutable.value.profile ?: return@action
        if (requestId != null && mutable.value.messages[id]?.value.orEmpty().any { it.id == requestId }) {
            done()
            return@action
        }
        val pending = mutable.value.pendingMessage
        if (pending != null && pending.conversationId != id) throw FeatureFailure(409)
        if (pending == null && text.isBlank()) return@action
        val message = pending ?: PendingMessage(id, ChatRequest(
            id = requestId ?: UUID.randomUUID(), text = text.trim(), context = context, mode = profile.mode,
            instrumentId = context?.instrumentId,
            chartRange = chartRange, sessionDate = sessionDate,
        ))
        vault.saveMessage(profile.id, message)
        mutable.update { it.copy(pendingMessage = message) }
        val turn = try {
            repo.send(id, message.request)
        } catch (error: FeatureFailure) {
            if (error.status in listOf(400, 403, 404, 409, 422, 501)) {
                vault.saveMessage(profile.id, null)
                mutable.update { it.copy(pendingMessage = null) }
            }
            throw error
        }
        vault.saveMessage(profile.id, null)
        loads.remove("messages/$id")?.cancel()
        mutable.update {
            val history = it.messages[id]?.value.orEmpty()
            val merged = (history + turn.user + turn.assistant).distinctBy(ChatMessage::id)
            it.copy(pendingMessage = null, messages = it.messages + (id to ResultState(value = merged)))
        }
        messages(id, true)
        conversations(true)
        done()
    }
}

private fun RiskProfile.Level.toRiskAnswers() = RiskAnswers(
    questionnaireVersion = "2",
    answers = listOf(RiskAnswer("risk_preference", name.lowercase(Locale.ROOT))),
)
