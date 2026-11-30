package ru.investnavigator.backend.assistant.full

import com.google.gson.Gson
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.sql.Connection
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

internal sealed interface AssistantReservation {
    data class Existing(val turn: AssistantTurn) : AssistantReservation
    data class Claimed(
        val user: AssistantMessage,
        val answerId: UUID,
        val leaseToken: UUID,
        val conversationContext: AssistantContext,
        val mode: AssistantMode,
    ) : AssistantReservation

    data object Pending : AssistantReservation
}

class AssistantJdbcStore(
    private val dataSource: DataSource,
    private val leaseSeconds: Int = 8,
) {
    init {
        require(leaseSeconds in 4..60)
    }

    private val gson = Gson()

    internal fun conversations(ownerId: UUID): List<AssistantConversation> = dataSource.connection.use { connection ->
        connection.query(
            """
            SELECT id, context_kind, instrument_id, title, created_at
            FROM assistant_conversation WHERE owner_id = ?
            ORDER BY created_at DESC, id LIMIT 100
            """.trimIndent(),
            ownerId,
        ) { rows ->
            buildList { while (rows.next()) add(rows.conversation()) }
        }
    }

    internal fun create(ownerId: UUID, request: AssistantConversationRequest): AssistantConversation = transaction { connection ->
        connection.lockOwner(ownerId)
        connection.insertConversation(ownerId, request.id, request.context, request.title)
        val saved = connection.conversation(ownerId, request.id) ?: assistantUnavailable()
        if (saved.context != request.context || saved.title != request.title) assistantConflict()
        saved
    }

    internal fun history(ownerId: UUID, conversationId: UUID): List<AssistantMessage> = dataSource.connection.use { connection ->
        connection.query(
            """
            SELECT * FROM (
                SELECT message_id, question, created_at, mode, response, sequence_id
                FROM assistant_turn
                WHERE owner_id = ? AND conversation_id = ? AND state = 'COMPLETE'
                ORDER BY sequence_id DESC LIMIT 50
            ) AS recent ORDER BY sequence_id
            """.trimIndent(),
            ownerId, conversationId,
        ) { rows ->
            buildList {
                while (rows.next()) {
                    val turn = rows.turn()
                    add(turn.user)
                    add(turn.assistant)
                }
            }
        }
    }

    internal fun reserve(
        owner: AssistantOwner,
        conversationId: UUID,
        request: AssistantMessageRequest,
        initialContext: AssistantContext,
    ): AssistantReservation = transaction { connection ->
        connection.lockOwner(owner.id)
        connection.insertConversation(owner.id, conversationId, initialContext, null)
        val conversation = connection.conversation(owner.id, conversationId) ?: assistantUnavailable()
        val fingerprint = fingerprint(request)
        val answerId = UUID.randomUUID()
        val token = UUID.randomUUID()
        val mode = request.mode ?: owner.mode
        val inserted = connection.query(
            """
            INSERT INTO assistant_turn (
                owner_id, conversation_id, message_id, question, request_hash, answer_id,
                mode, state, lease_token, lease_until
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, clock_timestamp() + make_interval(secs => ?))
            ON CONFLICT (owner_id, conversation_id, message_id) DO NOTHING
            RETURNING message_id, question, created_at, mode
            """.trimIndent(),
            owner.id, conversationId, request.id, request.text, fingerprint, answerId, mode.name, token, leaseSeconds,
        ) { rows -> if (rows.next()) rows.userMessage() else null }
        if (inserted != null) {
            return@transaction AssistantReservation.Claimed(inserted, answerId, token, conversation.context, mode)
        }

        // The durable claim is fenced by a fresh token whenever an expired lease is reclaimed.
        connection.query(
            """
            SELECT message_id, question, created_at, mode, request_hash, legacy_instrument_id,
                answer_id, response, lease_until <= clock_timestamp() AS expired
            FROM assistant_turn WHERE owner_id = ? AND conversation_id = ? AND message_id = ?
            FOR UPDATE
            """.trimIndent(),
            owner.id, conversationId, request.id,
        ) { rows ->
            if (!rows.next()) assistantUnavailable()
            val savedHash = rows.getBytes("request_hash")
            val savedMode = AssistantMode.valueOf(rows.getString("mode"))
            val matches = if (savedHash != null) {
                MessageDigest.isEqual(savedHash, fingerprint)
            } else {
                val expectedInstrument = request.context?.instrumentId ?: request.instrumentId ?: conversation.context.instrumentId
                request.text == rows.getString("question").trim() &&
                    request.context?.kind != AssistantContextKind.PORTFOLIO &&
                    expectedInstrument == rows.getString("legacy_instrument_id") &&
                    request.chartRange == null && request.sessionDate == null &&
                    (request.mode == null || request.mode == savedMode)
            }
            if (!matches) assistantConflict()
            when {
                rows.getString("response") != null -> AssistantReservation.Existing(rows.turn())
                !rows.getBoolean("expired") -> AssistantReservation.Pending
                else -> {
                    connection.execute(
                        """
                        UPDATE assistant_turn SET lease_token = ?, lease_until = clock_timestamp() + make_interval(secs => ?)
                        WHERE owner_id = ? AND conversation_id = ? AND message_id = ?
                        """.trimIndent(),
                        token, leaseSeconds, owner.id, conversationId, request.id,
                    )
                    AssistantReservation.Claimed(
                        rows.userMessage(), rows.getObject("answer_id", UUID::class.java),
                        token, conversation.context, savedMode,
                    )
                }
            }
        }
    }

    internal fun complete(
        ownerId: UUID,
        conversationId: UUID,
        claim: AssistantReservation.Claimed,
        message: AssistantMessage,
    ): Boolean = dataSource.connection.use { connection ->
        connection.execute(
            """
            UPDATE assistant_turn SET state = 'COMPLETE', lease_token = NULL, lease_until = NULL, response = ?::jsonb
            WHERE owner_id = ? AND conversation_id = ? AND message_id = ? AND lease_token = ? AND state = 'PENDING'
            """.trimIndent(),
            gson.toJson(message), ownerId, conversationId, UUID.fromString(claim.user.id), claim.leaseToken,
        ) == 1
    }

    fun clearDemoHistory(connection: Connection, owner: AssistantOwner) {
        require(owner.demo && !connection.autoCommit)
        connection.query("SELECT id FROM demo_owner WHERE id = ? FOR UPDATE", owner.id) { it.next() }
        connection.execute("DELETE FROM assistant_conversation WHERE owner_id = ?", owner.id)
    }

    private fun Connection.lockOwner(ownerId: UUID) {
        query("SELECT id FROM demo_owner WHERE id = ? FOR KEY SHARE", ownerId) { rows ->
            if (!rows.next()) throw AssistantException(
                io.ktor.http.HttpStatusCode.Unauthorized, "unauthorized", "Откройте сессию.",
            )
        }
    }

    private fun Connection.insertConversation(ownerId: UUID, id: UUID, context: AssistantContext, title: String?) {
        execute(
            """
            INSERT INTO assistant_conversation (owner_id, id, context_kind, instrument_id, title)
            VALUES (?, ?, ?, ?, ?) ON CONFLICT (owner_id, id) DO NOTHING
            """.trimIndent(),
            ownerId, id, context.kind.name, context.instrumentId, title,
        )
    }

    private fun Connection.conversation(ownerId: UUID, id: UUID): AssistantConversation? = query(
        """
        SELECT id, context_kind, instrument_id, title, created_at
        FROM assistant_conversation WHERE owner_id = ? AND id = ?
        """.trimIndent(),
        ownerId, id,
    ) { rows -> if (rows.next()) rows.conversation() else null }

    private fun ResultSet.conversation() = AssistantConversation(
        getString("id"), AssistantContext(AssistantContextKind.valueOf(getString("context_kind")), getString("instrument_id")),
        instant("created_at").toString(), getString("title"),
    )

    private fun ResultSet.userMessage() =
        AssistantMessage(getString("message_id"), "USER", getString("question"), instant("created_at").toString())

    private fun ResultSet.turn() = AssistantTurn(userMessage(), gson.fromJson(getString("response"), AssistantMessage::class.java))

    private fun ResultSet.instant(column: String): Instant = getTimestamp(column).toInstant()

    private fun fingerprint(request: AssistantMessageRequest): ByteArray {
        val parts = buildList {
            add(request.text)
            add(request.instrumentId)
            add(request.context?.kind?.name)
            add(request.context?.instrumentId)
            add(request.mode?.name)
            // Preserve the hash for requests accepted before chart context was added.
            if (request.chartRange != null || request.sessionDate != null) {
                add(request.chartRange?.name)
                add(request.sessionDate?.toString())
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(gson.toJson(parts).toByteArray(UTF_8))
    }

    private fun <T> transaction(action: (Connection) -> T): T = dataSource.connection.use { connection ->
        connection.autoCommit = false
        try {
            val result = action(connection)
            connection.commit()
            result
        } catch (failure: Throwable) {
            try {
                connection.rollback()
            } catch (rollbackFailure: Exception) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    private fun <T> Connection.query(sql: String, vararg values: Any?, read: (ResultSet) -> T): T =
        prepareStatement(sql).use { statement ->
            statement.queryTimeout = 2
            values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            statement.executeQuery().use(read)
        }

    private fun Connection.execute(sql: String, vararg values: Any?): Int = prepareStatement(sql).use { statement ->
        statement.queryTimeout = 2
        values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
        statement.executeUpdate()
    }
}
