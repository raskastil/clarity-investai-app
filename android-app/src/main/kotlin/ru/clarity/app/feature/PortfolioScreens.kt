package ru.clarity.app.feature

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import ru.clarity.app.R

@Composable
internal fun PortfolioScreen(
    state: FeatureState, model: FeatureViewModel, instrument: (String) -> Unit, history: () -> Unit,
    resumeTrade: (String, TradeSide) -> Unit, ask: () -> Unit, holdings: (() -> Unit)? = null,
) {
    val profile = checkNotNull(state.profile)
    LaunchedEffect(profile.id) { model.portfolio() }
    var showAssets by rememberSaveable { mutableStateOf(false) }
    var showLimits by rememberSaveable { mutableStateOf(false) }
    if (showAssets && holdings == null) {
        BackHandler { showAssets = false }
        HoldingsScreen(state, model, { showAssets = false }, instrument)
        return
    }
    FeatureColumn(R.string.clarity_screen_main_portfolio, "portfolio_screen", titleAction = {
        TextButton(onClick = history, modifier = Modifier.testTag("open_ledger")) { Text(stringResource(R.string.feature_ledger)) }
    }) {
        ActionStatus(state)
        state.pendingTrade?.let { request ->
            FeatureButton(R.string.feature_pending_trade, "portfolio_pending_trade", !state.busy) {
                resumeTrade(request.instrumentId, request.side)
            }
        }
        val openHoldings = { if (holdings == null) showAssets = true else holdings() }
        if (state.portfolio.loading) LoadingMark()
        ErrorLine(state.portfolio.error) { model.portfolio(true) }
        val overview = state.portfolio.value?.overview
        if (overview != null) PortfolioSummary(overview, pro = profile.mode == ExperienceMode.PRO)
        NewsCard()
        if (overview != null && overview.allocation.isNotEmpty()) {
            FeatureCard {
                SectionTitle(R.string.feature_allocation)
                AllocationRing(overview.allocation)
            }
        }
        FeatureCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle(R.string.clarity_screen_assets) }
                TextButton(onClick = openHoldings, modifier = Modifier.testTag("open_holdings")) {
                    Text(stringResource(R.string.clarity_all_holdings))
                }
            }
            val positions = state.portfolio.value?.positions.orEmpty()
            positions.forEach { position ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { instrument(position.instrument.id) }
                    .heightIn(min = ClaritySpacing.touch), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(position.instrument.symbol.take(1), Modifier.padding(10.dp), style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(position.instrument.name, style = MaterialTheme.typography.titleSmall)
                        Text("${position.instrument.symbol} · ${decimalText(position.quantity)}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(positionValue(position), Modifier.weight(.85f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                        style = MaterialTheme.typography.titleSmall.clarityNumbers())
                }
            }
            if (state.portfolio.value != null && positions.isEmpty()) Text(stringResource(R.string.feature_no_holdings))
        }
        if (overview != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle(R.string.clarity_screen_ai_recommendations) }
                val limitsLabel = stringResource(R.string.clarity_screen_ai_limits)
                IconButton(
                    onClick = { showLimits = true },
                    modifier = Modifier.testTag("ai_limits").semantics { contentDescription = limitsLabel },
                ) {
                    Surface(shape = CircleShape, border = CardDefaults.outlinedCardBorder()) {
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                            Text("!", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            val insight = overview.insights.orEmpty().firstOrNull()
            Text(
                insight?.text ?: stringResource(R.string.clarity_screen_portfolio_prompt),
                Modifier.testTag(if (insight == null) "portfolio_prompt" else "insight_${insight.code}"),
            )
            OutlinedButton(
                onClick = ask, enabled = !state.busy, shape = MaterialTheme.shapes.small,
                modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("ask_portfolio"),
            ) {
                Text(stringResource(R.string.clarity_screen_ask_ai))
            }
            HorizontalDivider()
            SectionTitle(R.string.clarity_screen_news_market)
            if (profile.demo) {
                Text(stringResource(R.string.clarity_screen_demo_digest), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.clarity_screen_demo_market_item, moneyText(overview.openValue)))
                DemoNewsSource(overview.source)
            } else {
                Text(stringResource(R.string.clarity_screen_news_unavailable))
            }
        }
    }
    if (showLimits) {
        AlertDialog(
            onDismissRequest = { showLimits = false },
            title = { Text(stringResource(R.string.clarity_screen_ai_limits)) },
            text = { Text(stringResource(R.string.clarity_screen_ai_limits_body)) },
            confirmButton = {
                TextButton(onClick = { showLimits = false }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }
}

@Composable
internal fun PortfolioSummary(overview: Overview, pro: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    AccentPanel {
        Text(stringResource(R.string.feature_open_value), style = MaterialTheme.typography.labelLarge)
        Text(
            moneyText(overview.openValue, 0), Modifier.testTag("portfolio_value"),
            style = MaterialTheme.typography.displaySmall.clarityNumbers(),
        )
        val action = stringResource(if (expanded) R.string.clarity_hide_details else R.string.clarity_show_details)
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = action) { expanded = !expanded }
            .heightIn(min = ClaritySpacing.touch).testTag("portfolio_details"),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xff20224f),
                    contentColor = heroChange(overview.unrealizedGain.amount)) {
                    Text(
                        stringResource(R.string.clarity_screen_result_with_percent,
                            signed(overview.unrealizedGain.amount, moneyText(overview.unrealizedGain, 0)),
                            signed(overview.unrealizedPercent, decimalText(overview.unrealizedPercent))),
                        Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.titleSmall.clarityNumbers(),
                    )
                }
                Text(stringResource(R.string.clarity_unrealized_label), style = MaterialTheme.typography.bodySmall)
            }
            Text(if (expanded) "−" else "+", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        }
        if (expanded) {
            AnimatedVisibility(pro) {
                Text(stringResource(R.string.clarity_screen_since_purchase), style = MaterialTheme.typography.bodySmall)
            }
            val dailyGain = overview.dailyGain
            val dailyPercent = overview.dailyPercent
            if (dailyGain != null && dailyPercent != null) {
                val dailyLabel = if (overview.dailyBasis?.name == "DEMO_REFERENCE") R.string.clarity_screen_daily_reference
                else R.string.clarity_screen_daily_result
                Text(stringResource(dailyLabel), style = MaterialTheme.typography.bodySmall)
                Text(
                    stringResource(R.string.clarity_screen_result_with_percent,
                        signed(dailyGain.amount, moneyText(dailyGain)), signed(dailyPercent, decimalText(dailyPercent, 2))),
                    Modifier.testTag("portfolio_daily"), color = heroChange(dailyGain.amount),
                    style = MaterialTheme.typography.bodyLarge.clarityNumbers(),
                )
                overview.previousOpenValue?.let {
                    AnimatedVisibility(pro) {
                        Text(stringResource(R.string.clarity_screen_daily_baseline, moneyText(it)),
                            style = MaterialTheme.typography.bodySmall.clarityNumbers())
                    }
                }
            } else {
                Text(stringResource(R.string.clarity_screen_daily_unavailable), style = MaterialTheme.typography.bodySmall)
            }
            AnimatedVisibility(pro) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.feature_cost_basis, moneyText(overview.costBasis)),
                        style = MaterialTheme.typography.bodySmall.clarityNumbers())
                    Text(
                        stringResource(R.string.feature_realized,
                            signed(overview.realizedGain.amount, moneyText(overview.realizedGain))),
                        style = MaterialTheme.typography.bodySmall.clarityNumbers(),
                    )
                }
            }
            overview.coverage?.let { coverage ->
                if (pro || coverage.pricedPositions < coverage.totalPositions) {
                    Text(stringResource(R.string.feature_coverage, coverage.pricedPositions, coverage.totalPositions),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            SourceLine(overview.source)
        }
    }
}

