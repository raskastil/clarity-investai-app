package ru.investnavigator.app.feature

import android.util.Patterns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import ru.investnavigator.api.models.*
import ru.investnavigator.app.R

private enum class AuthPage(val title: Int) {
    WELCOME(R.string.feature_app_name), LOGIN(R.string.feature_login), REGISTER(R.string.feature_register),
    VERIFY(R.string.feature_verify), FORGOT(R.string.feature_forgot), RESET(R.string.feature_reset_password),
}

@Composable
internal fun AuthScreen(state: FeatureState, model: FeatureViewModel) {
    var page by rememberSaveable { mutableStateOf(AuthPage.WELCOME) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var feedback by rememberSaveable { mutableStateOf<Int?>(null) }
    var validation by rememberSaveable { mutableStateOf<Int?>(null) }
    val focus = LocalFocusManager.current
    fun open(next: AuthPage, notice: Int? = null) {
        focus.clearFocus()
        model.clearError()
        validation = null
        feedback = notice
        password = ""
        code = ""
        page = next
    }
    val back = {
        if (!state.busy) open(if (page == AuthPage.LOGIN) AuthPage.WELCOME else AuthPage.LOGIN)
    }
    BackHandler(page != AuthPage.WELCOME, back)
    Box(Modifier.safeDrawingPadding()) {
        FeatureColumn(page.title, "auth_${page.name.lowercase()}", if (page == AuthPage.WELCOME) null else back) {
            if (page == AuthPage.WELCOME) {
                Text(stringResource(R.string.feature_welcome_intro))
                ActionStatus(state)
                if (state.capabilities == null && state.error != null) {
                    FeatureButton(R.string.feature_retry, "retry_start", !state.busy, model::start)
                }
                FeatureButton(R.string.feature_demo_enter, "enter_demo",
                    !state.busy && state.capabilities?.demo != false, model::demo)
                FeatureButton(R.string.feature_login, "sign_in",
                    !state.busy && state.capabilities?.accounts != false) { open(AuthPage.LOGIN) }
                if (state.capabilities?.accounts == false) {
                    Text(stringResource(R.string.feature_accounts_unavailable))
                }
                return@FeatureColumn
            }

            val needsEmail = page in listOf(AuthPage.LOGIN, AuthPage.REGISTER, AuthPage.FORGOT)
            val needsPassword = page in listOf(AuthPage.LOGIN, AuthPage.REGISTER, AuthPage.RESET)
            val needsCode = page in listOf(AuthPage.VERIFY, AuthPage.RESET)
            val emailValid = Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
            if (feedback != null) Text(stringResource(checkNotNull(feedback)), Modifier.testTag("auth_notice"))
            if (needsEmail) FeatureField(email, { email = it }, R.string.feature_email, "auth_email",
                KeyboardType.Email, enabled = !state.busy)
            if (needsPassword) FeatureField(password, { password = it },
                if (page == AuthPage.RESET) R.string.feature_new_password else R.string.feature_password,
                "auth_password", KeyboardType.Password, secret = true, enabled = !state.busy)
            if (page == AuthPage.REGISTER || page == AuthPage.RESET) {
                Text(stringResource(R.string.feature_password_hint), style = MaterialTheme.typography.bodySmall)
            }
            if (needsCode) {
                Text(stringResource(R.string.feature_code_instructions))
                FeatureField(code, { code = it }, R.string.feature_code, "auth_code", enabled = !state.busy)
            }
            ErrorLine(validation)
            ActionStatus(state)
            FeatureButton(when (page) {
                AuthPage.LOGIN -> R.string.feature_login
                AuthPage.REGISTER -> R.string.feature_register
                AuthPage.FORGOT -> R.string.feature_send_code
                AuthPage.RESET -> R.string.feature_save_password
                else -> R.string.feature_confirm_code
            }, "auth_submit", !state.busy) {
                focus.clearFocus()
                validation = when {
                    needsEmail && !emailValid -> R.string.feature_email_error
                    needsCode && code.isBlank() -> R.string.feature_code_error
                    page in listOf(AuthPage.REGISTER, AuthPage.RESET) && password.length < 12 -> R.string.feature_password_hint
                    needsPassword && password.isEmpty() -> R.string.feature_password_error
                    else -> null
                }
                if (validation == null) when (page) {
                    AuthPage.LOGIN -> model.login(email.trim(), password) { error ->
                        if (error == R.string.feature_email_unverified) open(AuthPage.VERIFY)
                    }
                    AuthPage.REGISTER -> model.register(email.trim(), password) { open(AuthPage.VERIFY, R.string.feature_code_sent) }
                    AuthPage.VERIFY -> model.verify(code.trim()) { open(AuthPage.LOGIN, R.string.feature_email_verified) }
                    AuthPage.FORGOT -> model.forgot(email.trim()) { open(AuthPage.RESET, R.string.feature_code_sent) }
                    AuthPage.RESET -> model.resetPassword(code.trim(), password) { open(AuthPage.LOGIN, R.string.feature_password_saved) }
                    AuthPage.WELCOME -> Unit
                }
            }
            when (page) {
                AuthPage.LOGIN -> {
                    TextButton(onClick = { open(AuthPage.REGISTER) }, enabled = !state.busy) { Text(stringResource(R.string.feature_register)) }
                    TextButton(onClick = { open(AuthPage.FORGOT) }, enabled = !state.busy) { Text(stringResource(R.string.feature_forgot)) }
                    TextButton(onClick = { open(AuthPage.VERIFY) }, enabled = !state.busy) { Text(stringResource(R.string.feature_verify)) }
                }
                AuthPage.VERIFY, AuthPage.RESET -> {
                    FeatureField(email, { email = it }, R.string.feature_email, "auth_resend_email",
                        KeyboardType.Email, enabled = !state.busy)
                    TextButton(enabled = !state.busy && emailValid, modifier = Modifier.testTag("auth_resend"), onClick = {
                        focus.clearFocus()
                        validation = null
                        val done = { feedback = R.string.feature_code_sent }
                        if (page == AuthPage.VERIFY) model.resend(email.trim(), done) else model.forgot(email.trim(), done)
                    }) { Text(stringResource(R.string.feature_resend_code)) }
                }
                else -> Unit
            }
        }
    }
}

@Composable
internal fun FeatureField(
    value: String, change: (String) -> Unit, label: Int, tag: String,
    keyboard: KeyboardType = KeyboardType.Text, secret: Boolean = false,
    enabled: Boolean = true, error: Int? = null, multiline: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        label = { Text(stringResource(label)) },
        modifier = Modifier.fillMaxWidth().testTag(tag),
        isError = error != null,
        supportingText = error?.let { { Text(stringResource(it)) } },
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = !multiline,
        minLines = if (multiline) 2 else 1,
        maxLines = if (multiline) 5 else 1,
    )
}

