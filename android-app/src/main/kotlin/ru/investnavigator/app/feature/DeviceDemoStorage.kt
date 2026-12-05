package ru.investnavigator.app.feature

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import ru.investnavigator.api.infrastructure.Serializer

internal data class DeviceChat(val conversation: Conversation, val exchanges: List<DeviceExchange> = emptyList())
internal data class DeviceExchange(val request: ChatRequest, val turn: ChatTurn)
internal data class DeviceDemoData(
    val profile: Profile, val risk: RiskProfile? = null,
    val trades: List<DeviceTrade> = deviceAssets.values.map(DeviceAsset::initialTrade),
    val chats: List<DeviceChat> = emptyList(),
)

internal interface DeviceDemoStorage {
    suspend fun read(): DeviceDemoData?
    suspend fun edit(transform: (DeviceDemoData?) -> DeviceDemoData): DeviceDemoData
}

private val Context.deviceArchive by preferencesDataStore("clarity_device_demo_v1")
private val archiveKey = stringPreferencesKey("portfolio")

internal class AndroidDemoStorage(context: Context) : DeviceDemoStorage {
    private val data = context.applicationContext.deviceArchive
    private fun decode(text: String?) = text?.let { Serializer.gson.fromJson(it, DeviceDemoData::class.java) }

    override suspend fun read() = withContext(Dispatchers.IO) { decode(data.data.first()[archiveKey]) }
    override suspend fun edit(transform: (DeviceDemoData?) -> DeviceDemoData): DeviceDemoData {
        lateinit var updated: DeviceDemoData
        data.edit { prefs ->
            updated = transform(decode(prefs[archiveKey]))
            prefs[archiveKey] = Serializer.gson.toJson(updated)
        }
        return updated
    }
}
