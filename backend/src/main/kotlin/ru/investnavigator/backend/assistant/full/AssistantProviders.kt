package ru.investnavigator.backend.assistant.full

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

enum class AssistantProviderMode { DETERMINISTIC, OLLAMA, OPENAI_COMPATIBLE }
enum class AssistantProviderStatus {
    DISABLED, CONFIGURED, MISCONFIGURED, READY, FALLBACK, NOT_ENTITLED, OPT_IN_REQUIRED, NO_EVIDENCE,
}

data class AssistantModeStatus(val mode: AssistantProviderMode, val status: AssistantProviderStatus)

data class AssistantProviderInput(
    val intent: String,
    val choices: Map<String, List<String>>,
    val facts: Map<String, Map<String, String>>,
)

data class AssistantProviderSelection(val lead: String, val evidenceRefs: List<String>)

interface AssistantProvider {
    val modeStatus: AssistantModeStatus
    suspend fun select(input: AssistantProviderInput): AssistantProviderSelection?
}

class AssistantProviderConfig(
    private val mode: AssistantProviderMode = AssistantProviderMode.DETERMINISTIC,
    private val baseUrl: String? = null,
    private val model: String? = null,
    private val apiKey: String? = null,
    private val timeoutMillis: Long = 1_200,
) {
    fun createProvider(): AssistantProvider = createProvider(OkHttpClient.Builder())

    internal fun createProvider(http: OkHttpClient.Builder): AssistantProvider {
        if (mode == AssistantProviderMode.DETERMINISTIC) {
            return InactiveProvider(AssistantModeStatus(mode, AssistantProviderStatus.DISABLED))
        }
        val endpoint = endpoint()
        if (endpoint == null || model == null || !MODEL.matches(model) || timeoutMillis !in 100..2_000 ||
            (mode == AssistantProviderMode.OPENAI_COMPATIBLE && apiKey.isNullOrBlank()) ||
            apiKey?.let { it.length > 4_096 || it.any { char -> char.code !in 33..126 } } == true
        ) {
            return InactiveProvider(AssistantModeStatus(mode, AssistantProviderStatus.MISCONFIGURED))
        }
        return HttpAssistantProvider(mode, endpoint, model, apiKey, timeoutMillis, http)
    }

    private fun endpoint(): HttpUrl? {
        val configured = baseUrl ?: if (mode == AssistantProviderMode.OLLAMA) "http://127.0.0.1:11434" else return null
        if (configured.length > 2_048) return null
        val url = configured.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
        val path = when (mode) {
            AssistantProviderMode.OLLAMA -> {
                if (url.host !in setOf("127.0.0.1", "::1", "localhost")) return null
                "api/chat"
            }
            AssistantProviderMode.OPENAI_COMPATIBLE -> {
                if (!url.isHttps) return null
                "chat/completions"
            }
            AssistantProviderMode.DETERMINISTIC -> return null
        }
        val builder = url.newBuilder()
        if (url.pathSegments.last().isEmpty()) builder.removePathSegment(url.pathSegments.lastIndex)
        return builder.addPathSegments(path).build()
    }

    companion object {
        private val MODEL = Regex("[A-Za-z0-9][A-Za-z0-9:._/-]{0,127}")

        fun fromEnvironment(value: (String) -> String? = System::getenv): AssistantProviderConfig {
            val mode = when (value("ASSISTANT_PROVIDER")?.lowercase(Locale.ROOT)) {
                "ollama" -> AssistantProviderMode.OLLAMA
                "openai", "openai-compatible", "openai_compatible" -> AssistantProviderMode.OPENAI_COMPATIBLE
                else -> AssistantProviderMode.DETERMINISTIC
            }
            return AssistantProviderConfig(
                mode,
                value("ASSISTANT_PROVIDER_BASE_URL"),
                value("ASSISTANT_PROVIDER_MODEL"),
                value("ASSISTANT_PROVIDER_API_KEY"),
                value("ASSISTANT_PROVIDER_TIMEOUT_MS")?.let { it.toLongOrNull() ?: -1 } ?: 1_200,
            )
        }
    }
}

private class InactiveProvider(override val modeStatus: AssistantModeStatus) : AssistantProvider {
    override suspend fun select(input: AssistantProviderInput): AssistantProviderSelection? = null
}

private class HttpAssistantProvider(
    mode: AssistantProviderMode,
    private val endpoint: HttpUrl,
    private val model: String,
    private val apiKey: String?,
    timeoutMillis: Long,
    httpBuilder: OkHttpClient.Builder,
) : AssistantProvider {
    override val modeStatus = AssistantModeStatus(mode, AssistantProviderStatus.CONFIGURED)
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()
    private val http = httpBuilder
        .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .apply {
            if (mode == AssistantProviderMode.OLLAMA) {
                proxy(Proxy.NO_PROXY)
                dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        Dns.SYSTEM.lookup(hostname).filter { it.isLoopbackAddress }
                            .ifEmpty { throw UnknownHostException(hostname) }
                })
            }
        }
        .build()

    override suspend fun select(input: AssistantProviderInput): AssistantProviderSelection? {
        val ollama = modeStatus.mode == AssistantProviderMode.OLLAMA
        val payload = linkedMapOf<String, Any>(
            "model" to model,
            "stream" to false,
            "messages" to listOf(
                mapOf(
                    "role" to "system",
                    "content" to "Choose a single lead from choices for the given intent. Return only a JSON object " +
                        "with lead and evidenceRefs, using the exact refs of that lead. Never supply answer text, new facts or tools.",
                ),
                mapOf("role" to "user", "content" to gson.toJson(input)),
            ),
        )
        if (ollama) {
            payload["format"] = "json"
            payload["options"] = mapOf("temperature" to 0, "num_predict" to 160)
        } else {
            payload["temperature"] = 0
            payload["max_tokens"] = 160
        }
        val body = gson.toJson(payload)
        if (body.toByteArray(Charsets.UTF_8).size > 8_192) return null
        val request = Request.Builder().url(endpoint).post(body.toRequestBody("application/json".toMediaType()))
        if (!apiKey.isNullOrBlank()) request.header("Authorization", "Bearer ${apiKey}")
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = response.use { runCatching { selection(it, ollama) }.getOrNull() }
                    continuation.resume(result)
                }
            })
        }
    }

    private fun selection(response: Response, ollama: Boolean): AssistantProviderSelection? {
        if (!response.isSuccessful) return null
        val body = response.body ?: return null
        val bytes = body.source()
        if (bytes.request(16_385)) return null
        val envelope = gson.fromJson(bytes.readUtf8(), JsonObject::class.java) ?: return null
        val message = if (ollama) envelope.getAsJsonObject("message")
        else envelope.getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("message")
        val content = message.get("content") ?: return null
        if (!content.isJsonPrimitive || !content.asJsonPrimitive.isString || content.asString.length > 512) return null
        val selection = gson.fromJson(content.asString, JsonObject::class.java) ?: return null
        if (selection.keySet() != setOf("lead", "evidenceRefs")) return null
        val lead = selection.get("lead").asJsonPrimitive
        val refs = selection.getAsJsonArray("evidenceRefs")
        if (!lead.isString || lead.asString.length > 32 || refs.size() > 4) return null
        val ids = refs.map {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isString || it.asString.length > 32) return null
            it.asString
        }
        return AssistantProviderSelection(lead.asString, ids)
    }
}
