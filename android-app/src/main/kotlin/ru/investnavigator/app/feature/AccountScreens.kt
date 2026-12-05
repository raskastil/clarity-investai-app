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
import ru.investnavigator.app.R

private enum class AuthPage(val title: Int) {
    WELCOME(R.string.feature_app_name), LOGIN(R.string.feature_login), REGISTER(R.string.feature_register),
    VERIFY(R.string.feature_verify), FORGOT(R.string.feature_forgot), RESET(R.string.feature_reset_password),
    DOCUMENT(R.string.feature_demo_check),
}

@Composable
internal fun AuthScreen(state: FeatureState, model: FeatureViewModel) {
    var page by rememberSaveable { mutableStateOf(AuthPage.WELCOME) }
    var parents by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var firstName by rememberSaveable { mutableStateOf("") }
    var lastName by rememberSaveable { mutableStateOf("") }
    var ageBand by rememberSaveable { mutableStateOf<String?>(null) }
    var feedback by rememberSaveable { mutableStateOf<Int?>(null) }
    var validation by rememberSaveable { mutableStateOf<Int?>(null) }
    val focus = LocalFocusManager.current
    fun open(next: AuthPage, notice: Int? = null, push: Boolean = true) {
        if (push) parents = ArrayList(parents + page.name)
        focus.clearFocus()
        model.clearError()
        validation = null
        feedback = notice
        password = ""
        code = ""
        page = next
    }
    val back = {
        if (!state.busy && parents.isNotEmpty()) {
            val previous = AuthPage.valueOf(parents.last())
            parents = ArrayList(parents.dropLast(1))
            open(previous, push = false)
        }
    }
    fun loginAfter(notice: Int) {
        parents = arrayListOf(AuthPage.WELCOME.name)
        open(AuthPage.LOGIN, notice, push = false)
    }
    val changeSetup: (() -> Unit)? = if (state.setup.experience != null || state.setup.risk != null ||
        state.setup.modeOverride != null || state.setup.interests.isNotEmpty() || state.setup.currency != "RUB") {
        { if (!state.busy) model.saveSetupDraft(state.setup.copy(stage = SetupStage.PREFERENCES)) }
    } else null
    BackHandler(page != AuthPage.WELCOME, back)
    BackHandler(page == AuthPage.WELCOME && changeSetup != null) { changeSetup?.invoke() }
    Box(Modifier.safeDrawingPadding()) {
        if (page == AuthPage.DOCUMENT) {
            VerificationScreen(back)
            return@Box
        }
        FeatureColumn(if (page == AuthPage.WELCOME) R.string.feature_complete_setup else page.title, "auth_${page.name.lowercase()}", if (page == AuthPage.WELCOME) changeSetup else back) {
            if (page == AuthPage.WELCOME) {
                ClarityWordmark()
                Text(stringResource(R.string.feature_welcome_intro))
                Text(stringResource(R.string.feature_active_mode, stringResource(modeLabel(state.setup.mode))))
                ActionStatus(state)
                if (state.capabilities == null && state.error != null) {
                    FeatureButton(R.string.feature_retry, "retry_start", !state.busy, model::start)
                }
                FeatureButton(R.string.feature_demo_enter, "enter_demo",
                    !state.busy && state.capabilities?.demo != false, model::demo)
                TextButton(onClick = model::deviceDemo, enabled = !state.busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("enter_device_demo")) { Text("Демо без сети") }
                FeatureButton(R.string.feature_login, "sign_in",
                    !state.busy && state.capabilities?.accounts != false) { open(AuthPage.LOGIN) }
                if (state.capabilities?.accounts == false) {
                    Text(stringResource(R.string.feature_accounts_unavailable))
                }
                TextButton(
                    onClick = { open(AuthPage.DOCUMENT) }, enabled = !state.busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("auth_demo_verification"),
                ) { Text(stringResource(R.string.feature_demo_check)) }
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
            if (page == AuthPage.REGISTER) {
                FeatureField(firstName, { firstName = it.take(80) }, R.string.feature_first_name_optional, "register_first_name",
                    enabled = !state.busy)
                FeatureField(lastName, { lastName = it.take(80) }, R.string.feature_last_name_optional, "register_last_name",
                    enabled = !state.busy)
                AgeBandField(ageBand, !state.busy) { ageBand = it }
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
                    AuthPage.REGISTER -> model.register(email.trim(), password, RegistrationDetails(
                        firstName.trim().ifEmpty { null }, lastName.trim().ifEmpty { null }, ageBand,
                    )) { open(AuthPage.VERIFY, R.string.feature_code_sent) }
                    AuthPage.VERIFY -> model.verify(code.trim()) { loginAfter(R.string.feature_email_verified) }
                    AuthPage.FORGOT -> model.forgot(email.trim()) { open(AuthPage.RESET, R.string.feature_code_sent) }
                    AuthPage.RESET -> model.resetPassword(code.trim(), password) { loginAfter(R.string.feature_password_saved) }
                    AuthPage.WELCOME, AuthPage.DOCUMENT -> Unit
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgeBandField(value: String?, enabled: Boolean, change: (String?) -> Unit) {
    Text(stringResource(R.string.feature_age_optional), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("18-24" to "18–24", "25-34" to "25–34", "35-44" to "35–44", "45-54" to "45–54", "55+" to "55+")
            .forEach { (key, label) ->
                FilterChip(selected = value == key, enabled = enabled, onClick = { change(key.takeUnless { value == key }) },
                    label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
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
        shape = MaterialTheme.shapes.medium,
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
    Button(onClick = click, enabled = enabled, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)) {
        Text(stringResource(label))
    }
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
