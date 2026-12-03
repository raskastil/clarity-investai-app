package ru.clarity.backend.portfolio.full

import ru.clarity.api.models.DataSource
import ru.clarity.api.models.FxEvidence
import ru.clarity.api.models.Instrument
import ru.clarity.api.models.Quote
import java.math.BigDecimal
import java.time.LocalDate

data class EligibleInstrument(val instrument: Instrument, val quantityIncrement: BigDecimal) {
    init {
        require(quantityIncrement.signum() > 0 && quantityIncrement.stripTrailingZeros().scale() <= 8)
    }
}

class PortfolioMarket(
    val eligibleInstrument: (syntheticDataset: Boolean, id: String) -> EligibleInstrument?,
    val quote: (syntheticDataset: Boolean, id: String) -> Quote?,
    val datedFx: (syntheticDataset: Boolean, from: String, to: String, date: LocalDate) -> FxEvidence?,
    val source: (syntheticDataset: Boolean) -> DataSource,
    val supportedBases: (syntheticDataset: Boolean) -> Set<String> = { setOf("RUB", "USD") },
)
