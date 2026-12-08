package ru.investnavigator.app.feature

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DepthFeedTest {
    private val id = "MOEX:TQBR:SBER"

    private class Screen : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private fun TestScope.deviceFeed() = DeviceFeed(object : Clock() {
        override fun instant(): Instant = Instant.ofEpochMilli(currentTime)
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
    }) { emptyList() }

    @Test
    fun resumedScreenAppliesOneNewBookPerSecondAndCancelsInFlightOnExit() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val screen = Screen()
            val device = deviceFeed()
            val starts = mutableListOf<Long>()
            var active = 0
            var peak = 0
            val feed = DepthFeed(1_000, { currentTime }) {
                starts += currentTime
                peak = maxOf(peak, ++active)
                try {
                    delay(200)
                    device.depth(id)
                } finally {
                    active--
                }
            }
            val observer = backgroundScope.launch { feed.observe(screen.lifecycle) }
            val bids = mutableListOf<List<DepthLevel>>()
            screen.lifecycle.currentState = Lifecycle.State.RESUMED
            repeat(8) { tick ->
                advanceTimeBy(if (tick == 0) 200 else 1_000)
                runCurrent()
                val book = feed.state.value.book!!
                assertEquals(tick.toLong(), book.observedAt.toEpochSecond())
                bids += book.bids
            }
            assertEquals(8, bids.distinct().size)
            assertEquals((0L..7L).map { it * 1_000 }, starts)
            advanceTimeBy(850) // Ninth request started at 8 s, still suspended.
            runCurrent()
            assertEquals(1, active)
            screen.lifecycle.currentState = Lifecycle.State.STARTED
            runCurrent()
            assertEquals(0, active)
            advanceTimeBy(10_000)
            assertEquals(9, starts.size)
            assertEquals(7, feed.state.value.book!!.observedAt.toEpochSecond())
            screen.lifecycle.currentState = Lifecycle.State.RESUMED
            advanceTimeBy(2_250)
            assertEquals(listOf(18_050L, 19_050L, 20_050L), starts.takeLast(3))
            observer.cancelAndJoin() // Navigation disposes the screen even if the Activity is resumed.
            val exited = starts.size
            advanceTimeBy(10_000)
            assertEquals(exited, starts.size)
            val reopened = backgroundScope.launch { feed.observe(screen.lifecycle) }
            advanceTimeBy(2_250)
            assertEquals(3, starts.size - exited)
            assertEquals(1, peak)
            reopened.cancelAndJoin()
            assertEquals(0, active)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun outageAndRateLimitRetainObservationThenRecoverWithoutLoadingTheLadderAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val screen = Screen()
            screen.lifecycle.currentState = Lifecycle.State.RESUMED
            val device = deviceFeed()
            val initial = device.depth(id).snapshot!!.copy(source = DepthSource.KRAKEN_SPOT_REST,
                freshness = FreshnessStatus.FRESH)
            val duplicate = initial.copy(bids = emptyList())
            val late = duplicate.copy(observedAt = initial.observedAt.minusSeconds(1))
            val recovered = initial.copy(observedAt = initial.observedAt.plusSeconds(18))
            val calls = mutableListOf<Long>()
            val feed = DepthFeed(1_000, { currentTime }) {
                calls += currentTime
                when (calls.size) {
                    1 -> MarketDepth(initial, null)
                    2 -> MarketDepth(duplicate, null)
                    3 -> MarketDepth(late, null)
                    4 -> throw FeatureFailure(429)
                    5 -> MarketDepth(null, DepthUnavailableReason.PROVIDER_UNAVAILABLE)
                    6 -> throw java.io.IOException()
                    else -> MarketDepth(recovered, null)
                }
            }
            val observer = backgroundScope.launch { feed.observe(screen.lifecycle) }
            advanceTimeBy(2_500)
            assertSame(initial, feed.state.value.book)
            advanceTimeBy(13_000)
            assertSame(initial, feed.state.value.book)
            assertTrue(feed.state.value.retrying)
            advanceTimeBy(3_000)
            assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L, 5_000L, 9_000L, 17_000L, 18_000L), calls)
            assertSame(recovered, feed.state.value.book)
            assertFalse(feed.state.value.retrying)
            observer.cancelAndJoin()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun initialTimeoutRetriesAndSubscriptionRequiredStopsUntilNextEntry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val screen = Screen()
            screen.lifecycle.currentState = Lifecycle.State.RESUMED
            var calls = 0
            val feed = DepthFeed(500, { currentTime }) {
                if (++calls == 1) delay(15_000)
                MarketDepth(null, DepthUnavailableReason.SUBSCRIPTION_REQUIRED)
            }
            val observer = backgroundScope.launch { feed.observe(screen.lifecycle) }
            advanceTimeBy(12_001)
            assertNull(feed.state.value.book)
            assertTrue(feed.state.value.retrying)
            advanceTimeBy(65_000)
            assertEquals(2, calls)
            assertFalse(feed.state.value.retrying)
            assertEquals(DepthUnavailableReason.SUBSCRIPTION_REQUIRED, feed.state.value.unavailable)
            observer.cancelAndJoin()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
