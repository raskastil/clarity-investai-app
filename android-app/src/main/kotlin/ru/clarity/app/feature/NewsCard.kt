package ru.clarity.app.feature

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class NewsViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("clarity_news_archive_2024_v1", Context.MODE_PRIVATE)
    private val digest = NewsDigest()
    var used by mutableIntStateOf(prefs.getInt("used", 0))
        private set
    var cached by mutableStateOf(prefs.getString("summary", null))
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun generate(key: String) {
        if (busy || key.isBlank() || used >= NEWS_LIMIT) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                cached = withContext(Dispatchers.IO) {
                    val summary = digest.generate(key) {
                        synchronized(quotaLock) {
                            val count = prefs.getInt("used", 0)
                            count < NEWS_LIMIT && prefs.edit().putInt("used", count + 1).commit()
                        }
                    }
                    prefs.edit().putString("summary", summary).apply()
                    summary
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when (failure.message) {
                    "HTTP 401", "HTTP 403" -> "OpenAI отклонил ключ или доступ к модели."
                    "HTTP 429" -> "OpenAI сообщил об ограничении запросов или баланса."
                    else -> "Не удалось получить сводку. Проверьте подключение. Архив доступен ниже."
                }
            } finally {
                used = prefs.getInt("used", 0)
                busy = false
            }
        }
    }

    private companion object { val quotaLock = Any() }
}

@Composable
internal fun NewsCard(model: NewsViewModel = viewModel()) {
    var showKey by remember { mutableStateOf(false) }
    var sources by rememberSaveable { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    FeatureCard {
        Text("Коротко о новостях", style = MaterialTheme.typography.titleLarge)
        Text("Архив Банка России · июнь — октябрь 2024", style = MaterialTheme.typography.labelLarge)
        Text(model.cached ?: "В июне ставка осталась на уровне 16%. В октябре Банк России поднял её до 21%.")
        Text(if (model.cached == null) "Демо-сводка · встроенный текст" else "Сохранённая сводка OpenAI · на этом устройстве",
            style = MaterialTheme.typography.bodySmall)
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = { showKey = true }, enabled = !model.busy && model.used < NEWS_LIMIT) {
            Text(if (model.busy) "Получаем сводку…" else "Сводка с OpenAI")
        }
        Text("Доступно запросов: ${NEWS_LIMIT - model.used} из $NEWS_LIMIT", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { sources = !sources }) { Text(if (sources) "Скрыть источники" else "Источники (2)") }
        if (sources) newsArchive.forEach {
            HorizontalDivider()
            Text("${it.date} · ${it.fact}")
            TextButton(onClick = { uri.openUri(it.url) }) { Text("Публикация Банка России") }
        }
    }
    if (showKey) {
        var key by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showKey = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("Сводка с OpenAI") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("В OpenAI будут отправлены две архивные новости. Одна попытка расходует один запрос.")
                    OutlinedTextField(key, { key = it }, singleLine = true,
                        label = { Text("API-ключ OpenAI") }, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    Text("Ключ используется только для этой попытки.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = key.isNotBlank(), onClick = {
                    model.generate(key)
                    key = ""
                    showKey = false
                }) { Text("Отправить") }
            },
            dismissButton = { TextButton(onClick = { showKey = false }) { Text("Отмена") } },
        )
    }
}
