package ru.investnavigator.app.feature

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import ru.investnavigator.app.BuildConfig

internal data class DepthUiState(
    val book: DepthSnapshot? = null,
    val unavailable: DepthUnavailableReason? = null,
    val error: Int? = null,
    val retrying: Boolean = false,
)

/** One feed per instrument in the current account. Only a resumed screen owns the request coroutine. */
internal class DepthFeed(
    val pollMillis: Long = BuildConfig.DEPTH_POLL_MILLIS,
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val fetch: suspend () -> MarketDepth,
) {
    private val polling = Mutex()
    private val mutable = MutableStateFlow(DepthUiState())
    val state = mutable.asStateFlow()

    suspend fun observe(lifecycle: Lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            polling.withLock { poll() }
        }
    }

    private suspend fun poll() {
        var retryDelay = pollMillis
        while (true) {
            val started = elapsedMillis()
            val next = try {
                val response = withTimeoutOrNull(12_000) { fetch() } ?: throw SocketTimeoutException()
                currentCoroutineContext().ensureActive()
                accept(response)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (error is FeatureFailure && error.status in 400..499 && error.status !in listOf(408, 429)) {
                    mutable.value = DepthUiState(error = error.featureError())
                    return
                }
                mutable.value.copy(error = error.featureError(), retrying = true)
            }
            mutable.value = next
            if (next.unavailable != null && !next.retrying) return
            if (next.retrying) {
                retryDelay = minOf(retryDelay * 2, 30_000L)
                delay(retryDelay)
            } else {
                retryDelay = pollMillis
                delay((pollMillis - (elapsedMillis() - started)).coerceAtLeast(1L))
            }
        }
    }

    private fun accept(response: MarketDepth): DepthUiState {
        val previous = mutable.value
        val incoming = response.snapshot ?: return when (response.unavailableReason) {
            null, DepthUnavailableReason.PROVIDER_UNAVAILABLE -> DepthUiState(
                book = previous.book, unavailable = DepthUnavailableReason.PROVIDER_UNAVAILABLE, retrying = true,
            )
            else -> DepthUiState(unavailable = response.unavailableReason)
        }
        val last = previous.book
        val book = when {
            last == null || incoming.observedAt.isAfter(last.observedAt) -> incoming
            incoming.observedAt.isBefore(last.observedAt) -> return previous
            // A cached observation may acquire a new freshness status, but never new levels.
            incoming.freshness != last.freshness -> last.copy(freshness = incoming.freshness)
            else -> last
        }
        return DepthUiState(book = book, retrying = book.freshness == FreshnessStatus.STALE)
    }
}
