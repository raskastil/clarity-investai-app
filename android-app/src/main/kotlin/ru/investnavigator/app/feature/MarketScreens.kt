package ru.investnavigator.app.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import ru.investnavigator.app.R
import ru.investnavigator.app.chart.Candle
import ru.investnavigator.app.chart.CandleChart

internal fun kindLabel(kind: InstrumentKind): Int = when (kind) {
    InstrumentKind.STOCK -> R.string.feature_stock
    InstrumentKind.FUND -> R.string.feature_fund
    InstrumentKind.CRYPTO -> R.string.feature_crypto
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarketScreen(state: FeatureState, model: FeatureViewModel, open: (String) -> Unit) {
    LaunchedEffect(state.profile?.id) { model.catalog() }
    var query by rememberSaveable { mutableStateOf("") }
    var venue by rememberSaveable { mutableStateOf<String?>(null) }
    var kind by rememberSaveable { mutableStateOf<InstrumentKind?>(null) }
    val focus = LocalFocusManager.current
    FeatureColumn(R.string.feature_market, "market_screen") {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().testTag("market_search"),
            label = { Text(stringResource(R.string.feature_market_search)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        ResultBlock(state.catalog, { model.catalog(true) }) { catalog ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = venue == null, onClick = { venue = null }, modifier = Modifier.testTag("market_all"),
                    label = { Text(stringResource(R.string.feature_all_markets)) })
                catalog.markets.forEach { market ->
                    FilterChip(
                        selected = venue == market.id, onClick = { venue = market.id.takeUnless { it == venue } },
                        label = { Text(market.name) }, modifier = Modifier.testTag("market_${market.id}"),
                    )
                }
            }
            catalog.markets.firstOrNull { it.id == venue }?.let { MarketCapability(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InstrumentKind.entries.forEach { type ->
                    FilterChip(
                        selected = kind == type, onClick = { kind = type.takeUnless { kind == it } },
                        label = { Text(stringResource(kindLabel(type))) }, modifier = Modifier.testTag("kind_${type.name.lowercase()}"),
                    )
                }
            }
            val term = query.trim()
            val items = catalog.instruments.filter { item ->
                (venue == null || venue == item.marketId) && (kind == null || kind == item.kind) &&
                    (term.isEmpty() || item.symbol.contains(term, true) || item.name.contains(term, true) ||
                        item.id.contains(term, true))
            }.sortedWith(compareByDescending<Instrument> { it.marketId in state.settings.interests }.thenBy { it.symbol })
            if (items.isEmpty()) {
                Text(stringResource(R.string.feature_market_empty), Modifier.testTag("market_empty"))
                TextButton(onClick = { query = ""; venue = null; kind = null }) {
                    Text(stringResource(R.string.feature_clear_filters))
                }
            }
            items.forEach { item ->
                key(item.id) {
                    OutlinedCard(
                        onClick = { focus.clearFocus(); open(item.id) },
                        modifier = Modifier.fillMaxWidth().testTag("instrument_${item.id}"),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(item.symbol, style = MaterialTheme.typography.titleMedium)
                            Text(item.name)
                            Text(stringResource(R.string.feature_instrument_metadata,
                                item.marketId, stringResource(kindLabel(item.kind)), item.currency),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MarketCapability(market: Market) {
    val capabilities = market.capabilities ?: return
    fun Int.select(active: Boolean) = if (active) this else R.string.feature_data_disabled
    Text(
        stringResource(R.string.feature_market_capability,
            stringResource(R.string.feature_data_enabled.select(capabilities.quotes)),
            stringResource(R.string.feature_data_enabled.select(capabilities.candles)),
            stringResource(R.string.feature_data_enabled.select(capabilities.fx))),
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
internal fun SourceLine(source: DataSource) {
    val label = when (source.freshness) {
        FreshnessStatus.SNAPSHOT -> R.string.feature_freshness_snapshot
        FreshnessStatus.FRESH -> R.string.feature_freshness_fresh
        FreshnessStatus.DELAYED -> R.string.feature_freshness_delayed
        FreshnessStatus.STALE -> R.string.feature_freshness_stale
        FreshnessStatus.UNAVAILABLE -> R.string.feature_freshness_unavailable
        null -> if (source.kind == SourceKind.SYNTHETIC) R.string.feature_freshness_snapshot else R.string.feature_freshness_unknown
    }
    Text(stringResource(R.string.feature_source_line, source.name, stringResource(label), marketDateText(source.timestamp)),
        style = MaterialTheme.typography.bodySmall)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InstrumentScreen(
    id: String, state: FeatureState, model: FeatureViewModel, dark: Boolean, back: () -> Unit,
    trade: (TradeSide) -> Unit, ask: () -> Unit,
) {
    var range by rememberSaveable(id) { mutableStateOf(ChartRange.MONTH) }
    val pro = state.profile?.mode == ExperienceMode.PRO
    var candlesMode by rememberSaveable(id, pro) { mutableStateOf(pro) }
    val chart = ChartKey(id, range)
    LaunchedEffect(id) { model.instrument(id) }
    LaunchedEffect(chart) { model.chart(chart) }

    FeatureColumn(R.string.feature_instrument, "instrument_screen", back) {
        ActionStatus(state)
        ResultBlock(state.instruments[id] ?: ResultState(), { model.instrument(id, true) }) { (instrument, quote) ->
            Text(stringResource(R.string.feature_instrument_title, instrument.symbol, instrument.name),
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("instrument_title"))
            ResultBlock(quote, { model.instrument(id, true) }) { value ->
                FeatureCard {
                    val price = value.price
                    if (price != null) Text(moneyText(price), Modifier.testTag("quote_price"), style = MaterialTheme.typography.headlineMedium)
                    else Text(stringResource(when (value.unavailableReason) {
                        QuoteUnavailableReason.PROVIDER_UNAVAILABLE -> R.string.feature_provider_unavailable
                        QuoteUnavailableReason.UNSUPPORTED -> R.string.feature_quote_unsupported
                        else -> R.string.feature_quote_unavailable
                    }))
                    value.previousClose?.let {
                        Text(stringResource(R.string.feature_previous_close, moneyText(it)))
                    }
                    value.changePercent?.let {
                        val period = if (value.changePeriod == ChangePeriod.ROLLING_24H) R.string.feature_change_24h
                        else R.string.feature_change_close
                        Text(stringResource(period, signed(it, decimalText(it, 2))))
                    }
                    SourceLine(value.source)
                }
            }
            SectionTitle(R.string.feature_chart)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChartRange.entries.forEach { option ->
                    FilterChip(
                        selected = range == option, onClick = { range = option },
                        label = { Text(stringResource(option.label)) }, modifier = Modifier.testTag("range_${option.name.lowercase()}"),
                    )
                }
            }
            if (pro) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !candlesMode, onClick = { candlesMode = false }, modifier = Modifier.testTag("chart_line"),
                    label = { Text(stringResource(R.string.feature_chart_line)) })
                FilterChip(selected = candlesMode, onClick = { candlesMode = true }, modifier = Modifier.testTag("chart_candles"),
                    label = { Text(stringResource(R.string.feature_chart_candles)) })
            } else {
                Text(stringResource(R.string.feature_chart_beginner), style = MaterialTheme.typography.bodySmall)
            }
            ResultBlock(state.charts[chart] ?: ResultState(), { model.chart(chart, true) }) {
                ChartContent(it, pro, pro && candlesMode, dark)
            }
            val enabled = state.capabilities?.portfolioWrites != false && !state.busy
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { trade(TradeSide.BUY) }, enabled = enabled, modifier = Modifier.weight(1f).testTag("trade_buy")) {
                    Text(stringResource(R.string.feature_simulate_buy))
                }
                OutlinedButton(onClick = { trade(TradeSide.SELL) }, enabled = enabled, modifier = Modifier.weight(1f).testTag("trade_sell")) {
                    Text(stringResource(R.string.feature_simulate_sell))
                }
            }
            if (state.capabilities?.portfolioWrites == false) Text(stringResource(R.string.feature_trades_unavailable))
            FeatureButton(R.string.feature_ask_assistant, "ask_instrument", !state.busy, ask)
        }
    }
}

@Composable
private fun ChartContent(series: CandleSeries, pro: Boolean, showCandles: Boolean, dark: Boolean) {
    SourceLine(series.source)
    Text(stringResource(when (series.interval) {
        CandleInterval.DAY -> R.string.feature_interval_day
        CandleInterval.HOUR -> R.string.feature_interval_hour
        CandleInterval.FIFTEEN_MINUTES -> R.string.feature_interval_quarter_hour
    }), style = MaterialTheme.typography.bodySmall)
    val candles = series.candles
    if (candles.isEmpty()) {
        Text(stringResource(R.string.feature_chart_empty))
        return
    }
    var selected by rememberSaveable(series.instrumentId, series.interval, candles.first().timestamp.toString()) {
        mutableIntStateOf(candles.lastIndex)
    }
    val currentIndex = selected.coerceIn(candles.indices)
    val modifier = Modifier.fillMaxWidth().height(280.dp).testTag("price_chart")
    if (series.interval == CandleInterval.DAY) {
        CandleChart(candles, modifier, dark, useCandles = showCandles)
    } else {
        IntradayChart(candles, currentIndex, showCandles, modifier) { selected = it }
    }
    val selectedPoint = candles[currentIndex]
    FeatureCard {
        Text(marketDateText(selectedPoint.timestamp), Modifier.testTag("chart_point_time"))
        Text(stringResource(R.string.feature_chart_close, decimalText(selectedPoint.close), series.currency),
            modifier = Modifier.testTag("chart_point_close"))
        if (pro) {
            Text(stringResource(R.string.feature_chart_ohl, decimalText(selectedPoint.open), decimalText(selectedPoint.high),
                decimalText(selectedPoint.low)))
            Text(selectedPoint.volume?.let { stringResource(R.string.feature_chart_volume, decimalText(it)) }
                ?: stringResource(R.string.feature_chart_volume_missing))
        }
        if (candles.size > 1) {
            val minimum = candles.minBy { it.low.toBigDecimal() }
            val maximum = candles.maxBy { it.high.toBigDecimal() }
            Text(stringResource(R.string.feature_chart_period_range, decimalText(minimum.low), decimalText(maximum.high)))
        }
        if (selectedPoint.complete == false) Text(stringResource(R.string.feature_chart_incomplete))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { selected = currentIndex - 1 }, enabled = currentIndex > 0,
                modifier = Modifier.weight(1f).testTag("chart_previous")) { Text(stringResource(R.string.feature_chart_previous)) }
            TextButton(onClick = { selected = currentIndex + 1 }, enabled = currentIndex < candles.lastIndex,
                modifier = Modifier.weight(1f).testTag("chart_next")) { Text(stringResource(R.string.feature_chart_next)) }
        }
    }
}

@Composable
private fun IntradayChart(
    candles: List<Candle>, selected: Int, showCandles: Boolean, modifier: Modifier, select: (Int) -> Unit,
) {
    var count by remember(candles) { mutableIntStateOf(candles.size) }
    var start by remember(candles) { mutableIntStateOf(0) }
    val line = MaterialTheme.colorScheme.primary
    val down = MaterialTheme.colorScheme.error
    val crosshair = MaterialTheme.colorScheme.outline
    val fill = MaterialTheme.colorScheme.surfaceVariant
    val description = stringResource(if (showCandles) R.string.feature_chart_candles else R.string.feature_chart_line)
    Canvas(modifier
        .semantics { contentDescription = description }
        .pointerInput(candles) {
            detectTapGestures { offset ->
                val index = (offset.x / size.width * count).toInt().coerceIn(0, count - 1)
                select(start + index)
            }
        }
        .pointerInput(candles) {
            detectTransformGestures { center, pan, zoom, _ ->
                val nextCount = (count / zoom).roundToInt().coerceIn(minOf(candles.size, 4), candles.size)
                val userFocus = (center.x / size.width).coerceIn(0f, 1f)
                val movement = (pan.x / size.width * count).roundToInt()
                start = (start + ((count - nextCount) * userFocus).roundToInt() - movement)
                    .coerceIn(0, candles.size - nextCount)
                count = nextCount
            }
        }) {
        drawRect(fill)
        val visible = candles.subList(start, start + count)
        val top = visible.maxOf { (if (showCandles) it.high else it.close).toDouble() }
        val bottom = visible.minOf { (if (showCandles) it.low else it.close).toDouble() }
        val spread = (top - bottom).takeIf { it > 0 } ?: 1.0
        val step = size.width / count
        fun point(index: Int, value: String) = Offset(
            (index + .5f) * step,
            size.height * (.10f + .80f * ((top - value.toDouble()) / spread).toFloat()),
        )
        visible.forEachIndexed { index, candle ->
            val close = point(index, candle.close)
            if (showCandles) {
                val open = point(index, candle.open)
                val color = if (close.y <= open.y) line else down
                drawLine(color, point(index, candle.high), point(index, candle.low), 1.dp.toPx())
                drawRect(color, Offset(close.x - step * .3f, minOf(open.y, close.y)),
                    Size(step * .6f, maxOf(1.dp.toPx(), kotlin.math.abs(open.y - close.y))))
            } else if (index > 0) {
                drawLine(line, point(index - 1, visible[index - 1].close), close, 2.dp.toPx())
            }
            if (start + index == selected) {
                drawLine(crosshair, Offset(close.x, 0f), Offset(close.x, size.height), 1.dp.toPx())
                drawCircle(line, 4.dp.toPx(), close)
            }
        }
    }
}
