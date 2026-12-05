package ru.investnavigator.backend.portfolio.full

import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import io.ktor.http.HttpStatusCode
import ru.investnavigator.api.models.Allocation
import ru.investnavigator.api.models.ChangePeriod
import ru.investnavigator.api.models.DataSource as MarketSource
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.InstrumentKind
import ru.investnavigator.api.models.Money
import ru.investnavigator.api.models.Overview
import ru.investnavigator.api.models.PortfolioCoverage
import ru.investnavigator.api.models.PortfolioInsight
import ru.investnavigator.api.models.Position
import ru.investnavigator.api.models.SourceKind
import ru.investnavigator.api.models.TradeSide
import ru.investnavigator.api.models.Transaction
import ru.investnavigator.api.models.TransactionRequest
import ru.investnavigator.backend.auth.full.AccountFault
import ru.investnavigator.backend.auth.full.CurrentOwner
import ru.investnavigator.backend.auth.full.accountJson
import ru.investnavigator.backend.auth.full.conflict
import ru.investnavigator.backend.auth.full.instant
import ru.investnavigator.backend.auth.full.invalid
import ru.investnavigator.backend.auth.full.ownerLock
import ru.investnavigator.backend.auth.full.query
import ru.investnavigator.backend.auth.full.transaction
import ru.investnavigator.backend.auth.full.unauthorized
import ru.investnavigator.backend.auth.full.update
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.sql.Connection
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset.UTC
import java.time.temporal.ChronoUnit.MICROS
import java.util.HexFormat
import java.util.UUID
import javax.sql.DataSource

internal data class PortfolioValuation(val overview: Overview, val pricedPositions: Map<String, Money>)

