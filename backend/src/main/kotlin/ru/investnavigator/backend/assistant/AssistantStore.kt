package ru.investnavigator.backend.assistant

import io.ktor.http.HttpStatusCode
import ru.investnavigator.api.models.ChatCard
import ru.investnavigator.api.models.ChatEvidence
import ru.investnavigator.api.models.ChatMessage
import ru.investnavigator.api.models.ChatTurn
import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.Profile
import ru.investnavigator.backend.ApiFailure
import ru.investnavigator.backend.Database
import ru.investnavigator.backend.auth.lockDemoOwner
import ru.investnavigator.backend.conflict
import ru.investnavigator.backend.market.loadSyntheticQuote
import ru.investnavigator.backend.market.sberId
import ru.investnavigator.backend.market.syntheticSource
import ru.investnavigator.backend.rows
import ru.investnavigator.backend.update
import ru.investnavigator.backend.utc
import java.sql.ResultSet
import java.util.UUID

internal class AssistantStore(private val database: Database) {
    suspend fun messages(ownerId: UUID, conversationId: UUID): List<ChatMessage> = database.read { connection ->
        val source = connection.syntheticSource()
        connection.rows(
            "SELECT * FROM chat_turn WHERE owner_id = ? AND conversation_id = ? ORDER BY sequence_id",
            ownerId, conversationId
        ) { it.toTurn(source) }.flatMap { listOf(it.user, it.assistant) }
    }

    suspend fun answer(
        owner: Profile, conversationId: UUID, messageId: UUID, instrumentId: String,
        question: String, mode: ExperienceMode
    ): ChatTurn {
        if (instrumentId != sberId) {
            throw ApiFailure(HttpStatusCode.UnprocessableEntity, "unsupported_context", "Учебный ответ доступен для SBER.")
        }

        return database.transaction { connection ->
            connection.lockDemoOwner(owner.id)
            val quote = connection.loadSyntheticQuote(instrumentId)
            val previous = connection.rows(
                "SELECT * FROM chat_turn WHERE owner_id = ? AND conversation_id = ? AND message_id = ?",
                owner.id, conversationId, messageId
            ) { it.toTurn(quote.source) }.singleOrNull()
            if (previous != null) {
                if (previous.user.text != question || previous.assistant.mode != mode) conflict()
                return@transaction previous
            }

            val price = checkNotNull(quote.price).amount.replace('.', ',')
            val close = checkNotNull(quote.previousClose).amount.replace('.', ',')
            val change = checkNotNull(quote.changePercent).replace('.', ',')
            val detail = when (mode) {
                ExperienceMode.BEGINNER -> "Цена выросла по сравнению с предыдущим закрытием."
                ExperienceMode.PRO -> "Изменение рассчитано как ($price − $close) / $close × 100."
            }
            val answer = "В учебном сценарии SBER стоит $price ₽: +$change % к предыдущему закрытию ($close ₽). " +
                "$detail Для объяснения причин потребовались бы сведения о событиях компании и рынка. Это учебный пример."
            connection.update(
                """
                INSERT INTO chat_turn (owner_id, conversation_id, message_id, instrument_id, question, answer_id, answer, mode, observed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(), owner.id, conversationId, messageId, instrumentId, question,
                UUID.randomUUID(), answer, mode.value, quote.source.timestamp
            )
            connection.rows(
                "SELECT * FROM chat_turn WHERE owner_id = ? AND conversation_id = ? AND message_id = ?",
                owner.id, conversationId, messageId
            ) { it.toTurn(quote.source) }.single()
        }
    }

    private fun ResultSet.toTurn(source: DataSource): ChatTurn {
        val timestamp = utc("observed_at")
        val evidence = ChatEvidence("sber-quote", ChatEvidence.Kind.QUOTE, source, getString("instrument_id"))
        return ChatTurn(
            user = ChatMessage(getObject("message_id", UUID::class.java), ChatMessage.Role.USER, getString("question"), timestamp),
            assistant = ChatMessage(
                id = getObject("answer_id", UUID::class.java),
                role = ChatMessage.Role.ASSISTANT,
                text = getString("answer"),
                timestamp = timestamp,
                source = source,
                mode = ExperienceMode.valueOf(getString("mode")),
                evidence = listOf(evidence),
                evidenceRefs = listOf(evidence.id),
                cards = listOf(ChatCard(ChatCard.Kind.QUOTE, "Учебная котировка", "SBER", listOf(evidence.id))),
                warnings = listOf("Учебный пример.")
            )
        )
    }
}
