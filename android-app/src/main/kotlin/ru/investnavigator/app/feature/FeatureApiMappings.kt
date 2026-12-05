package ru.investnavigator.app.feature

import ru.investnavigator.app.chart.Candle
import ru.investnavigator.api.models.CandleInterval as ApiCandleInterval
import ru.investnavigator.api.models.CandleSeries as ApiCandleSeries
import ru.investnavigator.api.models.Capabilities as ApiCapabilities
import ru.investnavigator.api.models.ChartRange as ApiChartRange
import ru.investnavigator.api.models.ChatContext as ApiChatContext
import ru.investnavigator.api.models.ChatMessage as ApiChatMessage
import ru.investnavigator.api.models.ChatRequest as ApiChatRequest
import ru.investnavigator.api.models.ChatTurn as ApiChatTurn
import ru.investnavigator.api.models.Conversation as ApiConversation
import ru.investnavigator.api.models.ConversationRequest as ApiConversationRequest
import ru.investnavigator.api.models.DataSource as ApiDataSource
import ru.investnavigator.api.models.ExperienceMode as ApiExperienceMode
import ru.investnavigator.api.models.Instrument as ApiInstrument
import ru.investnavigator.api.models.Market as ApiMarket
import ru.investnavigator.api.models.Money as ApiMoney
import ru.investnavigator.api.models.Onboarding as ApiOnboarding
import ru.investnavigator.api.models.Overview as ApiOverview
import ru.investnavigator.api.models.Position as ApiPosition
import ru.investnavigator.api.models.Profile as ApiProfile
import ru.investnavigator.api.models.ProfilePreferences as ApiProfilePreferences
import ru.investnavigator.api.models.Quote as ApiQuote
import ru.investnavigator.api.models.RiskAnswer as ApiRiskAnswer
import ru.investnavigator.api.models.RiskAnswers as ApiRiskAnswers
import ru.investnavigator.api.models.RiskProfile as ApiRiskProfile
import ru.investnavigator.api.models.ThemePreference as ApiThemePreference
import ru.investnavigator.api.models.TradeSide as ApiTradeSide
import ru.investnavigator.api.models.Transaction as ApiTransaction
import ru.investnavigator.api.models.TransactionRequest as ApiTransactionRequest

internal fun ApiCapabilities.toPresentation() = Capabilities(demo, accounts, portfolioWrites)

internal fun ApiProfile.toPresentation() = Profile(
    id = id,
    mode = mode.toPresentation(),
    demo = demo,
    baseCurrency = baseCurrency,
    theme = preferences?.theme?.let { ThemePreference.valueOf(it.name) },
    onboardingCompletedAt = onboarding?.completedAt,
    firstName = preferences?.firstName,
    lastName = preferences?.lastName,
    markets = preferences?.markets,
    allowExternalModels = preferences?.allowExternalModels == true,
    experience = onboarding?.experience?.let { InvestingExperience.valueOf(it.name) },
)

internal fun ProfilePreferences.toApi() = ApiProfilePreferences(
    theme = theme?.let { ApiThemePreference.valueOf(it.name) },
    mode = mode?.toApi(),
    baseCurrency = baseCurrency,
    markets = markets,
    allowExternalModels = allowExternalModels,
)

internal fun ExperienceMode.toApi() = ApiExperienceMode.valueOf(name)
private fun ApiExperienceMode.toPresentation() = ExperienceMode.valueOf(name)

internal fun ApiOnboarding.toPresentation() = Onboarding(
    mode.toPresentation(), completedAt, experience?.let { InvestingExperience.valueOf(it.name) },
)

internal fun ApiRiskProfile.toPresentation() = RiskProfile(RiskProfile.Level.valueOf(level.name), assessedAt)

internal fun RiskAnswers.toApi() = ApiRiskAnswers(questionnaireVersion, answers.map {
    ApiRiskAnswer(questionId = it.questionId, optionId = it.optionId)
})

private fun ApiMoney.toPresentation() = Money(amount, currency)
private fun Money.toApi() = ApiMoney(amount, currency)

private fun ApiDataSource.toPresentation() = DataSource(
    kind = SourceKind.valueOf(kind.name),
    name = when {
        kind.name == "SYNTHETIC" && name == "Учебные данные ИнвестНавигатора" -> "Учебные данные Clarity"
        kind.name == "SYNTHETIC" && name == "Учебные курсы ИнвестНавигатора" -> "Учебные курсы Clarity"
        else -> name
    },
    timestamp = timestamp,
    freshness = freshness?.let { FreshnessStatus.valueOf(it.name) },
)

internal fun ApiMarket.toPresentation() = Market(id, name, capabilities?.let {
    MarketCapabilities(quotes = it.quotes, candles = it.candles, fx = it.fx)
})

internal fun ApiInstrument.toPresentation() = Instrument(
    id = id,
    symbol = symbol,
    name = name,
    marketId = marketId,
    kind = InstrumentKind.valueOf(kind.name),
    currency = currency,
    quantityIncrement = quantityIncrement,
)

internal fun ApiQuote.toPresentation() = Quote(
    source = source.toPresentation(),
    price = price?.toPresentation(),
    previousClose = previousClose?.toPresentation(),
    changePercent = changePercent,
    changePeriod = changePeriod?.let { ChangePeriod.valueOf(it.name) },
    unavailableReason = unavailableReason?.let { QuoteUnavailableReason.valueOf(it.name) },
)