internal class PortfolioStore(
    private val dataSource: DataSource,
    private val market: PortfolioMarket,
    private val clock: Clock,
    private val resetAssistantHistory: (Connection, UUID) -> Unit,
) {
    fun seed(db: Connection, ownerId: UUID) {
        db.update(
            """
            INSERT INTO portfolio_position (owner_id, instrument_id, quantity, cost_basis_rub)
            SELECT ?, instrument_id, quantity, cost_basis_rub FROM demo_position_seed
            """.trimIndent(),
            ownerId,
        )
        db.update(
            """
            INSERT INTO portfolio_transaction
                (owner_id, id, instrument_id, side, quantity, unit_price, fee, currency, executed_at, recorded_at, trade_fx)
            SELECT ?, seed.transaction_id, seed.instrument_id, 'BUY', seed.quantity, seed.unit_price, 0,
                i.currency, seed.acquired_at, seed.acquired_at,
                CASE WHEN i.currency = 'RUB' THEN '{}'::jsonb ELSE
                    jsonb_build_object('RUB', jsonb_build_object(
                        'fromCurrency', i.currency, 'toCurrency', 'RUB', 'rate', i.fx_to_rub::text,
                        'source', jsonb_build_object(
                            'kind', 'SYNTHETIC', 'name', 'Учебные курсы Clarity',
                            'timestamp', to_char(seed.acquired_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                            'freshness', 'SNAPSHOT'
                        )
                    ))
                END
            FROM demo_position_seed AS seed JOIN instrument AS i ON i.id = seed.instrument_id
            """.trimIndent(),
            ownerId,
        )
    }

    fun reset(owner: CurrentOwner) {
        if (!owner.demo) unauthorized()
        dataSource.transaction { db ->
            db.ownerLock(owner.id)
            db.update("DELETE FROM portfolio_transaction WHERE owner_id = ?", owner.id)
            db.update("DELETE FROM portfolio_position WHERE owner_id = ?", owner.id)
            db.update("DELETE FROM chat_turn WHERE owner_id = ?", owner.id)
            resetAssistantHistory(db, owner.id)
            seed(db, owner.id)
        }
    }

    fun create(owner: CurrentOwner, request: TransactionRequest): Transaction = dataSource.transaction { db ->
        db.ownerLock(owner.id)
        val fingerprint = fingerprint(request)
        db.query(
            "SELECT request_fingerprint, original_response FROM portfolio_transaction WHERE owner_id = ? AND id = ?",
            owner.id, request.id,
        ) {
            if (!it.next()) return@query null
            if (it.getString("request_fingerprint") != fingerprint) {
                conflict("Ключ уже использован для другого запроса.")
            }
            accountJson.fromJson(it.getString("original_response"), Transaction::class.java)
        }?.let { return@transaction it }

        val eligible = market.eligibleInstrument(owner.syntheticDataset, request.instrumentId)
            ?: throw AccountFault(HttpStatusCode.NotFound, "not_found", "Инструмент не найден.")
        val instrument = eligible.instrument
        if (request.unitPrice.currency != instrument.currency || request.fee.currency != instrument.currency) {
            invalid("Цена и комиссия должны быть в валюте инструмента.")
        }
        val quantity = request.quantity.toBigDecimal()
        if (quantity.remainder(eligible.quantityIncrement).signum() != 0) {
            invalid("Количество должно соответствовать шагу инструмента.")
        }
        val now = clock.instant()
        val executedAt = request.executedAt?.toInstant() ?: now
        if (executedAt > now) invalid("Время сделки должно быть в прошлом.")
        val entries = readEntries(db, owner.id, request.instrumentId)
        if (entries.lastOrNull()?.let { executedAt < it.executedAt } == true) {
            conflict("Сделка датирована раньше последней сделки по этому инструменту.")
        }
        val base = readBase(db, owner.id)
        val ledger = LedgerProjection(market, owner.syntheticDataset, base)
        entries.forEach(ledger::apply)
        val available = ledger.holdings[request.instrumentId]?.quantity ?: BigDecimal.ZERO
        if (request.side == TradeSide.SELL && quantity > available) {
            conflict("Недостаточно единиц инструмента для продажи.")
        }
        val tradeFx = (market.supportedBases(owner.syntheticDataset) + base)
            .filter { it != instrument.currency }
            .mapNotNull { target ->
                val evidence = ledger.lookup(instrument.currency, target, executedAt.atOffset(UTC).toLocalDate())?.evidence
                evidence?.let { target to it }
            }.toMap()
        val entry = LedgerEntry(request, instrument, executedAt, now.truncatedTo(MICROS), tradeFx)
        if (ledger.historical(entry) == null) throw AccountFault(HttpStatusCode.UnprocessableEntity, "missing_fx", "Нет курса на дату сделки.")
        val transaction = ledger.apply(entry)
        if (request.side == TradeSide.SELL && transaction.realizedGain == null) {
            throw AccountFault(HttpStatusCode.UnprocessableEntity, "missing_fx", "Нет курса для расчёта стоимости покупки.")
        }
        persist(db, owner.id, entry, fingerprint, transaction)
        transaction
    }

    fun transactions(owner: CurrentOwner): List<Transaction> {
        val (base, entries) = readSnapshot(owner.id)
        val valuation = LedgerProjection(market, owner.syntheticDataset, base)
        return entries.map(valuation::apply).asReversed()
    }

    fun overview(owner: CurrentOwner): Overview = valuation(owner).overview

    fun valuation(owner: CurrentOwner): PortfolioValuation {
        val (base, projection) = project(owner)
        val positions = positions(owner.syntheticDataset, base, projection)
        val priced = positions.filter { it.value != null }
        val comparable = priced.filter { it.cost != null }
        val knownCost = positions.mapNotNull { it.cost }.fold(BigDecimal.ZERO, BigDecimal::add)
        val coveredCost = comparable.sumOf { requireNotNull(it.cost) }
        val marketValue = priced.sumOf { requireNotNull(it.value) }
        val gain = comparable.sumOf { requireNotNull(it.value) } - coveredCost
        // Use the same holdings at both marks so purchases and sales do not count as market movement.
        val daily = if (positions.isNotEmpty() && positions.all { it.reference != null }) {
            MarketMovement(marketValue, positions.sumOf { requireNotNull(it.reference).value })
        } else null
        val allocation = if (marketValue.signum() == 0) emptyList() else priced
            .groupBy { it.holding.instrument.kind }
            .map { (kind, group) -> Allocation(kind, percent(group.sumOf { requireNotNull(it.value) }, marketValue)) }
            .sortedBy { it.kind.name }
        val insights = buildList {
            val missingQuotes = positions.count { it.status == ValuationStatus.MISSING_QUOTE }
            val missingMarkFx = positions.count { it.status == ValuationStatus.MISSING_VALUATION_FX }
            val missingCosts = positions.count { it.cost == null }
            if (missingQuotes > 0) add(PortfolioInsight("missing_quote", "Нет котировок для позиций: $missingQuotes."))
            if (missingMarkFx > 0) add(PortfolioInsight("missing_valuation_fx", "Нет курса для оценки позиций: $missingMarkFx."))
            if (missingCosts > 0) add(PortfolioInsight("missing_historical_fx", "Нет исторического курса для позиций: $missingCosts."))
            if (projection.uncoveredSales > 0) {
                add(PortfolioInsight("missing_realized_fx", "Не рассчитан результат продаж: ${projection.uncoveredSales}."))
            }
        }
        val source = if (owner.syntheticDataset || priced.isEmpty()) {
            market.source(owner.syntheticDataset)
        } else {
            priced.flatMap { it.sources }
                .minWith(compareBy({ -freshnessSeverity(it.freshness) }, { it.timestamp }))
        }
        val overview = Overview(
            openValue = marketValue.money(base),
            costBasis = knownCost.money(base),
            unrealizedGain = gain.money(base),
            unrealizedPercent = percent(gain, coveredCost),
            realizedGain = projection.realized.money(base),
            allocation = allocation,
            source = source,
            coverage = PortfolioCoverage(priced.size, positions.size),
            insights = insights,
            previousOpenValue = daily?.previous?.money(base),
            dailyGain = daily?.gain?.money(base),
            dailyPercent = daily?.let { percent(it.gain, it.previous) },
            dailyBasis = daily?.let { Overview.DailyBasis.DEMO_REFERENCE },
        )
        return PortfolioValuation(
            overview,
            priced.associate { it.holding.instrument.id to requireNotNull(it.value).money(base) },
        )
    }

    fun positions(owner: CurrentOwner): List<JsonObject> {
        val (base, projection) = project(owner)
        return positions(owner.syntheticDataset, base, projection).map { it.wire(base) }
    }

    private fun project(owner: CurrentOwner): Pair<String, LedgerProjection> {
        val (base, entries) = readSnapshot(owner.id)
        val projection = LedgerProjection(market, owner.syntheticDataset, base)
        entries.forEach(projection::apply)
        return base to projection
    }

    private fun positions(syntheticDataset: Boolean, base: String, projection: LedgerProjection): List<MarkedPosition> =
        projection.holdings.values.filter { it.quantity.signum() > 0 }.map { holding ->
            val quote = market.quote(syntheticDataset, holding.instrument.id)
            val price = quote?.price?.takeIf { quote.instrumentId == holding.instrument.id }
                ?.positiveAmountIn(holding.instrument.currency)
            val quoteDate = quote?.source?.timestamp?.atZoneSameInstant(UTC)?.toLocalDate()
            val conversion = if (price != null && quoteDate != null) {
                projection.lookup(holding.instrument.currency, base, quoteDate)
            } else null
            val value = if (price != null) conversion?.apply(holding.quantity.multiply(price)) else null
            val period = quote?.changePeriod
            val reference = if (syntheticDataset && value != null && quoteDate != null &&
                quote?.source?.kind == SourceKind.SYNTHETIC && period != null
            ) {
                // Every reference in the fixed demo snapshot is dated one day before the mark.
                val previousPrice = quote.previousClose?.positiveAmountIn(holding.instrument.currency)
                previousPrice?.let {
                    projection.lookup(holding.instrument.currency, base, quoteDate.minusDays(1))
                        ?.apply(holding.quantity.multiply(it))
                        ?.let { ReferenceMark(it, period) }
                }
            } else null
            val status = when {
                price == null -> ValuationStatus.MISSING_QUOTE
                conversion == null -> ValuationStatus.MISSING_VALUATION_FX
                holding.cost == null -> ValuationStatus.MISSING_HISTORICAL_FX
                else -> ValuationStatus.PRICED
            }
            MarkedPosition(holding, holding.cost, value, reference, conversion, status, quote?.source)
        }

    private fun readSnapshot(ownerId: UUID): Pair<String, List<LedgerEntry>> = dataSource.transaction { db ->
        db.transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ
        readBase(db, ownerId) to readEntries(db, ownerId)
    }

    private fun readBase(db: Connection, ownerId: UUID): String =
        db.query("SELECT base_currency FROM demo_owner WHERE id = ?", ownerId) {
            if (!it.next()) unauthorized()
            it.getString(1)
        }

    private fun readEntries(db: Connection, ownerId: UUID, instrumentId: String? = null): List<LedgerEntry> {
        val parameters = if (instrumentId == null) arrayOf(ownerId) else arrayOf<Any>(ownerId, instrumentId)
        val instrumentFilter = if (instrumentId == null) "" else "AND t.instrument_id = ?"
        return db.query(
            """
            SELECT t.*, i.symbol, i.name, i.market_id, i.kind, i.currency AS instrument_currency
            FROM portfolio_transaction AS t JOIN portfolio_ledger_instrument AS i ON i.id = t.instrument_id
            WHERE t.owner_id = ? $instrumentFilter
            ORDER BY t.executed_at, t.executed_submicro, t.ledger_order
            """.trimIndent(),
            *parameters,
        ) { rows -> buildList { while (rows.next()) add(readEntry(rows)) } }
    }

    internal fun readEntry(row: ResultSet): LedgerEntry {
        val id = row.getString("instrument_id")
        val currency = row.getString("currency")
        val instrument = Instrument(
            id, row.getString("symbol"), row.getString("name"), row.getString("market_id"),
            InstrumentKind.valueOf(row.getString("kind")), row.getString("instrument_currency"),
        )
        val request = TransactionRequest(
            row.getObject("id", UUID::class.java), id, TradeSide.valueOf(row.getString("side")),
            row.getBigDecimal("quantity").decimal(), Money(row.getBigDecimal("unit_price").decimal(), currency),
            Money(row.getBigDecimal("fee").decimal(), currency),
        )
        return LedgerEntry(
            request, instrument, requireNotNull(row.instant("executed_at")).plusNanos(row.getLong("executed_submicro")),
            requireNotNull(row.instant("recorded_at")), accountJson.fromJson(row.getString("trade_fx"), fxMapType),
        )
    }

    private fun persist(db: Connection, ownerId: UUID, entry: LedgerEntry, fingerprint: String, wire: Transaction) {
        val instrument = entry.instrument
        db.update(
            """
            INSERT INTO portfolio_ledger_instrument (id, market_id, symbol, name, kind, currency)
            VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING
            """.trimIndent(),
            instrument.id, instrument.marketId, instrument.symbol, instrument.name, instrument.kind.name, instrument.currency,
        )
        val request = entry.request
        db.update(
            """
            INSERT INTO portfolio_transaction (
                owner_id, id, instrument_id, side, quantity, unit_price, fee, currency, executed_at, recorded_at,
                executed_submicro, request_fingerprint, original_response, trade_fx
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)
            """.trimIndent(),
            ownerId, request.id, instrument.id, request.side.name, entry.quantity,
            request.unitPrice.amount.toBigDecimal(), entry.fee, entry.currency,
            entry.executedAt.truncatedTo(MICROS), entry.recordedAt, entry.executedAt.nano % 1_000,
            fingerprint, accountJson.toJson(wire), accountJson.toJson(entry.tradeFx),
        )
    }

    private companion object {
        val fxMapType = object : TypeToken<Map<String, FxEvidence>>() {}.type

        fun fingerprint(request: TransactionRequest): String = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(accountJson.toJson(request).toByteArray(Charsets.UTF_8)),
        )
    }
}

