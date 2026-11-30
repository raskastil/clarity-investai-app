package ru.investnavigator.backend.assistant.full

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantEvidenceTest {
    @Test
    fun `qualified SBER reports its baseline and date range of completed candles`() {
        val draft = marketDraft(SBER, fixtureQuote(), fixtureCandles())
        assertEquals(AssistantAnswerStatus.COMPLETE, draft.status)
        val quote = assertNotNull(draft.sections[0].evidence)
        assertEquals("PREVIOUS_CLOSE", quote.period)
        assertEquals("2026-10-30T15:40:00Z", quote.asOf)
        assertEquals("DEMO", quote.label)
        assertEquals("260", quote.values["amount"])
        assertContains(draft.sections[0].text, "260,00 ₽")
        assertContains(draft.sections[0].text, "+2,10 %")
        assertContains(draft.sections[0].text, "254,65 ₽")
        assertEquals(listOf("quote"), draft.sections[0].card?.evidenceRefs)
        val candles = assertNotNull(draft.sections[1].evidence)
        assertEquals("2026-10-29", candles.from)
        assertEquals("2026-10-30", candles.through)
        assertEquals("262.4", candles.values["high"])
        assertEquals("2026-10-30T15:40:00Z", candles.asOf)
        assertTrue(draft.sections[2].text.contains("причин нужны"))
    }

    @Test
    fun `selected SBER chart session and range use only completed evidence and the active mode`() {
        val focus = AssistantMarketFocus(AssistantChartRange.WEEK, LocalDate.parse("2026-10-30"))
        val lite = marketDraft(SBER, fixtureQuote(), fixtureCandles(), focus)
        assertEquals(AssistantAnswerStatus.COMPLETE, lite.status)
        assertEquals(listOf("session", "candles"), lite.sections.mapNotNull { it.evidence?.id })
        val session = lite.sections.first()
        val evidence = assertNotNull(session.evidence)
        assertEquals("COMPLETED_DAILY_SESSION", evidence.period)
        assertEquals("2026-10-30", evidence.through)
        assertEquals("2026-10-30T15:40:00Z", evidence.asOf)
        assertEquals("2026-10-29", evidence.values["previousSessionDate"])
        assertEquals("254.65", evidence.values["previousClose"])
        assertEquals("2.1", evidence.values["closeToClosePercent"])
        assertEquals(listOf("session"), session.card?.evidenceRefs)
        assertContains(session.text, "Цена закрытия — последняя цена")
        assertContains(session.text, "253,20 ₽ — 262,40 ₽")
        assertEquals("WEEK", lite.sections[1].evidence?.values?.get("chartRange"))
        assertTrue(lite.questions.contains("Что такое дивиденд?"))
        assertContains(lite.sections.last().text, "Подключённые новости недоступны")

        val pro = marketDraft(SBER, null, fixtureCandles(), focus.copy(range = AssistantChartRange.DAY), AssistantMode.PRO)
        assertEquals(listOf("session"), pro.sections.mapNotNull { it.evidence?.id })
        assertContains(pro.sections.first().text, "Цена открытия — 255,10 ₽")
    }

    @Test
    fun `missing selected session is not replaced and stale market evidence retains its time`() {
        val series = fixtureCandles()
        val incompleteDate = LocalDate.parse("2026-10-31")
        val missing = marketDraft(SBER, fixtureQuote(), series, AssistantMarketFocus(AssistantChartRange.WEEK, incompleteDate))
        assertEquals(AssistantAnswerStatus.DEGRADED, missing.status)
        assertTrue(missing.sections.none { it.evidence != null })
        assertContains(missing.warnings.single(), "2026-10-31")

        val staleSource = demoSource.copy(kind = AssistantSourceKind.EXCHANGE, freshness = AssistantFreshness.STALE)
        val missingQuote = fixtureQuote().copy(price = null, unavailableReason = AssistantQuoteUnavailableReason.PROVIDER_UNAVAILABLE)
        val stale = marketDraft(SBER, missingQuote, series.copy(source = staleSource))
        assertEquals(AssistantAnswerStatus.DEGRADED, stale.status)
        val evidence = assertNotNull(stale.sections.first().evidence)
        assertEquals("2026-10-30T15:40:00Z", evidence.asOf)
        assertEquals(AssistantFreshness.STALE, evidence.status)
        assertTrue(stale.warnings.any { "источник не ответил" in it.lowercase() })
        assertTrue(stale.warnings.any { "устаревшие" in it })
    }

    @Test
    fun `rolling changes use their actual period and mismatched inputs are discarded`() {
        val rolling = fixtureQuote().copy(changePeriod = AssistantChangePeriod.ROLLING_24H)
        val draft = marketDraft(SBER, rolling, null)
        val quote = assertNotNull(draft.sections.first().evidence)
        assertEquals("ROLLING_24H", quote.period)
        assertNull(quote.values["previousClose"])
        assertContains(draft.sections.first().text, "скользящие сутки")
        assertEquals(AssistantAnswerStatus.DEGRADED, draft.status)

        val wrongMarket = marketDraft(SBER, rolling.copy(instrumentId = LKOH), fixtureCandles().copy(instrumentId = LKOH))
        assertTrue(wrongMarket.sections.none { it.evidence != null })
        val inconsistent = marketDraft(SBER, fixtureQuote().copy(changePercent = dec("999")), null)
        assertNull(inconsistent.sections.first().evidence?.values?.get("changePercent"))
        assertFalse(inconsistent.sections.first().text.contains("999"))
    }

    @Test
    fun `portfolio values concentration and allocation use priced positions and server amounts`() {
        val draft = portfolioDraft(fixturePortfolio(), fixtureRisk())
        assertEquals(AssistantAnswerStatus.DEGRADED, draft.status)
        val concentration = draft.sections.single { it.lead == "CONCENTRATION" }
        assertContains(concentration.text, "${SBER} — 6000,00 ₽ (60 %)")
        assertEquals("6000", concentration.evidence?.values?.get("value1"))
        assertEquals("60", concentration.evidence?.values?.get("weightPercent1"))
        val overview = draft.sections.single { it.lead == "VALUE" }
        assertContains(overview.text, "Оценены 3 из 4 позиций")
        assertEquals("10000,00 ₽", overview.card?.body)
        val allocation = draft.sections.single { it.lead == "ALLOCATION" }
        assertContains(allocation.text, "акции — 70,49 %")
        assertEquals(mapOf("STOCK" to "70", "FUND" to "30"), allocation.modelFacts)
        val risk = draft.sections.single { it.lead == "RISK" }
        assertContains(risk.text, "сбалансированный")
        assertEquals("2026-10-29T10:00:00Z", risk.evidence?.asOf)
        assertTrue(draft.warnings.any { it.contains("Часть позиций") })
    }

    @Test
    fun `invalid weights and unavailable values are kept out of evidence`() {
        val mix = fixturePortfolio()
        val invalid = mix.copy(
            allocation = mapOf(AssistantAssetKind.STOCK to dec("105")),
            contributors = listOf(AssistantContributor(SBER, AssistantMoney(dec("6000"), "USD"))),
        )
        val draft = portfolioDraft(invalid, null)
        assertEquals(listOf("portfolio"), draft.sections.mapNotNull { it.evidence?.id })
        assertEquals(setOf("LIMITS", "VALUE"), draft.sections.map { it.lead }.toSet())
        val missing = portfolioDraft(mix.copy(source = demoSource.copy(freshness = AssistantFreshness.UNAVAILABLE)), null)
        assertTrue(missing.sections.none { it.evidence != null })
    }

    @Test
    fun `definitions uncertainty and ambiguity do not infer a listing`() {
        val portfolio = AssistantContext(AssistantContextKind.PORTFOLIO)
        val instrument = AssistantContext(AssistantContextKind.INSTRUMENT, SBER)
        fun plan(text: String, context: AssistantContext) = AssistantMessageRequest(UUID.randomUUID(), text).question(context)
        assertEquals(AssistantIntent.CLARIFY, plan("Что с SBER?", portfolio).intent)
        assertEquals(AssistantIntent.CLARIFY, plan("Почему изменилась цена LKOH?", instrument).intent)
        assertEquals(AssistantIntent.CLARIFY, plan("Почему изменилась цена lkoh?", instrument).intent)
        assertEquals(SBER, plan("Почему изменилась цена SBER?", instrument).instrumentId)
        assertEquals(SBER, plan("Почему изменилась цена moex:tqbr:sber?", portfolio).instrumentId)
        assertEquals(AssistantIntent.PORTFOLIO, plan("Какая концентрация портфеля?", instrument).intent)
        assertEquals(AssistantIntent.DEFINITION, plan("Что такое волатильность?", instrument).intent)
        assertEquals(AssistantIntent.GENERAL, plan("Как работает банковский вклад?", portfolio).intent)
        val guarantee = plan("Есть гарантированная доходность?", portfolio)
        assertEquals(AssistantIntent.RISK_GUIDANCE, guarantee.intent)
        assertContains(assertNotNull(guarantee.warning), "не гарантирована")
        assertEquals(AssistantIntent.DEFINITION, plan("Что означает цена закрытия?", instrument).intent)
        assertEquals(AssistantIntent.CLARIFY, plan("Что с привилегированными акциями Сбербанка?", instrument).intent)
        val contextual = plan("Что произошло с акциями Сбербанка сегодня? Объясни, что показывает график.", instrument)
        assertEquals(SBER, contextual.instrumentId)
        assertNotNull(contextual.marketFocus)
    }
}

