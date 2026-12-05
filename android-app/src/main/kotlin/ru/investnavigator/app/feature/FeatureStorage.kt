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
    val hasLocalName: Boolean = false,
    val interests: Set<String> = emptySet(),
    val route: String = "portfolio",
    val onboardingDone: Boolean = false,
    val selectedRisk: RiskProfile.Level? = null,
    val avatar: ProfileAvatar = ProfileAvatar.INITIAL,
    val experience: InvestingExperience? = null,
    val setupInProgress: Boolean = false,
)

internal interface FeatureSettings {
    suspend fun read(owner: UUID): OwnerSettings
    suspend fun name(owner: UUID, value: String)
    suspend fun interests(owner: UUID, value: Set<String>)
    suspend fun route(owner: UUID, value: String)
    suspend fun finishOnboarding(owner: UUID)
    suspend fun setupDraft(): SetupDraft
    suspend fun saveSetupDraft(draft: SetupDraft)
    suspend fun setupChoices(owner: UUID, draft: SetupDraft)
    suspend fun selectedRisk(owner: UUID, value: RiskProfile.Level?)
    suspend fun avatar(owner: UUID, value: ProfileAvatar)
}

internal class DataStoreFeatureSettings(context: Context) : FeatureSettings {
    private val data = context.applicationContext.featurePreferences

    private inline fun <reified T : Enum<T>> String?.storedEnum(): T? = enumValues<T>().firstOrNull { it.name == this }

    override suspend fun read(owner: UUID): OwnerSettings {
        val stored = data.data.first()
        return OwnerSettings(
            displayName = stored[stringPreferencesKey("$owner.name")].orEmpty(),
            hasLocalName = stored.contains(stringPreferencesKey("$owner.name")),
            interests = stored[stringSetPreferencesKey("$owner.interests")].orEmpty(),
            route = stored[stringPreferencesKey("$owner.route")] ?: "portfolio",
            onboardingDone = stored[stringPreferencesKey("$owner.onboarding")] == "done",
            selectedRisk = stored[stringPreferencesKey("$owner.selectedRisk")].storedEnum<RiskProfile.Level>(),
            avatar = stored[stringPreferencesKey("$owner.avatar")].storedEnum<ProfileAvatar>() ?: ProfileAvatar.INITIAL,
            experience = stored[stringPreferencesKey("$owner.experience")].storedEnum<InvestingExperience>(),
            setupInProgress = stored[stringPreferencesKey("$owner.onboarding")] == "pending",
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

    override suspend fun setupDraft(): SetupDraft {
        val stored = data.data.first()
        return SetupDraft(
            stage = stored[stringPreferencesKey("setup.stage")].storedEnum<SetupStage>() ?: SetupStage.EXPERIENCE,
            experience = stored[stringPreferencesKey("setup.experience")].storedEnum<InvestingExperience>(),
            modeOverride = stored[stringPreferencesKey("setup.mode")].storedEnum<ExperienceMode>(),
            risk = stored[stringPreferencesKey("setup.risk")].storedEnum<RiskProfile.Level>(),
            currency = stored[stringPreferencesKey("setup.currency")]?.takeIf { it in setupCurrencies } ?: "RUB",
            interests = stored[stringSetPreferencesKey("setup.interests")].orEmpty(),
        )
    }

    override suspend fun saveSetupDraft(draft: SetupDraft) {
        data.edit {
            it[stringPreferencesKey("setup.stage")] = draft.stage.name
            it[stringPreferencesKey("setup.experience")] = draft.experience?.name.orEmpty()
            it[stringPreferencesKey("setup.mode")] = draft.modeOverride?.name.orEmpty()
            it[stringPreferencesKey("setup.risk")] = draft.risk?.name.orEmpty()
            it[stringPreferencesKey("setup.currency")] = draft.currency
            it[stringSetPreferencesKey("setup.interests")] = draft.interests
        }
    }

    override suspend fun setupChoices(owner: UUID, draft: SetupDraft) {
        data.edit {
            it[stringPreferencesKey("$owner.onboarding")] = "pending"
            it[stringPreferencesKey("$owner.experience")] = draft.experience?.name.orEmpty()
            it[stringPreferencesKey("$owner.selectedRisk")] = draft.risk?.name.orEmpty()
            it[stringSetPreferencesKey("$owner.interests")] = draft.interests
        }
    }

    override suspend fun selectedRisk(owner: UUID, value: RiskProfile.Level?) {
        data.edit { it[stringPreferencesKey("$owner.selectedRisk")] = value?.name.orEmpty() }
    }

    override suspend fun avatar(owner: UUID, value: ProfileAvatar) {
        data.edit { it[stringPreferencesKey("$owner.avatar")] = value.name }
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
    suspend fun deviceDemo(): Credentials? = null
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
            "device" -> read("device", Credentials::class.java)
            else -> null
        }
    }

    override suspend fun demo() = access { read("demo", Credentials::class.java) }

    override suspend fun deviceDemo() = access { read("device", Credentials::class.java) }

    override suspend fun activate(credentials: Credentials) = access {
        val slot = when {
            credentials.deviceDemo -> "device"
            credentials.demo -> "demo"
            else -> "account"
        }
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