private fun percent(amount: BigDecimal, total: BigDecimal): String =
    if (total.signum() == 0) "0.00" else amount.movePointRight(2).divide(total, 2, RoundingMode.HALF_EVEN).toPlainString()

private class MarketMovement(current: BigDecimal, val previous: BigDecimal) {
    val gain: BigDecimal = current - previous
}

private data class ReferenceMark(val value: BigDecimal, val basis: ChangePeriod)

private enum class ValuationStatus { PRICED, MISSING_QUOTE, MISSING_VALUATION_FX, MISSING_HISTORICAL_FX }

private class MarkedPosition(
    val holding: Holding,
    val cost: BigDecimal?,
    val value: BigDecimal?,
    val reference: ReferenceMark?,
    private val conversion: Conversion?,
    val status: ValuationStatus,
    quoteSource: MarketSource?,
) {
    val sources = listOfNotNull(quoteSource, conversion?.evidence?.source)

    fun wire(base: String): JsonObject {
        val daily = if (value != null && reference != null) MarketMovement(value, reference.value) else null
        val position = Position(
            instrument = holding.instrument,
            quantity = holding.quantity.decimal(),
            costBasis = (cost ?: BigDecimal.ZERO).money(base),
            value = (value ?: BigDecimal.ZERO).money(base),
            fxToBase = conversion?.rate?.decimal() ?: "0",
            fxEvidence = conversion?.evidence,
            dailyGain = daily?.gain?.money(base),
            dailyPercent = daily?.let { percent(it.gain, it.previous) },
            dailyBasis = reference?.basis,
        )
        return accountJson.toJsonTree(position).asJsonObject.apply {
            if (status != ValuationStatus.PRICED) addProperty("valuationStatus", status.name)
            if (cost == null) addProperty("costBasisAvailable", false)
        }
    }
}

