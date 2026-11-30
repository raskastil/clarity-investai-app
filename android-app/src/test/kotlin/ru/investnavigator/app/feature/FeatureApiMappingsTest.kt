package ru.investnavigator.app.feature

import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test
import ru.investnavigator.api.infrastructure.Serializer
import ru.investnavigator.app.chart.Candle
import ru.investnavigator.api.models.Allocation as ApiAllocation
import ru.investnavigator.api.models.Candle as ApiCandle
import ru.investnavigator.api.models.CandleSeries as ApiCandleSeries
import ru.investnavigator.api.models.ChangePeriod as ApiChangePeriod
import ru.investnavigator.api.models.ChatCard as ApiChatCard
import ru.investnavigator.api.models.ChatEvidence as ApiChatEvidence
import ru.investnavigator.api.models.ChatMessage as ApiChatMessage
import ru.investnavigator.api.models.DataSource as ApiDataSource
import ru.investnavigator.api.models.ExperienceMode as ApiExperienceMode
import ru.investnavigator.api.models.FreshnessStatus as ApiFreshnessStatus
import ru.investnavigator.api.models.FxEvidence as ApiFxEvidence
import ru.investnavigator.api.models.Instrument as ApiInstrument
import ru.investnavigator.api.models.InstrumentKind as ApiInstrumentKind
import ru.investnavigator.api.models.Money as ApiMoney
import ru.investnavigator.api.models.Onboarding as ApiOnboarding
import ru.investnavigator.api.models.Overview as ApiOverview
import ru.investnavigator.api.models.PortfolioCoverage as ApiPortfolioCoverage
import ru.investnavigator.api.models.PortfolioInsight as ApiPortfolioInsight
import ru.investnavigator.api.models.Position as ApiPosition
import ru.investnavigator.api.models.Profile as ApiProfile
import ru.investnavigator.api.models.ProfilePreferences as ApiProfilePreferences
import ru.investnavigator.api.models.Quote as ApiQuote
import ru.investnavigator.api.models.QuoteUnavailableReason as ApiQuoteUnavailableReason
import ru.investnavigator.api.models.SourceKind as ApiSourceKind
import ru.investnavigator.api.models.ThemePreference as ApiThemePreference
import ru.investnavigator.api.models.TradeSide as ApiTradeSide
import ru.investnavigator.api.models.Transaction as ApiTransaction
import ru.investnavigator.api.models.TransactionRequest as ApiTransactionRequest

class FeatureApiMappingsTest {
    private val instrumentId = "MOEX:TQBR:SBER"
    private val at = OffsetDateTime.parse("2026-10-30T23:40:00-03:00")
    private val sessionDate = LocalDate.parse("2026-10-30")
    private val apiSource = ApiDataSource(ApiSourceKind.EXCHANGE, "MOEX", at, freshness = ApiFreshnessStatus.DELAYED)
    private val source = DataSource(SourceKind.EXCHANGE, "MOEX", at, FreshnessStatus.DELAYED)
    private val requestId = UUID.fromString("fafe719d-57ab-45f8-9c90-1add81faae5a")

    @Test
    fun profileRetainsTheThemeAndCompletionDateUsedByAppRouting() {
        val profile = ApiProfile(requestId, ApiExperienceMode.PRO, false, "USD",
            ApiProfilePreferences(theme = ApiThemePreference.DARK), ApiOnboarding(ApiExperienceMode.PRO, at))
        assertEquals(Profile(requestId, ExperienceMode.PRO, false, "USD", ThemePreference.DARK, at),
            profile.toPresentation())
    }

    @Test
    fun quoteRetainsServerChangeAndUnavailableReason() {
        val quote = ApiQuote(instrumentId, apiSource, ApiMoney("260.500", "RUB"), ApiMoney("251.00", "RUB"),
            "3.780", ApiChangePeriod.PREVIOUS_CLOSE)
        assertEquals(Quote(source, Money("260.500", "RUB"), Money("251.00", "RUB"), "3.780",
            ChangePeriod.PREVIOUS_CLOSE, null), quote.toPresentation())
        assertEquals(Quote(source, null, null, null, null, QuoteUnavailableReason.PROVIDER_UNAVAILABLE),
            ApiQuote(instrumentId, apiSource, unavailableReason = ApiQuoteUnavailableReason.PROVIDER_UNAVAILABLE)
                .toPresentation())
    }

    @Test
    fun candlesRetainSessionDatesAndUseTheGeneratedIntervalValues() {
        val apiCandle = ApiCandle(at, "255.010", "261.00", "250.0333", "260.500", "1234.00", false, sessionDate)
        val candle = Candle(at, "255.010", "261.00", "250.0333", "260.500", "1234.00", false, sessionDate)
        for ((interval, value) in listOf(CandleInterval.DAY to "1D", CandleInterval.HOUR to "1H",
            CandleInterval.FIFTEEN_MINUTES to "15M")) {
            assertEquals(value, interval.toApi().value)
            assertEquals(CandleSeries(instrumentId, interval, "RUB", source, listOf(candle)),
                ApiCandleSeries(instrumentId, interval.toApi(), "RUB", apiSource, listOf(apiCandle)).toPresentation())
        }
    }

