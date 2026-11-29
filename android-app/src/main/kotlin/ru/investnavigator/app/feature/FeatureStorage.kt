package ru.investnavigator.app.feature

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.JsonParseException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import ru.investnavigator.api.infrastructure.Serializer
import ru.investnavigator.api.models.ChatRequest as ApiChatRequest
import ru.investnavigator.api.models.TransactionRequest as ApiTransactionRequest

private val Context.featurePreferences by preferencesDataStore("invest_feature_settings")

internal data class OwnerSettings(
    val displayName: String = "",
    val interests: Set<String> = emptySet(),
    val route: String = "portfolio",
    val onboardingDone: Boolean = false,
)

internal interface FeatureSettings {
    suspend fun read(owner: UUID): OwnerSettings
    suspend fun name(owner: UUID, value: String)
    suspend fun interests(owner: UUID, value: Set<String>)
    suspend fun route(owner: UUID, value: String)
    suspend fun finishOnboarding(owner: UUID)
}

internal class DataStoreFeatureSettings(context: Context) : FeatureSettings {
    private val data = context.applicationContext.featurePreferences

    override suspend fun read(owner: UUID): OwnerSettings {
        val stored = data.data.first()
        return OwnerSettings(
            displayName = stored[stringPreferencesKey("$owner.name")].orEmpty(),
            interests = stored[stringSetPreferencesKey("$owner.interests")].orEmpty(),
            route = stored[stringPreferencesKey("$owner.route")] ?: "portfolio",
            onboardingDone = stored[stringPreferencesKey("$owner.onboarding")] == "done",
        )
    }

    override suspend fun name(owner: UUID, value: String) {
        data.edit { it[stringPreferencesKey("$owner.name")] = value }
    }

    override suspend fun interests(owner: UUID, value: Set<String>) {
        data.edit { it[stringSetPreferencesKey("$owner.interests")] = value }
    }

    override suspend fun route(owner: UUID, value: String) {
        data.edit { it[stringPreferencesKey("$owner.route")] = value }
    }

    override suspend fun finishOnboarding(owner: UUID) {
        data.edit { it[stringPreferencesKey("$owner.onboarding")] = "done" }
    }
}

internal data class PendingMessage(val conversationId: UUID, val request: ChatRequest)

// Keep the encrypted recovery JSON compatible with vaults written before the UI models existed.
internal data class StoredPendingMessage(val conversationId: UUID, val request: ApiChatRequest) {
    fun toPresentation() = PendingMessage(conversationId, request.toPresentation())
}

internal fun PendingMessage.toStored() = StoredPendingMessage(conversationId, request.toApi())

internal interface FeatureVault {
    suspend fun active(): Credentials?
    suspend fun demo(): Credentials?
    suspend fun activate(credentials: Credentials)
    suspend fun signOut(credentials: Credentials)
    suspend fun pendingMessage(owner: UUID): PendingMessage?
    suspend fun saveMessage(owner: UUID, message: PendingMessage?)
    suspend fun pendingTrade(owner: UUID): TransactionRequest?
    suspend fun saveTrade(owner: UUID, request: TransactionRequest?)
}

internal class KeystoreFeatureVault(context: Context) : FeatureVault {
    private val storage = context.applicationContext.getSharedPreferences("invest_feature_vault", Context.MODE_PRIVATE)
    private val gson = Serializer.gson
    private val lock = Any()

    override suspend fun active() = access {
        when (storage.getString("active", null)) {
            "demo" -> read("demo", Credentials::class.java)
            "account" -> read("account", Credentials::class.java)
            else -> null
        }
    }

    override suspend fun demo() = access { read("demo", Credentials::class.java) }

    override suspend fun activate(credentials: Credentials) = access {
        val slot = if (credentials.demo) "demo" else "account"
        check(storage.edit()
            .putString(slot, encrypt(slot, gson.toJson(credentials)))
            .putString("active", slot)
            .commit())
    }

    override suspend fun signOut(credentials: Credentials) = access {
        val editor = storage.edit().remove("active")
        if (!credentials.demo) editor.remove("account")
        check(editor.commit())
    }

    override suspend fun pendingMessage(owner: UUID) =
        access { read("$owner.message", StoredPendingMessage::class.java)?.toPresentation() }

    override suspend fun saveMessage(owner: UUID, message: PendingMessage?) =
        access { write("$owner.message", message?.toStored()) }

    override suspend fun pendingTrade(owner: UUID) =
        access { read("$owner.trade", ApiTransactionRequest::class.java)?.toPresentation() }

    override suspend fun saveTrade(owner: UUID, request: TransactionRequest?) =
        access { write("$owner.trade", request?.toApi()) }

    private suspend fun <T> access(block: () -> T): T = withContext(Dispatchers.IO) {
        synchronized(lock, block)
    }

    private fun <T> read(slot: String, type: Class<T>): T? {
        val stored = storage.getString(slot, null) ?: return null
        return try {
            gson.fromJson(decrypt(slot, stored), type)
        } catch (_: GeneralSecurityException) {
            check(storage.edit().remove(slot).commit())
            null
        } catch (_: JsonParseException) {
            check(storage.edit().remove(slot).commit())
            null
        } catch (_: IllegalArgumentException) {
            check(storage.edit().remove(slot).commit())
            null
        }
    }

    private fun write(slot: String, value: Any?) {
        val editor = storage.edit()
        if (value == null) editor.remove(slot) else editor.putString(slot, encrypt(slot, gson.toJson(value)))
        check(editor.commit())
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
    }

    private fun encrypt(slot: String, value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, key())
            updateAAD(slot.toByteArray())
        }
        return encode(cipher.iv) + "." + encode(cipher.doFinal(value.toByteArray()))
    }

    private fun decrypt(slot: String, value: String): String {
        val parts = value.split('.', limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            updateAAD(slot.toByteArray())
        }
        return String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private fun encode(data: ByteArray) = Base64.encodeToString(data, Base64.NO_WRAP)

    private companion object {
        const val KEY_ALIAS = "invest-feature-session-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
