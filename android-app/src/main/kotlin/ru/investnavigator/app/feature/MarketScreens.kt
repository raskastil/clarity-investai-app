package ru.investnavigator.app.feature

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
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
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) { focus.clearFocus(); open(item.id) }
                            .testTag("instrument_${item.id}").padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(item.symbol, style = MaterialTheme.typography.titleMedium)
                        Text(item.name)
                        Text(stringResource(R.string.feature_instrument_metadata,
                            item.marketId, stringResource(kindLabel(item.kind)), item.currency),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()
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
    val name = if (source.kind == SourceKind.SYNTHETIC && source.name == "Учебные данные ИнвестНавигатора") {
        stringResource(R.string.clarity_screen_demo_data_source)
    } else source.name
    Text(stringResource(R.string.feature_source_line, name, stringResource(label), marketDateText(source.timestamp)),
        style = MaterialTheme.typography.bodySmall)
}

internal const val claritySberId = "MOEX:TQBR:SBER"

@Composable
internal fun DemoNewsSource(source: DataSource) {
    Text(stringResource(R.string.clarity_screen_demo_news_label), style = MaterialTheme.typography.labelMedium)
    SourceLine(source)
}

@Composable
internal fun moveColor(amount: String?): Color {
    val palette = MaterialTheme.colorScheme
    val dark = palette.surface.luminance() < .5f
    return when (amount?.toBigDecimalOrNull()?.signum()) {
        1 -> if (dark) Color(0xff72d2a8) else Color(0xff126647)
        -1 -> if (dark) Color(0xffffaaa2) else Color(0xffa32430)
        else -> palette.onSurface
    }
}

