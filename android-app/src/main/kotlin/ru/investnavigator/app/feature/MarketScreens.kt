package ru.investnavigator.app.feature

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.delay
import ru.investnavigator.app.R
import ru.investnavigator.app.chart.Candle
import ru.investnavigator.app.chart.CandleChart
import ru.investnavigator.app.chart.ChartViewport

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
    val catalog = state.catalog.value
    val term = query.trim()
    val instruments = remember(catalog, term, venue, kind, state.settings.interests) {
        catalog?.instruments.orEmpty().filter { item ->
            (venue == null || venue == item.marketId) && (kind == null || kind == item.kind) &&
                (term.isEmpty() || item.symbol.contains(term, true) || item.name.contains(term, true) ||
                    item.id.contains(term, true))
        }.sortedWith(compareByDescending<Instrument> { it.marketId in state.settings.interests }.thenBy { it.symbol })
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize().imePadding().testTag("market_screen"),
            contentPadding = PaddingValues(16.dp)) {
            item {
                Text(stringResource(R.string.feature_market), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("market_search"),
                    label = { Text(stringResource(R.string.feature_market_search)) }, singleLine = true,
                    shape = MaterialTheme.shapes.small, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
                if (state.catalog.loading) LoadingMark()
                ErrorLine(state.catalog.error) { model.catalog(true) }
            }
            if (catalog != null) {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = venue == null, onClick = { venue = null }, modifier = Modifier.testTag("market_all"),
                            label = { Text(stringResource(R.string.feature_all_markets)) })
                        catalog.markets.forEach { market ->
                            FilterChip(selected = venue == market.id, onClick = { venue = market.id.takeUnless { it == venue } },
                                label = { Text(market.name) }, modifier = Modifier.testTag("market_${market.id}"))
                        }
                    }
                    catalog.markets.firstOrNull { it.id == venue }?.let { MarketCapability(it) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentKind.entries.forEach { type ->
                            FilterChip(selected = kind == type, onClick = { kind = type.takeUnless { kind == it } },
                                label = { Text(stringResource(kindLabel(type))) }, modifier = Modifier.testTag("kind_${type.name.lowercase()}"))
                        }
                    }
                    if (state.profile?.demo == true) {
                        Text(stringResource(R.string.clarity_screen_demo_data_source),
                            Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (instruments.isEmpty()) {
                        Text(stringResource(R.string.feature_market_empty), Modifier.testTag("market_empty"))
                        TextButton(onClick = { query = ""; venue = null; kind = null }) { Text(stringResource(R.string.feature_clear_filters)) }
                    }
                }
                items(instruments, key = { it.id }) { item ->
                    LaunchedEffect(item.id, state.profile?.id) { model.instrument(item.id) }
                    val result = state.instruments[item.id]
                    val quote = result?.value?.quote?.value
                    HorizontalDivider()
                    InstrumentRow(item, "instrument_${item.id}", { focus.clearFocus(); open(item.id) }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                            Text("${item.marketId} · ${stringResource(kindLabel(item.kind))}", Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                Text(quote?.price?.let { moneyText(it) } ?: if (result == null || result.loading) "…"
                                    else stringResource(R.string.market_no_price), style = MaterialTheme.typography.bodyMedium.clarityNumbers())
                                quote?.changePercent?.let { change ->
                                    PriceMove(change, stringResource(R.string.clarity_screen_percent, signed(change, decimalText(change, 2))))
                                }
                            }
                        }
                        if (state.profile?.demo != true && quote != null) SourceLine(quote.source)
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
internal fun SourceLine(source: DataSource, modifier: Modifier = Modifier, showSeconds: Boolean = false) {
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
    Text(stringResource(R.string.feature_source_line, name, stringResource(label), marketDateText(source.timestamp, showSeconds)),
        modifier = modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

internal const val claritySberId = "MOEX:TQBR:SBER"

@Composable
internal fun DemoNewsSource(source: DataSource) {
    Text(stringResource(R.string.market_demo_news) + " · Clarity · " + marketDateText(source.timestamp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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
    onOpenFullChart: (() -> Unit)? = null,
    onOpenDepth: (() -> Unit)? = null,
) {
    val display = model.chartDisplay(id)
    val pro = state.profile?.mode == ExperienceMode.PRO
    val chart = ChartKey(id, display.range)
    val result = state.charts[chart] ?: ResultState()
    val retryChart = WatchChart(model, chart, state.profile?.id)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        FeatureColumn(R.string.feature_instrument, "instrument_screen", back, Modifier.weight(1f), compactHeader = true) {
            ActionStatus(state)
            ResultBlock(state.instruments[id] ?: ResultState(), retryChart) { (instrument, quote) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InstrumentMark(instrument)
                    Column(Modifier.weight(1f)) {
                        Text(instrument.symbol, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold)
                        Text(instrument.name, Modifier.testTag("instrument_title"), style = MaterialTheme.typography.titleMedium)
                    }
                    if (switchMode != null) {
                        val currentMode = stringResource(if (pro) R.string.clarity_screen_mode_pro else R.string.clarity_screen_mode_lite)
                        val otherMode = stringResource(if (pro) R.string.clarity_screen_mode_lite else R.string.clarity_screen_mode_pro)
                        val action = stringResource(R.string.clarity_screen_mode_switch, currentMode, otherMode)
                        TextButton(onClick = switchMode, enabled = !state.busy,
                            modifier = Modifier.testTag("instrument_switch_mode").semantics { contentDescription = action }) {
                            Text(currentMode)
                        }
                    }
                }
                val type = when (instrument.kind) {
                    InstrumentKind.STOCK -> R.string.clarity_screen_stock_type
                    InstrumentKind.FUND -> R.string.clarity_screen_fund_type
                    InstrumentKind.CRYPTO -> R.string.clarity_screen_crypto_type
                }
                Text(stringResource(R.string.clarity_screen_instrument_market, stringResource(type), instrument.marketId),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ResultBlock(quote, retryChart) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { QuoteHeader(it, instrument.kind) }
                }

                HorizontalDivider()
                SectionTitle(R.string.feature_chart)
                ChartRangePicker(display)
                ChartModePicker(pro, display)
                val series = result.value
                ChartFrame(result, pro, dark, display, retryChart, Modifier.fillMaxWidth().height(220.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onOpenFullChart != null) ChartControl(R.string.feature_full_chart, "open_full_chart", onOpenFullChart,
                        icon = R.drawable.ic_clarity_chart)
                    if (onOpenDepth != null) ChartControl(R.string.feature_market_depth, "open_market_depth", onOpenDepth,
                        icon = R.drawable.ic_clarity_order_book)
                }
                if (series != null) {
                    ChartSource(series, display.range)
                    if (series.candles.isNotEmpty()) ChartReadout(series.candles[display.selectedIndex(series.candles)],
                        series.currency, pro)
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
                    if (askChart == null) ask()
                    else askChart(display.range, result.value?.let { display.completedSession(it.candles) })
                }
                HorizontalDivider()
            }
        }
        if (state.instruments[id]?.value != null) {
            TradeFooter(state, trade)
        }
    }
}

@Composable
private fun TradeFooter(state: FeatureState, trade: (TradeSide) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            TradeActions(state.capabilities?.portfolioWrites != false && !state.busy, trade)
            if (state.capabilities?.portfolioWrites == false) {
                Text(stringResource(R.string.feature_trades_unavailable), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun TradeActions(enabled: Boolean, trade: (TradeSide) -> Unit) {
    val buy = moveColor("1")
    val sell = moveColor("-1")
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val actions: @Composable (Modifier) -> Unit = { modifier ->
            Button(onClick = { trade(TradeSide.BUY) }, enabled = enabled, shape = MaterialTheme.shapes.small,
                colors = ButtonDefaults.buttonColors(containerColor = buy,
                    contentColor = if (LocalClarityDark.current) Color.Black else Color.White),
                modifier = modifier.heightIn(min = 48.dp).testTag("trade_buy")) { Text(stringResource(R.string.feature_buy)) }
            OutlinedButton(onClick = { trade(TradeSide.SELL) }, enabled = enabled, shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, if (enabled) sell else MaterialTheme.colorScheme.outlineVariant),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = sell),
                modifier = modifier.heightIn(min = 48.dp).testTag("trade_sell")) { Text(stringResource(R.string.feature_sell)) }
        }
        if (maxWidth < 270.dp || LocalDensity.current.fontScale > 1.5f) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { actions(Modifier.fillMaxWidth()) }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions(Modifier.weight(1f)) }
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
        Text(moneyText(price), Modifier.testTag("quote_price"), style = MaterialTheme.typography.displaySmall.clarityNumbers())
        val change = quote.changePercent
        val label = when (quote.changePeriod) {
            ChangePeriod.ROLLING_24H -> R.string.market_period_24h
            ChangePeriod.PREVIOUS_CLOSE -> R.string.market_period_previous_close
            null -> null
        }
        if (label != null && change != null) {
            PriceMove(change, stringResource(R.string.clarity_screen_percent, signed(change, decimalText(change, 2))) +
                " · " + stringResource(label))
        }
        quote.previousClose?.let {
            Text(stringResource(R.string.feature_previous_close, moneyText(it)), style = MaterialTheme.typography.bodySmall)
        }
    }
    SourceLine(quote.source)
}

internal class ChartDisplayState {
    var range by mutableStateOf(ChartRange.MONTH)
    var showCandles by mutableStateOf(true)
    var volume by mutableStateOf(true)
    var average by mutableStateOf(false)
    val viewports = mutableMapOf<Pair<ChartRange, CandleInterval>, ChartViewport>()
    private val selections = mutableStateMapOf<ChartRange, OffsetDateTime>()

    fun crosshairIndex(candles: List<Candle>): Int =
        selections[range]?.let { selected -> candles.indexOfFirst { it.timestamp == selected } } ?: -1

    fun selectedIndex(candles: List<Candle>): Int = crosshairIndex(candles).takeIf { it >= 0 } ?: candles.lastIndex

    fun select(candles: List<Candle>, index: Int) {
        if (index == candles.lastIndex) selections.remove(range)
        else candles.getOrNull(index)?.let { selections[range] = it.timestamp }
    }

    fun completedSession(candles: List<Candle>): LocalDate? {
        val index = selectedIndex(candles)
        if (index < 0) return null
        val completed = candles.subList(0, index + 1).lastOrNull { it.complete == true } ?: return null
        return completed.sessionDate ?: completed.timestamp.atZoneSameInstant(moscowZone).toLocalDate()
    }

    private companion object {
        val moscowZone: ZoneId = ZoneId.of("Europe/Moscow")
    }
}

private const val chartRefreshMillis = 15_000L

@Composable
private fun WatchChart(model: FeatureViewModel, chart: ChartKey, owner: UUID?): () -> Unit {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var retry by remember(chart) { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle, model, chart, owner, retry) {
        if (owner == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                model.refreshInstrumentChart(chart)
                delay(chartRefreshMillis)
            }
        }
    }
    return { retry++ }
}

@Composable
internal fun FullChartScreen(
    id: String, state: FeatureState, model: FeatureViewModel, dark: Boolean, back: () -> Unit,
    trade: (TradeSide) -> Unit, ask: (ChartRange) -> Unit,
) {
    var showAdvice by rememberSaveable(id) { mutableStateOf(false) }
    val display = model.chartDisplay(id)
    val chart = ChartKey(id, display.range)
    val result = state.charts[chart] ?: ResultState()
    val pro = state.profile?.mode == ExperienceMode.PRO
    val retryChart = WatchChart(model, chart, state.profile?.id)
    val symbol = state.instruments[id]?.value?.instrument?.symbol ?: id.substringAfterLast(':')
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val chartHeight = (maxHeight * .48f).coerceIn(220.dp, 440.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            FeatureColumn(R.string.feature_full_chart, "full_chart_screen", back, Modifier.weight(1f), compactHeader = true,
                titleAction = {
                    TextButton(onClick = { showAdvice = true }, modifier = Modifier.testTag("chart_recommendations")) {
                        Text(stringResource(R.string.advice_open))
                    }
                },
            ) {
                ActionStatus(state)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(symbol, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    state.instruments[id]?.value?.quote?.value?.price?.let {
                        Text(moneyText(it), style = MaterialTheme.typography.titleLarge.clarityNumbers())
                    }
                }
                ChartRangePicker(display)
                ChartModePicker(pro, display)
                ChartFrame(result, pro, dark, display, retryChart, Modifier.fillMaxWidth().height(chartHeight))
                result.value?.let { series ->
                    if (series.candles.isNotEmpty()) {
                        ChartDetails(series, pro, display)
                        ChartOverlays(series, pro, display)
                    }
                    ChartSource(series, display.range)
                    if (!pro && series.candles.isNotEmpty()) Text(stringResource(R.string.market_chart_gestures),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.instruments[id]?.value != null) TradeFooter(state, trade)
        }
    }
    if (showAdvice) InstrumentRecommendationPanel(id, display.range, state, { showAdvice = false }, {
        showAdvice = false
        ask(display.range)
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartRangePicker(display: ChartDisplayState) {
    val ranges = listOf(
        ChartRange.DAY to R.string.clarity_screen_range_day,
        ChartRange.MONTH to R.string.clarity_screen_range_month,
        ChartRange.QUARTER to R.string.clarity_screen_range_quarter,
        ChartRange.YEAR to R.string.clarity_screen_range_year,
    )
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ranges.forEach { (option, label) ->
            ChartControl(label, "range_${option.name.lowercase()}", { display.range = option },
                selected = display.range == option, description = stringResource(option.label))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartModePicker(pro: Boolean, display: ChartDisplayState) {
    if (pro) {
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChartControl(R.string.feature_chart_line, "chart_line", { display.showCandles = false },
                selected = !display.showCandles)
            ChartControl(R.string.feature_chart_candles, "chart_candles", { display.showCandles = true },
                selected = display.showCandles)
        }
    }
}

@Composable
private fun ChartControl(label: Int, tag: String, onClick: () -> Unit, selected: Boolean? = null,
    description: String? = null, icon: Int? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val input = if (selected == null) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
    Box(
        Modifier.testTag(tag)
            .semantics { if (description != null) contentDescription = description }
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .background(if (selected == true) colors.primaryContainer else colors.surface)
            .border(1.dp, if (selected == true) colors.primary else colors.outlineVariant, shape)
            .then(input)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(painterResource(icon), null, Modifier.size(18.dp), tint = colors.primary)
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge,
                color = if (selected == true) colors.onPrimaryContainer else colors.onSurface)
        }
    }
}

@Composable
private fun ChartFrame(result: ResultState<CandleSeries>, pro: Boolean, dark: Boolean, display: ChartDisplayState,
    retry: () -> Unit, modifier: Modifier) {
    val series = result.value
    val hasData = series != null && series.candles.isNotEmpty()
    Box(modifier.background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        when {
            series != null && hasData -> PriceChart(series, pro, dark, display, Modifier.fillMaxSize())
            result.error != null -> ErrorLine(result.error, retry)
            series == null -> LoadingMark()
            else -> Text(stringResource(R.string.feature_chart_empty))
        }
    }
    if (hasData && result.error != null) {
        Text(stringResource(R.string.feature_chart_refresh_failed), style = MaterialTheme.typography.bodySmall)
        ErrorLine(result.error, retry)
    }
}

@Composable
private fun ChartSource(series: CandleSeries, range: ChartRange) {
    SourceLine(series.source, Modifier.testTag("chart_source"))
    val intervalLabel = when (series.interval) {
        CandleInterval.DAY -> R.string.feature_interval_day
        CandleInterval.HOUR -> R.string.feature_interval_hour
        CandleInterval.FIFTEEN_MINUTES -> R.string.feature_interval_quarter_hour
    }
    Text(stringResource(intervalLabel), style = MaterialTheme.typography.bodySmall)
    if (series.candles.isNotEmpty() && range == ChartRange.DAY && series.interval == CandleInterval.DAY) {
        Text(stringResource(R.string.clarity_screen_chart_daily_fallback), style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartOverlays(series: CandleSeries, pro: Boolean, display: ChartDisplayState) {
    if (!pro) return
    val hasVolume = remember(series.candles) { series.candles.any { it.volume != null } }
    val hasAverage = series.candles.size >= 20
    if (hasVolume || hasAverage) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasVolume) FilterChip(
                selected = display.volume, onClick = { display.volume = !display.volume },
                label = { Text(stringResource(R.string.clarity_screen_chart_volume)) }, modifier = Modifier.testTag("chart_volume"),
            )
            if (hasAverage) FilterChip(
                selected = display.average, onClick = { display.average = !display.average },
                label = { Text(stringResource(R.string.clarity_screen_chart_ma)) }, modifier = Modifier.testTag("chart_ma"),
            )
        }
    }
}

@Composable
private fun PriceChart(series: CandleSeries, pro: Boolean, dark: Boolean, display: ChartDisplayState, modifier: Modifier) {
    val rangeKey = display.range to series.interval
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val candles = series.candles
    val candlesMode = pro && display.showCandles
    val description = stringResource(if (candlesMode) R.string.feature_chart_candles else R.string.feature_chart_line)
    val hasVolume = remember(candles) { candles.any { it.volume != null } }
    key(rangeKey) {
        CandleChart(
            candles = candles, intraday = series.interval != CandleInterval.DAY, modifier = modifier.testTag("price_chart"),
            dark = dark, background = MaterialTheme.colorScheme.surface, accent = MaterialTheme.colorScheme.primary,
            useCandles = candlesMode, showVolume = pro && hasVolume && display.volume,
            showAverage = pro && candles.size >= 20 && display.average,
            selected = display.crosshairIndex(candles), viewport = display.viewports[rangeKey], description = description,
            onViewport = {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) display.viewports[rangeKey] = it
            },
        ) { next -> if (display.range == rangeKey.first) display.select(candles, next) }
    }
}

@Composable
private fun ChartDetails(series: CandleSeries, pro: Boolean, display: ChartDisplayState) {
    val candles = series.candles
    val index = display.selectedIndex(candles)
    val previous = stringResource(R.string.market_previous_point)
    val next = stringResource(R.string.market_next_point)
    Column(Modifier.semantics {
        customActions = buildList {
            if (index > 0) add(CustomAccessibilityAction(previous) { display.select(candles, index - 1); true })
            if (index < candles.lastIndex) add(CustomAccessibilityAction(next) { display.select(candles, index + 1); true })
        }
    }) { ChartReadout(candles[index], series.currency, pro) }
    if (pro && display.average && index >= 19) {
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
