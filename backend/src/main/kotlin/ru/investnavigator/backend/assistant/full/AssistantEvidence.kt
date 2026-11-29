package ru.investnavigator.backend.assistant.full

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

internal data class AssistantSection(
    val lead: String,
    val text: String,
    val evidence: AssistantEvidence? = null,
    val card: AssistantCard? = null,
    val modelFacts: Map<String, String> = emptyMap(),
) {
    val refs: List<String> get() = listOfNotNull(evidence?.id)
}

internal data class AssistantDraft(
    val sections: List<AssistantSection>,
    val warnings: List<String> = emptyList(),
    val questions: List<String> = emptyList(),
    val status: AssistantAnswerStatus = AssistantAnswerStatus.COMPLETE,
    val providerInputAllowed: Boolean = false,
)

private val currencyCode = Regex("[A-Z]{3}")

internal fun AssistantSource.usable() =
    name.isNotBlank() && name.length <= 120 && name.none(Char::isISOControl) &&
        freshness != AssistantFreshness.UNAVAILABLE

internal fun BigDecimal.bounded() = precision() <= 30 && scale() in -8..12

internal fun AssistantMoney.valid(positive: Boolean = false): Boolean =
    currencyCode.matches(currency) && amount.bounded() && (if (positive) amount.signum() > 0 else amount.signum() >= 0)

internal fun BigDecimal.plain() = stripTrailingZeros().toPlainString()

internal fun BigDecimal.ru(minimumScale: Int = 0) =
    setScale(maxOf(minimumScale, stripTrailingZeros().scale()), RoundingMode.UNNECESSARY).toPlainString().replace('.', ',')

internal fun AssistantMoney.ru() = "${amount.ru(if (currency == "RUB") 2 else 0)} ${if (currency == "RUB") "₽" else currency}"

internal fun percent(numerator: BigDecimal, denominator: BigDecimal) =
    numerator.multiply(BigDecimal(100)).divide(denominator, 2, RoundingMode.HALF_UP)

internal fun BigDecimal.signedPercent(): String = (if (signum() > 0) "+" else "") + ru(2) + " %"

internal fun AssistantSource.response() =
    AssistantResponseSource(kind, name, timestamp.toString(), fetchedAt?.toString(), freshness)

internal fun AssistantSource.evidence(
    id: String,
    kind: String,
    period: String,
    instrumentId: String? = null,
    asOf: Instant = timestamp,
    from: String? = null,
    through: String? = null,
    values: Map<String, String> = emptyMap(),
) = AssistantEvidence(
    id, kind, response(), period, asOf.toString(), freshness,
    if (this.kind == AssistantSourceKind.SYNTHETIC) "DEMO" else null,
    instrumentId, from, through, values,
)

internal fun AssistantSource.freshnessWarning(): String? = when (freshness) {
    AssistantFreshness.DELAYED -> "Источник сообщает о задержке данных."
    AssistantFreshness.STALE -> "Источник пометил данные как устаревшие."
    else -> null
}