@Composable
internal fun QuoteMetric(modifier: Modifier, label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InstrumentScreen(
    id: String, state: FeatureState, model: FeatureViewModel, dark: Boolean, back: () -> Unit,
    trade: (TradeSide) -> Unit, ask: () -> Unit, switchMode: (() -> Unit)? = null,
    askChart: ((ChartRange, LocalDate?) -> Unit)? = null,
) {
    var range by rememberSaveable(id) { mutableStateOf(ChartRange.MONTH) }
    val pro = state.profile?.mode == ExperienceMode.PRO
    var showCandles by rememberSaveable(id) { mutableStateOf(true) }
    val chart = ChartKey(id, range)
    var selectedSession by remember(chart) { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(id) { model.instrument(id) }
    LaunchedEffect(chart) { model.chart(chart) }

    FeatureColumn(R.string.feature_instrument, "instrument_screen", back) {
        ActionStatus(state)
        ResultBlock(state.instruments[id] ?: ResultState(), { model.instrument(id, true) }) { (instrument, quote) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    instrument.symbol, Modifier.weight(1f).testTag("instrument_title").semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                )
                if (switchMode != null) {
                    val currentMode = stringResource(if (pro) R.string.clarity_screen_mode_pro else R.string.clarity_screen_mode_lite)
                    val otherMode = stringResource(if (pro) R.string.clarity_screen_mode_lite else R.string.clarity_screen_mode_pro)
                    val action = stringResource(R.string.clarity_screen_mode_switch, currentMode, otherMode)
                    OutlinedButton(
                        onClick = switchMode,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("instrument_switch_mode").semantics { contentDescription = action },
                    ) {
                        Text(currentMode)
                    }
                }
            }
            Text(instrument.name, style = MaterialTheme.typography.titleLarge)
            val type = when (instrument.kind) {
                InstrumentKind.STOCK -> R.string.clarity_screen_stock_type
                InstrumentKind.FUND -> R.string.clarity_screen_fund_type
                InstrumentKind.CRYPTO -> R.string.clarity_screen_crypto_type
            }
            Text(
                stringResource(R.string.clarity_screen_instrument_market, stringResource(type), instrument.marketId),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (instrument.kind == InstrumentKind.STOCK) {
                if (id == claritySberId && state.profile?.demo == true) {
                    QuoteMetric(Modifier, stringResource(R.string.clarity_screen_dividend), stringResource(R.string.clarity_screen_dividend_demo))
                    Text(stringResource(R.string.clarity_screen_dividend_demo_source), style = MaterialTheme.typography.bodySmall)
                } else {
                    QuoteMetric(Modifier, stringResource(R.string.clarity_screen_dividend), stringResource(R.string.clarity_screen_dividend_unavailable))
                }
            }
            HorizontalDivider()
            ResultBlock(quote, { model.instrument(id, true) }) { QuoteHeader(it, instrument.kind) }

            SectionTitle(R.string.feature_chart)
            val ranges = listOf(
                ChartRange.DAY to R.string.clarity_screen_range_day,
                ChartRange.MONTH to R.string.clarity_screen_range_month,
                ChartRange.QUARTER to R.string.clarity_screen_range_quarter,
                ChartRange.YEAR to R.string.clarity_screen_range_year,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ranges.forEach { (option, label) ->
                    val description = stringResource(option.label)
                    FilterChip(
                        selected = range == option, onClick = { range = option },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.testTag("range_${option.name.lowercase()}").semantics { contentDescription = description },
                    )
                }
            }
            if (pro) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showCandles, onClick = { showCandles = false }, modifier = Modifier.testTag("chart_line"),
                    label = { Text(stringResource(R.string.feature_chart_line)) })
                FilterChip(selected = showCandles, onClick = { showCandles = true }, modifier = Modifier.testTag("chart_candles"),
                    label = { Text(stringResource(R.string.feature_chart_candles)) })
            } else {
                Text(stringResource(R.string.feature_chart_beginner), style = MaterialTheme.typography.bodySmall)
            }
            ResultBlock(state.charts[chart] ?: ResultState(), { model.chart(chart, true) }) {
                ChartContent(it, range, pro, pro && showCandles, dark) { selectedSession = it }
            }

            HorizontalDivider()
            SectionTitle(if (instrument.kind == InstrumentKind.STOCK) R.string.clarity_screen_news_issuer
                else R.string.clarity_screen_news_instrument)
            val quoteValue = quote.value
            if (state.profile?.demo == true && quoteValue?.source?.kind == SourceKind.SYNTHETIC) {
                Text(stringResource(R.string.clarity_screen_demo_issuer_digest, instrument.symbol),
                    style = MaterialTheme.typography.titleSmall)
                val price = quoteValue.price
                Text(if (price == null) stringResource(R.string.clarity_screen_demo_issuer_missing)
                    else stringResource(R.string.clarity_screen_demo_issuer_item, moneyText(price)))
                DemoNewsSource(quoteValue.source)
            } else {
                Text(stringResource(R.string.clarity_screen_news_unavailable), style = MaterialTheme.typography.bodyMedium)
            }
            FeatureButton(R.string.clarity_screen_ask_ai, "ask_instrument", !state.busy) {
                if (askChart == null) ask() else askChart(range, selectedSession)
            }

            val enabled = state.capabilities?.portfolioWrites != false && !state.busy
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { trade(TradeSide.BUY) }, enabled = enabled, modifier = Modifier.weight(1f).testTag("trade_buy")) {
                    Text(stringResource(R.string.feature_buy))
                }
                OutlinedButton(onClick = { trade(TradeSide.SELL) }, enabled = enabled, modifier = Modifier.weight(1f).testTag("trade_sell")) {
                    Text(stringResource(R.string.feature_sell))
                }
            }
            Text(stringResource(if (state.capabilities?.portfolioWrites == false) R.string.feature_trades_unavailable
                else R.string.clarity_screen_trade_simulator), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun QuoteHeader(quote: Quote, kind: InstrumentKind) {
    val price = quote.price
    if (price == null) {
        Text(stringResource(when (quote.unavailableReason) {
            QuoteUnavailableReason.PROVIDER_UNAVAILABLE -> R.string.feature_provider_unavailable
            QuoteUnavailableReason.UNSUPPORTED -> R.string.feature_quote_unsupported
            else -> R.string.feature_quote_unavailable
        }))
    } else {
        Text(
            stringResource(if (kind == InstrumentKind.STOCK) R.string.clarity_screen_quote_share_price else R.string.clarity_screen_quote_unit_price),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(moneyText(price), Modifier.testTag("quote_price"), style = MaterialTheme.typography.displaySmall)
        val change = quote.changePercent
        val label = when (quote.changePeriod) {
            ChangePeriod.ROLLING_24H -> R.string.feature_change_24h
            ChangePeriod.PREVIOUS_CLOSE -> R.string.feature_change_close
            null -> null
        }
        if (label != null && change != null) {
            Text(stringResource(label, signed(change, decimalText(change, 2))), color = moveColor(change))
        }
        quote.previousClose?.let {
            Text(stringResource(R.string.feature_previous_close, moneyText(it)), style = MaterialTheme.typography.bodySmall)
        }
    }
    SourceLine(quote.source)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartContent(
    series: CandleSeries, range: ChartRange, pro: Boolean, candlesMode: Boolean, dark: Boolean,
    onSession: (LocalDate?) -> Unit,
) {
    SourceLine(series.source)
    val intervalLabel = when (series.interval) {
        CandleInterval.DAY -> R.string.feature_interval_day
        CandleInterval.HOUR -> R.string.feature_interval_hour
        CandleInterval.FIFTEEN_MINUTES -> R.string.feature_interval_quarter_hour
    }
    Text(stringResource(intervalLabel), style = MaterialTheme.typography.bodySmall)
    val candles = series.candles
    if (candles.isEmpty()) {
        Text(stringResource(R.string.feature_chart_empty))
        return
    }
    val intraday = series.interval != CandleInterval.DAY
    if (range == ChartRange.DAY && !intraday) {
        Text(stringResource(R.string.clarity_screen_chart_daily_fallback), style = MaterialTheme.typography.bodySmall)
    }

    var volume by rememberSaveable(series.instrumentId) { mutableStateOf(true) }
    var average by rememberSaveable(series.instrumentId) { mutableStateOf(false) }
    val hasVolume = remember(candles) { candles.any { it.volume != null } }
    val hasAverage = candles.size >= 20
    if (pro && (hasVolume || hasAverage)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasVolume) FilterChip(
                selected = volume, onClick = { volume = !volume },
                label = { Text(stringResource(R.string.clarity_screen_chart_volume)) }, modifier = Modifier.testTag("chart_volume"),
            )
            if (hasAverage) FilterChip(
                selected = average, onClick = { average = !average },
                label = { Text(stringResource(R.string.clarity_screen_chart_ma)) }, modifier = Modifier.testTag("chart_ma"),
            )
        }
    }
    var selected by rememberSaveable(series.instrumentId, range, series.interval, candles.last().timestamp.toString()) {
        mutableIntStateOf(candles.lastIndex)
    }
    val index = selected.coerceIn(candles.indices)
    val description = stringResource(if (candlesMode) R.string.feature_chart_candles else R.string.feature_chart_line)
    CandleChart(
        candles = candles, intraday = intraday, modifier = Modifier.fillMaxWidth().height(248.dp).testTag("price_chart"),
        dark = dark, accent = MaterialTheme.colorScheme.primary, useCandles = candlesMode,
        showVolume = pro && hasVolume && volume, showAverage = pro && hasAverage && average,
        selected = index, description = description,
    ) { next -> if (next in candles.indices) selected = next }

    val point = candles[index]
    val completed = if (point.complete == true) point else candles.subList(0, index).lastOrNull { it.complete == true }
    val session = completed?.sessionDate ?: completed?.timestamp?.atZoneSameInstant(ZoneId.of("Europe/Moscow"))?.toLocalDate()
    LaunchedEffect(session) { onSession(session) }
    ChartReadout(point, series.currency, pro)
    if (pro && average && index >= 19) {
        val value = candles.subList(index - 19, index + 1).sumOf { it.close.toBigDecimal() }
            .divide(java.math.BigDecimal(20), 2, java.math.RoundingMode.HALF_UP)
        Text(stringResource(R.string.clarity_screen_chart_ma_value, moneyText(Money(value.toPlainString(), series.currency))),
            style = MaterialTheme.typography.bodySmall)
    }
    if (candles.size > 1) {
        val bounds = remember(candles) {
            candles.minOf { it.low.toBigDecimal() } to candles.maxOf { it.high.toBigDecimal() }
        }
        Text(stringResource(R.string.feature_chart_period_range,
            decimalText(bounds.first.toPlainString()), decimalText(bounds.second.toPlainString())),
            style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { selected = index - 1 }, enabled = index > 0,
                modifier = Modifier.weight(1f).testTag("chart_previous")) {
                Text(stringResource(R.string.feature_chart_previous))
            }
            TextButton(onClick = { selected = index + 1 }, enabled = index < candles.lastIndex,
                modifier = Modifier.weight(1f).testTag("chart_next")) {
                Text(stringResource(R.string.feature_chart_next))
            }
        }
    }
}