@Composable
internal fun FeatureButton(label: Int, tag: String, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Text(stringResource(label))
    }
}

@Composable
internal fun SetupScreen(state: FeatureState, model: FeatureViewModel, done: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(state.profile?.mode ?: ExperienceMode.BEGINNER) }
    FeatureColumn(R.string.feature_setup_mode, "setup_mode") {
        ModeChoices(mode, enabled = !state.busy) { mode = it }
        ActionStatus(state)
        FeatureButton(R.string.feature_continue, "setup_mode_continue", !state.busy) { model.preferences(ProfilePreferences(mode = mode), done) }
    }
}

@Composable
private fun ModeChoices(mode: ExperienceMode, enabled: Boolean, change: (ExperienceMode) -> Unit) {
    ExperienceMode.entries.forEach { option ->
        val title = if (option == ExperienceMode.BEGINNER) R.string.feature_beginner else R.string.feature_pro
        val detail = if (option == ExperienceMode.BEGINNER) R.string.feature_beginner_description else R.string.feature_pro_description
        FilterChip(
            selected = mode == option, enabled = enabled, onClick = { change(option) },
            modifier = Modifier.testTag("mode_${option.name.lowercase()}"),
            label = { Text(stringResource(title)) },
        )
        Text(stringResource(detail), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun InterestsScreen(state: FeatureState, model: FeatureViewModel, back: () -> Unit, done: () -> Unit) {
    LaunchedEffect(state.profile?.id) { model.catalog() }
    var selected by rememberSaveable { mutableStateOf(ArrayList(state.settings.interests)) }
    FeatureColumn(R.string.feature_interests, "market_interests", back) {
        Text(stringResource(R.string.feature_interests_description))
        ResultBlock(state.catalog, { model.catalog(true) }) { data ->
            data.markets.forEach { market ->
                FilterChip(
                    selected = market.id in selected, enabled = !state.busy,
                    onClick = {
                        selected = ArrayList(if (market.id in selected) selected - market.id else selected + market.id)
                    },
                    modifier = Modifier.testTag("interest_${market.id}"),
                    label = { Text(market.name) },
                )
                MarketCapability(market)
            }
        }
        ActionStatus(state)
        FeatureButton(R.string.feature_continue, "save_interests", !state.busy) {
            model.saveMarkets(selected.toSet(), done)
        }
    }
}

@Composable
internal fun RiskScreen(state: FeatureState, model: FeatureViewModel, back: () -> Unit, done: (() -> Unit)?) {
    LaunchedEffect(state.profile?.id) { model.risk() }
    var editing by rememberSaveable { mutableStateOf(done != null) }
    var answers by rememberSaveable { mutableStateOf(arrayListOf("", "", "", "")) }
    FeatureColumn(R.string.feature_risk_title, "risk_screen", back) {
        if (!editing) {
            ResultBlock(state.risk, { model.risk(true) }) { RiskResult(it) }
            if (state.risk.value == null && state.risk.error == null && !state.risk.loading) {
                Text(stringResource(R.string.feature_risk_no_result))
            }
            if (done != null) FeatureButton(R.string.feature_continue, "risk_continue", !state.busy, done)
            FeatureButton(
                if (state.risk.value == null) R.string.feature_risk_start else R.string.feature_risk_retake,
                "risk_retake", !state.busy,
            ) {
                answers = arrayListOf("", "", "", "")
                editing = true
            }
        } else {
            riskQuestions.forEachIndexed { index, question ->
                SectionTitle(question.label)
                question.options.forEach { (option, label) ->
                    FilterChip(
                        selected = answers[index] == option, enabled = !state.busy, label = { Text(stringResource(label)) },
                        modifier = Modifier.testTag("risk_${question.id}_$option"),
                        onClick = { answers = ArrayList(answers).apply { set(index, option) } },
                    )
                }
            }
            FeatureButton(R.string.feature_risk_result, "risk_submit", !state.busy && answers.none(String::isEmpty)) {
                model.assess(riskQuestions.mapIndexed { index, question -> question.id to answers[index] }.toMap()) {
                    editing = false
                }
            }
            if (done != null) TextButton(onClick = done, enabled = !state.busy, modifier = Modifier.testTag("risk_skip")) {
                Text(stringResource(R.string.feature_skip))
            }
        }
        ActionStatus(state)
    }
}

@Composable
private fun RiskResult(result: RiskProfile) {
    val (label, detail) = when (result.level) {
        RiskProfile.Level.CONSERVATIVE -> R.string.feature_risk_conservative to R.string.feature_risk_conservative_description
        RiskProfile.Level.BALANCED -> R.string.feature_risk_balanced to R.string.feature_risk_balanced_description
        RiskProfile.Level.AGGRESSIVE -> R.string.feature_risk_aggressive to R.string.feature_risk_aggressive_description
    }
    FeatureCard {
        SectionTitle(label)
        Text(stringResource(detail), Modifier.testTag("risk_result_${result.level.name.lowercase()}"))
        result.assessedAt?.let { Text(dateText(it)) }
    }
}

@Composable
internal fun ProfileScreen(state: FeatureState, model: FeatureViewModel, interests: () -> Unit, risk: () -> Unit) {
    val profile = checkNotNull(state.profile)
    LaunchedEffect(profile.id) {
        model.portfolio()
        model.ledger()
        model.catalog()
        model.risk()
    }
    var name by rememberSaveable { mutableStateOf(state.settings.displayName) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current

    FeatureColumn(R.string.feature_profile, "profile_screen") {
        ActionStatus(state)
        FeatureCard {
            Text(stringResource(if (profile.demo) R.string.feature_demo_label else R.string.feature_account_label))
            FeatureField(name, { name = it.take(80) }, R.string.feature_name, "profile_name", enabled = !state.busy)
            FeatureButton(R.string.feature_save, "save_name", !state.busy && name.trim() != state.settings.displayName) {
                focus.clearFocus()
                model.saveName(name.trim())
            }
        }
        FeatureCard {
            SectionTitle(R.string.feature_statistics)
            ResultBlock(state.portfolio, { model.portfolio(true) }) { portfolio ->
                Text(stringResource(R.string.feature_holding_count, portfolio.positions.size))
            }
            ResultBlock(state.ledger, { model.ledger(true) }) { ledger ->
                Text(stringResource(R.string.feature_transaction_count, ledger.size))
            }
        }
        FeatureCard {
            SectionTitle(R.string.feature_theme)
            ThemePreference.entries.forEach { theme ->
                val label = when (theme) {
                    ThemePreference.SYSTEM -> R.string.feature_theme_system
                    ThemePreference.LIGHT -> R.string.feature_theme_light
                    ThemePreference.DARK -> R.string.feature_theme_dark
                }
                FilterChip(
                    selected = theme == (profile.preferences?.theme ?: ThemePreference.SYSTEM),
                    enabled = !state.busy,
                    label = { Text(stringResource(label)) },
                    modifier = Modifier.testTag("theme_${theme.name.lowercase()}"),
                    onClick = { model.preferences(ProfilePreferences(theme = theme)) },
                )
            }
        }
        FeatureCard {
            SectionTitle(R.string.feature_setup_mode)
            ModeChoices(profile.mode, !state.busy) { mode ->
                if (mode != profile.mode) model.preferences(ProfilePreferences(mode = mode))
            }
        }
        FeatureCard {
            SectionTitle(R.string.feature_base_currency)
            val fx = state.catalog.value?.markets.orEmpty().any { it.capabilities?.fx == true }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("RUB", "USD", "EUR").forEach { currency ->
                    FilterChip(
                        selected = profile.baseCurrency == currency,
                        enabled = !state.busy && (currency == "RUB" || fx || profile.baseCurrency == currency),
                        label = { Text(currency) }, modifier = Modifier.testTag("base_$currency"),
                        onClick = {
                            if (currency != profile.baseCurrency) model.preferences(ProfilePreferences(baseCurrency = currency))
                        },
                    )
                }
            }
            if (!fx) Text(stringResource(R.string.feature_fx_unavailable))
            Text(stringResource(R.string.feature_language))
        }
        FeatureButton(R.string.feature_interests, "profile_markets", click = interests)
        FeatureButton(R.string.feature_risk_title, "profile_risk", click = risk)
        if (profile.demo) {
            TextButton(onClick = { confirmReset = true }, enabled = !state.busy, modifier = Modifier.testTag("demo_reset")) {
                Text(stringResource(R.string.feature_demo_reset))
            }
        }
        FeatureButton(R.string.feature_sign_out, "sign_out", !state.busy) { confirmSignOut = true }
    }
    if (confirmReset) FeatureConfirmation(R.string.feature_demo_reset, R.string.feature_demo_reset_detail,
        { confirmReset = false }) { confirmReset = false; model.resetDemo() }
    if (confirmSignOut) FeatureConfirmation(R.string.feature_sign_out, R.string.feature_sign_out_detail,
        { confirmSignOut = false }) { confirmSignOut = false; model.signOut() }
}

@Composable
internal fun FeatureConfirmation(title: Int, detail: Int, cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel, title = { Text(stringResource(title)) }, text = { Text(stringResource(detail)) },
        confirmButton = { TextButton(onClick = confirm, modifier = Modifier.testTag("confirm")) {
            Text(stringResource(R.string.feature_confirm))
        } },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.feature_cancel)) } },
    )
}
