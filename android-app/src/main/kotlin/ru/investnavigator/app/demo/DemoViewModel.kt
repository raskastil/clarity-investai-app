package ru.investnavigator.app.demo

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import ru.investnavigator.api.models.ChatMessage
import ru.investnavigator.api.models.ChatRequest
import ru.investnavigator.api.models.ExperienceMode
import java.io.IOException
import java.util.UUID

private val Context.demoStore by preferencesDataStore("invest-demo")
private val tokenKey = stringPreferencesKey("token")
private val modeKey = stringPreferencesKey("mode")
private val conversationKey = stringPreferencesKey("conversation")

internal data class DemoCredentials(val token: String, val mode: ExperienceMode, val conversation: UUID)

internal sealed interface Load<out T> {
    data object Pending : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

internal data class DemoState(
    val session: Load<DemoCredentials?> = Load.Pending,
    val opening: Boolean = false,
    val welcomeError: String? = null,
    val portfolio: Load<PortfolioData> = Load.Pending,
    val instrument: Load<InstrumentData> = Load.Pending,
    val messages: Load<List<ChatMessage>> = Load.Pending,
    val sending: Boolean = false,
    val chatText: String = "",
    val chatError: String? = null
)

internal class DemoViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.demoStore
    private val mutable = MutableStateFlow(DemoState())
    val state = mutable.asStateFlow()
    private var client: DemoApi? = null
    private var instrumentJob: Job? = null
    private var lastAttempt: ChatRequest? = null

    init { restore() }

    fun restore() {
        mutable.update { it.copy(session = Load.Pending) }
        viewModelScope.launch {
            val restored = load {
                val preferences = store.data.first()
                val token = preferences[tokenKey] ?: return@load null
                val mode = ExperienceMode.decode(preferences[modeKey]) ?: return@load null
                val conversation = preferences[conversationKey]?.let(UUID::fromString) ?: return@load null
                DemoCredentials(token, mode, conversation)
            }
            client = (restored as? Load.Ready)?.value?.let { DemoApi(it.token) }
            mutable.update { it.copy(session = restored) }
        }
    }

    fun open(mode: ExperienceMode) {
        if (state.value.opening) return
        mutable.update { it.copy(opening = true, welcomeError = null) }
        viewModelScope.launch {
            when (val result = load {
                val session = DemoApi().open(mode)
                val credentials = DemoCredentials(session.accessToken, session.profile.mode, UUID.randomUUID())
                store.edit { preferences ->
                    preferences[tokenKey] = credentials.token
                    preferences[modeKey] = credentials.mode.value
                    preferences[conversationKey] = credentials.conversation.toString()
                }
                credentials
            }) {
                is Load.Ready -> {
                    client = DemoApi(result.value.token)
                    mutable.update { DemoState(session = Load.Ready(result.value)) }
                }
                is Load.Failed -> mutable.update { it.copy(opening = false, welcomeError = result.message) }
                Load.Pending -> error("Load did not finish")
            }
        }
    }

    fun restart() {
        viewModelScope.launch {
            when (val result = load { store.edit { it.clear() } }) {
                is Load.Ready -> {
                    instrumentJob?.cancel()
                    lastAttempt = null
                    client = null
                    mutable.update { DemoState(session = Load.Ready(null)) }
                }
                is Load.Failed -> mutable.update { it.copy(portfolio = result) }
                Load.Pending -> error("Load did not finish")
            }
        }
    }

    fun loadPortfolio() {
        val api = client ?: return
        mutable.update { it.copy(portfolio = Load.Pending) }
        viewModelScope.launch {
            val result = load { api.portfolio() }
            mutable.update { it.copy(portfolio = result) }
        }
    }

    fun loadInstrument(id: String) {
        val api = client ?: return
        instrumentJob?.cancel()
        mutable.update { it.copy(instrument = Load.Pending) }
        instrumentJob = viewModelScope.launch {
            val result = load { api.instrument(id) }
            mutable.update { it.copy(instrument = result) }
        }
    }

    fun loadChat() {
        val api = client ?: return
        val credentials = (state.value.session as? Load.Ready)?.value ?: return
        if (state.value.sending) return
        mutable.update { it.copy(messages = Load.Pending, chatError = null) }
        viewModelScope.launch {
            val result = load { api.messages(credentials.conversation) }
            mutable.update { it.copy(messages = result) }
        }
    }

    fun editQuestion(text: String) {
        if (text.length <= 600) mutable.update { it.copy(chatText = text) }
    }

    fun ask() {
        val api = client ?: return
        val snapshot = state.value
        val prior = (snapshot.messages as? Load.Ready)?.value ?: return
        val credentials = (snapshot.session as? Load.Ready)?.value ?: return
        val text = snapshot.chatText.trim()
        if (snapshot.sending || text.isEmpty()) return
        val request = lastAttempt?.takeIf { it.text == text }
            ?: ChatRequest(UUID.randomUUID(), text, instrumentId = sberId)
        lastAttempt = request
        mutable.update { it.copy(sending = true, chatError = null) }
        viewModelScope.launch {
            when (val result = load { api.ask(credentials.conversation, request) }) {
                is Load.Ready -> {
                    lastAttempt = null
                    val turn = result.value
                    val messages = (prior + turn.user + turn.assistant).distinctBy { it.id }
                    mutable.update { it.copy(messages = Load.Ready(messages), chatText = "", sending = false) }
                }
                is Load.Failed -> mutable.update { it.copy(sending = false, chatError = result.message) }
                Load.Pending -> error("Load did not finish")
            }
        }
    }

    private suspend fun <T> load(action: suspend () -> T): Load<T> = try {
        Load.Ready(action())
    } catch (error: CancellationException) {
        throw error
    } catch (_: IOException) {
        Load.Failed("Не удалось подключиться к локальному серверу.")
    } catch (error: HttpException) {
        if (error.code() == 401) Load.Failed("Учебная сессия недоступна. Откройте новую сессию.")
        else Load.Failed("Локальный сервер вернул ошибку (${error.code()}).")
    } catch (_: Exception) {
        Load.Failed("Не удалось загрузить данные. Попробуйте ещё раз.")
    }
}
