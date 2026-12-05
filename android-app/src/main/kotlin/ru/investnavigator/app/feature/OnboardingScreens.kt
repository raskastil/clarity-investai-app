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
internal fun OnboardingScreen(
    state: FeatureState, model: FeatureViewModel, dark: Boolean,
    cancel: (() -> Unit)? = null, saved: (() -> Unit)? = null,
) {
    val replay = cancel != null
    val owner = state.profile
    val current = if (replay) state.setupRetake() else null
    val initial = state.setup
    var replayStage by rememberSaveable { mutableStateOf(SetupStage.EXPERIENCE) }
    val stage = if (replay) replayStage else initial.stage
    var experience by rememberSaveable { mutableStateOf(current?.experience ?: initial.experience) }
    var modeOverride by rememberSaveable { mutableStateOf(current?.mode ?: initial.modeOverride) }
    var risk by rememberSaveable { mutableStateOf(if (replay) null else initial.risk) }
    val selectedRisk = risk ?: current?.risk
    var currency by rememberSaveable { mutableStateOf(if (replay) owner!!.baseCurrency else initial.currency) }
    var interests by rememberSaveable {
        mutableStateOf(ArrayList(if (replay) state.settings.interests else initial.interests))
    }
    val draft = SetupDraft(stage, experience, modeOverride, selectedRisk, currency, interests.toSet())
    val enabled = !state.busy
    val advance: (SetupStage) -> Unit = { next ->
        when {
            replay -> replayStage = next
            owner != null && next == SetupStage.ACCESS -> model.finishSetup(draft.copy(stage = next))
            else -> model.saveSetupDraft(draft.copy(stage = next))
        }
    }
    val back: () -> Unit = {
        if (enabled) {
            if (stage == SetupStage.EXPERIENCE) cancel?.invoke()
            else advance(SetupStage.entries[stage.ordinal - 1])
        }
    }
    BackHandler(replay || stage != SetupStage.EXPERIENCE, back)
    ClarityTheme(draft.mode, dark) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                Modifier.fillMaxSize().then(if (replay) Modifier else Modifier.safeDrawingPadding())
                    .padding(horizontal = ClaritySpacing.screen),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = 56.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (stage != SetupStage.EXPERIENCE || replay) ClarityBack(back, enabled)
                    ClarityWordmark(Modifier.weight(1f))
                    if (replay) {
                        TextButton(onClick = checkNotNull(cancel), enabled = enabled, modifier = Modifier.testTag("retake_cancel")) {
                            Text(stringResource(R.string.feature_cancel))
                        }
                    } else {
                        TextButton(onClick = { model.skipSetup(draft) }, enabled = enabled,
                            modifier = Modifier.testTag(if (stage == SetupStage.RISK) "risk_skip" else "experience_skip")) {
                            Text(stringResource(R.string.feature_skip))
                        }
                    }
                }
                val progress by animateFloatAsState((stage.ordinal + 1f) / SetupStage.entries.size,
                    tween(ClarityMotion.page), label = "step")
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth())
                AnimatedContent(
                    targetState = stage, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f),
                    transitionSpec = {
                        val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                        (fadeIn(tween(ClarityMotion.page)) + slideInHorizontally(tween(ClarityMotion.page)) { direction * it / 12 })
                            .togetherWith(fadeOut(tween(ClarityMotion.control)) + slideOutHorizontally(tween(ClarityMotion.page)) { -direction * it / 12 })
                    }, label = "step content",
                ) { page ->
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 24.dp)
                        .testTag("setup_${page.name.lowercase()}"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        val title = when (page) {
                            SetupStage.EXPERIENCE -> R.string.feature_onboarding_experience
                            SetupStage.MODE -> R.string.feature_setup_mode
                            SetupStage.RISK -> R.string.feature_risk_title
                            SetupStage.PREFERENCES -> R.string.feature_preferences
                            SetupStage.ACCESS -> R.string.feature_complete_setup
                        }
                        Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                        when (page) {
                            SetupStage.EXPERIENCE -> {
                                Text(stringResource(R.string.clarity_experience_hint))
                                ExperienceChoices(experience, enabled) {
                                    if (experience != it) { experience = it; modeOverride = null }
                                }
                            }
                            SetupStage.MODE -> {
                                Text(stringResource(R.string.clarity_mode_hint))
                                ModePicker(draft.mode, enabled) { modeOverride = it }
                                PortfolioPreview(draft.mode)
                            }
                            SetupStage.RISK -> {
                                Text(stringResource(R.string.feature_choose_risk))
                                RiskChoices(selectedRisk, enabled) { risk = it }
                            }
                            SetupStage.PREFERENCES -> {
                                SectionTitle(R.string.feature_base_currency)
                                val catalog = state.catalog.value
                                val supported = if (!replay) portfolioBaseCurrencies else supportedSetupCurrencies(
                                    catalog?.markets.orEmpty(), catalog?.instruments.orEmpty(), owner!!.demo,
                                ) + owner.baseCurrency
                                CurrencyChoices(currency, supported, enabled) { currency = it }
                                Text(stringResource(R.string.feature_setup_fx), style = MaterialTheme.typography.bodySmall)
                                SectionTitle(R.string.feature_interests)
                                MarketInterestChoices(interests.toSet(), enabled, catalog?.markets) { interests = ArrayList(it) }
                            }
                            SetupStage.ACCESS -> {
                                Text(stringResource(R.string.clarity_setup_summary, stringResource(modeLabel(draft.mode)), currency))
                                selectedRisk?.let { Text(stringResource(riskLabel(it))) }
                            }
                        }
                        ActionStatus(state)
                    }
                }
                val final = stage == SetupStage.ACCESS
                Box(Modifier.widthIn(max = 560.dp).padding(vertical = 8.dp)) {
                    FeatureButton(if (final) R.string.feature_save else R.string.feature_continue,
                        if (final && replay) "retake_save" else "setup_continue",
                        enabled && (replay || stage != SetupStage.EXPERIENCE || experience != null) &&
                            (replay || stage != SetupStage.RISK || selectedRisk != null)) {
                        if (!final) advance(SetupStage.entries[stage.ordinal + 1])
                        else if (replay) model.saveSetupRetake(SetupRetake(experience, selectedRisk, draft.mode,
                            current!!.theme), currency, interests.toSet(), checkNotNull(saved))
                        else model.finishSetup(draft)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SetupRetakeScreen(
    state: FeatureState, model: FeatureViewModel, cancel: () -> Unit, done: () -> Unit,
) {
    LaunchedEffect(state.profile?.id) { model.risk(); model.catalog() }
    OnboardingScreen(state, model, themeIsDark(state.profile?.theme), cancel, done)
}

@Composable
internal fun ClarityWordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.clarity_app_mark),
            contentDescription = null, modifier = Modifier.size(32.dp))
        Text(stringResource(R.string.feature_app_name), style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold)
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
internal fun ModePicker(mode: ExperienceMode, enabled: Boolean, change: (ExperienceMode) -> Unit) {
    val modes = ExperienceMode.entries
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Box(Modifier.padding(2.dp)) {
            SlidingSelection(modes.indexOf(mode), modes.size) { index ->
                val option = modes[index]
                val active = option == mode
                Box(Modifier.weight(1f).heightIn(min = 48.dp)
                    .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { if (!active) change(option) })
                    .testTag("mode_${option.name.lowercase()}").padding(8.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(modeLabel(option)), style = MaterialTheme.typography.titleMedium,
                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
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
internal fun PortfolioPreview(mode: ExperienceMode) {
    val pro = mode == ExperienceMode.PRO
    val accent = if (pro) androidx.compose.ui.graphics.Color(0xff86ead8) else androidx.compose.ui.graphics.Color(0xffc7ceff)
    val candleAlpha by animateFloatAsState(if (pro) 1f else 0f, spring(stiffness = 420f), label = "chart style")
    val guide = accent.copy(alpha = .2f)
    AccentPanel {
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
            Text("↑ +10,94 %", style = MaterialTheme.typography.titleSmall)
        }
        if (pro) Text(stringResource(R.string.clarity_preview_session), style = MaterialTheme.typography.labelMedium.clarityNumbers())
        Text(
            stringResource(if (pro) R.string.feature_pro_description else R.string.feature_beginner_description),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
