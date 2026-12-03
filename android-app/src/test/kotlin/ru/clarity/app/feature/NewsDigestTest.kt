package ru.clarity.app.feature

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class NewsDigestTest {
    @Test fun archivedInputsAndBudgetAreBoundedAcrossFailures() {
        MockWebServer().use { server ->
            val api = NewsDigest(server.url("/v1/chat/completions").toString())
            var used = 0
            val reserve = { if (used == NEWS_LIMIT) false else { used++; true } }
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Краткая сводка"}}]}"""))
            assertEquals("Краткая сводка", api.generate("test-only", reserve))
            val request = server.takeRequest()
            assertEquals("Bearer test-only", request.getHeader("Authorization"))
            val body = request.body.readUtf8()
            newsArchive.forEach { assertTrue(body.contains(it.fact)); assertTrue(body.contains(it.date)) }
            for (response in listOf(MockResponse().setResponseCode(401), MockResponse().setBody("{}"),
                MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))) {
                server.enqueue(response)
                assertThrows(IOException::class.java) { api.generate("test-only", reserve) }
            }
            assertThrows(IOException::class.java) { api.generate("test-only", reserve) }
            assertEquals(NEWS_LIMIT, server.requestCount)
        }
    }
}
