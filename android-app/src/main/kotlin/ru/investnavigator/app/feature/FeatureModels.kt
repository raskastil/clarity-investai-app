package ru.investnavigator.app.feature

import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import ru.investnavigator.app.chart.Candle

internal enum class ExperienceMode { BEGINNER, PRO }
internal enum class ThemePreference { SYSTEM, LIGHT, DARK }

internal data class Capabilities(val demo: Boolean, val accounts: Boolean, val portfolioWrites: Boolean)

internal data class Profile(
    val id: UUID,
    val mode: ExperienceMode,
    val demo: Boolean,
    val baseCurrency: String,
    val theme: ThemePreference? = null,
    val onboardingCompletedAt: OffsetDateTime? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val markets: Set<String>? = null,
    val experience: InvestingExperience? = null,
    val allowExternalModels: Boolean = false,
)

internal data class ProfilePreferences(
    val theme: ThemePreference? = null,
    val mode: ExperienceMode? = null,
    val baseCurrency: String? = null,
    val markets: Set<String>? = null,
    val allowExternalModels: Boolean? = null,
)

internal data class Onboarding(
    val mode: ExperienceMode,
    val completedAt: OffsetDateTime?,
    val experience: InvestingExperience? = null,
)

internal data class RegistrationDetails(
    val firstName: String? = null,
    val lastName: String? = null,
    val ageBand: String? = null,
)

internal data class RiskProfile(val level: Level, val assessedAt: OffsetDateTime? = null) {
    enum class Level { CONSERVATIVE, BALANCED, AGGRESSIVE }
}

internal data class RiskAnswers(val questionnaireVersion: String, val answers: List<RiskAnswer>)
internal data class RiskAnswer(val questionId: String, val optionId: String)

internal enum class InstrumentKind { STOCK, FUND, CRYPTO }
internal enum class SourceKind { SYNTHETIC, EXCHANGE, AGGREGATOR, MANUAL }
internal enum class FreshnessStatus { SNAPSHOT, FRESH, DELAYED, STALE, UNAVAILABLE }
internal enum class ChangePeriod { PREVIOUS_CLOSE, ROLLING_24H }
internal enum class QuoteUnavailableReason { NO_DATA, PROVIDER_UNAVAILABLE, UNSUPPORTED }
internal enum class CandleInterval { DAY, HOUR, FIFTEEN_MINUTES }

internal data class Money(val amount: String, val currency: String)

internal data class DataSource(
    val kind: SourceKind,
    val name: String,
    val timestamp: OffsetDateTime,
    val freshness: FreshnessStatus? = null,
)

internal data class Market(val id: String, val name: String, val capabilities: MarketCapabilities?)
internal data class MarketCapabilities(val quotes: Boolean, val candles: Boolean, val fx: Boolean)

internal data class Instrument(
    val id: String,
    val symbol: String,
    val name: String,
    val marketId: String,
    val kind: InstrumentKind,
    val currency: String,
    val quantityIncrement: String? = null,
)

internal data class Quote(
    val source: DataSource,
    val price: Money?,
    val previousClose: Money?,
    val changePercent: String?,
    val changePeriod: ChangePeriod?,
    val unavailableReason: QuoteUnavailableReason?,
)

internal data class CandleSeries(
    val instrumentId: String,
    val interval: CandleInterval,
    val currency: String,
    val source: DataSource,
    val candles: List<Candle>,
)

internal enum class DepthSource { DEMO_SYNTHETIC, KRAKEN_SPOT_REST }
internal enum class DepthUnavailableReason { SUBSCRIPTION_REQUIRED, PROVIDER_DISABLED, UNSUPPORTED_INSTRUMENT, PROVIDER_UNAVAILABLE }

internal data class DepthLevel(val price: String, val quantity: String)

internal data class DepthSnapshot(
    val symbol: String,
    val baseAsset: String,
    val quoteAsset: String,
    val source: DepthSource,
    val observedAt: OffsetDateTime,
    val freshness: FreshnessStatus,
    val bids: List<DepthLevel>,
    val asks: List<DepthLevel>,
    val spread: String,
)

