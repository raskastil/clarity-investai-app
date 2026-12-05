package ru.investnavigator.app.feature

internal enum class InvestingExperience(val suggestedMode: ExperienceMode) {
    NONE(ExperienceMode.BEGINNER),
    UNDER_ONE_YEAR(ExperienceMode.BEGINNER),
    OVER_ONE_YEAR(ExperienceMode.PRO),
}

internal enum class SetupStage { EXPERIENCE, MODE, RISK, PREFERENCES, ACCESS }

internal data class SetupDraft(
    val stage: SetupStage = SetupStage.EXPERIENCE,
    val experience: InvestingExperience? = null,
    val modeOverride: ExperienceMode? = null,
    val risk: RiskProfile.Level? = null,
    val currency: String = "RUB",
    val interests: Set<String> = emptySet(),
) {
    val mode: ExperienceMode
        get() = modeOverride ?: experience?.suggestedMode ?: ExperienceMode.BEGINNER
}

internal data class SetupRetake(
    val experience: InvestingExperience?,
    val risk: RiskProfile.Level?,
    val mode: ExperienceMode,
    val theme: ThemePreference,
)

internal fun FeatureState.setupRetake(): SetupRetake {
    val owner = checkNotNull(profile)
    return SetupRetake(
        experience = owner.experience ?: settings.experience,
        risk = risk.value?.level ?: settings.selectedRisk,
        mode = owner.mode,
        theme = owner.theme ?: ThemePreference.SYSTEM,
    )
}

internal enum class ProfileAvatar { INITIAL, LEAF, SPARK }

internal val setupMarketIds = setOf("MOEX", "SPB", "NASDAQ", "NYSE", "CRYPTO", "FOREX")

internal fun Set<String>.forCatalog(markets: List<Market>): Set<String> = flatMapTo(mutableSetOf()) { id ->
    when (id) {
        "CRYPTO" -> listOf(id) + markets.map { it.id }.filter { it == "DEMOCRYPTO" || it == "KRAKEN" }
        else -> listOf(id)
    }
}

internal val setupCurrencies = listOf("RUB", "USD", "EUR")
// Mirrors the current portfolio contract's accepted base currencies.
internal val portfolioBaseCurrencies = setOf("RUB", "USD")

internal fun supportedSetupCurrencies(markets: List<Market>, instruments: List<Instrument>, demo: Boolean): Set<String> {
    if (markets.none { it.capabilities?.fx == true }) return setOf("RUB")
    // The demo uses its own fixed rates, which are attached to catalog instruments.
    return if (demo) instruments.map { it.currency }.filterTo(mutableSetOf("RUB")) { it in portfolioBaseCurrencies }
    else portfolioBaseCurrencies
}
