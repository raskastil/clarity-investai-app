package ru.investnavigator.app.feature

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.util.UUID
import ru.investnavigator.app.R

@Composable
internal fun AssistantHome(
    state: FeatureState, model: FeatureViewModel, open: (UUID) -> Unit, create: (ChatContext) -> Unit,
    back: (() -> Unit)? = null,
) {
    LaunchedEffect(state.profile?.id) { model.conversations() }
    FeatureColumn(if (back == null) R.string.feature_assistant_tab else R.string.feature_chat_history, "assistant_screen", back) {
        Text(stringResource(R.string.feature_assistant_intro))
        ActionStatus(state)
        FeatureButton(R.string.feature_new_portfolio_chat, "assistant_new", !state.busy) {
            create(ChatContext(ChatContext.Kind.PORTFOLIO))
        }
        state.pendingMessage?.let { pending ->
            FeatureButton(R.string.feature_pending_message, "assistant_pending", !state.busy) { open(pending.conversationId) }
        }
        SectionTitle(R.string.feature_chat_history)
        ResultBlock(state.conversations, { model.conversations(true) }) { conversations ->
            if (conversations.isEmpty()) Text(stringResource(R.string.feature_no_conversations))
            conversations.sortedByDescending { it.createdAt }.forEach { conversation ->
                key(conversation.id) {
                    OutlinedCard(
                        onClick = { open(conversation.id) },
                        modifier = Modifier.fillMaxWidth().testTag("conversation_${conversation.id}"),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(conversation.title?.takeIf(String::isNotBlank) ?: ContextTitle(conversation.context),
                                style = MaterialTheme.typography.titleMedium)
                            Text(dateText(conversation.createdAt))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextTitle(context: ChatContext?): String =
    if (context?.kind == ChatContext.Kind.INSTRUMENT && context.instrumentId != null) {
        stringResource(R.string.feature_instrument_chat, context.instrumentId.substringAfterLast(':'))
    } else {
        stringResource(R.string.feature_portfolio_chat)
    }

@Composable
internal fun ConversationScreen(
    id: UUID, state: FeatureState, model: FeatureViewModel, back: (() -> Unit)?,
    instrument: (String) -> Unit, askOnEntry: Boolean = false, contextHint: ChatContext? = null,
    recommendationQuestion: Boolean = false, chartRange: ChartRange? = null, sessionDate: LocalDate? = null, historyAction: (() -> Unit)? = null,
    portfolio: () -> Unit,
) {
    LaunchedEffect(id) {
        model.conversations()
        model.messages(id)
    }
    val conversation = state.conversations.value?.firstOrNull { it.id == id }
    val pending = state.pendingMessage?.takeIf { it.conversationId == id }
    val context = conversation?.context ?: pending?.request?.context ?: contextHint
    val target = context?.instrumentId
    val result = state.messages[id] ?: ResultState()
    val history = result.value.orEmpty()
    val initialQuestion = when {
        !askOnEntry || context == null -> null
        recommendationQuestion && target != null && chartRange != null ->
            stringResource(R.string.advice_chat_question, target, stringResource(chartRange.label))
        target == claritySberId -> stringResource(R.string.clarity_screen_sber_question)
        target != null -> stringResource(R.string.clarity_question_instrument, target.substringAfterLast(':'))
        else -> stringResource(R.string.clarity_question_concentration)
    }
    val hasEmptyHistory = result.value?.isEmpty() == true
    var initialAttempted by rememberSaveable(id.toString()) { mutableStateOf(false) }
    var draft by rememberSaveable(id.toString()) { mutableStateOf("") }
    val focus = LocalFocusManager.current

    fun send(text: String, initial: Boolean = false) {
        val requestId = if (initial) UUID.nameUUIDFromBytes("clarity/contextual/$id".toByteArray(Charsets.UTF_8))
        else null
        model.send(id, text, context, requestId = requestId, chartRange = chartRange, sessionDate = sessionDate) {
            if (draft == text) draft = ""
        }
    }

    val canAutoSend = initialQuestion != null && hasEmptyHistory &&
        !result.loading && result.error == null && state.pendingMessage == null && !state.busy
    LaunchedEffect(id, canAutoSend) {
        if (canAutoSend && !initialAttempted) {
            initialAttempted = true
            send(checkNotNull(initialQuestion), initial = true)
        }
    }

    val retryInitial = initialQuestion != null && hasEmptyHistory && initialAttempted
    val inFlightText = pending?.request?.text ?: initialQuestion?.takeIf { hasEmptyHistory }
    val displayPending = inFlightText?.takeUnless { text ->
        pending != null && history.any { it.role == ChatMessage.Role.USER && it.id == pending.request.id && it.text == text }
    }
    val blockedByOther = state.pendingMessage != null && pending == null
    val canCompose = context != null && result.value != null && result.error == null && !state.busy && !blockedByOther &&
        pending == null && !retryInitial && (initialQuestion == null || !hasEmptyHistory)
    val followups = history.lastOrNull { it.role == ChatMessage.Role.ASSISTANT }?.questions.orEmpty()
    val fallbackQuestions = if (target == claritySberId) {
        listOf(
            stringResource(R.string.clarity_screen_chat_followup_move),
            stringResource(R.string.clarity_screen_chat_followup_range),
            stringResource(R.string.clarity_screen_chat_followup_dividends),
        )
    } else if (context?.kind == ChatContext.Kind.PORTFOLIO) {
        listOf(stringResource(R.string.clarity_screen_chat_followup_portfolio))
    } else emptyList()

    Column(Modifier.fillMaxSize().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        FeatureColumn(R.string.feature_assistant_tab, "conversation_screen", back, Modifier.weight(1f),
            titleAction = historyAction?.let { open -> { TextButton(onClick = open) { Text(stringResource(R.string.feature_chat_history)) } } }) {
            if (target != null) {
                val item = state.instruments[target]?.value?.instrument
                val symbol = item?.symbol ?: target.substringAfterLast(':')
                val venue = item?.marketId ?: target.substringBefore(':')
                Surface(Modifier.testTag("chat_context"), shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                    Text(stringResource(R.string.clarity_screen_chat_context, symbol, venue),
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(ContextTitle(context), style = MaterialTheme.typography.titleLarge)
            }
            if (context == null) ErrorLine(state.conversations.error) { model.conversations(true) }
            ResultBlock(result, { model.messages(id, true) }) { messages ->
                if (messages.isEmpty() && displayPending == null) Text(stringResource(R.string.feature_first_message))
                messages.sortedBy { it.timestamp }.forEach { message ->
                    key(message.id) { MessageCard(message, context, instrument, portfolio) }
                }
            }
            if (displayPending != null) {
                ChatBubble(fromUser = true) {
                    Text(stringResource(R.string.feature_chat_user), style = MaterialTheme.typography.labelLarge)
                    Text(displayPending, Modifier.testTag("chat_pending_question"))
                }
            }
            if (state.busy && displayPending != null) {
                Text(
                    stringResource(R.string.clarity_screen_chat_waiting),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                )
                LoadingMark()
            }
            if (canCompose) {
                (followups.ifEmpty { fallbackQuestions }).distinct().take(3).forEachIndexed { index, question ->
                    OutlinedButton(
                        onClick = {
                            focus.clearFocus()
                            send(question)
                        },
                        modifier = Modifier.fillMaxWidth().testTag("chat_followup_$index"),
                    ) {
                        Text(question)
                    }
                }
            }
        }

        HorizontalDivider()
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ErrorLine(state.error)
                if (!state.busy && (pending != null || retryInitial)) {
                    FeatureButton(R.string.feature_retry, "chat_retry") {
                        val text = pending?.request?.text ?: initialQuestion.orEmpty()
                        if (text.isNotBlank()) send(text, initial = retryInitial)
                    }
                }
                if (blockedByOther) Text(stringResource(R.string.feature_pending_elsewhere), style = MaterialTheme.typography.bodySmall)
                ChatComposer(draft, { draft = it.take(600) }, canCompose, state.busy && pending != null) { send(draft) }
                Text(
                    stringResource(R.string.clarity_screen_chat_disclosure),
                    Modifier.fillMaxWidth().testTag("chat_disclosure"), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChatComposer(value: String, edit: (String) -> Unit, enabled: Boolean, sending: Boolean, send: () -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = edit,
        modifier = Modifier.fillMaxWidth().testTag("chat_message"),
        shape = RoundedCornerShape(16.dp),
        placeholder = { Text(stringResource(R.string.feature_message)) },
        minLines = 1, maxLines = 3,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        trailingIcon = {
            IconButton(onClick = send, enabled = enabled && value.isNotBlank(), modifier = Modifier.size(48.dp).testTag("chat_send")) {
                if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(painterResource(R.drawable.ic_clarity_send), stringResource(R.string.feature_send),
                    tint = if (enabled && value.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        },
    )
}

@Composable
private fun ChatBubble(fromUser: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(start = if (fromUser) 32.dp else 0.dp),
        shape = RoundedCornerShape(18.dp, 18.dp, if (fromUser) 4.dp else 18.dp, 18.dp),
        color = if (fromUser) colors.primaryContainer else colors.surface,
        contentColor = if (fromUser) colors.onPrimaryContainer else colors.onSurface,
        border = if (fromUser) null else CardDefaults.outlinedCardBorder(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun MessageCard(
    message: ChatMessage, context: ChatContext?, instrument: (String) -> Unit, portfolio: () -> Unit,
) {
    ChatBubble(fromUser = message.role == ChatMessage.Role.USER) {
        Text(stringResource(if (message.role == ChatMessage.Role.USER) R.string.feature_chat_user else R.string.feature_assistant),
            style = MaterialTheme.typography.labelLarge)
        Text(message.answerText ?: message.text, Modifier.testTag("message_${message.id}"))
        message.providerMode?.let { mode ->
            val label = when {
                message.providerStatus in setOf("FALLBACK", "MISCONFIGURED") -> R.string.clarity_model_fallback
                mode == "DETERMINISTIC" -> R.string.clarity_builtin_answer
                else -> R.string.clarity_model_answer
            }
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
        }
        message.warnings.orEmpty().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        message.source?.let { SourceLine(it) }
        val evidence = message.evidence.orEmpty()
        message.cards.orEmpty().forEachIndexed { index, card ->
            OutlinedCard(Modifier.fillMaxWidth().testTag("chat_card_${message.id}_$index")) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(card.title, style = MaterialTheme.typography.titleMedium)
                    Text(card.body)
                    val references = evidence.filter { it.id in card.evidenceRefs }
                    val target = references.firstNotNullOfOrNull { it.instrumentId } ?: context?.instrumentId
                    when {
                        card.kind == ChatCard.Kind.PORTFOLIO ->
                            TextButton(onClick = portfolio) { Text(stringResource(R.string.feature_open_portfolio)) }
                        target != null ->
                            TextButton(onClick = { instrument(target) }) { Text(stringResource(R.string.feature_open_instrument)) }
                    }
                }
            }
        }
        evidence.forEach { entry ->
            val label = when (entry.kind) {
                ChatEvidence.Kind.QUOTE -> R.string.feature_evidence_quote
                ChatEvidence.Kind.CANDLE -> R.string.feature_evidence_chart
                ChatEvidence.Kind.PORTFOLIO -> R.string.feature_evidence_portfolio
                ChatEvidence.Kind.DIVIDEND -> R.string.clarity_screen_dividend
                ChatEvidence.Kind.NEWS -> R.string.clarity_screen_news_issuer
            }
            Column(Modifier.testTag("chat_evidence_${entry.id}")) {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                entry.values?.get("title")?.let { Text(it) }
                SourceLine(entry.source)
                Text(stringResource(evidencePeriod(entry.period)), style = MaterialTheme.typography.bodySmall)
                if (entry.from != null && entry.through != null) {
                    Text(stringResource(R.string.feature_evidence_range, entry.from.toString(), entry.through.toString()),
                        style = MaterialTheme.typography.bodySmall)
                }
                val target = entry.instrumentId
                when {
                    target != null -> TextButton(onClick = { instrument(target) }) {
                        Text(stringResource(R.string.feature_open_instrument))
                    }
                    entry.kind == ChatEvidence.Kind.PORTFOLIO ->
                        TextButton(onClick = portfolio) { Text(stringResource(R.string.feature_open_portfolio)) }
                }
            }
        }
        Text(dateText(message.timestamp), style = MaterialTheme.typography.bodySmall)
    }
}

private fun evidencePeriod(period: ChatEvidence.Period) = when (period) {
    ChatEvidence.Period.POINT_IN_TIME -> R.string.feature_evidence_point
    ChatEvidence.Period.PREVIOUS_CLOSE -> R.string.feature_evidence_previous
    ChatEvidence.Period.ROLLING_24H -> R.string.feature_evidence_rolling
    ChatEvidence.Period.COMPLETED_DAILY_SESSION -> R.string.clarity_screen_evidence_session
    ChatEvidence.Period.COMPLETED_DAILY_SESSIONS -> R.string.feature_evidence_daily
    ChatEvidence.Period.PRICED_ALLOCATION -> R.string.feature_evidence_allocation
    ChatEvidence.Period.PRICED_POSITION_WEIGHTS -> R.string.feature_evidence_weights
    ChatEvidence.Period.ASSESSMENT -> R.string.feature_evidence_assessment
}
