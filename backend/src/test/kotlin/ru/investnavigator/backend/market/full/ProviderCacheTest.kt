package ru.investnavigator.backend.market.full

import java.time.Clock
import java.time.Duration
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProviderCacheTest {
    @Test
    fun identicalConcurrentRequestsShareOneFetch() {
        val clock = Clock.fixed(testTime, ZoneOffset.UTC)
        val cache = ProviderCache<String, String>(clock, Duration.ofMinutes(1), Duration.ofHours(1))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fetches = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        val load = {
            fetches.incrementAndGet()
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            Observation("response", testTime, testTime)
        }

        try {
            val first = executor.submit<ProviderResult<String>> { cache.get("pair", load) }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val second = executor.submit<ProviderResult<String>> { cache.get("pair", load) }
            assertFailsWith<TimeoutException> { second.get(100, TimeUnit.MILLISECONDS) }
            release.countDown()
            assertEquals(first.get(2, TimeUnit.SECONDS), second.get(2, TimeUnit.SECONDS))
            assertEquals(1, fetches.get())
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun boundedCacheEvictsLeastRecentlyUsedKey() {
        val clock = Clock.fixed(testTime, ZoneOffset.UTC)
        val cache = ProviderCache<Int, Int>(clock, Duration.ofMinutes(1), Duration.ofHours(1), capacity = 2)
        val load = { Observation(1, testTime, testTime) }
        cache.get(1, load)
        cache.get(2, load)
        cache.get(1) { error("Recent observation should be cached") }
        cache.get(3, load)
        assertEquals(2, cache.get(2) { Observation(2, testTime, testTime) }.observation?.value)
    }
}
