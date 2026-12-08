package ru.investnavigator.app.feature

import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Clock
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import ru.investnavigator.app.BuildConfig
import ru.investnavigator.app.demo.MainActivity

class MarketDepthScreenTest {
    @Test
    fun levelsAndTimestampAdvanceOnScreenAndRequestsStopOnBackgroundAndExit() {
        val device = DeviceFeed(Clock.systemUTC()) { emptyList() }
        val starts = CopyOnWriteArrayList<Long>()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val feed = DepthFeed(1_000) {
            starts.add(SystemClock.elapsedRealtime())
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            try {
                delay(80)
                device.depth("MOEX:TQBR:SBER")
            } finally {
                active.decrementAndGet()
            }
        }

        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            fun showDepth() = screen.onActivity { activity ->
                activity.setContent {
                    MaterialTheme { MarketDepthScreen("SBER", false, feed, back = {}) }
                }
            }
            showDepth()
            val books = mutableListOf<DepthSnapshot>()
            val start = SystemClock.elapsedRealtime()
            while (books.size < 6 && SystemClock.elapsedRealtime() - start < 15_000) {
                val book = feed.state.value.book
                if (book != null && book.observedAt != books.lastOrNull()?.observedAt && isVisible(book, "Учебный стакан")) books += book
                SystemClock.sleep(60)
            }
            assertEquals("Visible observations", 6, books.size)
            assertEquals(6, books.map { it.asks.first().quantity }.distinct().size)
            val intervals = starts.zipWithNext { a, b -> b - a }
            assertTrue("Start intervals: $intervals", intervals.sorted()[intervals.size / 2] in 850L..1_150L)

            screen.moveToState(Lifecycle.State.CREATED)
            val beforeBackground = starts.size
            SystemClock.sleep(2_200)
            assertEquals(beforeBackground, starts.size)
            assertEquals(0, active.get())
            screen.moveToState(Lifecycle.State.RESUMED)
            waitForThreeCalls(starts, beforeBackground)
            screen.onActivity { it.setContent {} }
            val afterExit = starts.size
            SystemClock.sleep(2_200)
            assertEquals(afterExit, starts.size)
            assertEquals(0, active.get())
            showDepth()
            waitForThreeCalls(starts, afterExit)
            assertEquals(1, peak.get())
            Log.i("ClarityDepthTest", "visible=${books.size} askQty=${books.map { it.asks.first().quantity }} " +
                "intervalMs=$intervals background=0 disposed=0 peak=${peak.get()}")
        }
    }

    @Test
    fun rateLimitKeepsVisibleLadderUntilANewerSnapshotArrives() {
        val clock = Clock.systemUTC()
        val first = DeviceFeed(clock) { emptyList() }.depth("MOEX:TQBR:SBER")
        val second = DeviceFeed(Clock.offset(clock, java.time.Duration.ofSeconds(1))) { emptyList() }
            .depth("MOEX:TQBR:SBER")
        val fail = CompletableDeferred<Unit>()
        val recover = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val feed = DepthFeed(500) {
            when (calls.incrementAndGet()) {
                1 -> first
                2 -> {
                    fail.await()
                    throw FeatureFailure(429)
                }
                else -> {
                    recover.await()
                    second
                }
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            var semantics: SemanticsOwner? = null
            screen.onActivity { activity ->
                activity.setContent {
                    semantics = (LocalView.current as RootForTest).semanticsOwner
                    MaterialTheme { MarketDepthScreen("SBER", false, feed, back = {}) }
                }
            }

            // Compare the same Compose node before, during and after recovery.
            fun awaitLadder(book: DepthSnapshot, reconnecting: Boolean): Int {
                val deadline = SystemClock.elapsedRealtime() + 15_000
                val at = marketDateText(book.observedAt, showSeconds = true)
                var header: Int? = null
                var labels = ""
                do {
                    screen.onActivity {
                        val text = mutableListOf<String>()
                        fun read(node: SemanticsNode) {
                            if (node.config.getOrNull(SemanticsProperties.TestTag) == "depth_asks") header = node.id
                            node.config.getOrNull(SemanticsProperties.Text)?.forEach { text += it.text }
                            node.children.forEach(::read)
                        }
                        header = null
                        semantics?.rootSemanticsNode?.let(::read)
                        labels = text.joinToString("\n")
                    }
                    if (header != null && at in labels && decimalText(book.asks.first().quantity) in labels &&
                        ("Показан последний снимок" in labels) == reconnecting) return checkNotNull(header)
                    SystemClock.sleep(60)
                } while (SystemClock.elapsedRealtime() < deadline)
                error("Expected time=$at reconnecting=$reconnecting header=$header. Depth UI: $labels")
            }
            val row = awaitLadder(first.snapshot!!, false)
            fail.complete(Unit)
            assertEquals(row, awaitLadder(first.snapshot!!, true))
            recover.complete(Unit)
            assertEquals(row, awaitLadder(second.snapshot!!, false))
            assertFalse(feed.state.value.retrying)
        }
    }

    /** Opt in on a disposable device already signed in to a local test account with Kraken depth enabled. */
    @Test
    fun connectedBtcDepthUsesNewServerObservations() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("connectedDepth") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = RetrofitFeatureRepository(BuildConfig.DEMO_API_URL, KeystoreFeatureVault(context))
        runBlocking {
            check(repo.restore()?.second?.demo == false) { "Sign in to the test account first" }
            assertEquals(DepthUnavailableReason.SUBSCRIPTION_REQUIRED, repo.marketDepth("MOEX:TQBR:SBER").unavailableReason)
        }
        val calls = AtomicInteger()
        val feed = DepthFeed(1_000) {
            calls.incrementAndGet()
            repo.marketDepth("KRAKEN:BTC:USD")
        }
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            screen.onActivity { activity ->
                activity.setContent { MaterialTheme { MarketDepthScreen("BTC/USD", false, feed, back = {}) } }
            }
            val books = mutableListOf<DepthSnapshot>()
            val until = SystemClock.elapsedRealtime() + 35_000
            while (books.size < 2 && SystemClock.elapsedRealtime() < until) {
                val book = feed.state.value.book
                if (book != null && book.observedAt != books.lastOrNull()?.observedAt && isVisible(book, "Kraken Spot REST")) {
                    books += book
                }
                SystemClock.sleep(120)
            }
            assertEquals(2, books.size)
            assertTrue(books.all { it.source == DepthSource.KRAKEN_SPOT_REST })
            val observedInterval = java.time.Duration.between(books[0].observedAt, books[1].observedAt).toMillis()
            assertTrue(observedInterval > 0)
            screen.moveToState(Lifecycle.State.CREATED)
            val pausedAt = calls.get()
            SystemClock.sleep(2_200)
            assertEquals(pausedAt, calls.get())
            screen.moveToState(Lifecycle.State.RESUMED)
            SystemClock.sleep(2_250)
            val resumed = calls.get() - pausedAt
            assertTrue("Unexpected request count on resume: $resumed", resumed in 2..3)
            Log.i("ClarityDepthTest", "BTC/USD visible=2 observationsMs=$observedInterval calls=$pausedAt " +
                "distinctBooks=${books.distinctBy { it.asks to it.bids }.size} background=0 resumed=$resumed")
        }
    }

    private fun waitForThreeCalls(starts: List<Long>, previous: Int) {
        val until = SystemClock.elapsedRealtime() + 4_000
        while (starts.size < previous + 3 && SystemClock.elapsedRealtime() < until) SystemClock.sleep(40)
        assertEquals(3, starts.size - previous)
        assertTrue(starts.takeLast(3).zipWithNext { a, b -> b - a }.all { it >= 850 })
    }

    private fun isVisible(book: DepthSnapshot, sourceLabel: String): Boolean {
        val observed = marketDateText(book.observedAt, showSeconds = true)
        val qty = decimalText(book.asks.first().quantity)
        val text = visibleNodes().flatMap { it.text?.toString()?.lines().orEmpty() }
        return text.any { observed in it } && text.any { it.trim() == qty } &&
            text.any { sourceLabel in it }
    }

    private fun visibleNodes(): List<AccessibilityNodeInfo> = buildList {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun read(node: AccessibilityNodeInfo) {
            add(node)
            for (index in 0 until node.childCount) node.getChild(index)?.let(::read)
        }
        ui.rootInActiveWindow?.let(::read)
    }
}