internal fun CandleInterval.toApi() = when (this) {
    CandleInterval.DAY -> ApiCandleInterval._1D
    CandleInterval.HOUR -> ApiCandleInterval._1H
    CandleInterval.FIFTEEN_MINUTES -> ApiCandleInterval._15M
}

internal fun ApiCandleSeries.toPresentation() = CandleSeries(
    instrumentId = instrumentId,
    interval = when (interval) {
        ApiCandleInterval._1D -> CandleInterval.DAY
        ApiCandleInterval._1H -> CandleInterval.HOUR
        ApiCandleInterval._15M -> CandleInterval.FIFTEEN_MINUTES
    },
    currency = currency,
    source = source.toPresentation(),
    candles = candles.map {
        Candle(
            timestamp = it.timestamp,
            open = it.open,
            high = it.high,
            low = it.low,
            close = it.close,
            volume = it.volume,
            complete = it.complete,
            sessionDate = it.sessionDate,
        )
    },
)

internal fun ApiOverview.toPresentation() = Overview(
    openValue = openValue.toPresentation(),
    costBasis = costBasis.toPresentation(),
    unrealizedGain = unrealizedGain.toPresentation(),
    unrealizedPercent = unrealizedPercent,
    realizedGain = realizedGain.toPresentation(),
    allocation = allocation.map { Allocation(InstrumentKind.valueOf(it.kind.name), it.percent) },
    source = source.toPresentation(),
    coverage = coverage?.let { PortfolioCoverage(it.pricedPositions, it.totalPositions) },
    insights = insights?.map { PortfolioInsight(it.code, it.text) },
    previousOpenValue = previousOpenValue?.toPresentation(),
    dailyGain = dailyGain?.toPresentation(),
    dailyPercent = dailyPercent,
    dailyBasis = dailyBasis?.let { Overview.DailyBasis.valueOf(it.name) },
)

internal fun ApiPosition.toPresentation() = Position(
    instrument = instrument.toPresentation(),
    quantity = quantity,
    value = value.toPresentation(),
    fxSource = fxEvidence?.source?.toPresentation(),
    valuationStatus = valuationStatus?.let { Position.ValuationStatus.valueOf(it.name) },
    costBasisAvailable = costBasisAvailable,
    dailyGain = dailyGain?.toPresentation(),
    dailyPercent = dailyPercent,
    dailyBasis = dailyBasis?.let { ChangePeriod.valueOf(it.name) },
)

internal fun ApiTransaction.toPresentation() = Transaction(
    id = id,
    instrumentId = instrumentId,
    side = TradeSide.valueOf(side.name),
    quantity = quantity,
    unitPrice = unitPrice.toPresentation(),
    fee = fee.toPresentation(),
    timestamp = timestamp,
    realizedGain = realizedGain?.toPresentation(),
)

internal fun TransactionRequest.toApi() = ApiTransactionRequest(
    id = id,
    instrumentId = instrumentId,
    side = ApiTradeSide.valueOf(side.name),
    quantity = quantity,
    unitPrice = unitPrice.toApi(),
    fee = fee.toApi(),
    executedAt = executedAt,
)

internal fun ApiTransactionRequest.toPresentation() = TransactionRequest(
    id = id,
    instrumentId = instrumentId,
    side = TradeSide.valueOf(side.name),
    quantity = quantity,
    unitPrice = unitPrice.toPresentation(),
    fee = fee.toPresentation(),
    executedAt = executedAt,
)

private fun ChatContext.toApi() = ApiChatContext(ApiChatContext.Kind.valueOf(kind.name), instrumentId)
private fun ApiChatContext.toPresentation() = ChatContext(ChatContext.Kind.valueOf(kind.name), instrumentId)

internal fun ConversationRequest.toApi() = ApiConversationRequest(id = id, context = context.toApi())

internal fun ApiConversation.toPresentation() = Conversation(id, context.toPresentation(), createdAt, title)

internal fun ChatRequest.toApi() = ApiChatRequest(
    id = id,
    text = text,
    instrumentId = instrumentId,
    context = context?.toApi(),
    mode = mode?.toApi(),
    chartRange = chartRange?.let { ApiChartRange.valueOf(it.name) },
    sessionDate = sessionDate,
)

internal fun ApiChatRequest.toPresentation() = ChatRequest(
    id = id,
    text = text,
    instrumentId = instrumentId,
    context = context?.toPresentation(),
    mode = mode?.toPresentation(),
    chartRange = chartRange?.let { ChartRange.valueOf(it.name) },
    sessionDate = sessionDate,
)

internal fun ApiChatTurn.toPresentation() = ChatTurn(user.toPresentation(), assistant.toPresentation())

internal fun ApiChatMessage.toPresentation() = ChatMessage(
    id = id,
    role = ChatMessage.Role.valueOf(role.name),
    text = text,
    timestamp = timestamp,
    source = source?.toPresentation(),
    evidence = evidence?.map {
        ChatEvidence(
            id = it.id,
            kind = ChatEvidence.Kind.valueOf(it.kind.name),
            source = it.source.toPresentation(),
            period = ChatEvidence.Period.valueOf(it.period.name),
            instrumentId = it.instrumentId,
            from = it.from,
            through = it.through,
            values = it.propertyValues,
        )
    },
    cards = cards?.map { ChatCard(ChatCard.Kind.valueOf(it.kind.name), it.title, it.body, it.evidenceRefs.orEmpty()) },
    warnings = warnings,
    answerText = answerText,
    questions = questions,
    providerMode = providerMode?.name,
    providerStatus = providerStatus?.name,
)
