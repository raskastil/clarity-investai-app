package ru.investnavigator.app.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.investnavigator.api.models.*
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
    val busy: Boolean = false,
    val error: Int? = null,
    val portfolio: ResultState<PortfolioData> = ResultState(),
    val catalog: ResultState<Catalog> = ResultState(),
    val ledger: ResultState<List<Transaction>> = ResultState(),
    val risk: ResultState<RiskProfile> = ResultState(),
    val instruments: Map<String, ResultState<InstrumentData>> = emptyMap(),
    val charts: Map<ChartKey, ResultState<CandleSeries>> = emptyMap(),
    val conversations: ResultState<List<Conversation>> = ResultState(),
    val messages: Map<UUID, ResultState<List<ChatMessage>>> = emptyMap(),
    val pendingTrade: TransactionRequest? = null,
    val pendingMessage: PendingMessage? = null,
)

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
    private val conversationIds = mutableMapOf<ChatContext, UUID>()

    init { start() }

    fun start() {
        workScope.launch {
            mutable.update { it.copy(starting = true, error = null) }
            try {
                val restored = repo.restore()
                if (restored != null) open(restored.second)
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
            settings = saved, busy = mutable.value.busy,
            pendingTrade = vault.pendingTrade(owner), pendingMessage = vault.pendingMessage(owner),
        )
    }

    private fun cancelLoads() {
        loads.values.forEach(Job::cancel)
        loads.clear()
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

    fun demo() = action { open(repo.demo().second) }
    fun login(email: String, password: String, rejected: (Int) -> Unit) = action {
        try {
            open(repo.login(email, password).second)
        } catch (error: FeatureFailure) {
            rejected(error.featureError())
            throw error
        }
    }

    fun register(email: String, password: String, done: () -> Unit) = action {
        repo.register(email, password)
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
        repo.signOut()
        cancelLoads()
        mutable.value = FeatureState(starting = false, capabilities = mutable.value.capabilities)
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
            } catch (error: IOException) {
                mutable.update { it.copy(error = error.featureError()) }
            }
        }
    }

    fun saveName(name: String) = action {
        val owner = mutable.value.profile?.id ?: return@action
        settings.name(owner, name)
        mutable.update { it.copy(settings = it.settings.copy(displayName = name)) }
    }

    fun saveMarkets(ids: Set<String>, done: () -> Unit = {}) = action {
        val owner = mutable.value.profile?.id ?: return@action
        settings.interests(owner, ids)
        mutable.update { it.copy(settings = it.settings.copy(interests = ids)) }
        done()
    }

    fun preferences(preferences: ProfilePreferences, done: () -> Unit = {}) = action {
        val before = mutable.value.profile ?: return@action
        val profile = repo.updateProfile(preferences)
        mutable.update { it.copy(profile = profile) }
        if (profile.baseCurrency != before.baseCurrency) portfolio(true)
        done()
    }

    fun finishOnboarding(done: () -> Unit) = action {
        val profile = mutable.value.profile ?: return@action
        val completed = repo.onboard(profile.mode)
        settings.finishOnboarding(profile.id)
        mutable.update {
            it.copy(
                profile = profile.copy(mode = completed.mode, onboarding = completed),
                settings = it.settings.copy(onboardingDone = true),
            )
        }
        done()
    }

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
                mutable.update { if (it.profile?.id == owner) apply(it, ResultState(value = result)) else it }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutable.update {
                    if (it.profile?.id == owner) apply(it, initial.copy(loading = false, error = error.featureError())) else it
                }
            }
        }
    }

    fun portfolio(force: Boolean = false) = load("portfolio", force, FeatureState::portfolio,
        { s, result -> s.copy(portfolio = result) }) {
        coroutineScope {
            val positions = async { repo.positions() }
            PortfolioData(repo.overview(), positions.await())
        }
    }

    fun catalog(force: Boolean = false) = load("catalog", force, FeatureState::catalog,
        { s, result -> s.copy(catalog = result) }) {
        coroutineScope {
            val instruments = async { repo.instruments() }
            Catalog(repo.markets(), instruments.await())
        }
    }

    fun ledger(force: Boolean = false) = load("ledger", force, FeatureState::ledger,
        { s, result -> s.copy(ledger = result) }, repo::transactions)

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

    fun chart(key: ChartKey, force: Boolean = false) = load("chart/$key", force,
        { it.charts[key] ?: ResultState() },
        { s, result -> s.copy(charts = s.charts + (key to result)) }) {
        val requested = repo.candles(key.id, key.range.interval)
        val series = if (requested.candles.isEmpty() && requested.interval != CandleInterval._1D) {
            repo.candles(key.id, CandleInterval._1D)
        } else requested
        val sorted = series.candles.sortedBy { it.timestamp.toInstant() }
        val cutoff = sorted.lastOrNull()?.timestamp?.minusDays(key.range.days)
        series.copy(candles = sorted.filter { cutoff == null || it.timestamp.isAfter(cutoff) })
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
        mutable.update { it.copy(pendingTrade = null) }
        portfolio(true)
        ledger(true)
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

    fun send(id: UUID, text: String, context: ChatContext?, done: () -> Unit = {}) = action {
        val profile = mutable.value.profile ?: return@action
        val pending = mutable.value.pendingMessage
        if (pending != null && pending.conversationId != id) throw FeatureFailure(409)
        val message = pending ?: PendingMessage(id, ChatRequest(
            id = UUID.randomUUID(), text = text.trim(), context = context, mode = profile.mode,
            instrumentId = context?.instrumentId,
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