@Composable
private fun AllocationRing(allocation: List<Allocation>) {
    val parts = allocation.sortedBy { it.kind.ordinal }
    val shares = parts.map { it.percent.toFloatOrNull()?.coerceIn(0f, 100f) ?: 0f }
    val total = shares.sum()
    if (total <= 0f) return

    val colors = if (LocalClarityDark.current) listOf(Color(0xff858af0), Color(0xffa7b2fc), Color(0xffd5d9ff))
        else listOf(Color(0xff484aa5), Color(0xff8792e6), Color(0xffc2caf0))
    var chosen by rememberSaveable { mutableStateOf<InstrumentKind?>(null) }
    val active = parts.indexOfFirst { it.kind == chosen }.coerceAtLeast(0)
    val activePart = parts[active]
    val select: (Int) -> Unit = { chosen = parts[it].kind }
    val selection = stringResource(
        R.string.clarity_screen_allocation_selection, stringResource(kindLabel(activePart.kind)), decimalText(activePart.percent),
    )
    val ringName = stringResource(R.string.feature_allocation)
    val previous = stringResource(R.string.clarity_screen_allocation_previous)
    val next = stringResource(R.string.clarity_screen_allocation_next)
    fun step(direction: Int) = select((active + direction + parts.size) % parts.size)
    val ring: @Composable () -> Unit = {
        Box(
            Modifier.size(100.dp).testTag("allocation_ring").semantics {
                contentDescription = ringName
                stateDescription = selection
                if (parts.size > 1) customActions = listOf(
                    CustomAccessibilityAction(previous) { step(-1); true },
                    CustomAccessibilityAction(next) { step(1); true },
                )
            },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                Modifier.fillMaxSize().clearAndSetSemantics {}
                    .pointerInput(parts) {
                        detectTapGestures { tap ->
                            val x = tap.x - size.width / 2f
                            val y = tap.y - size.height / 2f
                            val angle = ((Math.toDegrees(atan2(y.toDouble(), x.toDouble())) + 450) % 360).toFloat()
                            var end = 0f
                            val index = shares.indexOfFirst { share ->
                                end += share * 360f / total
                                angle < end
                            }
                            if (index >= 0) select(index)
                        }
                    }
                    .pointerInput(parts, active) {
                        val threshold = 24.dp.toPx()
                        var drag = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { drag = 0f },
                            onDragEnd = {
                                if (abs(drag) >= threshold) {
                                    step(if (drag < 0f) 1 else -1)
                                }
                            },
                        ) { _, delta -> drag += delta }
                    },
            ) {
                var start = -90f
                val inset = 11.dp.toPx()
                val diameter = size.width - inset * 2
                shares.forEachIndexed { index, share ->
                    val sweep = share * 360f / total
                    val width = (if (index == active) 20.dp else 12.dp).toPx()
                    val gap = if (parts.size == 1) 0f else minOf(2.5f, sweep / 2f)
                    drawArc(
                        color = colors[parts[index].kind.ordinal], startAngle = start + gap / 2, sweepAngle = sweep - gap,
                        useCenter = false, topLeft = Offset(inset, inset), size = Size(diameter, diameter), style = Stroke(width),
                    )
                    start += sweep
                }
            }
            Text(
                stringResource(R.string.clarity_screen_percent, decimalText(activePart.percent)),
                Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelLarge.clarityNumbers(),
            )
        }
    }
    val legend: @Composable () -> Unit = {
        Column(Modifier.selectableGroup()) {
            parts.forEachIndexed { index, part ->
                val selected = active == index
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface, shape)
                        .selectable(selected, role = Role.RadioButton, onClick = { select(index) })
                        .testTag("allocation_${part.kind.name.lowercase()}")
                        .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(8.dp).background(colors[part.kind.ordinal], CircleShape))
                    Text(stringResource(kindLabel(part.kind)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.clarity_screen_percent, decimalText(part.percent)),
                        style = MaterialTheme.typography.bodyMedium.clarityNumbers(),
                    )
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 270.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ring()
                legend()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ring()
                Box(Modifier.weight(1f)) { legend() }
            }
        }
    }
}

