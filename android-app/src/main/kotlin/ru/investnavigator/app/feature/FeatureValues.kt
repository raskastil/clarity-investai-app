package ru.investnavigator.app.feature

import java.math.BigDecimal
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.api.models.TransactionRequest
import ru.investnavigator.app.R

private val russian = Locale.forLanguageTag("ru-RU")
private val decimalInput = Regex("[0-9]{1,18}([,.][0-9]{1,8})?")

internal fun parseDecimal(value: String): BigDecimal? {
    val normalized = value.trim()
        .replace("\u00a0", " ")
        .replace("\u202f", " ")
    val parts = normalized.split(',', '.')
    val integer = parts.first()
    if (' ' in integer && !Regex("[0-9]{1,3}( [0-9]{3})+").matches(integer)) return null
    if (parts.drop(1).any { ' ' in it }) return null
    val raw = normalized.replace(" ", "")
    if (!decimalInput.matches(raw)) return null
    return raw.replace(',', '.').toBigDecimalOrNull()
}

internal fun decimalText(value: String, minFractionDigits: Int = 0): String {
    val decimal = value.toBigDecimalOrNull() ?: return "—"
    return NumberFormat.getNumberInstance(russian).apply {
        minimumFractionDigits = minFractionDigits
        maximumFractionDigits = maxOf(minFractionDigits, decimal.stripTrailingZeros().scale())
    }.format(decimal)
}

internal fun moneyText(money: Money): String {
    val unit = when (money.currency) {
        "RUB" -> "₽"
        "USD" -> "$"
        "EUR" -> "€"
        else -> money.currency
    }
    return decimalText(money.amount, 2) + "\u00a0" + unit
}

internal fun dateText(timestamp: OffsetDateTime): String =
    timestamp.atZoneSameInstant(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", russian))

internal fun marketDateText(timestamp: OffsetDateTime): String =
    timestamp.atZoneSameInstant(ZoneId.of("Europe/Moscow"))
        .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", russian)) + " МСК"

internal fun signed(value: String, formatted: String): String =
    if (value.toBigDecimalOrNull()?.signum() == 1) "+$formatted" else formatted

internal enum class ChartRange(val label: Int, val interval: CandleInterval, val days: Long) {
    DAY(R.string.feature_range_day, CandleInterval._15M, 1),
    WEEK(R.string.feature_range_week, CandleInterval._1H, 7),
    MONTH(R.string.feature_range_month, CandleInterval._1D, 30),
    QUARTER(R.string.feature_range_quarter, CandleInterval._1D, 90),
    YEAR(R.string.feature_range_year, CandleInterval._1D, 365),
}

internal data class TradeInput(val quantity: String, val price: String, val fee: String)

internal data class TradeValidation(
    val request: TransactionRequest? = null,
    val quantityError: Int? = null,
    val priceError: Int? = null,
    val feeError: Int? = null,
)

internal fun validateTrade(
    instrument: Instrument,
    side: TradeSide,
    input: TradeInput,
    available: String?,
    id: UUID,
): TradeValidation {
    val quantity = parseDecimal(input.quantity)
    val price = parseDecimal(input.price)
    val fee = parseDecimal(input.fee.ifBlank { "0" })
    val step = instrument.quantityIncrement?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    val quantityError = when {
        quantity == null || quantity.signum() <= 0 -> R.string.feature_positive_decimal
        step != null && quantity.remainder(step).signum() != 0 -> R.string.feature_quantity_step_error
        side == TradeSide.SELL && available?.toBigDecimalOrNull()?.let { quantity > it } == true ->
            R.string.feature_sell_more_than_owned
        else -> null
    }
    val priceError = R.string.feature_positive_decimal.takeIf { price == null || price.signum() <= 0 }
    val feeError = R.string.feature_nonnegative_decimal.takeIf { fee == null }
    if (quantityError != null || priceError != null || feeError != null) {
        return TradeValidation(null, quantityError, priceError, feeError)
    }
    return TradeValidation(TransactionRequest(
        id = id, instrumentId = instrument.id, side = side,
        quantity = checkNotNull(quantity).stripTrailingZeros().toPlainString(),
        unitPrice = Money(checkNotNull(price).stripTrailingZeros().toPlainString(), instrument.currency),
        fee = Money(checkNotNull(fee).stripTrailingZeros().toPlainString(), instrument.currency),
    ))
}

internal data class RiskQuestion(val id: String, val label: Int, val options: List<Pair<String, Int>>)

internal val riskQuestions = listOf(
    RiskQuestion("experience", R.string.feature_risk_experience, listOf(
        "none" to R.string.feature_risk_none,
        "under_one_year" to R.string.feature_risk_under_year,
        "over_one_year" to R.string.feature_risk_over_year,
    )),
    RiskQuestion("drawdown_tolerance", R.string.feature_risk_drawdown, listOf(
        "up_to_5_percent" to R.string.feature_risk_percent_5,
        "up_to_15_percent" to R.string.feature_risk_percent_15,
        "up_to_30_percent" to R.string.feature_risk_percent_30,
    )),
    RiskQuestion("investment_horizon", R.string.feature_risk_horizon, listOf(
        "under_one_year" to R.string.feature_risk_under_year,
        "one_to_five_years" to R.string.feature_risk_one_to_five,
        "over_five_years" to R.string.feature_risk_over_five,
    )),
    RiskQuestion("liquidity_need", R.string.feature_risk_liquidity, listOf(
        "within_three_months" to R.string.feature_risk_within_three,
        "within_one_year" to R.string.feature_risk_within_year,
        "flexible" to R.string.feature_risk_flexible,
    )),
)