internal fun assertContains(text: String, part: String) = assertTrue("Expected to find '${part}' in '${text}'", part in text)
internal fun <T : Any> assertNotNull(value: T?): T = value ?: throw AssertionError("Expected a value")

internal const val SBER = "MOEX:TQBR:SBER"
internal const val LKOH = "MOEX:TQBR:LKOH"
internal val demoSource = AssistantSource(
    AssistantSourceKind.SYNTHETIC,
    "Учебные данные ИнвестНавигатора",
    Instant.parse("2026-10-30T15:40:00Z"),
    AssistantFreshness.SNAPSHOT,
    Instant.parse("2026-10-30T15:40:00Z"),
)
internal fun dec(value: String) = BigDecimal(value)

internal fun fixtureQuote() = AssistantQuote(
    SBER, AssistantMoney(dec("260"), "RUB"), demoSource,
    AssistantMoney(dec("254.65"), "RUB"), dec("2.10"), AssistantChangePeriod.PREVIOUS_CLOSE,
)

internal fun fixtureCandles() = AssistantCandleSeries(
    SBER, "RUB", demoSource,
    listOf(
        AssistantCandle(Instant.parse("2026-10-29T15:40:00Z"), LocalDate.parse("2026-10-29"),
            dec("251.30"), dec("256.75"), dec("254.65"), true),
        AssistantCandle(demoSource.timestamp, LocalDate.parse("2026-10-30"),
            dec("253.20"), dec("262.40"), dec("260"), true, open = dec("255.10")),
        AssistantCandle(demoSource.timestamp, LocalDate.parse("2026-10-31"),
            dec("100"), dec("1000"), dec("1000"), false),
    ),
)

internal fun fixturePortfolio() = AssistantPortfolio(
    AssistantMoney(dec("10000"), "RUB"),
    mapOf(AssistantAssetKind.STOCK to dec("70.49"), AssistantAssetKind.FUND to dec("29.51")),
    AssistantCoverage(3, 4),
    listOf(
        AssistantContributor(SBER, AssistantMoney(dec("6000"), "RUB")),
        AssistantContributor("MOEX:TQTF:DEMOFUND", AssistantMoney(dec("2951"), "RUB")),
    ),
    demoSource,
)

internal fun fixtureRisk() = AssistantRisk(AssistantRiskLevel.BALANCED, Instant.parse("2026-10-29T10:00:00Z"))
