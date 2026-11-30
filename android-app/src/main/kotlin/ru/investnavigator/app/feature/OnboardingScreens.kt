package ru.investnavigator.app.feature

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.investnavigator.app.R

@Composable
internal fun OnboardingScreen(state: FeatureState, model: FeatureViewModel, dark: Boolean) {
    val draft = state.setup
    val stage = draft.stage
    var experience by rememberSaveable(stage) { mutableStateOf(draft.experience) }
    var modeOverride by rememberSaveable(stage) { mutableStateOf(draft.modeOverride) }
    var risk by rememberSaveable(stage) { mutableStateOf(draft.risk) }
    var currency by rememberSaveable(stage) { mutableStateOf(draft.currency) }
    var interests by rememberSaveable(stage) { mutableStateOf(ArrayList(draft.interests)) }
    val mode = modeOverride ?: experience?.suggestedMode ?: ExperienceMode.BEGINNER
    val back: () -> Unit = {
        if (!state.busy && stage != SetupStage.EXPERIENCE) {
            model.saveSetupDraft(draft.copy(
                stage = SetupStage.entries[stage.ordinal - 1],
                experience = experience, modeOverride = modeOverride, risk = risk,
                currency = currency, interests = interests.toSet(),
            ))
        }
    }
    BackHandler(stage != SetupStage.EXPERIENCE, back)
    ClarityTheme(mode, dark) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = ClaritySpacing.screen),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ClarityWordmark()
                if (stage != SetupStage.EXPERIENCE) {
                    TextButton(
                        onClick = back, enabled = !state.busy,
                        modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("navigate_back"),
                    ) {
                        Text(stringResource(R.string.feature_back))
                    }
                }
            }
            val progress by animateFloatAsState(
                (stage.ordinal + 1f) / SetupStage.entries.size, spring(stiffness = 500f),
                label = "onboarding progress",
            )
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth())
            AnimatedContent(
                targetState = stage, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f),
                transitionSpec = {
                    val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (fadeIn(tween(225)) + slideInHorizontally(tween(225)) { direction * it / 16 })
                        .togetherWith(fadeOut(tween(160)) + slideOutHorizontally(tween(225)) { -direction * it / 16 })
                }, label = "onboarding step",
            ) { page ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 18.dp)
                        .testTag("setup_${page.name.lowercase()}"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (page) {
                        SetupStage.EXPERIENCE -> {
                            SectionTitle(R.string.feature_onboarding_experience)
                            ExperienceChoices(experience, !state.busy) {
                                experience = it
                                modeOverride = null
                            }
                            experience?.let {
                                Text(stringResource(R.string.feature_suggested_mode, stringResource(modeLabel(it.suggestedMode))),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            ModePicker(mode, !state.busy) { modeOverride = it.takeUnless { value -> value == experience?.suggestedMode } }
                            PortfolioPreview(mode)
                        }
                        SetupStage.RISK -> {
                            SectionTitle(R.string.feature_risk_title)
                            Text(stringResource(R.string.feature_choose_risk))
                            RiskChoices(risk, !state.busy) { risk = it }
                        }
                        SetupStage.PREFERENCES -> {
                            SectionTitle(R.string.feature_preferences)
                            Text(stringResource(R.string.feature_base_currency), style = MaterialTheme.typography.titleMedium)
                            CurrencyChoices(currency, portfolioBaseCurrencies, !state.busy) { currency = it }
                            Text(stringResource(R.string.feature_setup_fx), style = MaterialTheme.typography.bodySmall)
                            SectionTitle(R.string.feature_interests)
                            MarketInterestChoices(interests.toSet(), !state.busy, null) {
                                interests = ArrayList(it)
                            }
                        }
                        SetupStage.ACCESS -> {
                            SectionTitle(R.string.feature_complete_setup)
                            Text(stringResource(modeLabel(draft.mode)))
                        }
                    }
                    ActionStatus(state)
                }
            }
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val next: (SetupDraft) -> Unit = {
                    if (state.profile != null && it.stage == SetupStage.ACCESS) model.finishSetup(it)
                    else model.saveSetupDraft(it)
                }
                val proceed = {
                    when (stage) {
                        SetupStage.EXPERIENCE -> next(draft.copy(stage = SetupStage.RISK, experience = experience, modeOverride = modeOverride))
                        SetupStage.RISK -> next(draft.copy(stage = SetupStage.PREFERENCES, risk = risk))
                        SetupStage.PREFERENCES -> next(draft.copy(stage = SetupStage.ACCESS, currency = currency, interests = interests.toSet()))
                        SetupStage.ACCESS -> model.finishSetup(draft)
                    }
                }
                FeatureButton(
                    if (stage == SetupStage.ACCESS) R.string.feature_retry else R.string.feature_continue,
                    "setup_continue", !state.busy && (stage != SetupStage.RISK || risk != null) &&
                        (stage != SetupStage.EXPERIENCE || experience != null), proceed,
                )
                if (stage == SetupStage.RISK || stage == SetupStage.EXPERIENCE) {
                    TextButton(
                        onClick = {
                            if (stage == SetupStage.RISK) next(draft.copy(stage = SetupStage.PREFERENCES, risk = null))
                            else next(draft.copy(stage = SetupStage.RISK, experience = null, modeOverride = modeOverride))
                        },
                        enabled = !state.busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(if (stage == SetupStage.RISK) "risk_skip" else "experience_skip"),
                    ) { Text(stringResource(R.string.feature_skip)) }
                }
            }
        }
    }
}

