package ru.investnavigator.app.feature

import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Clock
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test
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
                if (book != null && book.observedAt != books.lastOrNull()?.observedAt && isVisible(book)) books += book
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

    private fun waitForThreeCalls(starts: List<Long>, previous: Int) {
        val until = SystemClock.elapsedRealtime() + 4_000
        while (starts.size < previous + 3 && SystemClock.elapsedRealtime() < until) SystemClock.sleep(40)
        assertEquals(3, starts.size - previous)
        assertTrue(starts.takeLast(3).zipWithNext { a, b -> b - a }.all { it >= 850 })
    }

    private fun isVisible(book: DepthSnapshot): Boolean {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val root = ui.rootInActiveWindow ?: return false
        val observed = marketDateText(book.observedAt, showSeconds = true)
        val qty = decimalText(book.asks.first().quantity)
        val text = mutableListOf<String>()
        fun read(node: AccessibilityNodeInfo) {
            node.text?.toString()?.let { text += it.lines() }
            for (index in 0 until node.childCount) node.getChild(index)?.let(::read)
        }
        read(root)
        return text.any { observed in it } && text.any { it.trim() == qty } &&
            text.any { "Учебный стакан" in it }
    }
}
