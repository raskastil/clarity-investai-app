package ru.investnavigator.backend.assistant.full

import io.ktor.http.HttpStatusCode
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class AssistantMode { BEGINNER, PRO }
enum class AssistantContextKind { INSTRUMENT, PORTFOLIO }
enum class AssistantChartRange(internal val days: Long) { DAY(1), WEEK(7), MONTH(30), QUARTER(90), YEAR(365) }
enum class AssistantSourceKind { SYNTHETIC, EXCHANGE, AGGREGATOR, MANUAL }
enum class AssistantFreshness { SNAPSHOT, FRESH, DELAYED, STALE, UNAVAILABLE }
enum class AssistantChangePeriod { PREVIOUS_CLOSE, ROLLING_24H }
enum class AssistantQuoteUnavailableReason { NO_DATA, PROVIDER_UNAVAILABLE, UNSUPPORTED }
enum class AssistantAssetKind { STOCK, FUND, CRYPTO }
enum class AssistantRiskLevel { CONSERVATIVE, BALANCED, AGGRESSIVE }

data class AssistantOwner(
    val id: UUID,
    val mode: AssistantMode,
    val demo: Boolean,
    val remoteModelEntitled: Boolean = false,
    val portfolioRemoteOptIn: Boolean = false,
)

data class AssistantContext(val kind: AssistantContextKind, val instrumentId: String? = null)
data class AssistantConversationRequest(val id: UUID, val context: AssistantContext, val title: String? = null)
data class AssistantMessageRequest(
    val id: UUID,
    val text: String,
    val instrumentId: String? = null,
    val context: AssistantContext? = null,
    val mode: AssistantMode? = null,
    val chartRange: AssistantChartRange? = null,
    val sessionDate: LocalDate? = null,
)

data class AssistantSource(
    val kind: AssistantSourceKind,
    val name: String,
    val timestamp: Instant,
    val freshness: AssistantFreshness,
    val fetchedAt: Instant? = null,
)

data class AssistantMoney(val amount: BigDecimal, val currency: String)
data class AssistantQuote(
    val instrumentId: String,
    val price: AssistantMoney?,
    val source: AssistantSource,
    val previousClose: AssistantMoney? = null,
    val changePercent: BigDecimal? = null,
    val changePeriod: AssistantChangePeriod? = null,
    val unavailableReason: AssistantQuoteUnavailableReason? = null,
)

data class AssistantCandle(
    val asOf: Instant,
    val sessionDate: LocalDate,
    val low: BigDecimal,
    val high: BigDecimal,
    val close: BigDecimal,
    val complete: Boolean,
    val open: BigDecimal? = null,
)

data class AssistantCandleSeries(
    val instrumentId: String,
    val currency: String,
    val source: AssistantSource,
    val candles: List<AssistantCandle>,
)

data class AssistantCoverage(val pricedPositions: Int, val totalPositions: Int)
data class AssistantContributor(val instrumentId: String, val value: AssistantMoney)
data class AssistantPortfolio(
    val openValue: AssistantMoney?,
    val allocation: Map<AssistantAssetKind, BigDecimal>,
    val coverage: AssistantCoverage?,
    val contributors: List<AssistantContributor>,
    val source: AssistantSource,
)

data class AssistantRisk(val level: AssistantRiskLevel, val assessedAt: Instant)

interface AssistantResolvers {
    suspend fun quote(owner: AssistantOwner, instrumentId: String): AssistantQuote?
    suspend fun candles(owner: AssistantOwner, instrumentId: String, limit: Int): AssistantCandleSeries?
    suspend fun portfolio(ownerId: UUID): AssistantPortfolio?
    suspend fun risk(ownerId: UUID): AssistantRisk?
}

data class AssistantConversation(
    val id: String,
    val context: AssistantContext,
    val createdAt: String,
    val title: String?,
)

data class AssistantResponseSource(
    val kind: AssistantSourceKind,
    val name: String,
    val timestamp: String,
    val fetchedAt: String?,
    val freshness: AssistantFreshness,
)

data class AssistantEvidence(
    val id: String,
    val kind: String,
    val source: AssistantResponseSource,
    val period: String,
    val asOf: String,
    val status: AssistantFreshness,
    val label: String?,
    val instrumentId: String? = null,
    val from: String? = null,
    val through: String? = null,
    val values: Map<String, String> = emptyMap(),
)

data class AssistantCard(val kind: String, val title: String, val body: String, val evidenceRefs: List<String>)
data class AssistantClaim(val text: String, val evidenceRefs: List<String>)
enum class AssistantAnswerStatus { COMPLETE, DEGRADED, CLARIFICATION_REQUIRED }

data class AssistantMessage(
    val id: String,
    val role: String,
    val text: String,
    val timestamp: String,
    val mode: AssistantMode? = null,
    val source: AssistantResponseSource? = null,
    val evidence: List<AssistantEvidence>? = null,
    val evidenceRefs: List<String>? = null,
    val cards: List<AssistantCard>? = null,
    val warnings: List<String>? = null,
    val answerText: String? = null,
    val questions: List<String>? = null,
    val providerMode: AssistantProviderMode? = null,
    val providerStatus: AssistantProviderStatus? = null,
    val status: AssistantAnswerStatus? = null,
    val claims: List<AssistantClaim>? = null,
    val label: String? = null,
)

data class AssistantTurn(val user: AssistantMessage, val assistant: AssistantMessage)

class AssistantException(val status: HttpStatusCode, val code: String, override val message: String) :
    RuntimeException(message)

internal fun invalidAssistantRequest(): Nothing =
    throw AssistantException(HttpStatusCode.BadRequest, "invalid_request", "Проверьте данные запроса.")

internal fun assistantConflict(): Nothing =
    throw AssistantException(HttpStatusCode.Conflict, "conflict", "Ключ уже использован для другого запроса.")

internal fun assistantInProgress(): Nothing =
    throw AssistantException(HttpStatusCode.Conflict, "in_progress", "Ответ ещё готовится. Повторите запрос с тем же ключом.")

internal fun assistantUnavailable(): Nothing =
    throw AssistantException(HttpStatusCode.ServiceUnavailable, "unavailable", "История диалога временно недоступна.")

internal val qualifiedInstrumentId = Regex("[A-Z0-9]{1,20}:[A-Z0-9]{1,20}:[A-Z0-9]{1,20}")
