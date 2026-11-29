package ru.investnavigator.backend.market.full

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import ru.investnavigator.api.models.Candle
import ru.investnavigator.api.models.CandleInterval
import ru.investnavigator.api.models.DataSource
import ru.investnavigator.api.models.FreshnessStatus
import ru.investnavigator.api.models.SourceKind
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Transport injection point. Implementations return the original response bytes or throw IOException. */
fun interface MarketHttp {
    @Throws(IOException::class)
    fun get(url: HttpUrl): ByteArray
}

class PublicMarketHttp : MarketHttp {
    private val client = OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    private val permits = Semaphore(6)
    private val retryAt = mutableMapOf<String, Long>()

    override fun get(url: HttpUrl): ByteArray {
        require(url.isHttps)
        val now = System.nanoTime()
        val coolingDown = synchronized(retryAt) {
            val deadline = retryAt[url.host]
            deadline != null && deadline - now > 0
        }
        if (coolingDown || !permits.tryAcquire()) throw IOException("Market provider temporarily limited")

        try {
            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                if (response.code == 429 || response.code in 500..599) {
                    coolDown(url.host, retrySeconds(response.header("Retry-After")))
                }
                if (!response.isSuccessful) throw MarketHttpStatus(response.code)
                val source = response.body?.source() ?: throw IOException("Missing provider response")
                if (source.request(MAX_BODY_BYTES + 1)) throw IOException("Market response exceeds size limit")
                return source.readByteArray()
            }
        } catch (failure: IOException) {
            if (failure !is MarketHttpStatus) coolDown(url.host, 15)
            throw failure
        } finally {
            permits.release()
        }
    }

    private fun coolDown(host: String, seconds: Long) = synchronized(retryAt) {
        val now = System.nanoTime()
        val duration = TimeUnit.SECONDS.toNanos(seconds)
        val previous = retryAt[host]
        if (previous == null || previous - now < duration) retryAt[host] = now + duration
    }

    private fun retrySeconds(retryAfter: String?): Long {
        if (retryAfter == null) return 30
        val seconds = retryAfter.toLongOrNull() ?: try {
            val date = ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME)
            Duration.between(Instant.now(), date.toInstant()).seconds
        } catch (_: DateTimeParseException) {
            30
        }
        return seconds.coerceIn(15, 300)
    }

    private companion object {
        const val MAX_BODY_BYTES = 2_000_000L
    }
}

internal class MarketHttpStatus(val status: Int) : IOException("Market provider HTTP $status")
internal class InvalidMarketData : IOException("Unexpected market provider payload")

internal data class Observation<T>(
    val value: T,
    val asOf: Instant,
    val fetchedAt: Instant
)

internal data class ProviderResult<T>(
    val observation: Observation<T>? = null,
    val failure: Boolean = false
)

private data class Cached<T>(
    val result: ProviderResult<T>,
    val expiresAt: Instant,
    val lastSuccess: Observation<T>?
)

/** Bounds stored keys and concurrent loads, including arbitrary FX date lookups. */
internal class ProviderCache<K, T>(
    private val clock: Clock,
    private val ttl: Duration,
    private val staleFor: Duration,
    private val capacity: Int = 32
) {
    private val entries = LinkedHashMap<K, Cached<T>>(16, 0.75f, true)
    private val loads = mutableMapOf<K, CompletableFuture<ProviderResult<T>>>()

    fun get(key: K, load: () -> Observation<T>?): ProviderResult<T> {
        val previous: Cached<T>?
        val pending: CompletableFuture<ProviderResult<T>>
        val startsLoad: Boolean
        synchronized(this) {
            previous = entries[key]
            val now = clock.instant()
            if (previous != null && now < previous.expiresAt) return previous.result
            val inFlight = loads[key]
            startsLoad = inFlight == null
            if (startsLoad && loads.size >= MAX_LOADS) {
                return ProviderResult(usable(previous?.lastSuccess, now), failure = true)
            }
            pending = inFlight ?: CompletableFuture<ProviderResult<T>>().also { loads[key] = it }
        }
        if (!startsLoad) return pending.join()

        try {
            val result = try {
                ProviderResult(load())
            } catch (_: IOException) {
                ProviderResult(usable(previous?.lastSuccess, clock.instant()), failure = true)
            }
            val now = clock.instant()
            val retryAt = now.plus(RETRY_DELAY)
            val expiresAt = when {
                result.failure && result.observation != null ->
                    minOf(retryAt, result.observation.fetchedAt.plus(staleFor))
                result.observation == null -> retryAt
                else -> now.plus(ttl)
            }
            synchronized(this) {
                val lastSuccess = if (result.failure) previous?.lastSuccess else result.observation
                entries[key] = Cached(result, expiresAt, lastSuccess)
                if (entries.size > capacity) entries.remove(entries.keys.first())
            }
            pending.complete(result)
            return result
        } catch (error: Throwable) {
            pending.completeExceptionally(error)
            throw error
        } finally {
            synchronized(this) { loads.remove(key) }
        }
    }

    private fun usable(observation: Observation<T>?, now: Instant): Observation<T>? =
        observation?.takeIf { now < it.fetchedAt.plus(staleFor) }

    private companion object {
        const val MAX_LOADS = 8
        val RETRY_DELAY: Duration = Duration.ofSeconds(30)
    }
}