@Composable
private fun ChartReadout(point: Candle, currency: String, pro: Boolean) {
    Text(marketDateText(point.timestamp), Modifier.testTag("chart_point_time"), style = MaterialTheme.typography.titleSmall)
    val close = moneyText(Money(point.close, currency))
    if (!pro) {
        Text(stringResource(R.string.feature_chart_close, decimalText(point.close, 2), currency),
            Modifier.testTag("chart_point_close"))
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuoteMetric(Modifier.weight(1f), stringResource(R.string.clarity_screen_chart_open), moneyText(Money(point.open, currency)))
                QuoteMetric(Modifier.weight(1f).testTag("chart_point_close"), stringResource(R.string.clarity_screen_chart_close), close)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuoteMetric(Modifier.weight(1f), stringResource(R.string.clarity_screen_chart_low), moneyText(Money(point.low, currency)))
                QuoteMetric(Modifier.weight(1f), stringResource(R.string.clarity_screen_chart_high), moneyText(Money(point.high, currency)))
            }
        }
        Text(point.volume?.let { stringResource(R.string.feature_chart_volume, decimalText(it)) }
            ?: stringResource(R.string.feature_chart_volume_missing), style = MaterialTheme.typography.bodySmall)
    }
    if (point.complete == false) Text(stringResource(R.string.feature_chart_incomplete), style = MaterialTheme.typography.bodySmall)
}