internal data class MarketDepth(val snapshot: DepthSnapshot?, val unavailableReason: DepthUnavailableReason?)

internal data class Overview(
    val openValue: Money,
    val costBasis: Money,
    val unrealizedGain: Money,
    val unrealizedPercent: String,
    val realizedGain: Money,
    val allocation: List<Allocation>,
    val source: DataSource,
    val coverage: PortfolioCoverage? = null,
    val insights: List<PortfolioInsight>? = null,
    val previousOpenValue: Money? = null,
    val dailyGain: Money? = null,
    val dailyPercent: String? = null,
    val dailyBasis: DailyBasis? = null,
) {
    enum class DailyBasis { DEMO_REFERENCE }
}

internal data class Allocation(val kind: InstrumentKind, val percent: String)
internal data class PortfolioCoverage(val pricedPositions: Int, val totalPositions: Int)
internal data class PortfolioInsight(val code: String, val text: String)

internal data class Position(
    val instrument: Instrument,
    val quantity: String,
    val value: Money,
    val fxSource: DataSource?,
    val valuationStatus: ValuationStatus?,
    val costBasisAvailable: Boolean?,
    val dailyGain: Money? = null,
    val dailyPercent: String? = null,
    val dailyBasis: ChangePeriod? = null,
) {
    enum class ValuationStatus { MISSING_QUOTE, MISSING_VALUATION_FX, MISSING_HISTORICAL_FX }
}

internal enum class TradeSide { BUY, SELL }

internal data class Transaction(
    val id: UUID,
    val instrumentId: String,
    val side: TradeSide,
    val quantity: String,
    val unitPrice: Money,
    val fee: Money,
    val timestamp: OffsetDateTime,
    val realizedGain: Money? = null,
)

internal data class TransactionRequest(
    val id: UUID,
    val instrumentId: String,
    val side: TradeSide,
    val quantity: String,
    val unitPrice: Money,
    val fee: Money,
    val executedAt: OffsetDateTime? = null,
)

internal data class ChatContext(val kind: Kind, val instrumentId: String? = null) {
    enum class Kind { INSTRUMENT, PORTFOLIO }
}

internal data class Conversation(
    val id: UUID,
    val context: ChatContext,
    val createdAt: OffsetDateTime,
    val title: String?,
)

internal data class ConversationRequest(val id: UUID, val context: ChatContext)

internal data class ChatRequest(
    val id: UUID,
    val text: String,
    val instrumentId: String? = null,
    val context: ChatContext? = null,
    val mode: ExperienceMode? = null,
    val chartRange: ChartRange? = null,
    val sessionDate: LocalDate? = null,
)

internal data class ChatTurn(val user: ChatMessage, val assistant: ChatMessage)

internal data class ChatMessage(
    val id: UUID,
    val role: Role,
    val text: String,
    val timestamp: OffsetDateTime,
    val source: DataSource? = null,
    val evidence: List<ChatEvidence>? = null,
    val cards: List<ChatCard>? = null,
    val warnings: List<String>? = null,
    val answerText: String? = null,
    val questions: List<String>? = null,
    val providerMode: String? = null,
    val providerStatus: String? = null,
) {
    enum class Role { USER, ASSISTANT }
}

internal data class ChatEvidence(
    val id: String,
    val kind: Kind,
    val source: DataSource,
    val period: Period,
    val instrumentId: String?,
    val from: LocalDate?,
    val through: LocalDate?,
    val values: Map<String, String>? = null,
) {
    enum class Kind { QUOTE, CANDLE, PORTFOLIO, NEWS, DIVIDEND }
    enum class Period {
        POINT_IN_TIME, PREVIOUS_CLOSE, ROLLING_24H, COMPLETED_DAILY_SESSION, COMPLETED_DAILY_SESSIONS,
        PRICED_ALLOCATION, PRICED_POSITION_WEIGHTS, ASSESSMENT,
    }
}

internal data class ChatCard(val kind: Kind, val title: String, val body: String, val evidenceRefs: List<String>) {
    enum class Kind { QUOTE, PORTFOLIO }
}
