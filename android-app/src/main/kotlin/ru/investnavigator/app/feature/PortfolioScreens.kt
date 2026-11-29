package ru.investnavigator.app.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.UUID
import ru.investnavigator.api.models.*
import ru.investnavigator.app.R

@Composable
internal fun PortfolioScreen(
    state: FeatureState, model: FeatureViewModel, instrument: (String) -> Unit, history: () -> Unit,
    resumeTrade: (String, TradeSide) -> Unit, ask: () -> Unit,
) {
    val profile = checkNotNull(state.profile)
    LaunchedEffect(profile.id) { model.portfolio() }
    FeatureColumn(R.string.feature_main_portfolio, "portfolio_screen") {
        Text(stringResource(if (profile.demo) R.string.feature_demo_label else R.string.feature_account_label))
        ActionStatus(state)
        state.pendingTrade?.let { request ->
            FeatureButton(R.string.feature_pending_trade, "portfolio_pending_trade", !state.busy) {
                resumeTrade(request.instrumentId, request.side)
            }
        }
        ResultBlock(state.portfolio, { model.portfolio(true) }) { (overview, positions) ->
            FeatureCard(colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )) {
                Text(stringResource(R.string.feature_open_value))
                Text(moneyText(overview.openValue), Modifier.testTag("portfolio_value"),
                    style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.feature_unrealized,
                    signed(overview.unrealizedGain.amount, moneyText(overview.unrealizedGain)),
                    signed(overview.unrealizedPercent, decimalText(overview.unrealizedPercent))))
                Text(stringResource(R.string.feature_cost_basis, moneyText(overview.costBasis)))
                Text(stringResource(R.string.feature_realized,
                    signed(overview.realizedGain.amount, moneyText(overview.realizedGain))))
                overview.coverage?.let { coverage ->
                    Text(stringResource(R.string.feature_coverage, coverage.pricedPositions, coverage.totalPositions))
                }
                SourceLine(overview.source)
            }
            if (overview.allocation.isNotEmpty()) FeatureCard {
                SectionTitle(R.string.feature_allocation)
                AllocationRing(overview.allocation)
                overview.allocation.forEach { row ->
                    Text(
                        stringResource(R.string.feature_allocation_part, stringResource(kindLabel(row.kind)), decimalText(row.percent)),
                        Modifier.testTag("allocation_${row.kind.name.lowercase()}"),
                    )
                }
            }
            overview.insights.orEmpty().forEach { insight ->
                FeatureCard {
                    Text(insight.text, Modifier.testTag("insight_${insight.code}"))
                    TextButton(onClick = ask, enabled = !state.busy) { Text(stringResource(R.string.feature_ask_assistant)) }
                }
            }
            SectionTitle(R.string.feature_holdings)
            if (positions.isEmpty()) Text(stringResource(R.string.feature_no_holdings))
            positions.forEach { position ->
                key(position.instrument.id) {
                    OutlinedCard(onClick = { instrument(position.instrument.id) },
                        modifier = Modifier.fillMaxWidth().testTag("holding_${position.instrument.id}")) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(position.instrument.name, style = MaterialTheme.typography.titleMedium)
                            val value = when (position.valuationStatus) {
                                Position.ValuationStatus.MISSING_QUOTE -> stringResource(R.string.feature_valuation_missing_quote)
                                Position.ValuationStatus.MISSING_VALUATION_FX -> stringResource(R.string.feature_valuation_missing_fx)
                                else -> moneyText(position.value)
                            }
                            Text(stringResource(R.string.feature_holding_summary, position.instrument.symbol,
                                decimalText(position.quantity), value))
                            if (position.costBasisAvailable == false) {
                                Text(stringResource(R.string.feature_valuation_missing_cost))
                            }
                            position.fxEvidence?.let { SourceLine(it.source) }
                        }
                    }
                }
            }
        }
        FeatureButton(R.string.feature_ledger, "open_ledger", click = history)
        FeatureButton(R.string.feature_ask_assistant, "ask_portfolio", !state.busy, ask)
    }
}

@Composable
private fun AllocationRing(allocation: List<Allocation>) {
    val colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(116.dp).clearAndSetSemantics {}) {
            val stroke = 15.dp.toPx()
            val diameter = size.width - stroke
            var phase = -90f
            allocation.forEach { part ->
                val arc = (part.percent.toFloatOrNull() ?: 0f).coerceIn(0f, 100f) * 3.6f
                drawArc(colors[part.kind.ordinal], phase, arc, useCenter = false,
                    topLeft = Offset(stroke / 2, stroke / 2), size = Size(diameter, diameter), style = Stroke(stroke))
                phase += arc
            }
        }
    }
}

@Composable
internal fun LedgerScreen(
    selected: UUID?, state: FeatureState, model: FeatureViewModel, back: () -> Unit, instrument: (String) -> Unit,
) {
    LaunchedEffect(state.profile?.id) { model.ledger() }
    FeatureColumn(R.string.feature_ledger, "ledger_screen", back) {
        ResultBlock(state.ledger, { model.ledger(true) }) { transactions ->
            val selectedTrade = transactions.firstOrNull { it.id == selected }
            if (selectedTrade != null) {
                Text(stringResource(R.string.feature_trade_success), Modifier.testTag("trade_success"))
            } else if (selected != null && !state.ledger.loading) {
                Text(stringResource(R.string.feature_transaction_missing))
                TextButton(onClick = { model.ledger(true) }) { Text(stringResource(R.string.feature_retry)) }
            }
            if (transactions.isEmpty()) Text(stringResource(R.string.feature_no_transactions))
            val sorted = transactions.sortedByDescending { it.timestamp }
            val rows = if (selectedTrade == null) sorted else listOf(selectedTrade) + sorted.filter { it.id != selected }
            rows.forEach { trade ->
                key(trade.id) {
                    OutlinedCard(
                        onClick = { instrument(trade.instrumentId) },
                        modifier = Modifier.fillMaxWidth().testTag("transaction_${trade.id}"),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(stringResource(R.string.feature_transaction_title, stringResource(sideLabel(trade.side)),
                                trade.instrumentId.substringAfterLast(':')), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.feature_transaction_details, decimalText(trade.quantity), moneyText(trade.unitPrice)))
                            Text(stringResource(R.string.feature_fee_value, moneyText(trade.fee)))
                            Text(dateText(trade.timestamp))
                            trade.realizedGain?.let { Text(stringResource(R.string.feature_realized, moneyText(it))) }
                        }
                    }
                }
            }
        }
    }
}