@Composable
internal fun SetupRetakeScreen(
    state: FeatureState, model: FeatureViewModel, cancel: () -> Unit, done: () -> Unit,
) {
    val owner = checkNotNull(state.profile)
    val current = state.setupRetake()
    var experience by rememberSaveable(owner.id) { mutableStateOf(current.experience) }
    var selectedRisk by rememberSaveable(owner.id) { mutableStateOf<RiskProfile.Level?>(null) }
    var mode by rememberSaveable(owner.id) { mutableStateOf(current.mode) }
    var theme by rememberSaveable(owner.id) { mutableStateOf(current.theme) }
    val draft = SetupRetake(experience, selectedRisk ?: current.risk, mode, theme)
    LaunchedEffect(owner.id) { model.risk() }
    BackHandler { if (!state.busy) cancel() }

    val dark = themeIsDark(theme)
    ClaritySystemBars(dark, restoreDark = themeIsDark(current.theme))
    ClarityTheme(mode, dark) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FeatureColumn(R.string.feature_retake_onboarding, "setup_retake", modifier = Modifier.weight(1f)) {
                    SectionTitle(R.string.feature_onboarding_experience)
                    ExperienceChoices(experience, !state.busy) {
                        if (it != experience) {
                            experience = it
                            mode = it.suggestedMode
                        }
                    }
                    SectionTitle(R.string.feature_risk_title)
                    Text(stringResource(R.string.feature_choose_risk))
                    if (state.risk.loading && draft.risk == null) LoadingMark()
                    ErrorLine(state.risk.error) { model.risk(true) }
                    RiskChoices(draft.risk, !state.busy) { selectedRisk = it }
                    SectionTitle(R.string.feature_setup_mode)
                    ModePicker(mode, !state.busy) { mode = it }
                    SectionTitle(R.string.feature_theme)
                    ThemeChoices(theme, !state.busy, tagPrefix = "retake_theme") { theme = it }
                    PortfolioPreview(mode)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(
                        horizontal = ClaritySpacing.screen, vertical = 8.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionStatus(state)
                    ClarityActions(
                        R.string.feature_save, "retake_save", { model.saveSetupRetake(draft, done) },
                        R.string.feature_cancel, "retake_cancel", cancel,
                        enabled = !state.busy,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ClarityWordmark(modifier: Modifier = Modifier) {
    Row(
        modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val accent = MaterialTheme.colorScheme.primary
        Canvas(Modifier.size(19.dp)) {
            val stroke = 2.dp.toPx()
            drawLine(accent, Offset(size.width * .1f, size.height * .62f), Offset(size.width * .39f, size.height * .82f), stroke, StrokeCap.Round)
            drawLine(accent, Offset(size.width * .39f, size.height * .82f), Offset(size.width * .88f, size.height * .18f), stroke, StrokeCap.Round)
        }
        Text(
            stringResource(R.string.feature_app_name), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
        )
    }
}

internal fun modeLabel(mode: ExperienceMode) =
    if (mode == ExperienceMode.PRO) R.string.feature_pro else R.string.feature_beginner

internal fun experienceLabel(experience: InvestingExperience) = when (experience) {
    InvestingExperience.NONE -> R.string.feature_risk_none
    InvestingExperience.UNDER_ONE_YEAR -> R.string.feature_risk_under_year
    InvestingExperience.OVER_ONE_YEAR -> R.string.feature_risk_over_year
}

@Composable
internal fun ExperienceChoices(selected: InvestingExperience?, enabled: Boolean, change: (InvestingExperience) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InvestingExperience.entries.forEach { option ->
            SetupChoice(experienceLabel(option), null, selected == option, enabled, "experience_${option.name.lowercase()}") {
                change(option)
            }
        }
    }
}

@Composable
private fun ModePicker(mode: ExperienceMode, enabled: Boolean, change: (ExperienceMode) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ExperienceMode.entries.forEach { option ->
            val label = if (option == ExperienceMode.PRO) R.string.feature_pro_full else R.string.feature_lite_full
            SetupChoice(label, null, mode == option, enabled, "mode_${option.name.lowercase()}") { change(option) }
        }
    }
}

internal fun riskLabel(level: RiskProfile.Level) = when (level) {
    RiskProfile.Level.CONSERVATIVE -> R.string.feature_risk_conservative
    RiskProfile.Level.BALANCED -> R.string.feature_risk_balanced
    RiskProfile.Level.AGGRESSIVE -> R.string.feature_risk_aggressive
}

private fun riskDescription(level: RiskProfile.Level) = when (level) {
    RiskProfile.Level.CONSERVATIVE -> R.string.feature_risk_conservative_description
    RiskProfile.Level.BALANCED -> R.string.feature_risk_balanced_description
    RiskProfile.Level.AGGRESSIVE -> R.string.feature_risk_aggressive_description
}

@Composable
internal fun RiskChoices(selected: RiskProfile.Level?, enabled: Boolean, change: (RiskProfile.Level) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RiskProfile.Level.entries.forEach { option ->
            SetupChoice(riskLabel(option), riskDescription(option), selected == option, enabled, "risk_${option.name.lowercase()}") {
                change(option)
            }
        }
    }
}

@Composable
private fun SetupChoice(label: Int, detail: Int?, selected: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val outline by androidx.compose.animation.animateColorAsState(
        if (selected) colors.primary else colors.outlineVariant, spring(stiffness = 500f), label = "choice outline",
    )
    Surface(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).border(1.dp, outline, shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).testTag(tag),
        shape = shape, color = if (selected) colors.primaryContainer else colors.surface,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(20.dp)) {
                if (selected) {
                    drawCircle(colors.primary)
                    val corner = Offset(size.width * .43f, size.height * .65f)
                    val stroke = 2.dp.toPx()
                    drawLine(colors.onPrimary, Offset(size.width * .28f, size.height * .5f),
                        corner, stroke, StrokeCap.Round)
                    drawLine(colors.onPrimary, corner, Offset(size.width * .73f, size.height * .34f),
                        stroke, StrokeCap.Round)
                } else {
                    val stroke = 1.5.dp.toPx()
                    drawCircle(colors.outline, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                if (detail != null) Text(stringResource(detail), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CurrencyChoices(currency: String, supported: Set<String>, enabled: Boolean, change: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.selectableGroup()) {
        setupCurrencies.forEach { option ->
            FilterChip(
                selected = currency == option, enabled = enabled && option in supported, onClick = { change(option) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("base_$option"),
                label = { Text(option) },
            )
        }
    }
}

private val marketTitles = mapOf(
    "MOEX" to R.string.feature_interest_moex, "SPB" to R.string.feature_interest_spb,
    "NASDAQ" to R.string.feature_interest_nasdaq, "NYSE" to R.string.feature_interest_nyse,
    "CRYPTO" to R.string.feature_interest_crypto, "FOREX" to R.string.feature_interest_forex,
)

@Composable
internal fun MarketInterestChoices(selected: Set<String>, enabled: Boolean, markets: List<Market>?, change: (Set<String>) -> Unit) {
    marketTitles.forEach { (id, label) ->
        val matches = markets.orEmpty().filter { it.id in setOf(id).forCatalog(markets.orEmpty()) }
        val available = matches.any { it.capabilities?.let { it.quotes || it.candles || it.fx } == true }
        val availability = when {
            markets != null && available -> R.string.feature_interest_available
            markets != null -> R.string.feature_interest_not_available
            id == "MOEX" || id == "CRYPTO" -> R.string.feature_interest_in_demo
            else -> R.string.feature_interest_not_available
        }
        val chosen = id in selected || (id == "CRYPTO" && selected.any { it == "KRAKEN" || it == "DEMOCRYPTO" })
        OutlinedCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(availability), style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = chosen, enabled = enabled, onCheckedChange = {
                        val related = if (id == "CRYPTO") setOf(id, "DEMOCRYPTO", "KRAKEN") else setOf(id)
                        change(if (it) selected + id else selected - related)
                    },
                    modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp).testTag("interest_$id"),
                )
            }
        }
    }
}

@Composable
private fun PortfolioPreview(mode: ExperienceMode) {
    val pro = mode == ExperienceMode.PRO
    val accent = MaterialTheme.colorScheme.primary
    val candleAlpha by animateFloatAsState(if (pro) 1f else 0f, spring(stiffness = 420f), label = "chart style")
    val guide = MaterialTheme.colorScheme.outlineVariant
    FeatureCard {
        Text(stringResource(R.string.feature_preview_portfolio), style = MaterialTheme.typography.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(70.dp).testTag("mode_preview_chart")) {
            val points = listOf(.76f, .68f, .71f, .50f, .54f, .31f, .36f, .20f)
            val step = size.width / points.size
            for (fraction in listOf(.25f, .5f, .75f)) {
                drawLine(guide, Offset(0f, size.height * fraction), Offset(size.width, size.height * fraction))
            }
            val line = Path()
            points.forEachIndexed { index, point ->
                val x = step * (index + .5f)
                val y = size.height * point
                val previous = size.height * points.getOrElse(index - 1) { point + .1f }
                if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
                val top = minOf(y, previous)
                val bottom = maxOf(y, previous)
                drawLine(accent, Offset(x, top - 4.dp.toPx()), Offset(x, bottom + 4.dp.toPx()), strokeWidth = 1.dp.toPx(), alpha = candleAlpha)
                drawRect(accent, Offset(x - 3.dp.toPx(), top), Size(6.dp.toPx(), bottom - top), alpha = candleAlpha)
            }
            drawPath(line, accent, alpha = 1f - candleAlpha, style = Stroke(width = 2.dp.toPx()))
        }
        Text("SBER · 260,00 ₽", style = MaterialTheme.typography.labelLarge)
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("248 500 ₽", style = MaterialTheme.typography.titleLarge.clarityNumbers(), fontWeight = FontWeight.Bold)
            Text("+10,94 %", style = MaterialTheme.typography.titleSmall)
        }
        Text(
            stringResource(if (pro) R.string.feature_pro_description else R.string.feature_beginner_description),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
