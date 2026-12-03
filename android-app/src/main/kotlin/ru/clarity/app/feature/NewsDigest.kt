package ru.clarity.app.feature

import com.google.gson.Gson
import com.google.gson.JsonParseException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

internal data class NewsItem(val date: String, val fact: String, val url: String)

// Reviewed archive for a repeatable demonstration, including when the phone is offline.
internal val newsArchive = listOf(
    NewsItem("07.06.2024", "Банк России сохранил ставку на уровне 16% годовых.",
        "https://www.cbr.ru/press/event/?id=18753"),
    NewsItem("25.10.2024", "Банк России повысил ставку на два процентных пункта, до 21% годовых.",
        "https://cbr.ru/press/PR/?file=25102024_133000Key.htm"),
)

internal const val NEWS_LIMIT = 4

internal class NewsDigest(
    private val endpoint: String = "https://api.openai.com/v1/chat/completions",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS).retryOnConnectionFailure(false).followRedirects(false)
        .followSslRedirects(false).build(),
) {
    private val gson = Gson()
    private data class Message(val role: String, val content: String)
    private data class Choice(val message: Message?)
    private data class Completion(val choices: List<Choice>?)

    fun generate(key: String, reserveAttempt: () -> Boolean): String {
        val messages = listOf(
            Message("system", "Суммируй архивные сообщения Банка России по-русски в двух предложениях. Сохрани даты и цифры. Без прогнозов и советов."),
            Message("user", newsArchive.joinToString("\n") { "${it.date} · ${it.fact} ${it.url}" }),
        )
        val payload = gson.toJson(mapOf("model" to "gpt-4.1-mini", "max_completion_tokens" to 180, "messages" to messages))
        val request = Request.Builder().url(endpoint).header("Authorization", "Bearer ${key.trim()}")
            .post(payload.toRequestBody("application/json".toMediaType())).build()
        // Reserve before dispatch, including offline attempts. Prevent implicit HTTP follow-ups too.
        if (!reserveAttempt()) throw IOException("quota")
        var sent = false
        val singleRequest = client.newBuilder().addNetworkInterceptor { chain ->
            if (sent) throw IOException("repeat")
            sent = true
            chain.proceed(chain.request())
        }.build()
        return singleRequest.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("empty")
            val result = try {
                gson.fromJson(body.charStream(), Completion::class.java)?.choices?.firstOrNull()?.message?.content
            } catch (_: JsonParseException) { null }
            result?.trim()?.takeIf { it.isNotEmpty() }?.take(1600) ?: throw IOException("empty")
        }
    }
}