internal fun sideLabel(side: TradeSide): Int =
    if (side == TradeSide.BUY) R.string.feature_buy else R.string.feature_sell

@Composable
internal fun TradeScreen(
    id: String, side: TradeSide, state: FeatureState, model: FeatureViewModel, back: () -> Unit, done: (UUID) -> Unit,
) {
    LaunchedEffect(id) {
        model.instrument(id)
        if (side == TradeSide.SELL) model.portfolio()
    }
    val result = state.instruments[id] ?: ResultState()
    val pending = state.pendingTrade
    val retrying = pending?.takeIf { it.instrumentId == id && it.side == side }
    var quantity by rememberSaveable(id, side) { mutableStateOf("") }
    var price by rememberSaveable(id, side) { mutableStateOf("") }
    var fee by rememberSaveable(id, side) { mutableStateOf("") }
    var showErrors by rememberSaveable(id, side) { mutableStateOf(false) }
    var confirm by rememberSaveable(id, side) { mutableStateOf(false) }
    var requestId by rememberSaveable(id, side) { mutableStateOf(UUID.randomUUID().toString()) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current

    FeatureColumn(sideLabel(side), "trade_screen", back) {
        ActionStatus(state)
        if (pending != null && retrying == null) {
            Text(stringResource(R.string.feature_pending_elsewhere))
        }
        ResultBlock(result, { model.instrument(id, true) }) { (instrument, quote) ->
            Text(stringResource(R.string.feature_instrument_title, instrument.symbol, instrument.name))
            Text(stringResource(R.string.feature_educational_trade))
            instrument.quantityIncrement?.let { step ->
                Text(stringResource(R.string.feature_quantity_step, decimalText(step)))
            }
            val owned = state.portfolio.value?.positions?.firstOrNull { it.instrument.id == id }?.quantity
                ?: "0".takeIf { state.portfolio.value != null }
            if (side == TradeSide.SELL) {
                if (owned != null) Text(stringResource(R.string.feature_owned_quantity, decimalText(owned)))
                ErrorLine(state.portfolio.error) { model.portfolio(true) }
            }
            val enabled = !state.busy && pending == null
            val validation = validateTrade(instrument, side, TradeInput(quantity, price, fee), owned,
                UUID.fromString(requestId))
            if (retrying != null) {
                TradeSummary(retrying)
                FeatureButton(R.string.feature_retry, "trade_retry", !state.busy) { model.submitTrade(retrying, done) }
            } else {
                FeatureField(quantity, { quantity = it }, R.string.feature_quantity, "trade_quantity",
                    androidx.compose.ui.text.input.KeyboardType.Decimal, enabled = enabled,
                    error = validation.quantityError.takeIf { showErrors })
                FeatureField(price, { price = it }, R.string.feature_manual_price, "trade_price",
                    androidx.compose.ui.text.input.KeyboardType.Decimal, enabled = enabled,
                    error = validation.priceError.takeIf { showErrors })
                quote.value?.price?.let { marketPrice ->
                    TextButton(enabled = enabled && marketPrice.currency == instrument.currency,
                        modifier = Modifier.testTag("trade_use_quote"), onClick = { price = decimalText(marketPrice.amount) }) {
                        Text(stringResource(R.string.feature_use_quote, moneyText(marketPrice)))
                    }
                }
                FeatureField(fee, { fee = it }, R.string.feature_fee, "trade_fee",
                    androidx.compose.ui.text.input.KeyboardType.Decimal, enabled = enabled,
                    error = validation.feeError.takeIf { showErrors })
                FeatureButton(R.string.feature_review_trade, "trade_review", enabled) {
                    focus.clearFocus()
                    showErrors = true
                    if (validation.request != null) confirm = true
                }
            }
            val request = validation.request
            if (confirm && request != null && pending == null) {
                AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text(stringResource(R.string.feature_review_trade)) },
                    text = { Column { TradeSummary(request) } },
                    dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.feature_cancel)) } },
                    confirmButton = {
                        TextButton(onClick = {
                            confirm = false
                            model.submitTrade(request, done)
                            requestId = UUID.randomUUID().toString()
                        }, modifier = Modifier.testTag("trade_confirm")) {
                            Text(stringResource(if (side == TradeSide.BUY) R.string.feature_record_buy else R.string.feature_record_sell))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TradeSummary(request: TransactionRequest) {
    Text(stringResource(R.string.feature_transaction_title, stringResource(sideLabel(request.side)),
        request.instrumentId.substringAfterLast(':')))
    Text(stringResource(R.string.feature_transaction_details, decimalText(request.quantity), moneyText(request.unitPrice)))
    Text(stringResource(R.string.feature_fee_value, moneyText(request.fee)))
}
