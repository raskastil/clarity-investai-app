package ru.investnavigator.app.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import ru.investnavigator.app.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfileScreen(
    state: FeatureState,
    model: FeatureViewModel,
    interests: () -> Unit,
    retake: () -> Unit,
    verification: () -> Unit,
    ranking: () -> Unit,
) {
    val profile = checkNotNull(state.profile)
    ObserveRanking(model)
    LaunchedEffect(profile.id) {
        model.portfolio()
        model.ledger()
        model.catalog()
        model.risk()
    }
    var name by rememberSaveable { mutableStateOf(state.settings.displayName) }
    var editName by rememberSaveable { mutableStateOf(false) }
    var chooseAvatar by rememberSaveable { mutableStateOf(false) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    FeatureColumn(R.string.feature_profile, "profile_screen") {
        ActionStatus(state)
        FeatureCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val avatarLabel = stringResource(R.string.feature_choose_avatar)
                IconButton(onClick = { chooseAvatar = true }, enabled = !state.busy,
                    modifier = Modifier.size(56.dp).testTag("profile_avatar").semantics { contentDescription = avatarLabel }) {
                    AvatarSymbol(state.settings.avatar, state.settings.displayName)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.settings.displayName.ifBlank { stringResource(R.string.clarity_player) }, style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(if (profile.demo) R.string.feature_demo_profile else R.string.feature_account_label))
                }
                TextButton(onClick = { editName = !editName }, enabled = !state.busy,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.clarity_edit_name)) }
            }
            if (editName) {
                FeatureField(name, { name = it.take(80) }, R.string.feature_name, "profile_name", enabled = !state.busy)
                FeatureButton(R.string.feature_save, "save_name", !state.busy && name.trim() != state.settings.displayName) {
                    focus.clearFocus()
                    model.saveName(name.trim())
                }
            }
        }
        MonthlyRankingCard(state, model, ranking)
        ProfileStatistics(state, model)
        FeatureCard {
            SectionTitle(R.string.feature_settings)
            Text(stringResource(R.string.feature_theme), style = MaterialTheme.typography.titleMedium)
            ThemeChoices(profile.theme ?: ThemePreference.SYSTEM, !state.busy) { theme ->
                model.preferences(ProfilePreferences(theme = theme))
            }
            HorizontalDivider()
            Text(stringResource(R.string.feature_language))
            if (!profile.demo) {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.clarity_ai_consent), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.clarity_ai_consent_detail), style = MaterialTheme.typography.bodySmall)
                    }
                    val label = stringResource(R.string.clarity_ai_consent)
                    Switch(checked = profile.allowExternalModels, enabled = !state.busy,
                        onCheckedChange = { model.preferences(ProfilePreferences(allowExternalModels = it)) },
                        modifier = Modifier.testTag("external_model_consent").semantics { contentDescription = label })
                }
            }
        }
        FeatureCard {
            Text(stringResource(R.string.feature_setup_mode), style = MaterialTheme.typography.titleMedium)
            ModePicker(profile.mode, !state.busy) { model.changeMode(it) }
            HorizontalDivider()
            Text(stringResource(R.string.feature_base_currency), style = MaterialTheme.typography.titleMedium)
            val catalog = state.catalog.value
            val supported = supportedSetupCurrencies(catalog?.markets.orEmpty(), catalog?.instruments.orEmpty(), profile.demo)
            CurrencyChoices(profile.baseCurrency, supported + profile.baseCurrency, !state.busy) { currency ->
                if (currency != profile.baseCurrency) model.preferences(ProfilePreferences(baseCurrency = currency))
            }
            if (catalog != null && supported != setupCurrencies.toSet()) {
                val unsupported = setupCurrencies.filterNot(supported::contains)
                Text(stringResource(R.string.feature_currencies_unavailable, unsupported.joinToString()), style = MaterialTheme.typography.bodySmall)
            }
        }
        FeatureCard {
            ProfileSetting(R.string.feature_retake_onboarding, "profile_retake", retake, !state.busy)
            HorizontalDivider()
            ProfileSetting(R.string.feature_interests, "profile_markets", interests)
            ProfileSetting(R.string.feature_profile_document_preview, "profile_verification", verification)
        }
        if (profile.demo) {
            TextButton(onClick = { confirmReset = true }, enabled = !state.busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("demo_reset")) {
                Text(stringResource(R.string.feature_demo_reset))
            }
        }
        FeatureButton(R.string.feature_sign_out, "sign_out", !state.busy) { confirmSignOut = true }
    }
    if (chooseAvatar) {
        AlertDialog(
            onDismissRequest = { chooseAvatar = false },
            title = { Text(stringResource(R.string.feature_choose_avatar)) },
            text = {
                Column {
                    ProfileAvatar.entries.forEach { avatar ->
                        val label = when (avatar) {
                            ProfileAvatar.INITIAL -> R.string.feature_avatar_initial
                            ProfileAvatar.LEAF -> R.string.feature_avatar_leaf
                            ProfileAvatar.SPARK -> R.string.feature_avatar_spark
                        }
                        TextButton(onClick = { model.saveAvatar(avatar); chooseAvatar = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                            AvatarSymbol(avatar, name, Modifier.size(40.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(label))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooseAvatar = false }) { Text(stringResource(R.string.feature_cancel)) } },
        )
    }
    if (confirmReset) FeatureConfirmation(R.string.feature_demo_reset, R.string.feature_demo_reset_detail,
        { confirmReset = false }) { confirmReset = false; model.resetDemo() }
    if (confirmSignOut) FeatureConfirmation(R.string.feature_sign_out, R.string.feature_sign_out_detail,
        { confirmSignOut = false }) { confirmSignOut = false; model.signOut() }
}

@Composable
private fun AvatarSymbol(avatar: ProfileAvatar, name: String, modifier: Modifier = Modifier.size(56.dp)) {
    val symbol = when (avatar) {
        ProfileAvatar.INITIAL -> name.trim().take(1).uppercase().ifBlank { "C" }
        ProfileAvatar.LEAF -> "❧"
        ProfileAvatar.SPARK -> "✦"
    }
    Surface(modifier, shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            Text(symbol, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun ProfileSetting(label: Int, tag: String, click: () -> Unit, enabled: Boolean = true) {
    OutlinedButton(
        onClick = click, enabled = enabled, shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().heightIn(min = ClaritySpacing.touch).testTag(tag),
    ) {
        Text(stringResource(label), Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemeChoices(
    selected: ThemePreference, enabled: Boolean, tagPrefix: String = "theme", choose: (ThemePreference) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemePreference.entries.forEach { theme ->
            val label = when (theme) {
                ThemePreference.SYSTEM -> R.string.feature_theme_system
                ThemePreference.LIGHT -> R.string.feature_theme_light
                ThemePreference.DARK -> R.string.feature_theme_dark
            }
            FilterChip(
                selected = theme == selected, enabled = enabled,
                label = { Text(stringResource(label)) },
                modifier = Modifier.heightIn(min = ClaritySpacing.touch).testTag("${tagPrefix}_${theme.name.lowercase()}"),
                onClick = { if (theme != selected) choose(theme) },
            )
        }
    }
}

private val moscow = ZoneId.of("Europe/Moscow")
private val statsDateFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ru"))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileStatistics(state: FeatureState, model: FeatureViewModel) {
    var daily by rememberSaveable { mutableStateOf(false) }
    FeatureCard {
        SectionTitle(R.string.feature_statistics)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(daily, { daily = true }, { Text(stringResource(R.string.feature_stats_day)) }, Modifier.heightIn(min = 48.dp))
            FilterChip(!daily, { daily = false }, { Text(stringResource(R.string.feature_stats_period)) }, Modifier.heightIn(min = 48.dp))
        }
        val overview = state.portfolio.value?.overview
        val session = overview?.source?.timestamp?.atZoneSameInstant(moscow)?.toLocalDate()
        ResultBlock(state.portfolio, { model.portfolio(true) }) { portfolio ->
            if (daily) {
                val gain = portfolio.overview.dailyGain
                val percent = portfolio.overview.dailyPercent
                if (gain != null && percent != null && session != null) {
                    Text(stringResource(R.string.feature_stats_reference, session.format(statsDateFormatter)))
                    StatResult(gain, percent)
                } else {
                    Text(stringResource(R.string.feature_stats_daily_unavailable))
                }
            } else {
                Text(stringResource(R.string.feature_holding_count, portfolio.positions.size))
                Text(stringResource(R.string.feature_stats_unrealized))
                StatResult(portfolio.overview.unrealizedGain, portfolio.overview.unrealizedPercent)
                Text(stringResource(R.string.feature_realized,
                    signed(portfolio.overview.realizedGain.amount, moneyText(portfolio.overview.realizedGain))))
                Text(stringResource(R.string.feature_stats_valuation_at, marketDateText(portfolio.overview.source.timestamp)),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        ResultBlock(state.ledger, { model.ledger(true) }) { ledger ->
            if (!daily) {
                val first = ledger.minOfOrNull { it.timestamp }?.atZoneSameInstant(moscow)?.toLocalDate()
                val last = ledger.maxOfOrNull { it.timestamp }?.atZoneSameInstant(moscow)?.toLocalDate()
                if (first != null && last != null) Text(stringResource(R.string.feature_stats_trade_dates,
                    first.format(statsDateFormatter), last.format(statsDateFormatter)), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.feature_transaction_count, ledger.size))
            } else if (session != null) {
                val count = ledger.count { it.timestamp.atZoneSameInstant(moscow).toLocalDate() == session }
                Text(stringResource(R.string.feature_stats_session_trades, session.format(statsDateFormatter), count))
            }
        }
    }
}

@Composable
private fun StatResult(gain: Money, percent: String) {
    val color = changeColor(gain.amount)
    Text(
        stringResource(R.string.feature_stats_change, signed(gain.amount, moneyText(gain)), signed(percent, decimalText(percent, 2))),
        color = color, style = MaterialTheme.typography.titleLarge.clarityNumbers(), fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun InterestsScreen(state: FeatureState, model: FeatureViewModel, back: () -> Unit) {
    LaunchedEffect(state.profile?.id) { model.catalog() }
    var selected by rememberSaveable { mutableStateOf(ArrayList(state.settings.interests)) }
    FeatureColumn(R.string.feature_interests, "market_interests", back) {
        Text(stringResource(R.string.feature_interests_description))
        if (state.catalog.loading) LoadingMark()
        ErrorLine(state.catalog.error) { model.catalog(true) }
        MarketInterestChoices(selected.toSet(), !state.busy, state.catalog.value?.markets) { selected = ArrayList(it) }
        ActionStatus(state)
        FeatureButton(R.string.feature_save, "save_interests", !state.busy) {
            model.saveMarkets(selected.toSet(), back)
        }
    }
}

@Composable
internal fun RiskScreen(state: FeatureState, model: FeatureViewModel, back: () -> Unit) {
    LaunchedEffect(state.profile?.id) { model.risk() }
    var choice by rememberSaveable { mutableStateOf<RiskProfile.Level?>(null) }
    val selected = choice ?: state.risk.value?.level ?: state.settings.selectedRisk
    FeatureColumn(R.string.feature_risk_title, "risk_screen", back) {
        Text(stringResource(R.string.feature_choose_risk))
        if (state.risk.loading) LoadingMark()
        ErrorLine(state.risk.error) { model.risk(true) }
        RiskChoices(selected, !state.busy) { choice = it }
        state.risk.value?.assessedAt?.let {
            Text(stringResource(R.string.feature_risk_last_updated, dateText(it)), style = MaterialTheme.typography.bodySmall)
        }
        ActionStatus(state)
        FeatureButton(R.string.feature_save, "risk_submit", !state.busy && choice != null) {
            choice?.let { model.saveSelectedRisk(it, back) }
        }
    }
}

@Composable
internal fun ExperienceScreen(state: FeatureState, model: FeatureViewModel, back: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf(state.settings.experience) }
    FeatureColumn(R.string.feature_risk_experience, "experience_screen", back) {
        ExperienceChoices(selected, !state.busy) { selected = it }
        selected?.let { Text(stringResource(R.string.feature_suggested_mode, stringResource(modeLabel(it.suggestedMode)))) }
        ActionStatus(state)
        FeatureButton(R.string.feature_save, "save_experience", !state.busy && selected != null && selected != state.settings.experience) {
            selected?.let { model.saveExperience(it, back) }
        }
    }
}
