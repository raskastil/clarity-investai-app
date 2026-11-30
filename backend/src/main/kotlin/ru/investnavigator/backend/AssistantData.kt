package ru.investnavigator.backend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.Money
import ru.investnavigator.backend.assistant.full.AssistantAssetKind
import ru.investnavigator.backend.assistant.full.AssistantCandle
import ru.investnavigator.backend.assistant.full.AssistantCandleSeries
import ru.investnavigator.backend.assistant.full.AssistantChangePeriod
import ru.investnavigator.backend.assistant.full.AssistantContributor
import ru.investnavigator.backend.assistant.full.AssistantCoverage
import ru.investnavigator.backend.assistant.full.AssistantFreshness
import ru.investnavigator.backend.assistant.full.AssistantMoney
import ru.investnavigator.backend.assistant.full.AssistantOwner
import ru.investnavigator.backend.assistant.full.AssistantPortfolio
import ru.investnavigator.backend.assistant.full.AssistantQuote
import ru.investnavigator.backend.assistant.full.AssistantQuoteUnavailableReason
import ru.investnavigator.backend.assistant.full.AssistantResolvers
import ru.investnavigator.backend.assistant.full.AssistantRisk
import ru.investnavigator.backend.assistant.full.AssistantRiskLevel
import ru.investnavigator.backend.assistant.full.AssistantSource
import ru.investnavigator.backend.assistant.full.AssistantSourceKind
import ru.investnavigator.backend.auth.full.AccountsFeature
import ru.investnavigator.backend.market.full.MarketService
import java.util.UUID

internal class AssistantData(
    private val market: MarketService,
    private val accounts: AccountsFeature,
    private val syntheticMarket: Boolean,
) : AssistantResolvers {
    override suspend fun quote(owner: AssistantOwner, instrumentId: String) = runInterruptible(Dispatchers.IO) {
        market.quote(owner.demo || syntheticMarket, instrumentId)?.let { quote ->
            AssistantQuote(
                instrumentId = quote.instrumentId,
                price = quote.price?.assistantMoney(),
                source = quote.source.assistantSource(),
                previousClose = quote.previousClose?.assistantMoney(),
                changePercent = quote.changePercent?.toBigDecimal(),
                changePeriod = quote.changePeriod?.let { AssistantChangePeriod.valueOf(it.name) },
                unavailableReason = quote.unavailableReason?.let { AssistantQuoteUnavailableReason.valueOf(it.name) },
            )
        }
    }

    override suspend fun candles(owner: AssistantOwner, instrumentId: String, limit: Int) =
        runInterruptible(Dispatchers.IO) {
            val interval = CandleInterval.entries.first { it.value == "1D" }
            market.candles(owner.demo || syntheticMarket, instrumentId, interval)?.let { series ->
                val completed = series.candles.mapNotNull { candle ->
                    val date = candle.sessionDate ?: return@mapNotNull null
                    if (candle.complete != true) return@mapNotNull null
                    AssistantCandle(
                        candle.timestamp.toInstant(), date, candle.low.toBigDecimal(),
                        candle.high.toBigDecimal(), candle.close.toBigDecimal(), complete = true,
                        open = candle.open.toBigDecimal(),
                    )
                }.sortedBy { it.asOf }.takeLast(limit)
                AssistantCandleSeries(series.instrumentId, series.currency, series.source.assistantSource(), completed)
            }
        }

    override suspend fun portfolio(ownerId: UUID) = runInterruptible(Dispatchers.IO) {
        val owner = accounts.accounts.findOwner(ownerId) ?: return@runInterruptible null
        val (overview, positions) = accounts.portfolio.valuation(owner)
        AssistantPortfolio(
            openValue = overview.openValue.assistantMoney().takeIf { positions.isNotEmpty() },
            allocation = overview.allocation.associate {
                AssistantAssetKind.valueOf(it.kind.name) to it.percent.toBigDecimal()
            },
            coverage = overview.coverage?.let { AssistantCoverage(it.pricedPositions, it.totalPositions) },
            contributors = positions.entries.sortedByDescending { it.value.amount.toBigDecimal() }.take(2)
                .map { (instrument, value) -> AssistantContributor(instrument, value.assistantMoney()) },
            source = overview.source.assistantSource(),
        )
    }

    override suspend fun risk(ownerId: UUID) = runInterruptible(Dispatchers.IO) {
        val risk = accounts.profiles.assessedRisk(ownerId) ?: return@runInterruptible null
        val assessedAt = risk.assessedAt ?: return@runInterruptible null
        AssistantRisk(AssistantRiskLevel.valueOf(risk.level.name), assessedAt.toInstant())
    }
}

private fun Money.assistantMoney() = AssistantMoney(amount.toBigDecimal(), currency)

private fun DataSource.assistantSource() = AssistantSource(
    kind = AssistantSourceKind.valueOf(kind.name),
    name = name,
    timestamp = timestamp.toInstant(),
    freshness = freshness?.let { AssistantFreshness.valueOf(it.name) } ?: AssistantFreshness.UNAVAILABLE,
    fetchedAt = fetchedAt?.toInstant(),
)
