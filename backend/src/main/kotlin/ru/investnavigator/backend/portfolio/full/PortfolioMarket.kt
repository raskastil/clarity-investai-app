package ru.investnavigator.backend.portfolio.full

import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.FxEvidence
import ru.investnavigator.api.models.Instrument
import ru.investnavigator.api.models.Quote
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
