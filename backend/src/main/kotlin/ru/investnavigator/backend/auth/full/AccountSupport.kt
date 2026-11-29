package ru.investnavigator.backend.auth.full

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializer
import io.ktor.http.HttpStatusCode
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset.UTC
import java.time.temporal.ChronoUnit.MICROS
import java.util.Base64
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.sql.DataSource

class AccountFault(val status: HttpStatusCode, val code: String, message: String) : RuntimeException(message)

internal fun invalid(message: String = "Проверьте данные запроса."): Nothing =
    throw AccountFault(HttpStatusCode.BadRequest, "invalid_request", message)

internal fun unauthorized(): Nothing =
    throw AccountFault(HttpStatusCode.Unauthorized, "unauthorized", "Требуется действующая сессия.")

internal fun conflict(message: String): Nothing =
    throw AccountFault(HttpStatusCode.Conflict, "conflict", message)

internal fun unavailable(message: String): Nothing =
    throw AccountFault(HttpStatusCode.ServiceUnavailable, "unavailable", message)

internal val accountJson: Gson = GsonBuilder()
    .registerTypeAdapter(OffsetDateTime::class.java, JsonSerializer<OffsetDateTime> { value, _, _ ->
        JsonPrimitive(value.toInstant().toString())
    })
    .registerTypeAdapter(OffsetDateTime::class.java, JsonDeserializer<OffsetDateTime> { value, _, _ ->
        OffsetDateTime.parse(value.asString)
    })
    .create()

internal fun JsonObject.optionalString(key: String, max: Int): String? {
    val value = get(key) ?: return null
    if (value.isJsonNull) return null
    return value.stringValue(max)
}

internal fun JsonObject.string(key: String, max: Int): String =
    optionalString(key, max) ?: invalid()

internal fun JsonElement.stringValue(max: Int): String {
    if (!isJsonPrimitive || !asJsonPrimitive.isString) invalid()
    return asString.also { if (it.length > max) invalid() }
}

internal fun JsonObject.objectValue(key: String): JsonObject =
    get(key)?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: invalid()

internal inline fun <reified T : Enum<T>> parseEnum(value: String): T =
    enumValues<T>().firstOrNull { it.name == value } ?: invalid()

private val uuidFormat = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

internal fun parseUuid(value: String): UUID? =
    if (uuidFormat.matches(value)) UUID.fromString(value) else null

internal fun Clock.databaseInstant(): Instant = instant().truncatedTo(MICROS)

internal fun Instant.utc(): OffsetDateTime = atOffset(UTC)

internal fun <T> DataSource.transaction(block: (Connection) -> T): T = connection.use { db ->
    db.autoCommit = false
    try {
        val result = block(db)
        db.commit()
        result
    } catch (failure: Throwable) {
        try {
            db.rollback()
        } catch (rollbackFailure: Exception) {
            failure.addSuppressed(rollbackFailure)
        }
        throw failure
    }
}

internal fun <T> Connection.query(sql: String, vararg arguments: Any?, read: (ResultSet) -> T): T =
    prepareStatement(sql).use { statement ->
        statement.bind(arguments)
        statement.executeQuery().use(read)
    }

internal fun Connection.update(sql: String, vararg arguments: Any?): Int =
    prepareStatement(sql).use { statement ->
        statement.bind(arguments)
        statement.executeUpdate()
    }

private fun PreparedStatement.bind(arguments: Array<out Any?>) {
    arguments.forEachIndexed { index, value ->
        setObject(index + 1, if (value is Instant) value.utc() else value)
    }
}

internal fun ResultSet.instant(column: String): Instant? =
    getObject(column, OffsetDateTime::class.java)?.toInstant()

internal fun Connection.ownerLock(ownerId: UUID) {
    query("SELECT id FROM demo_owner WHERE id = ? FOR UPDATE", ownerId) { if (!it.next()) unauthorized() }
}

internal object AccountSecrets {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()
    private val tokenFormat = Regex("[A-Za-z0-9_-]{43}")
    private const val iterations = 600_000
    private val dummySalt = ByteArray(16)
    private val dummyHash = ByteArray(32)

    fun newToken(): String = encoder.encodeToString(randomBytes(32))

    fun tokenDigest(token: String): ByteArray? =
        if (tokenFormat.matches(token)) MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII))
        else null

    fun hashPassword(password: String): String {
        val salt = randomBytes(16)
        return "pbkdf2-sha256\$$iterations\$${encoder.encodeToString(salt)}\$${encoder.encodeToString(derive(password, salt, iterations))}"
    }

    fun passwordMatches(password: String, stored: String?): Boolean {
        val fields = stored?.split('$')?.takeIf { it.size == 4 && it[0] == "pbkdf2-sha256" }
        val roundCount = fields?.get(1)?.toIntOrNull()?.takeIf { it in 100_000..2_000_000 }
        val salt = fields?.let { decoder.decode(it[2]) } ?: dummySalt
        val expected = fields?.let { decoder.decode(it[3]) } ?: dummyHash
        return MessageDigest.isEqual(derive(password, salt, roundCount ?: iterations), expected) && roundCount != null
    }

    private fun derive(password: String, salt: ByteArray, roundCount: Int): ByteArray {
        val characters = password.toCharArray()
        val spec = PBEKeySpec(characters, salt, roundCount, 256)
        characters.fill('\u0000')
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)
}
