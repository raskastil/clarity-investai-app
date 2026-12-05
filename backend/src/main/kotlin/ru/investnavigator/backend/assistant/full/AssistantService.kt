package ru.investnavigator.backend.assistant.full

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import java.sql.SQLException
import java.time.Clock
import java.time.Instant
import java.util.UUID

class AssistantService(
    private val store: AssistantJdbcStore,
    private val resolvers: AssistantResolvers,
    private val provider: AssistantProvider = AssistantProviderConfig().createProvider(),
    private val clock: Clock = Clock.systemUTC(),
) {
    val modeStatus: AssistantModeStatus get() = provider.modeStatus

    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lookupSlots = Semaphore(12)

    suspend fun conversations(owner: AssistantOwner): List<AssistantConversation> =
        boundedStore { store.conversations(owner.id) }

    suspend fun create(owner: AssistantOwner, request: AssistantConversationRequest): AssistantConversation {
        if (request.title?.length?.let { it > 240 } == true) invalidAssistantRequest()
        val title = request.title?.trim()
        if (title != null && !title.validText(120)) invalidAssistantRequest()
        request.context.validate()
        return boundedStore { store.create(owner.id, request.copy(title = title)) }
    }

    suspend fun history(owner: AssistantOwner, conversationId: UUID): List<AssistantMessage> =
        boundedStore { store.history(owner.id, conversationId) }

    suspend fun send(owner: AssistantOwner, conversationId: UUID, request: AssistantMessageRequest): AssistantTurn {
        if (request.text.length > 1_200) invalidAssistantRequest()
        val normalized = request.copy(text = request.text.trim())
        normalized.validate()
        return withTimeoutOrNull(REQUEST_TIMEOUT_MS) { sendValidated(owner, conversationId, normalized) }
            ?: assistantUnavailable()
    }

    private suspend fun sendValidated(
        owner: AssistantOwner,
        conversationId: UUID,
        request: AssistantMessageRequest,
    ): AssistantTurn {
        val initialContext = request.initialContext()
        val reservation = withTimeoutOrNull(3_600) {
            var claim = storeCall { store.reserve(owner, conversationId, request, initialContext) }
            while (claim == AssistantReservation.Pending) {
                delay(100)
                claim = storeCall { store.reserve(owner, conversationId, request, initialContext) }
            }
            claim
        } ?: assistantInProgress()

        return when (reservation) {
            is AssistantReservation.Existing -> reservation.turn
            is AssistantReservation.Claimed -> {
                val question = request.question(reservation.conversationContext)
                val draft = draft(owner, question, reservation.mode)
                val (sections, status) = orderSections(owner, question.intent, draft)
                val answer = message(owner, reservation, question, draft, sections, status)
                if (storeCall { store.complete(owner.id, conversationId, reservation, answer) }) {
                    AssistantTurn(reservation.user, answer)
                } else {
                    assistantInProgress()
                }
            }
            AssistantReservation.Pending -> assistantInProgress()
        }
    }

    private suspend fun draft(
        owner: AssistantOwner,
        question: AssistantQuestion,
        mode: AssistantMode,
    ): AssistantDraft = when (question.intent) {
        AssistantIntent.INSTRUMENT -> coroutineScope {
            val id = checkNotNull(question.instrumentId)
            val focus = question.marketFocus
            val quote = if (focus?.sessionDate == null) {
                async { lookup(PREFETCH_TIMEOUT_MS) { resolvers.quote(owner, id) } }
            } else null
            val candles = async {
                lookup(PREFETCH_TIMEOUT_MS) { resolvers.candles(owner, id, focus?.candleLimit ?: ASSISTANT_CANDLE_LIMIT) }
            }
            marketDraft(id, quote?.await(), candles.await(), focus, mode)
        }
        AssistantIntent.PORTFOLIO -> coroutineScope {
            val portfolio = async { lookup(PREFETCH_TIMEOUT_MS) { resolvers.portfolio(owner.id) } }
            val risk = async { lookup(PREFETCH_TIMEOUT_MS) { resolvers.risk(owner.id) } }
            portfolioDraft(portfolio.await(), risk.await())
        }
        AssistantIntent.DEFINITION -> AssistantDraft(
            listOf(AssistantSection("DEFINITION", checkNotNull(question.definition))),
            questions = listOf("Показать пример на графике или в портфеле?"),
        )
        AssistantIntent.RISK_GUIDANCE -> AssistantDraft(
            listOf(AssistantSection("RISK_GUIDANCE", "Будущая доходность не гарантирована. Цена может снизиться, " +
                "и часть вложений можно потерять. Я могу помочь разобраться в данных и рисках перед решением.")),
            questions = question.questions,
        )
        AssistantIntent.CLARIFY -> AssistantDraft(
            listOf(AssistantSection("CLARIFY", "Для разбора нужен однозначный контекст инструмента.")),
            questions = question.questions, status = AssistantAnswerStatus.CLARIFICATION_REQUIRED,
        )
        AssistantIntent.GENERAL -> AssistantDraft(
            listOf(AssistantSection("GENERAL", "Я могу объяснить движение цены по данным источника, состав портфеля или базовый термин.")),
            questions = question.questions, status = AssistantAnswerStatus.CLARIFICATION_REQUIRED,
        )
    }

    private suspend fun orderSections(
        owner: AssistantOwner,
        intent: AssistantIntent,
        draft: AssistantDraft,
    ): Pair<List<AssistantSection>, AssistantProviderStatus> {
        val configured = modeStatus
        val remote = configured.mode == AssistantProviderMode.OPENAI_COMPATIBLE
        val facts = draft.sections.filter { it.modelFacts.isNotEmpty() }
            .associate { it.lead to it.modelFacts }
        val skip = when {
            configured.status != AssistantProviderStatus.CONFIGURED -> configured.status
            !draft.providerInputAllowed || facts.isEmpty() -> AssistantProviderStatus.NO_EVIDENCE
            remote && (owner.demo || !owner.remoteModelEntitled) -> AssistantProviderStatus.NOT_ENTITLED
            remote && intent == AssistantIntent.PORTFOLIO && !owner.portfolioRemoteOptIn -> AssistantProviderStatus.OPT_IN_REQUIRED
            else -> null
        }
        if (skip != null) return draft.sections to skip

        val candidates = draft.sections.filter { it.lead in facts || it.lead == "LIMITS" }
        val choices = candidates.associate { it.lead to it.refs }
        val input = AssistantProviderInput(intent.name, choices, facts)
        val selected = lookup(PROVIDER_TIMEOUT_MS) { provider.select(input) }
            ?: return draft.sections to AssistantProviderStatus.FALLBACK
        val lead = candidates.firstOrNull { it.lead == selected.lead && it.refs == selected.evidenceRefs }
            ?: return draft.sections to AssistantProviderStatus.FALLBACK
        return (listOf(lead) + draft.sections.filter { it != lead }) to AssistantProviderStatus.READY
    }

    private fun message(
        owner: AssistantOwner,
        claim: AssistantReservation.Claimed,
        question: AssistantQuestion,
        draft: AssistantDraft,
        sections: List<AssistantSection>,
        providerStatus: AssistantProviderStatus,
    ): AssistantMessage {
        val evidence = draft.sections.mapNotNull { it.evidence }
        val demo = owner.demo || evidence.any { it.label == "DEMO" }
        val primary = evidence.firstOrNull()?.source
        val claims = sections.map { AssistantClaim(it.text, it.refs) }
        val answer = claims.joinToString("\n\n") { it.text }
        val warnings = buildList {
            if (demo) add("DEMO · Учебный пример.")
            addAll(draft.warnings)
            question.warning?.let(::add)
            when (providerStatus) {
                AssistantProviderStatus.FALLBACK, AssistantProviderStatus.MISCONFIGURED ->
                    add("Модель недоступна. Показано встроенное объяснение по данным приложения.")
                AssistantProviderStatus.NOT_ENTITLED, AssistantProviderStatus.DISABLED ->
                    add("Встроенное объяснение по данным приложения.")
                AssistantProviderStatus.OPT_IN_REQUIRED ->
                    add("Для портфеля используется встроенное объяснение. Передача агрегатов модели отключена.")
                else -> Unit
            }
        }
        return AssistantMessage(
            id = claim.answerId.toString(),
            role = "ASSISTANT",
            text = answer,
            timestamp = maxOf(clock.instant(), Instant.parse(claim.user.timestamp)).toString(),
            mode = claim.mode,
            source = primary,
            evidence = evidence,
            evidenceRefs = claims.flatMap { it.evidenceRefs }.distinct(),
            cards = draft.sections.mapNotNull { it.card },
            warnings = warnings,
            answerText = answer,
            questions = draft.questions,
            providerMode = if (providerStatus == AssistantProviderStatus.READY) modeStatus.mode else AssistantProviderMode.DETERMINISTIC,
            providerStatus = providerStatus,
            status = draft.status,
            claims = claims,
            label = if (demo) "DEMO" else null,
        )
    }

    private suspend fun <T> boundedStore(block: () -> T): T =
        withTimeoutOrNull(2_500) { storeCall(block) } ?: assistantUnavailable()

    private suspend fun <T> storeCall(block: () -> T): T = try {
        runInterruptible(Dispatchers.IO) { block() }
    } catch (_: SQLException) {
        assistantUnavailable()
    }

    // A blocking adapter can outlive cancellation. Keep its slot until the actual work has stopped.
    private suspend fun <T> lookup(timeoutMillis: Long, block: suspend () -> T?): T? {
        if (!lookupSlots.tryAcquire()) return null
        val work = lookupScope.async { block() }
        work.invokeOnCompletion { lookupSlots.release() }
        return try {
            withTimeoutOrNull(timeoutMillis) { work.await() }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            work.cancel()
        }
    }

    private fun AssistantMessageRequest.validate() {
        if (!text.validText(600) || instrumentId?.let { !qualifiedInstrumentId.matches(it) } == true) {
            invalidAssistantRequest()
        }
        context?.validate()
        if (instrumentId != null && context != null && context.instrumentId != instrumentId) invalidAssistantRequest()
        if ((chartRange != null || sessionDate != null) && (context?.instrumentId ?: instrumentId) == null) {
            invalidAssistantRequest()
        }
        if (sessionDate?.year?.let { it !in 1..9_999 } == true) invalidAssistantRequest()
    }

    private fun AssistantContext.validate() {
        val valid = when (kind) {
            AssistantContextKind.PORTFOLIO -> instrumentId == null
            AssistantContextKind.INSTRUMENT -> instrumentId?.let(qualifiedInstrumentId::matches) == true
        }
        if (!valid) invalidAssistantRequest()
    }

    private fun String.validText(limit: Int) =
        isNotBlank() && codePointCount(0, length) <= limit &&
            none { it.isISOControl() && it !in "\n\r\t" } && codePoints().noneMatch { it in 0xD800..0xDFFF }

    private companion object {
        const val PREFETCH_TIMEOUT_MS = 1_200L
        const val PROVIDER_TIMEOUT_MS = 2_050L
        const val REQUEST_TIMEOUT_MS = 5_000L
    }
}