@Composable
internal fun HoldingsScreen(
    state: FeatureState, model: FeatureViewModel, back: () -> Unit, instrument: (String) -> Unit,
) {
    LaunchedEffect(state.profile?.id) { model.portfolio() }
    val ids = state.portfolio.value?.positions.orEmpty().map { it.instrument.id }
    LaunchedEffect(ids) { ids.forEach { model.instrument(it) } }
    FeatureColumn(R.string.clarity_screen_assets, "holdings_screen", back) {
        ResultBlock(state.portfolio, { model.portfolio(true) }) { (_, positions) ->
            if (positions.isEmpty()) Text(stringResource(R.string.feature_no_holdings))
            positions.sortedBy { it.instrument.symbol }.forEach { position ->
                key(position.instrument.id) {
                    val quote = state.instruments[position.instrument.id]?.value?.quote?.value
                    HoldingRow(position, quote) { instrument(position.instrument.id) }
                    HorizontalDivider()
                }
            }
        }
    }
}

private val Instrument.baseSymbol: String get() = symbol.substringBefore('/')

@Composable
private fun positionValue(position: Position): String = when (position.valuationStatus) {
    Position.ValuationStatus.MISSING_QUOTE -> stringResource(R.string.feature_valuation_missing_quote)
    Position.ValuationStatus.MISSING_VALUATION_FX -> stringResource(R.string.feature_valuation_missing_fx)
    else -> moneyText(position.value)
}

