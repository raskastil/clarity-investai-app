package ru.investnavigator.app.feature

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID
import ru.investnavigator.api.models.*
import ru.investnavigator.app.R

@Composable
internal fun AssistantHome(
    state: FeatureState, model: FeatureViewModel, open: (UUID) -> Unit, create: (ChatContext) -> Unit,
) {
    LaunchedEffect(state.profile?.id) { model.conversations() }
    FeatureColumn(R.string.feature_assistant, "assistant_screen") {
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
        stringResource(R.string.feature_instrument_chat, context.instrumentId?.substringAfterLast(':').orEmpty())
    } else {
        stringResource(R.string.feature_portfolio_chat)
    }

@Composable
internal fun ConversationScreen(
    id: UUID, state: FeatureState, model: FeatureViewModel, back: () -> Unit,
    instrument: (String) -> Unit, portfolio: () -> Unit,
) {
    LaunchedEffect(id) {
        model.conversations()
        model.messages(id)
    }
    val conversation = state.conversations.value?.firstOrNull { it.id == id }
    val pending = state.pendingMessage?.takeIf { it.conversationId == id }
    val context = conversation?.context ?: pending?.request?.context
    var editedDraft by rememberSaveable(id.toString()) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val result = state.messages[id] ?: ResultState()
    val initialQuestion = if (context?.instrumentId == "MOEX:TQBR:SBER" && result.value?.isEmpty() == true) {
        stringResource(R.string.feature_sber_question)
    } else ""
    val text = editedDraft ?: initialQuestion
    Column(Modifier.fillMaxSize().imePadding()) {
        FeatureColumn(R.string.feature_assistant, "conversation_screen", back, Modifier.weight(1f)) {
            Text(ContextTitle(context), style = MaterialTheme.typography.titleLarge)
            ResultBlock(result, { model.messages(id, true) }) { messages ->
                if (messages.isEmpty()) Text(stringResource(R.string.feature_first_message))
                messages.sortedBy { it.timestamp }.forEach { message ->
                    key(message.id) {
                        MessageCard(message, context, instrument, portfolio)
                    }
                }
            }
        }
        Surface(tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ActionStatus(state)
                if (pending != null) {
                    Text(stringResource(R.string.feature_pending_message))
                    Text(pending.request.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    FeatureButton(R.string.feature_retry, "chat_retry", !state.busy) {
                        focus.clearFocus()
                        model.send(id, pending.request.text, context) { editedDraft = "" }
                    }
                } else {
                    val enabled = !state.busy && state.pendingMessage == null && result.error == null
                    if (state.pendingMessage != null) Text(stringResource(R.string.feature_pending_elsewhere))
                    FeatureField(text, { editedDraft = it.take(600) }, R.string.feature_message, "chat_message",
                        enabled = enabled, multiline = true)
                    FeatureButton(R.string.feature_send, "chat_send", enabled && text.isNotBlank()) {
                        focus.clearFocus()
                        model.send(id, text, context) { editedDraft = "" }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageCard(
    message: ChatMessage, context: ChatContext?, instrument: (String) -> Unit, portfolio: () -> Unit,
) {
    FeatureCard {
        Text(stringResource(if (message.role == ChatMessage.Role.USER) R.string.feature_chat_user else R.string.feature_assistant),
            style = MaterialTheme.typography.labelLarge)
        Text(message.answerText ?: message.text, Modifier.testTag("message_${message.id}"))
        message.warnings.orEmpty().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        message.source?.let { SourceLine(it) }
        val evidence = message.evidence.orEmpty()
        message.cards.orEmpty().forEachIndexed { index, card ->
            OutlinedCard(Modifier.fillMaxWidth().testTag("chat_card_${message.id}_$index")) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(card.title, style = MaterialTheme.typography.titleMedium)
                    Text(card.body)
                    val references = evidence.filter { it.id in card.evidenceRefs.orEmpty() }
                    val target = references.firstNotNullOfOrNull { it.instrumentId } ?: context?.instrumentId
                    when {
                        card.kind == ChatCard.Kind.PORTFOLIO ->
                            TextButton(onClick = portfolio) { Text(stringResource(R.string.feature_open_portfolio)) }
                        target != null && (card.kind == ChatCard.Kind.QUOTE || references.isNotEmpty()) ->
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
            }
            Column(Modifier.testTag("chat_evidence_${entry.id}")) {
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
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
        message.questions.orEmpty().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(dateText(message.timestamp), style = MaterialTheme.typography.bodySmall)
    }
}

private fun evidencePeriod(period: ChatEvidence.Period) = when (period) {
    ChatEvidence.Period.POINT_IN_TIME -> R.string.feature_evidence_point
    ChatEvidence.Period.PREVIOUS_CLOSE -> R.string.feature_evidence_previous
    ChatEvidence.Period.ROLLING_24H -> R.string.feature_evidence_rolling
    ChatEvidence.Period.COMPLETED_DAILY_SESSIONS -> R.string.feature_evidence_daily
    ChatEvidence.Period.PRICED_ALLOCATION -> R.string.feature_evidence_allocation
    ChatEvidence.Period.PRICED_POSITION_WEIGHTS -> R.string.feature_evidence_weights
    ChatEvidence.Period.ASSESSMENT -> R.string.feature_evidence_assessment
}
