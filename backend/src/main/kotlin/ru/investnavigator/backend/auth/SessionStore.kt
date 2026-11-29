package ru.investnavigator.backend.auth

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import ru.investnavigator.api.models.DemoSession
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.api.models.Profile
import ru.investnavigator.backend.Database
import ru.investnavigator.backend.portfolio.restoreSeedPortfolio
import ru.investnavigator.backend.rows
import ru.investnavigator.backend.unauthorized
import ru.investnavigator.backend.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.util.Base64
import java.util.UUID

internal class SessionStore(private val database: Database) {
    private val random = SecureRandom()
    private val tokenPattern = Regex("^[A-Za-z0-9_-]{43}$")

    suspend fun create(mode: ExperienceMode): DemoSession {
        val profile = Profile(UUID.randomUUID(), mode, demo = true, baseCurrency = "RUB")
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        database.transaction { connection ->
            connection.update("INSERT INTO demo_owner (id, token_hash, mode) VALUES (?, ?, ?)", profile.id, hash(token), mode.value)
            connection.restoreSeedPortfolio(profile.id)
        }
        return DemoSession(token, profile)
    }

    suspend fun owner(call: ApplicationCall): Profile {
        val header = call.request.headers[HttpHeaders.Authorization] ?: unauthorized()
        if (!header.startsWith("Bearer ", ignoreCase = true)) unauthorized()
        val token = header.substring(7)
        if (!tokenPattern.matches(token)) unauthorized()
        return database.read { connection ->
            connection.rows("SELECT id, mode FROM demo_owner WHERE token_hash = ?", hash(token), map = ::profile)
                .singleOrNull()
        } ?: unauthorized()
    }

    suspend fun reset(owner: UUID) {
        database.transaction { connection ->
            connection.lockDemoOwner(owner)
            connection.update("DELETE FROM chat_turn WHERE owner_id = ?", owner)
            connection.restoreSeedPortfolio(owner)
        }
    }

    private fun profile(row: ResultSet) =
        Profile(row.getObject("id", UUID::class.java), ExperienceMode.valueOf(row.getString("mode")),
            demo = true, baseCurrency = "RUB")

    private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII))
}

internal fun Connection.lockDemoOwner(ownerId: UUID) {
    rows("SELECT id FROM demo_owner WHERE id = ? FOR UPDATE", ownerId) { it.getObject(1) }
        .singleOrNull() ?: unauthorized()
}