@Composable
private fun HoldingRow(position: Position, quote: Quote?, open: () -> Unit) {
    val item = position.instrument
    Column(
        Modifier.fillMaxWidth().heightIn(min = ClaritySpacing.touch).clickable(role = Role.Button, onClick = open)
            .testTag("holding_${item.id}").padding(vertical = ClaritySpacing.item),
        verticalArrangement = Arrangement.spacedBy(ClaritySpacing.item),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.symbol, style = MaterialTheme.typography.titleLarge)
            Text(item.name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        val value = positionValue(position)
        val quoteChange = quote?.changePercent?.takeIf {
            quote.price != null && quote.changePeriod != null && quote.source.freshness != FreshnessStatus.UNAVAILABLE
        }
        val change = position.dailyPercent ?: quoteChange
        val quantity = if (item.kind == InstrumentKind.CRYPTO) "${decimalText(position.quantity)} ${item.baseSymbol}"
        else stringResource(R.string.clarity_screen_shares, decimalText(position.quantity))
        val changeLabel = if ((position.dailyBasis ?: quote?.changePeriod) == ChangePeriod.ROLLING_24H) {
            R.string.clarity_screen_holding_24h
        } else R.string.clarity_screen_holding_daily
        val changeValue = change?.let { stringResource(R.string.clarity_screen_percent, signed(it, decimalText(it, 2))) }
            ?: stringResource(R.string.clarity_screen_value_unavailable)
        val quantityLabel = stringResource(R.string.clarity_screen_holding_quantity)
        val valueLabel = stringResource(R.string.clarity_screen_holding_value)
        val changeTitle = stringResource(changeLabel)
        val color = moveColor(change)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (stackClarityActions(maxWidth)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HoldingMetric(quantityLabel, quantity, Modifier.fillMaxWidth(), inline = true)
                    HoldingMetric(valueLabel, value, Modifier.fillMaxWidth(), inline = true)
                    HoldingMetric(changeTitle, changeValue, Modifier.fillMaxWidth(), color, inline = true)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(ClaritySpacing.item)) {
                    HoldingMetric(quantityLabel, quantity, Modifier.weight(1f))
                    HoldingMetric(valueLabel, value, Modifier.weight(1.3f))
                    HoldingMetric(changeTitle, changeValue, Modifier.weight(1f), color)
                }
            }
        }
        if (quote?.source?.freshness in listOf(FreshnessStatus.DELAYED, FreshnessStatus.STALE)) {
            quote?.source?.let { SourceLine(it) }
        }
        if (position.costBasisAvailable == false) {
            Text(stringResource(R.string.feature_valuation_missing_cost), style = MaterialTheme.typography.bodySmall)
        }
        position.fxSource?.let { SourceLine(it) }
    }
}

