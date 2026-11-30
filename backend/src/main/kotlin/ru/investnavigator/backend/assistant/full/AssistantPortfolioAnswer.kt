package ru.investnavigator.backend.assistant.full

import java.math.BigDecimal
import java.math.RoundingMode

internal fun portfolioDraft(portfolio: AssistantPortfolio?, risk: AssistantRisk?): AssistantDraft {
    val usable = portfolio?.takeIf { it.source.usable() }
    val coverage = usable?.coverage?.takeIf { it.pricedPositions in 0..it.totalPositions }
    val overview = usable?.overview(coverage)
    val allocation = usable?.allocation(coverage)
    val concentration = usable?.concentration(coverage)
    val riskSection = risk?.section()
    val warnings = buildList {
        if (overview == null) add("Проверенная оценка портфеля недоступна.")
        if (allocation == null) add("Проверенное распределение по классам активов недоступно.")
        if (concentration == null) add("Данных для оценки концентрации по позициям недостаточно.")
        if (coverage == null) add("Охват оценки позиций неизвестен.")
        else if (coverage.pricedPositions < coverage.totalPositions) add("Часть позиций без оценки. Доли относятся к позициям с доступной оценкой.")
        if (riskSection == null) add("В истории нет заполненной оценки риск-профиля.")
        usable?.source?.freshnessWarning()?.let(::add)
    }
    val limits = "Высокая доля одной позиции означает, что её цена сильнее влияет на стоимость портфеля. " +
        "Стоимость может как расти, так и снижаться."
    return AssistantDraft(
        listOfNotNull(concentration, allocation, overview, riskSection, AssistantSection("LIMITS", limits)),
        warnings = warnings,
        questions = if (overview == null) listOf("Что такое концентрация портфеля?")
        else listOf("Что такое концентрация портфеля?", "Что такое диверсификация?"),
        status = if (warnings.isEmpty()) AssistantAnswerStatus.COMPLETE else AssistantAnswerStatus.DEGRADED,
        providerInputAllowed = true,
    )
}

private fun AssistantPortfolio.overview(coverage: AssistantCoverage?): AssistantSection? {
    val value = openValue?.takeIf { it.valid() } ?: return null
    if (coverage?.let { it.pricedPositions == 0 && it.totalPositions > 0 } == true) return null
    val values = buildMap {
        put("openValue", value.amount.plain())
        put("currency", value.currency)
        if (coverage != null) {
            put("pricedPositions", coverage.pricedPositions.toString())
            put("totalPositions", coverage.totalPositions.toString())
        }
    }
    val evidence = source.evidence("portfolio", "PORTFOLIO", "POINT_IN_TIME", values = values)
    val coverageText = if (coverage != null) {
        " Оценены ${coverage.pricedPositions} из ${coverage.totalPositions} позиций."
    } else ""
    return AssistantSection(
        "VALUE", "Стоимость оценённых позиций — ${value.ru()}.${coverageText}", evidence,
        AssistantCard("PORTFOLIO", "Стоимость оценённых позиций", value.ru(), listOf(evidence.id)),
    )
}

private fun AssistantPortfolio.allocation(coverage: AssistantCoverage?): AssistantSection? {
    if (coverage == null || coverage.pricedPositions == 0 ||
        openValue?.valid(positive = true) != true || allocation.isEmpty() ||
        allocation.values.any { !it.bounded() || it < BigDecimal.ZERO || it > BigDecimal(100) } ||
        (allocation.values.reduce(BigDecimal::add) - BigDecimal(100)).abs() > BigDecimal("0.20")
    ) return null
    val byKind = allocation.entries.sortedBy { it.key }
    val values = byKind.associate { it.key.name to it.value.plain() }
    val allowedAggregates = byKind.associate { it.key.name to it.value.setScale(0, RoundingMode.HALF_UP).toPlainString() }
    val evidence = source.evidence("allocation", "PORTFOLIO", "PRICED_ALLOCATION", values = values)
    val display = byKind.joinToString(", ") { (kind, weight) -> "${kind.russianName()} — ${weight.ru()} %" }
    return AssistantSection(
        "ALLOCATION", "Распределение по стоимости оценённых позиций — ${display}.", evidence,
        AssistantCard("PORTFOLIO", "Распределение", display, listOf(evidence.id)),
        allowedAggregates,
    )
}

private fun AssistantPortfolio.concentration(coverage: AssistantCoverage?): AssistantSection? {
    val total = openValue?.takeIf { it.valid(positive = true) } ?: return null
    if (coverage == null || contributors.size !in 1..2 || contributors.size > coverage.pricedPositions ||
        contributors.any {
            !qualifiedInstrumentId.matches(it.instrumentId) || !it.value.valid(positive = true) || it.value.currency != total.currency
        } || contributors.map { it.instrumentId }.distinct().size != contributors.size ||
        contributors.zipWithNext().any { (first, second) -> first.value.amount < second.value.amount } ||
        contributors.sumOf { it.value.amount } > total.amount
    ) return null
    val values = linkedMapOf("valuationBase" to total.amount.plain(), "currency" to total.currency)
    val parts = contributors.mapIndexed { index, contributor ->
        val weight = percent(contributor.value.amount, total.amount)
        val position = index + 1
        values["instrument${position}"] = contributor.instrumentId
        values["value${position}"] = contributor.value.amount.plain()
        values["weightPercent${position}"] = weight.plain()
        "${contributor.instrumentId} — ${contributor.value.ru()} (${weight.ru()} %)"
    }
    val display = parts.joinToString(", ")
    val evidence = source.evidence("concentration", "PORTFOLIO", "PRICED_POSITION_WEIGHTS", values = values)
    return AssistantSection(
        "CONCENTRATION", "Наибольший вклад в стоимость оценённых позиций — ${display}.", evidence,
        AssistantCard("PORTFOLIO", "Крупнейшие позиции по стоимости", display, listOf(evidence.id)),
    )
}

private fun AssistantRisk.section(): AssistantSection {
    val levelText = when (level) {
        AssistantRiskLevel.CONSERVATIVE -> "консервативный"
        AssistantRiskLevel.BALANCED -> "сбалансированный"
        AssistantRiskLevel.AGGRESSIVE -> "агрессивный"
    }
    val source = AssistantSource(AssistantSourceKind.MANUAL, "Анкета риск-профиля", assessedAt, AssistantFreshness.SNAPSHOT)
    val evidence = source.evidence("risk", "PORTFOLIO", "ASSESSMENT", values = mapOf("level" to level.name))
    return AssistantSection(
        "RISK", "Указанный в анкете риск-профиль — ${levelText}. Он описывает допустимый риск. " +
            "Для оценки вероятности убытка нужны данные о составе портфеля и поведении активов.", evidence,
    )
}

private fun AssistantAssetKind.russianName(): String = when (this) {
    AssistantAssetKind.STOCK -> "акции"
    AssistantAssetKind.FUND -> "фонды"
    AssistantAssetKind.CRYPTO -> "криптоактивы"
}
