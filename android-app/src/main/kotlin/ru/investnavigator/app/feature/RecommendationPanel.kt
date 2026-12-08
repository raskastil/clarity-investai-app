package ru.investnavigator.app.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ru.investnavigator.app.R

@Composable
internal fun RecommendationText(advice: Recommendation, pro: Boolean) {
    Text(advice.finding, Modifier.testTag("recommendation_finding"))
    if (pro) advice.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium.clarityNumbers()) }
    advice.limitation?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
internal fun InstrumentRecommendationPanel(
    id: String, range: ChartRange, state: FeatureState, close: () -> Unit, ask: () -> Unit,
    side: TradeSide? = null, quantity: String = "",
) {
    val result = state.charts[ChartKey(id, range)]
    val series = result?.value
    val quote = state.instruments[id]?.value?.quote?.value
    val advice = remember(id, series, quote) { Recommendations.instrument(id, series, quote) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.advice_pretrade)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("recommendation_panel"),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.advice_instrument_range, id, stringResource(range.label)),
                    style = MaterialTheme.typography.titleSmall)
                side?.let {
                    val label = stringResource(sideLabel(it))
                    val amount = parseDecimal(quantity)?.takeIf { n -> n.signum() > 0 }
                    Text(if (amount != null) stringResource(R.string.advice_side_quantity, label,
                        decimalText(amount.toPlainString())) else label)
                }
                if (result?.loading == true && series == null) LoadingMark()
                else RecommendationText(advice, state.profile?.mode == ExperienceMode.PRO)
                series?.let {
                    Text(stringResource(R.string.advice_history), style = MaterialTheme.typography.labelLarge)
                    SourceLine(it.source)
                    if (range == ChartRange.DAY && it.interval == CandleInterval.DAY && it.candles.isNotEmpty()) {
                        Text(stringResource(R.string.clarity_screen_chart_daily_fallback), style = MaterialTheme.typography.bodySmall)
                    }
                }
                quote?.let {
                    Text(listOfNotNull(stringResource(R.string.advice_quote), it.price?.let { price -> moneyText(price) })
                        .joinToString(" · "), style = MaterialTheme.typography.labelLarge)
                    SourceLine(it.source)
                }
                Text(stringResource(R.string.advice_depth_limit), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = ask, enabled = !state.busy, modifier = Modifier.testTag("recommendation_ask")) {
                Text(stringResource(R.string.clarity_screen_ask_ai))
            }
        },
        dismissButton = {
            TextButton(onClick = close, modifier = Modifier.testTag("recommendation_close")) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}