private fun Money.positiveAmountIn(currency: String): BigDecimal? = amount.toBigDecimalOrNull()?.takeIf {
    this.currency == currency && it.signum() > 0
}

private fun freshnessSeverity(freshness: FreshnessStatus?): Int = when (freshness) {
    FreshnessStatus.FRESH, FreshnessStatus.SNAPSHOT -> 0
    FreshnessStatus.DELAYED -> 1
    FreshnessStatus.STALE -> 2
    FreshnessStatus.UNAVAILABLE, null -> 3
}

private class LedgerProjection(
    private val market: PortfolioMarket,
    private val syntheticDataset: Boolean,
    private val base: String,
) {
    val holdings = sortedMapOf<String, Holding>()
    var realized: BigDecimal = BigDecimal.ZERO
        private set
    var uncoveredSales: Int = 0
        private set
    private val conversions = mutableMapOf<FxKey, Conversion?>()

    fun lookup(from: String, to: String, date: LocalDate): Conversion? {
        if (from == to) return Conversion.identity
        val key = FxKey(from, to, date)
        if (!conversions.containsKey(key)) {
            conversions[key] = Conversion.forEvidence(from, to, market.datedFx(syntheticDataset, from, to, date))
        }
        return conversions[key]
    }

    fun historical(entry: LedgerEntry): Conversion? {
        val stored = entry.tradeFx[base] ?: entry.tradeFx.values.firstOrNull {
            it.fromCurrency == base && it.toCurrency == entry.currency
        }
        return Conversion.forEvidence(entry.currency, base, stored)
            ?: lookup(entry.currency, base, entry.executedAt.atOffset(UTC).toLocalDate())
    }

    fun apply(entry: LedgerEntry): Transaction {
        val holding = holdings.getOrPut(entry.instrument.id) { Holding(entry.instrument) }
        val conversion = historical(entry)
        val gain = holding.apply(entry, conversion)
        if (!entry.buying) {
            if (gain == null) uncoveredSales++ else realized += gain
        }
        return entry.wire(base, gain, conversion?.evidence)
    }

    private data class FxKey(val from: String, val to: String, val date: LocalDate)
}
