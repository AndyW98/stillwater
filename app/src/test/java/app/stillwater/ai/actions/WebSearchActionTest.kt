package app.stillwater.ai.actions

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class WebSearchActionTest {
    @Test fun `search sends only the query and returns linked excerpts`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""
                <div class="result">
                    <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fguide">Guide</a>
                    <a class="result__snippet">Read the <b>documentation</b>.</a>
                </div>
                <div class="result result--ad"><a class="result__a" href="https://ads.example/">Promoted</a></div>
            """.trimIndent()).build())
            val action = WebSearchAction(OkHttpClient(), server.url("/html/"))
            assertFalse(action.readOnly)
            assertEquals("Guide\nhttps://example.com/guide\nRead the documentation.", action.run("""{"query":"a b"}"""))
            val request = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals(setOf("q"), request.url.queryParameterNames)
            assertEquals("a b", request.url.queryParameter("q"))
            assertNull(request.headers["Authorization"])
        }
    }

    @Test fun `search reports provider challenges without following redirects`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(202).build())
            val action = WebSearchAction(OkHttpClient(), server.url("/html/"))
            assertTrue(action.run("""{"query":"example"}""").contains("did not accept"))
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/other")).build())
            assertTrue(action.run("""{"query":"example"}""").contains("302"))
            assertEquals(2, server.requestCount)
        }
    }
}
