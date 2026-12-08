package ru.investnavigator.app.feature

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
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
import ru.investnavigator.app.R

@OptIn(ExperimentalLayoutApi::class)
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
    val openHoldings = { if (holdings == null) showAssets = true else holdings() }
    FeatureColumn(R.string.clarity_screen_main_portfolio, "portfolio_screen") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = openHoldings, shape = MaterialTheme.shapes.small,
                modifier = Modifier.testTag("open_holdings")) { Text(stringResource(R.string.clarity_screen_assets)) }
            TextButton(onClick = history, modifier = Modifier.testTag("open_ledger")) { Text(stringResource(R.string.feature_ledger)) }
        }
        ActionStatus(state)
        state.pendingTrade?.let { request ->
            FeatureButton(R.string.feature_pending_trade, "portfolio_pending_trade", !state.busy) {
                resumeTrade(request.instrumentId, request.side)
            }
        }
        if (state.portfolio.loading && state.recommendation == null) LoadingMark()
        ErrorLine(state.portfolio.error) { model.portfolio(true) }
        val overview = state.portfolio.value?.overview
        if (overview != null) PortfolioSummary(overview, pro = profile.mode == ExperienceMode.PRO)
        val advice = state.recommendation
        if (overview != null && advice != null) {
            FeatureCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionTitle(R.string.clarity_screen_ai_recommendations)
                        Text(stringResource(R.string.advice_check), style = MaterialTheme.typography.labelLarge)
                    }
                    val limitsLabel = stringResource(R.string.clarity_screen_ai_limits)
                    IconButton(onClick = { showLimits = true }, modifier = Modifier.testTag("ai_limits")
                        .semantics { contentDescription = limitsLabel }) {
                        Text("ⓘ", Modifier.clearAndSetSemantics {})
                    }
                }
                RecommendationText(advice, profile.mode == ExperienceMode.PRO)
                SourceLine(overview.source)
                when {
                    state.portfolio.loading -> LoadingMark()
                    state.portfolio.error != null -> Text(stringResource(R.string.advice_last_valid))
                    state.sameRecommendationSnapshot -> Text(stringResource(R.string.advice_unchanged))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = ask, enabled = !state.busy, modifier = Modifier.testTag("ask_portfolio")) {
                        Text(stringResource(R.string.advice_portfolio_action))
                    }
                    TextButton(onClick = model::refreshRecommendations, enabled = !state.portfolio.loading,
                        modifier = Modifier.testTag("refresh_recommendations")) {
                        Text(stringResource(R.string.advice_refresh))
                    }
                }
            }
        }
        if (overview != null && overview.allocation.isNotEmpty()) {
            FeatureCard {
                SectionTitle(R.string.feature_allocation)
                AllocationRing(overview.allocation, state.portfolio.value?.positions.orEmpty(), instrument)
            }
        }
        if (state.portfolio.value?.positions?.isEmpty() == true) Text(stringResource(R.string.feature_no_holdings))
        if (overview != null) {
            HorizontalDivider()
            SectionTitle(R.string.clarity_screen_news_market)
            if (profile.demo) {
                var expanded by rememberSaveable { mutableStateOf(false) }
                Text(stringResource(R.string.clarity_screen_demo_market_item, moneyText(overview.openValue, 0)),
                    style = MaterialTheme.typography.titleSmall)
                DemoNewsSource(overview.source)
                if (expanded) Text(stringResource(R.string.market_demo_news_detail), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.market_close_news else R.string.market_open_news))
                }
            } else Text(stringResource(R.string.clarity_screen_news_unavailable))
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
private fun PortfolioSummary(overview: Overview, pro: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    PriceMove(overview.unrealizedGain.amount, stringResource(R.string.clarity_screen_result_with_percent,
                        signed(overview.unrealizedGain.amount, moneyText(overview.unrealizedGain, 0)),
                        signed(overview.unrealizedPercent, decimalText(overview.unrealizedPercent))))
                    Text(stringResource(R.string.clarity_screen_since_purchase), style = MaterialTheme.typography.bodySmall)
                }
                Text(if (expanded) "−" else "+", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
            }
            if (expanded) {
                val dailyGain = overview.dailyGain
                val dailyPercent = overview.dailyPercent
                if (dailyGain != null && dailyPercent != null) {
                    val dailyLabel = if (overview.dailyBasis?.name == "DEMO_REFERENCE") R.string.clarity_screen_daily_reference
                    else R.string.clarity_screen_daily_result
                    Text(stringResource(dailyLabel), style = MaterialTheme.typography.bodySmall)
                    PriceMove(dailyGain.amount,
                        stringResource(R.string.clarity_screen_result_with_percent,
                            signed(dailyGain.amount, moneyText(dailyGain)), signed(dailyPercent, decimalText(dailyPercent, 2))),
                        Modifier.testTag("portfolio_daily"),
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
                SourceLine(overview.source)
            }
            overview.coverage?.let { coverage ->
                if (coverage.pricedPositions < coverage.totalPositions || expanded && pro) {
                    Text(stringResource(R.string.feature_coverage, coverage.pricedPositions, coverage.totalPositions),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun categoryLabel(kind: InstrumentKind): Int = when (kind) {
    InstrumentKind.STOCK -> R.string.market_stocks
    InstrumentKind.FUND -> R.string.market_funds
    InstrumentKind.CRYPTO -> R.string.market_crypto
}

@Composable
private fun AllocationRing(allocation: List<Allocation>, positions: List<Position>, open: (String) -> Unit) {
    val parts = allocation.sortedBy { it.kind.ordinal }
    val shares = parts.map { it.percent.toFloatOrNull()?.coerceIn(0f, 100f) ?: 0f }
    val total = shares.sum()
    if (total <= 0f) return

    val colors = if (LocalClarityDark.current) listOf(Color(0xff858af0), Color(0xff55c2b9), Color(0xffebb666))
        else listOf(Color(0xff484aa5), Color(0xff238b85), Color(0xffc08a36))
    var chosen by rememberSaveable { mutableStateOf<InstrumentKind?>(null) }
    val active = parts.indexOfFirst { it.kind == chosen }.coerceAtLeast(0)
    val strokes = parts.indices.map { index ->
        animateDpAsState(if (index == active) 18.dp else 10.dp, label = "allocation").value
    }
    val activePart = parts[active]
    val select: (Int) -> Unit = { chosen = parts[it].kind }
    val selection = stringResource(
        R.string.clarity_screen_allocation_selection, stringResource(categoryLabel(activePart.kind)), decimalText(activePart.percent),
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
                    val width = strokes[index].toPx()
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
                    Text(stringResource(categoryLabel(part.kind)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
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
    positions.filter { it.instrument.kind == activePart.kind }.forEach { position ->
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(position.instrument.id) }
            .heightIn(min = ClaritySpacing.touch), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentMark(position.instrument)
            Text(position.instrument.symbol, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(positionValue(position), style = MaterialTheme.typography.bodyMedium.clarityNumbers())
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HoldingRow(position: Position, quote: Quote?, open: () -> Unit) {
    val item = position.instrument
    InstrumentRow(item, "holding_${item.id}", open) {
        val quantity = if (item.kind == InstrumentKind.CRYPTO) "${decimalText(position.quantity)} ${item.baseSymbol}"
            else stringResource(R.string.clarity_screen_shares, decimalText(position.quantity))
        val period = position.dailyBasis ?: quote?.changePeriod
        val change = position.dailyPercent ?: quote?.changePercent?.takeIf {
            quote.price != null && period != null && quote.source.freshness != FreshnessStatus.UNAVAILABLE
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(quantity, style = MaterialTheme.typography.bodyMedium.clarityNumbers())
            Text(positionValue(position), Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodyMedium.clarityNumbers(), fontWeight = FontWeight.SemiBold)
            if (change != null) {
                val window = stringResource(if (period == ChangePeriod.ROLLING_24H) R.string.market_period_24h
                    else R.string.clarity_screen_holding_daily)
                PriceMove(change, stringResource(R.string.clarity_screen_percent, signed(change, decimalText(change, 2))),
                    Modifier.semantics { contentDescription = window })
            } else Text(stringResource(R.string.market_no_change), style = MaterialTheme.typography.bodySmall)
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
internal fun LedgerScreen(
    selected: UUID?, state: FeatureState, model: FeatureViewModel, back: () -> Unit, instrument: (String) -> Unit,
    portfolio: (() -> Unit)? = null,
) {
    LaunchedEffect(state.profile?.id) { model.ledger() }
    var showReceipt by rememberSaveable(selected) { mutableStateOf(selected != null) }
    FeatureColumn(if (showReceipt) R.string.feature_trade_success else R.string.feature_ledger, "ledger_screen", back) {
        ResultBlock(state.ledger, { model.ledger(true) }) { transactions ->
            if (showReceipt) {
                val transaction = transactions.firstOrNull { it.id == selected }
                if (transaction != null) {
                    Column(Modifier.fillMaxWidth().testTag("trade_success"),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TransactionCard(transaction, receipt = true, open = { instrument(transaction.instrumentId) })
                        FeatureButton(R.string.market_trade_journal, "trade_journal") { showReceipt = false }
                        if (portfolio != null) OutlinedButton(onClick = portfolio, shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth().heightIn(min = ClaritySpacing.touch).testTag("trade_portfolio")) {
                            Text(stringResource(R.string.clarity_screen_back_portfolio))
                        }
                    }
                } else if (!state.ledger.loading) {
                    Text(stringResource(R.string.feature_transaction_missing))
                    TextButton(onClick = { model.ledger(true) }) { Text(stringResource(R.string.feature_retry)) }
                }
            } else {
                if (transactions.isEmpty()) Text(stringResource(R.string.feature_no_transactions))
                transactions.sortedByDescending { it.timestamp }.forEach { trade ->
                    key(trade.id) {
                        TransactionCard(trade, receipt = false, open = { instrument(trade.instrumentId) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionCard(trade: Transaction, receipt: Boolean, open: () -> Unit) {
    val total = tradeTotal(trade.side, trade.quantity, trade.unitPrice, trade.fee)
    val symbol = tradeSymbol(trade.instrumentId, trade.unitPrice.currency)
    val side = stringResource(if (trade.side == TradeSide.BUY) R.string.market_trade_bought else R.string.market_trade_sold)
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = if (receipt) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface) {
        Column(Modifier.clickable(role = Role.Button, onClick = open).testTag("transaction_${trade.id}")
            .padding(if (receipt) 16.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$side · $symbol", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (receipt) Text(stringResource(R.string.market_trade_record), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge)
            Text(marketDateText(trade.timestamp), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.clarity_screen_trade_units_summary, decimalText(trade.quantity), moneyText(trade.unitPrice)),
                style = MaterialTheme.typography.bodyMedium.clarityNumbers())
            Text(stringResource(R.string.feature_fee_value, moneyText(trade.fee)), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(if (trade.side == TradeSide.BUY) R.string.clarity_screen_trade_total_buy
                else R.string.clarity_screen_trade_total_sell, moneyText(total)),
                style = MaterialTheme.typography.titleMedium.clarityNumbers())
            trade.realizedGain?.let {
                PriceMove(it.amount, stringResource(R.string.feature_realized, signed(it.amount, moneyText(it))))
            }
        }
    }
}

private fun tradeSymbol(id: String, currency: String): String =
    if (id.substringAfterLast(':') == currency) id.substringAfter(':').replace(':', '/') else id.substringAfterLast(':')

internal fun tradeTotal(side: TradeSide, quantity: String, price: Money, fee: Money): Money {
    val gross = quantity.toBigDecimal() * price.amount.toBigDecimal()
    val total = if (side == TradeSide.BUY) gross + fee.amount.toBigDecimal() else gross - fee.amount.toBigDecimal()
    return Money(total.toPlainString(), price.currency)
}

internal fun sideLabel(side: TradeSide): Int =
    if (side == TradeSide.BUY) R.string.feature_buy else R.string.feature_sell

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun TradeScreen(
    id: String, side: TradeSide, state: FeatureState, model: FeatureViewModel, back: () -> Unit,
    range: ChartRange, ask: () -> Unit, done: (UUID) -> Unit,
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
    var priceInitialized by rememberSaveable(id, side) { mutableStateOf(false) }
    var fee by rememberSaveable(id, side) { mutableStateOf("") }
    var scheduledAt by rememberSaveable(id, side) { mutableStateOf<String?>(null) }
    var showErrors by rememberSaveable(id, side) { mutableStateOf(false) }
    var reviewing by rememberSaveable(id, side) { mutableStateOf(false) }
    var requestId by rememberSaveable(id, side) { mutableStateOf(UUID.randomUUID().toString()) }
    var showAdvice by rememberSaveable(id, side) { mutableStateOf(false) }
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
            TextButton(onClick = { focus.clearFocus(); showAdvice = true }, enabled = !state.busy,
                modifier = Modifier.testTag("trade_recommendations")) {
                Text(stringResource(R.string.advice_pretrade))
            }
            if (retrying != null) {
                FeatureCard { TradeSummary(retrying) }
                FeatureButton(R.string.feature_retry, "trade_retry", !state.busy) { model.submitTrade(retrying, done) }
            } else ResultBlock(result, { model.instrument(id, true) }) { (instrument, quote) ->
                val availableQuote = quote.value
                val marketPrice = availableQuote?.price?.takeIf {
                    it.currency == instrument.currency && availableQuote.source.freshness !in
                        listOf(FreshnessStatus.STALE, FreshnessStatus.UNAVAILABLE)
                }
                LaunchedEffect(marketPrice) {
                    if (!priceInitialized && marketPrice != null) {
                        price = decimalText(marketPrice.amount)
                        priceInitialized = true
                    }
                }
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
                        priceInitialized = true
                        price = it
                        requestId = UUID.randomUUID().toString()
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
                    TradeTime(tradeTime, enabled) {
                        scheduledAt = it?.toString()
                        requestId = UUID.randomUUID().toString()
                    }
                    request?.let {
                        val total = tradeTotal(side, it.quantity, it.unitPrice, it.fee)
                        Text(stringResource(if (side == TradeSide.SELL) R.string.clarity_screen_trade_total_sell
                            else R.string.clarity_screen_trade_total_buy, moneyText(total)),
                            Modifier.testTag("trade_total"), style = MaterialTheme.typography.titleMedium.clarityNumbers())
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
    if (showAdvice) {
        LaunchedEffect(id, range) { model.refreshInstrumentChart(ChartKey(id, range)) }
        InstrumentRecommendationPanel(id, range, state, { showAdvice = false }, {
            showAdvice = false
            ask()
        }, side, retrying?.quantity ?: quantity)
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
        shape = MaterialTheme.shapes.small,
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
        tradeSymbol(request.instrumentId, request.unitPrice.currency)), style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(R.string.clarity_screen_trade_units_summary, decimalText(request.quantity), moneyText(request.unitPrice)),
        style = MaterialTheme.typography.bodyLarge.clarityNumbers(),
    )
    Text(stringResource(R.string.feature_fee_value, moneyText(request.fee)), style = MaterialTheme.typography.bodyMedium.clarityNumbers())
    val total = tradeTotal(request.side, request.quantity, request.unitPrice, request.fee)
    Text(
        stringResource(
            if (request.side == TradeSide.BUY) R.string.clarity_screen_trade_total_buy else R.string.clarity_screen_trade_total_sell,
            moneyText(total),
        ),
        style = MaterialTheme.typography.titleMedium.clarityNumbers(),
    )
    Text(stringResource(R.string.clarity_screen_trade_time_value,
        request.executedAt?.let(::dateText) ?: stringResource(R.string.clarity_screen_trade_time_save)))
}