    @Test
    fun portfolioKeepsServerTotalsCoverageAndPositionStatus() {
        val overview = ApiOverview(ApiMoney("513.20", "USD"), ApiMoney("510.00", "USD"),
            ApiMoney("3.20", "USD"), "0.62745", ApiMoney("-2.50", "USD"),
            listOf(ApiAllocation(ApiInstrumentKind.STOCK, "71.20")), apiSource,
            ApiPortfolioCoverage(1, 2), listOf(ApiPortfolioInsight("allocation", "Акции в портфеле")))
        assertEquals(Overview(Money("513.20", "USD"), Money("510.00", "USD"), Money("3.20", "USD"),
            "0.62745", Money("-2.50", "USD"), listOf(Allocation(InstrumentKind.STOCK, "71.20")), source,
            PortfolioCoverage(1, 2), listOf(PortfolioInsight("allocation", "Акции в портфеле"))),
            overview.toPresentation())

        val apiInstrument = ApiInstrument(instrumentId, "SBER", "Сбербанк", "MOEX", ApiInstrumentKind.STOCK,
            "RUB", quantityIncrement = "10.00")
        val position = ApiPosition(apiInstrument, "20.00", ApiMoney("0.00", "USD"), ApiMoney("0.00", "USD"), "0.013",
            ApiFxEvidence("RUB", "USD", "0.013", apiSource), ApiPosition.ValuationStatus.MISSING_QUOTE, false)
        val instrument = Instrument(instrumentId, "SBER", "Сбербанк", "MOEX", InstrumentKind.STOCK, "RUB", "10.00")
        assertEquals(Position(instrument, "20.00", Money("0.00", "USD"), source,
            Position.ValuationStatus.MISSING_QUOTE, false), position.toPresentation())
    }

    @Test
    fun ledgerKeepsTheServerRealizedGainAndExecutionTime() {
        val transaction = ApiTransaction(requestId, instrumentId, ApiTradeSide.SELL, "20.00",
            ApiMoney("260.50", "RUB"), ApiMoney("0.50", "RUB"), at, realizedGain = ApiMoney("14.500", "USD"))
        assertEquals(Transaction(requestId, instrumentId, TradeSide.SELL, "20.00", Money("260.50", "RUB"),
            Money("0.50", "RUB"), at, Money("14.500", "USD")), transaction.toPresentation())
    }

    @Test
    fun assistantCardsKeepEvidenceLinksAndFullInstrumentIds() {
        val from = sessionDate.minusDays(7)
        val evidence = ApiChatEvidence(
            id = "sber-history", kind = ApiChatEvidence.Kind.CANDLE, source = apiSource,
            period = ApiChatEvidence.Period.COMPLETED_DAILY_SESSIONS, asOf = at, status = ApiFreshnessStatus.DELAYED,
            propertyValues = mapOf("close" to "260.500"), instrumentId = instrumentId, from = from, through = sessionDate,
        )
        val card = ApiChatCard(ApiChatCard.Kind.QUOTE, "Котировка", "260,50 ₽", listOf(evidence.id))
        val response = ApiChatMessage(requestId, ApiChatMessage.Role.ASSISTANT, "Сводка", at,
            source = apiSource, evidence = listOf(evidence), cards = listOf(card), warnings = listOf("Учебные данные"),
            answerText = "История SBER", questions = listOf("Что изменилось?"))
        assertEquals(ChatMessage(requestId, ChatMessage.Role.ASSISTANT, "Сводка", at,
            source = source,
            evidence = listOf(ChatEvidence(evidence.id, ChatEvidence.Kind.CANDLE, source,
                ChatEvidence.Period.COMPLETED_DAILY_SESSIONS, instrumentId, from, sessionDate, evidence.propertyValues)),
            cards = listOf(ChatCard(ChatCard.Kind.QUOTE, "Котировка", "260,50 ₽", listOf(evidence.id))),
            warnings = listOf("Учебные данные"), answerText = "История SBER", questions = listOf("Что изменилось?")),
            response.toPresentation())
    }

    @Test
    fun legacyPendingTradeCanBeResentAndStoredWithItsOriginalFields() {
        val json = """{
            "id":"$requestId","instrumentId":"$instrumentId","side":"SELL","quantity":"20.00",
            "unitPrice":{"amount":"260.500","currency":"RUB"},"fee":{"amount":"0.00","currency":"RUB"},
            "executedAt":"2026-10-30T23:40:00-03:00"
        }"""
        val restored = Serializer.gson.fromJson(json, ApiTransactionRequest::class.java).toPresentation()
        assertEquals(TransactionRequest(requestId, instrumentId, TradeSide.SELL, "20.00", Money("260.500", "RUB"),
            Money("0.00", "RUB"), at), restored)
        assertEquals(JsonParser.parseString(json), Serializer.gson.toJsonTree(restored.toApi()))
    }

    @Test
    fun legacyPendingMessageCanBeResentAndStoredWithItsOriginalFields() {
        val conversationId = UUID.fromString("21b90c22-66d5-4e19-86b0-69280ef56d5f")
        val json = """{
            "conversationId":"$conversationId","request":{
                "id":"$requestId","text":"Почему изменилась цена SBER?","instrumentId":"$instrumentId",
                "context":{"kind":"INSTRUMENT","instrumentId":"$instrumentId"},"mode":"PRO"
            }
        }"""
        val restored = Serializer.gson.fromJson(json, StoredPendingMessage::class.java).toPresentation()
        assertEquals(PendingMessage(conversationId, ChatRequest(requestId, "Почему изменилась цена SBER?", instrumentId,
            ChatContext(ChatContext.Kind.INSTRUMENT, instrumentId), ExperienceMode.PRO)), restored)
        assertEquals(JsonParser.parseString(json), Serializer.gson.toJsonTree(restored.toStored()))
    }
}