internal enum class MarketStatus(val wireValue: FreshnessStatus) {
    DEMO(FreshnessStatus.SNAPSHOT),
    FRESH(FreshnessStatus.FRESH),
    DELAYED(FreshnessStatus.DELAYED),
    STALE(FreshnessStatus.STALE),
    UNAVAILABLE(FreshnessStatus.UNAVAILABLE)
}

internal enum class Feed(private val kind: SourceKind, private val displayName: String) {
    DEMO(SourceKind.SYNTHETIC, "Учебные данные ИнвестНавигатора"),
    MOEX(SourceKind.EXCHANGE, "MOEX ISS"),
    KRAKEN(SourceKind.EXCHANGE, "Kraken"),
    KRAKEN_TICKER(SourceKind.EXCHANGE, "Kraken (время получения)"),
    CBR(SourceKind.AGGREGATOR, "Банк России"),
    IDENTITY(SourceKind.MANUAL, "Тождественный курс");

    fun source(asOf: Instant, fetchedAt: Instant?, status: MarketStatus): DataSource =
        DataSource(kind = kind, name = displayName, timestamp = asOf.atOffset(ZoneOffset.UTC),
            fetchedAt = fetchedAt?.atOffset(ZoneOffset.UTC), freshness = status.wireValue)

    fun source(result: ProviderResult<*>, now: Instant, status: MarketStatus): DataSource {
        val observation = result.observation ?: return source(now, null, MarketStatus.UNAVAILABLE)
        return source(observation.asOf, observation.fetchedAt, if (result.failure) MarketStatus.STALE else status)
    }
}

internal val MOSCOW: ZoneId = ZoneId.of("Europe/Moscow")
internal val CURRENCY_CODE = Regex("[A-Z]{3}")

internal fun BigDecimal.text(): String = stripTrailingZeros().toPlainString()
internal fun BigDecimal.positive(): BigDecimal? = takeIf { signum() > 0 }

internal fun percent(current: BigDecimal, reference: BigDecimal): String =
    current.subtract(reference).movePointRight(2).divide(reference, 2, RoundingMode.HALF_UP).toPlainString()

internal fun fxRate(fromRub: BigDecimal, toRub: BigDecimal): String =
    fromRub.divide(toRub, MathContext.DECIMAL128).text()

internal val CandleInterval.minutes: Int
    get() = when (value) {
        "1D" -> 1440
        "1H" -> 60
        "15M" -> 15
        else -> error("Unsupported contract candle interval: $value")
    }

internal fun candle(
    start: Instant,
    open: BigDecimal?,
    high: BigDecimal?,
    low: BigDecimal?,
    close: BigDecimal?,
    volume: BigDecimal?,
    complete: Boolean,
    sessionZone: ZoneId
): Candle? {
    if (open == null || high == null || low == null || close == null ||
        low.signum() <= 0 || open !in low..high || close !in low..high ||
        (volume != null && volume.signum() < 0)
    ) return null

    return Candle(
        timestamp = start.atOffset(ZoneOffset.UTC),
        open = open.text(),
        high = high.text(),
        low = low.text(),
        close = close.text(),
        volume = volume?.text(),
        complete = complete,
        sessionDate = start.atZone(sessionZone).toLocalDate()
    )
}

internal fun List<Candle>.normalize(limit: Int): List<Candle> =
    groupBy { it.timestamp }.values.mapNotNull { duplicates ->
        duplicates.distinct().singleOrNull()
    }.sortedBy { it.timestamp }.takeLast(limit)

internal fun MarketHttp.json(url: HttpUrl): JsonObject = try {
    JsonParser.parseString(get(url).toString(Charsets.UTF_8)).asJsonObject
} catch (_: RuntimeException) {
    throw InvalidMarketData()
}

internal fun JsonElement?.string(): String? =
    this?.takeIf { it.isJsonPrimitive }?.asString

internal fun JsonElement?.decimal(): BigDecimal? =
    string()?.takeIf { it.length <= 40 }?.toBigDecimalOrNull()?.takeIf { it.scale() in -12..18 }
