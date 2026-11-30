package ru.investnavigator.backend.auth.full

import ru.investnavigator.api.models.AuthTokens
import ru.investnavigator.api.models.ExperienceMode
import ru.investnavigator.backend.profile.full.ProfileIdentity
import java.security.MessageDigest
import java.sql.Connection
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit.DAYS
import java.util.Locale
import java.util.UUID
import javax.sql.DataSource

data class CurrentOwner(
    val id: UUID,
    val mode: ExperienceMode,
    val demo: Boolean,
    val baseCurrency: String,
    val allowExternalModels: Boolean,
    val syntheticDataset: Boolean,
    internal val sessionId: UUID? = null,
)

internal class AccountStore(
    private val dataSource: DataSource,
    private val clock: Clock,
    private val educationalMarketMode: Boolean,
) {
    fun register(email: String, password: String, identity: ProfileIdentity): Boolean {
        val passwordHash = AccountSecrets.hashPassword(password)
        return dataSource.connection.use { db ->
            db.update(
                """
                INSERT INTO demo_owner (id, mode, owner_type, email, password_hash, created_at, first_name, last_name, age_band)
                VALUES (?, 'BEGINNER', 'REGISTERED', ?, ?, ?, ?, ?, ?) ON CONFLICT (email) DO NOTHING
                """.trimIndent(),
                UUID.randomUUID(), email, passwordHash, clock.databaseInstant(),
                identity.firstName, identity.lastName, identity.ageBand,
            ) == 1
        }
    }

    fun issueEmailSecret(email: String, purpose: AccountEmailPurpose): String? = dataSource.transaction { db ->
        val verified = purpose == AccountEmailPurpose.RESET
        val ownerId = db.query(
            "SELECT id FROM demo_owner WHERE email = ? AND (email_verified_at IS NOT NULL) = ? FOR UPDATE",
            email, verified,
        ) { if (it.next()) it.ownerId() else null } ?: return@transaction null
        val token = AccountSecrets.newToken()
        val now = clock.databaseInstant()
        val lifetime = if (verified) 30 * 60L else 24 * 60 * 60L
        db.update(
            """
            INSERT INTO account_secret (owner_id, purpose, digest, expires_at) VALUES (?, ?, ?, ?)
            ON CONFLICT (owner_id, purpose) DO UPDATE SET digest = EXCLUDED.digest, expires_at = EXCLUDED.expires_at
            """.trimIndent(),
            ownerId, purpose.name, requiredDigest(token), now.plusSeconds(lifetime),
        )
        token
    }

    fun verify(token: String) = consumeSecret(token, AccountEmailPurpose.VERIFY) { db, ownerId, now ->
        db.update("UPDATE demo_owner SET email_verified_at = ? WHERE id = ?", now, ownerId)
    }

    fun resetPassword(token: String, newPassword: String) =
        consumeSecret(token, AccountEmailPurpose.RESET) { db, ownerId, _ ->
            val passwordHash = AccountSecrets.hashPassword(newPassword)
            db.update("UPDATE demo_owner SET password_hash = ? WHERE id = ?", passwordHash, ownerId)
            db.update("DELETE FROM account_session WHERE owner_id = ?", ownerId)
        }

    private fun consumeSecret(
        token: String,
        purpose: AccountEmailPurpose,
        action: (Connection, UUID, Instant) -> Unit,
    ) {
        val digest = requiredDigest(token)
        dataSource.transaction { db ->
            val ownerId = db.query("SELECT owner_id FROM account_secret WHERE digest = ? AND purpose = ?", digest, purpose.name) {
                if (it.next()) it.getObject("owner_id", UUID::class.java) else invalidSecret()
            }
            db.ownerLock(ownerId)
            val now = clock.databaseInstant()
            val removed = db.update(
                "DELETE FROM account_secret WHERE owner_id = ? AND digest = ? AND purpose = ? AND expires_at > ?",
                ownerId, digest, purpose.name, now,
            )
            if (removed != 1) invalidSecret()
            action(db, ownerId, now)
        }
    }

    fun login(email: String, password: String): AuthTokens {
        val credentials = dataSource.connection.use { db ->
            db.query("SELECT id, password_hash FROM demo_owner WHERE email = ?", email) {
                if (it.next()) Credentials(it.ownerId(), it.getString("password_hash")) else null
            }
        }
        if (!AccountSecrets.passwordMatches(password, credentials?.passwordHash) || credentials == null) unauthorized()
        return dataSource.transaction { db ->
            // Recheck under the owner lock in case a concurrent reset changed the password.
            val valid = db.query(
                "SELECT id FROM demo_owner WHERE id = ? AND password_hash = ? AND email_verified_at IS NOT NULL FOR UPDATE",
                credentials.ownerId, credentials.passwordHash,
            ) { it.next() }
            if (!valid) unauthorized()
            val now = clock.databaseInstant()
            val tokens = freshTokens()
            db.update(
                "DELETE FROM account_session WHERE owner_id = ? AND refresh_expires_at <= ?",
                credentials.ownerId, now,
            )
            db.update(
                """
                INSERT INTO account_session (id, owner_id, access_digest, refresh_digest, access_expires_at, refresh_expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(), credentials.ownerId, requiredDigest(tokens.accessToken),
                requiredDigest(tokens.refreshToken), now.plusSeconds(accessLifetime.toLong()), now.plus(30, DAYS),
            )
            tokens
        }
    }

    fun refresh(token: String): AuthTokens {
        val digest = AccountSecrets.tokenDigest(token) ?: unauthorized()
        return dataSource.transaction { db ->
            val ownerId = db.query("SELECT owner_id FROM account_session WHERE refresh_digest = ?", digest) {
                if (it.next()) it.getObject("owner_id", UUID::class.java) else unauthorized()
            }
            db.ownerLock(ownerId)
            val now = clock.databaseInstant()
            val tokens = freshTokens()
            val updated = db.update(
                """
                UPDATE account_session SET access_digest = ?, refresh_digest = ?, access_expires_at = ?
                WHERE owner_id = ? AND refresh_digest = ? AND refresh_expires_at > ?
                """.trimIndent(),
                requiredDigest(tokens.accessToken), requiredDigest(tokens.refreshToken),
                now.plusSeconds(accessLifetime.toLong()), ownerId, digest, now,
            )
            if (updated != 1) unauthorized()
            tokens
        }
    }

    fun logout(owner: CurrentOwner, token: String) {
        val digest = AccountSecrets.tokenDigest(token) ?: unauthorized()
        dataSource.transaction { db ->
            db.ownerLock(owner.id)
            val removed = db.update(
                "DELETE FROM account_session WHERE owner_id = ? AND id = ? AND refresh_digest = ?",
                owner.id, owner.sessionId, digest,
            )
            if (removed != 1) unauthorized()
        }
    }

    fun demo(db: Connection, mode: ExperienceMode, token: String): UUID {
        val id = UUID.randomUUID()
        val now = clock.databaseInstant()
        db.update(
            """
            INSERT INTO demo_owner (id, token_hash, mode, created_at, demo_expires_at)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            id, requiredDigest(token), mode.name, now, now.plus(7, DAYS),
        )
        return id
    }

    fun resolve(token: String): CurrentOwner? = dataSource.connection.use { db ->
        val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII))
        val now = clock.databaseInstant()
        db.query(
            """
            SELECT id, mode, owner_type, base_currency, allow_external_models, NULL::uuid AS session_id
            FROM demo_owner WHERE token_hash = ? AND owner_type = 'DEMO' AND demo_expires_at > ?
            UNION ALL
            SELECT o.id, o.mode, o.owner_type, o.base_currency, o.allow_external_models, s.id AS session_id
            FROM account_session AS s JOIN demo_owner AS o ON o.id = s.owner_id
            WHERE s.access_digest = ? AND o.owner_type = 'REGISTERED' AND s.access_expires_at > ?
            """.trimIndent(),
            digest, now, digest, now,
        ) {
            if (it.next()) it.currentOwner() else null
        }
    }

    fun findOwner(id: UUID): CurrentOwner? = dataSource.connection.use { db ->
        db.query(
            """
            SELECT id, mode, owner_type, base_currency, allow_external_models, NULL::uuid AS session_id
            FROM demo_owner WHERE id = ?
            """.trimIndent(),
            id,
        ) { if (it.next()) it.currentOwner() else null }
    }

    private fun ResultSet.currentOwner(): CurrentOwner {
        val demo = getString("owner_type") == "DEMO"
        return CurrentOwner(
            ownerId(), ExperienceMode.valueOf(getString("mode")), demo,
            getString("base_currency"), getBoolean("allow_external_models"),
            demo || educationalMarketMode, getObject("session_id", UUID::class.java),
        )
    }

    private class Credentials(val ownerId: UUID, val passwordHash: String)

    private companion object {
        const val accessLifetime = 900

        fun freshTokens() = AuthTokens(AccountSecrets.newToken(), AccountSecrets.newToken(), accessLifetime)
        fun requiredDigest(token: String) = AccountSecrets.tokenDigest(token) ?: invalidSecret()
        fun invalidSecret(): Nothing = invalid("Недействительный или просроченный код.")
        fun ResultSet.ownerId(): UUID = getObject("id", UUID::class.java)
    }
}

internal fun normalizeEmail(email: String): String =
    email.trim().lowercase(Locale.ROOT).also { if (!isMailbox(it)) invalid() }

internal fun newPassword(password: String): String =
    password.also { if (it.codePointCount(0, it.length) < 12 || '\u0000' in it) invalid() }
