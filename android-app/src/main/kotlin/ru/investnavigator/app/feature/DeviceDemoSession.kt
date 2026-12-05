package ru.investnavigator.app.feature

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.investnavigator.ranking.monthlyStandings
import ru.investnavigator.ranking.rankingMonth
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

internal class DeviceDemoSession(
    private val archive: DeviceDemoStorage, private val feed: DeviceFeed, private val clock: Clock,
) : PortfolioSession {
    suspend fun open(mode: ExperienceMode): Profile = archive.edit {
        it ?: DeviceDemoData(Profile(UUID.randomUUID(), mode, true, "RUB"))
    }.profile

    suspend fun profile() = current().profile
    private suspend fun current() = archive.read() ?: throw FeatureFailure(401)
    private suspend fun update(transform: (DeviceDemoData) -> DeviceDemoData) =
        archive.edit { transform(it ?: throw FeatureFailure(401)) }

    override suspend fun resetDemo() { update { DeviceDemoData(it.profile, it.risk) } }

    override suspend fun updateProfile(preferences: ProfilePreferences) = update { data ->
        val profile = data.profile
        val base = preferences.baseCurrency ?: profile.baseCurrency
        if (base !in setOf("RUB", "USD")) throw FeatureFailure(400)
        data.copy(profile = profile.copy(baseCurrency = base, mode = preferences.mode ?: profile.mode,
            theme = preferences.theme ?: profile.theme, markets = preferences.markets ?: profile.markets))
    }.profile

    override suspend fun onboard(mode: ExperienceMode, experience: InvestingExperience?, completedAt: OffsetDateTime?): Onboarding {
        val profile = update { data -> data.copy(profile = data.profile.copy(mode = mode,
            experience = experience ?: data.profile.experience, onboardingCompletedAt = completedAt ?: OffsetDateTime.now(clock))) }.profile
        return Onboarding(profile.mode, profile.onboardingCompletedAt, profile.experience)
    }

    override suspend fun risk() = current().risk ?: throw FeatureFailure(404)
    override suspend fun assess(answers: RiskAnswers): RiskProfile {
        val level = when (answers.questionnaireVersion) {
            "2" -> answers.answers.singleOrNull()?.takeIf { it.questionId == "risk_preference" }?.let { a ->
                RiskProfile.Level.entries.firstOrNull { it.name.equals(a.optionId, true) }
            } ?: throw FeatureFailure(400)
            "1" -> {
                if (answers.answers.size != riskQuestions.size) throw FeatureFailure(400)
                val score = riskQuestions.sumOf { q ->
                    val answer = answers.answers.singleOrNull { it.questionId == q.id } ?: throw FeatureFailure(400)
                    q.options.indexOfFirst { it.first == answer.optionId }.also { if (it < 0) throw FeatureFailure(400) }
                }
                when (score) {
                    in 0..2 -> RiskProfile.Level.CONSERVATIVE
                    in 3..5 -> RiskProfile.Level.BALANCED
                    else -> RiskProfile.Level.AGGRESSIVE
                }
            }
            else -> throw FeatureFailure(400)
        }
        val result = RiskProfile(level, OffsetDateTime.now(clock))
        update { it.copy(risk = result) }
        return result
    }

    override suspend fun markets() = deviceMarkets
    override suspend fun instruments() = deviceAssets.values.map { it.instrument }
    override suspend fun instrument(id: String) = deviceAsset(id).instrument
    override suspend fun quote(id: String) = deviceAsset(id).quote()
    override suspend fun candles(id: String, interval: CandleInterval) = withContext(Dispatchers.Default) { feed.candles(id, interval) }
    override suspend fun marketDepth(id: String) = feed.depth(id)

    private fun DeviceDemoData.ledger(base: String = profile.baseCurrency) = DeviceLedger(base, rankingMonth(clock)).also {
        trades.forEach(it::apply)
    }
    override suspend fun overview() = current().ledger().overview()
    override suspend fun positions() = current().ledger().positions()
    override suspend fun transactions() = current().ledger().transactions.asReversed().sortedByDescending { it.timestamp.toInstant() }

    override suspend fun trade(request: TransactionRequest): Transaction {
        lateinit var receipt: Transaction
        update { data ->
            val replay = data.trades.firstOrNull { it.request.id == request.id }
            if (replay != null) {
                if (replay.request != request) throw FeatureFailure(409)
                receipt = data.ledger(replay.receiptBase).transactions.first { it.id == request.id }
                return@update data
            }
            val now = OffsetDateTime.now(clock)
            val at = request.executedAt ?: now
            if (at.isAfter(now)) throw FeatureFailure(400)
            if (data.trades.any { it.request.instrumentId == request.instrumentId && it.at.isAfter(at) }) throw FeatureFailure(409)
            val entry = DeviceTrade(request, at, data.profile.baseCurrency)
            receipt = data.ledger().apply(entry)
            data.copy(trades = data.trades + entry)
        }
        return receipt
    }

    override suspend fun ranking(): MonthlyRanking {
        val data = current()
        val month = rankingMonth(clock)
        val ledger = DeviceLedger("RUB", month)
        data.trades.forEach(ledger::apply)
        return monthlyStandings(month, true, data.profile.id, ledger.monthly.result(), null).toPresentation()
    }
    override suspend fun rankingParticipation(alias: String?): MonthlyRanking = throw FeatureFailure(403)

    override suspend fun conversations() = current().chats.map { it.conversation }.asReversed()
    override suspend fun conversation(request: ConversationRequest): Conversation {
        val result = update { data ->
            val previous = data.chats.find { it.conversation.id == request.id }
            if (previous != null) {
                if (previous.conversation.context != request.context) throw FeatureFailure(409)
                return@update data
            }
            val title = when (request.context.kind) {
                ChatContext.Kind.INSTRUMENT -> deviceAsset(request.context.instrumentId ?: throw FeatureFailure(400)).instrument.name
                ChatContext.Kind.PORTFOLIO -> "Основной портфель"
            }
            val created = Conversation(request.id, request.context, OffsetDateTime.now(clock), title)
            data.copy(chats = data.chats + DeviceChat(created))
        }
        return result.chats.first { it.conversation.id == request.id }.conversation
    }

    override suspend fun messages(id: UUID) = current().chats.find { it.conversation.id == id }?.exchanges
        .orEmpty().flatMap { listOf(it.turn.user, it.turn.assistant) }

    override suspend fun send(id: UUID, request: ChatRequest): ChatTurn {
        lateinit var reply: ChatTurn
        update { data ->
            val chat = data.chats.find { it.conversation.id == id } ?: throw FeatureFailure(404)
            val previous = chat.exchanges.find { it.request.id == request.id }
            if (previous != null) {
                if (previous.request != request) throw FeatureFailure(409)
                reply = previous.turn
                return@update data
            }
            if (request.text.isBlank() || request.text.length > 600) throw FeatureFailure(400)
            val context = request.context ?: chat.conversation.context
            if (chat.conversation.context != context || request.instrumentId?.let { it != context.instrumentId } == true)
                throw FeatureFailure(409)
            val now = OffsetDateTime.now(clock)
            val user = ChatMessage(request.id, ChatMessage.Role.USER, request.text.trim(), now)
            val series = context.instrumentId?.let { feed.candles(it, (request.chartRange ?: ChartRange.DAY).interval) }
            val assistant = deviceAnswer(context, request, data.profile.mode, data.ledger().overview(), now, series)
            reply = ChatTurn(user, assistant)
            val updated = chat.copy(exchanges = chat.exchanges + DeviceExchange(request, reply))
            data.copy(chats = data.chats.map { if (it.conversation.id == id) updated else it })
        }
        return reply
    }
}