@Composable
private fun HoldingMetric(
    label: String,
    value: String,
    modifier: Modifier,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    inline: Boolean = false,
) {
    val title: @Composable (Modifier) -> Unit = {
        Text(label, it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val amount: @Composable (Modifier) -> Unit = {
        Text(value, it, style = MaterialTheme.typography.bodyMedium.clarityNumbers(), color = color)
    }
    if (inline) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(ClaritySpacing.item), verticalAlignment = Alignment.CenterVertically) {
            title(Modifier.weight(1f))
            amount(Modifier.weight(1f))
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            title(Modifier)
            amount(Modifier)
        }
    }
}

@Composable
internal fun LedgerScreen(
    selected: UUID?, state: FeatureState, model: FeatureViewModel, back: () -> Unit, instrument: (String) -> Unit,
    portfolio: (() -> Unit)? = null,
) {
    LaunchedEffect(state.profile?.id) { model.ledger() }
    FeatureColumn(R.string.feature_ledger, "ledger_screen", back) {
        ResultBlock(state.ledger, { model.ledger(true) }) { transactions ->
            val selectedTrade = transactions.firstOrNull { it.id == selected }
            if (selectedTrade != null) {
                Text(stringResource(R.string.feature_trade_success), Modifier.testTag("trade_success"),
                    style = MaterialTheme.typography.titleLarge)
                if (portfolio != null) FeatureButton(R.string.clarity_screen_back_portfolio, "trade_portfolio", click = portfolio)
            } else if (selected != null && !state.ledger.loading) {
                Text(stringResource(R.string.feature_transaction_missing))
                TextButton(onClick = { model.ledger(true) }) { Text(stringResource(R.string.feature_retry)) }
            }
            if (transactions.isEmpty()) Text(stringResource(R.string.feature_no_transactions))
            val sorted = transactions.sortedByDescending { it.timestamp }
            val rows = if (selectedTrade == null) sorted else listOf(selectedTrade) + sorted.filter { it.id != selected }
            rows.forEach { trade ->
                key(trade.id) {
                    Card(
                        onClick = { instrument(trade.instrumentId) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = ClaritySpacing.touch).testTag("transaction_${trade.id}"),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(Modifier.padding(ClaritySpacing.screen), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.feature_transaction_title, stringResource(sideLabel(trade.side)),
                                trade.instrumentId.substringAfterLast(':')), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.feature_transaction_details, decimalText(trade.quantity), moneyText(trade.unitPrice)),
                                style = MaterialTheme.typography.bodyMedium.clarityNumbers(),
                            )
                            Text(stringResource(R.string.feature_fee_value, moneyText(trade.fee)), style = MaterialTheme.typography.bodySmall.clarityNumbers())
                            Text(marketDateText(trade.timestamp), style = MaterialTheme.typography.bodySmall.clarityNumbers())
                            trade.realizedGain?.let {
                                Text(
                                    stringResource(R.string.feature_realized, signed(it.amount, moneyText(it))),
                                    color = moveColor(it.amount), style = MaterialTheme.typography.bodyMedium.clarityNumbers(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun sideLabel(side: TradeSide): Int =
    if (side == TradeSide.BUY) R.string.feature_buy else R.string.feature_sell

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun TradeScreen(
    id: String, side: TradeSide, state: FeatureState, model: FeatureViewModel, back: () -> Unit, done: (UUID) -> Unit,
) {
    LaunchedEffect(id, side) {
        model.instrument(id)
        if (side == TradeSide.SELL) model.portfolio()
    }
    val result = state.instruments[id] ?: ResultState()
    val pending = state.pendingTrade
    val retrying = pending?.takeIf { it.instrumentId == id && it.side == side }
    var quantity by rememberSaveable(id, side) { mutableStateOf("") }
    var price by rememberSaveable(id, side) { mutableStateOf("") }
    var fee by rememberSaveable(id, side) { mutableStateOf("") }
    var scheduledAt by rememberSaveable(id, side) { mutableStateOf<String?>(null) }
    var showErrors by rememberSaveable(id, side) { mutableStateOf(false) }
    var reviewing by rememberSaveable(id, side) { mutableStateOf(false) }
    var requestId by rememberSaveable(id, side) { mutableStateOf(UUID.randomUUID().toString()) }
    val focus = LocalFocusManager.current
    val title = sideLabel(side)

    ModalBottomSheet(
        onDismissRequest = { if (!state.busy) back() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().testTag("trade_screen").semantics { testTagsAsResourceId = true }
                .imePadding().verticalScroll(rememberScrollState())
                .padding(start = ClaritySpacing.screen, end = ClaritySpacing.screen, bottom = ClaritySpacing.section),
            verticalArrangement = Arrangement.spacedBy(ClaritySpacing.item),
        ) {
            SectionTitle(if (reviewing || retrying != null) R.string.feature_review_trade else title)
            Text(stringResource(R.string.clarity_screen_trade_simulator), style = MaterialTheme.typography.bodySmall)
            ActionStatus(state)
            if (pending != null && retrying == null) {
                Text(stringResource(R.string.feature_pending_elsewhere))
            }
            if (retrying != null) {
                FeatureCard { TradeSummary(retrying) }
                FeatureButton(R.string.feature_retry, "trade_retry", !state.busy) { model.submitTrade(retrying, done) }
            } else ResultBlock(result, { model.instrument(id, true) }) { (instrument, quote) ->
                val owned = state.portfolio.value?.positions?.firstOrNull { it.instrument.id == id }?.quantity
                    ?: "0".takeIf { state.portfolio.value != null }
                val tradeTime = scheduledAt?.let(OffsetDateTime::parse)
                val validation = validateTrade(
                    instrument, side, TradeInput(quantity, price, fee), owned, UUID.fromString(requestId),
                )
                val request = validation.request?.copy(executedAt = tradeTime)
                val enabled = !state.busy && pending == null
                if (reviewing && request != null) {
                    FeatureCard { TradeSummary(request) }
                    ClarityActions(
                        title, "trade_confirm", { model.submitTrade(request, done) },
                        R.string.clarity_screen_trade_edit, "trade_edit", { reviewing = false },
                        enabled = enabled,
                    )
                } else {
                    Text(stringResource(R.string.feature_instrument_title, instrument.symbol, instrument.name),
                        style = MaterialTheme.typography.titleMedium)
                    instrument.quantityIncrement?.let { step ->
                        Text(stringResource(R.string.feature_quantity_step, decimalText(step)),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (side == TradeSide.SELL) {
                        owned?.let {
                            val amount = decimalText(it)
                            Text(if (instrument.kind == InstrumentKind.CRYPTO) {
                                stringResource(R.string.clarity_screen_trade_owned, amount, instrument.baseSymbol)
                            } else stringResource(R.string.feature_owned_quantity, amount))
                        }
                        ErrorLine(state.portfolio.error) { model.portfolio(true) }
                    }
                    TradeTime(tradeTime, enabled) {
                        scheduledAt = it?.toString()
                        requestId = UUID.randomUUID().toString()
                    }
                    val units = if (instrument.kind == InstrumentKind.CRYPTO) instrument.baseSymbol
                    else stringResource(R.string.clarity_screen_trade_unit_shares)
                    TradeField(
                        quantity, stringResource(R.string.clarity_screen_trade_quantity, units),
                        "trade_quantity", enabled, validation.quantityError.takeIf { showErrors },
                    ) {
                        quantity = it
                        requestId = UUID.randomUUID().toString()
                    }
                    TradeField(
                        price, stringResource(R.string.clarity_screen_trade_price, instrument.currency),
                        "trade_price", enabled, validation.priceError.takeIf { showErrors },
                    ) {
                        price = it
                        requestId = UUID.randomUUID().toString()
                    }
                    val availableQuote = quote.value
                    val marketPrice = availableQuote?.price?.takeIf {
                        it.currency == instrument.currency && availableQuote.source.freshness !in
                            listOf(FreshnessStatus.STALE, FreshnessStatus.UNAVAILABLE)
                    }
                    if (marketPrice != null) {
                        TextButton(
                            onClick = {
                                price = decimalText(marketPrice.amount)
                                requestId = UUID.randomUUID().toString()
                            },
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("trade_use_quote"),
                        ) {
                            Text(stringResource(R.string.feature_use_quote, moneyText(marketPrice)))
                        }
                    } else {
                        Text(stringResource(R.string.clarity_screen_trade_manual), style = MaterialTheme.typography.bodySmall)
                    }
                    TradeField(
                        fee, stringResource(R.string.clarity_screen_trade_fee, instrument.currency),
                        "trade_fee", enabled, validation.feeError.takeIf { showErrors },
                    ) {
                        fee = it
                        requestId = UUID.randomUUID().toString()
                    }
                    FeatureButton(R.string.feature_review_trade, "trade_review", enabled) {
                        focus.clearFocus()
                        showErrors = true
                        reviewing = request != null
                    }
                }
            }
            TextButton(
                onClick = back, enabled = !state.busy,
                modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("navigate_back"),
            ) {
                Text(stringResource(R.string.feature_cancel))
            }
        }
    }
}

@Composable
private fun TradeField(value: String, label: String, tag: String, enabled: Boolean, error: Int?, edit: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = edit,
        modifier = Modifier.fillMaxWidth().testTag(tag),
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.clarityNumbers(),
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = error != null,
        supportingText = error?.let { resource -> { Text(stringResource(resource)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TradeTime(time: OffsetDateTime?, enabled: Boolean, select: (OffsetDateTime?) -> Unit) {
    val context = LocalContext.current
    val current = time?.toLocalDateTime() ?: LocalDateTime.now()
    Text(
        stringResource(R.string.clarity_screen_trade_time_value,
            time?.let(::dateText) ?: stringResource(R.string.clarity_screen_trade_time_save)),
        style = MaterialTheme.typography.bodySmall,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
            enabled = enabled,
            modifier = Modifier.testTag("trade_time"),
            onClick = {
                DatePickerDialog(context, { _, year, month, day ->
                    val date = LocalDate.of(year, month + 1, day)
                    TimePickerDialog(context, { _, hour, minute ->
                        select(date.atTime(hour, minute).atZone(ZoneId.systemDefault()).toOffsetDateTime())
                    }, current.hour, current.minute, true).show()
                }, current.year, current.monthValue - 1, current.dayOfMonth).apply {
                    datePicker.maxDate = System.currentTimeMillis()
                }.show()
            },
        ) {
            Text(stringResource(R.string.clarity_screen_trade_time))
        }
        if (time != null) TextButton(onClick = { select(null) }, enabled = enabled) {
            Text(stringResource(R.string.clarity_screen_trade_time_now))
        }
    }
}

@Composable
private fun TradeSummary(request: TransactionRequest) {
    Text(stringResource(R.string.feature_transaction_title, stringResource(sideLabel(request.side)),
        request.instrumentId.substringAfterLast(':')), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(R.string.clarity_screen_trade_units_summary, decimalText(request.quantity), moneyText(request.unitPrice)),
        style = MaterialTheme.typography.bodyLarge.clarityNumbers(),
    )
    Text(stringResource(R.string.feature_fee_value, moneyText(request.fee)), style = MaterialTheme.typography.bodyMedium.clarityNumbers())
    val gross = request.quantity.toBigDecimal() * request.unitPrice.amount.toBigDecimal()
    val fee = request.fee.amount.toBigDecimal()
    val total = if (request.side == TradeSide.BUY) gross + fee else gross - fee
    Text(
        stringResource(
            if (request.side == TradeSide.BUY) R.string.clarity_screen_trade_total_buy else R.string.clarity_screen_trade_total_sell,
            moneyText(Money(total.toPlainString(), request.unitPrice.currency)),
        ),
        style = MaterialTheme.typography.titleMedium.clarityNumbers(),
    )
    Text(stringResource(R.string.clarity_screen_trade_time_value,
        request.executedAt?.let(::dateText) ?: stringResource(R.string.clarity_screen_trade_time_save)))
}
