package app.stillwater.ai.provider

import app.stillwater.ai.data.AiRole
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

class OpenAiCompatibleProviderTest {
    private val server = MockWebServer()
    private var key: String? = null
    private lateinit var provider: OpenAiCompatibleProvider

    @Before fun setUp() {
        server.start()
        provider = OpenAiCompatibleProvider(OkHttpClient(), server.url("/v1").toString()) { key }
    }

    @After fun tearDown() = server.close()

    private fun res(name: String) = javaClass.getResourceAsStream("/ai/$name")!!.readBytes().decodeToString()

    private fun sse(name: String) {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(res(name)).build())
    }

    private fun ask(text: String = "hi", images: List<ByteArray> = emptyList(), tools: List<AiToolSpec> = emptyList()) =
        runBlocking {
            provider.chat(AiRequest("m", listOf(AiMessage(AiRole.USER, text, images)), tools)).toList()
        }

    @Test fun `model list is parsed`() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"object":"list","data":[{"id":"a"},{"id":"b","owned_by":"x"}]}""").build())
        assertEquals(listOf("a", "b"), provider.listModels())
        assertEquals("/v1/models", server.takeRequest().url.encodedPath)
    }

    @Test fun `a text stream yields the deltas then Done`() {
        sse("text-stream.sse")
        val events = ask()
        assertEquals("Hello there", events.filterIsInstance<AiEvent.Text>().joinToString("") { it.delta })
        assertEquals(AiEvent.Done, events.last())
        assertEquals(1, events.count { it == AiEvent.Done })
    }

    @Test fun `a stream without DONE still ends with Done`() {
        sse("no-done-stream.sse")
        val events = ask()
        assertEquals("Hi!", events.filterIsInstance<AiEvent.Text>().joinToString("") { it.delta })
        assertEquals(AiEvent.Done, events.last())
    }

    @Test fun `tool call arguments split across chunks assemble into one call`() {
        sse("tool-stream.sse")
        val events = ask()
        val calls = events.filterIsInstance<AiEvent.ToolCalls>().single().calls
        assertEquals(listOf(AiToolCall("call_1", "search_library", """{"query":"cats"}""")), calls)
        assertEquals(AiEvent.Done, events.last())
    }

    @Test fun `deltas without index are matched by id or the running call`() {
        sse("tool-no-index-stream.sse")
        val calls = ask().filterIsInstance<AiEvent.ToolCalls>().single().calls
        assertEquals(listOf(AiToolCall("call_9", "open_file", """{"id":"f1"}""")), calls)
    }

    @Test fun `images are sent as data urls and tools as functions`() {
        sse("text-stream.sse")
        val jpeg = byteArrayOf(1, 2, 3)
        ask(
            images = listOf(jpeg),
            tools = listOf(AiToolSpec("t", "does t", """{"type":"object","properties":{}}""")),
        )
        val sent = server.takeRequest().body!!.utf8()
        assertTrue(sent, sent.contains("\"url\":\"data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg) + "\""))
        assertTrue(sent, sent.contains("\"type\":\"image_url\""))
        assertTrue(sent, sent.contains("\"stream\":true"))
        assertTrue(sent, sent.contains("\"type\":\"function\"") && sent.contains("\"name\":\"t\""))
    }

    @Test fun `a slow collector still receives every delta in order and one Done`() {
        val n = 500
        val body = (0 until n).joinToString("") { """data: {"choices":[{"delta":{"content":"$it,"}}]}""" + "\n\n" } + "data: [DONE]\n\n"
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(body).build())
        val events = runBlocking {
            provider.chat(AiRequest("m", listOf(AiMessage(AiRole.USER, "hi")))).onEach { delay(2) }.toList()
        }
        assertEquals((0 until n).joinToString("") { "$it," }, events.filterIsInstance<AiEvent.Text>().joinToString("") { it.delta })
        assertEquals(AiEvent.Done, events.last())
        assertEquals(1, events.count { it == AiEvent.Done })
    }

    @Test fun `the Authorization header is sent only when a key is set`() {
        sse("text-stream.sse")
        ask()
        assertNull(server.takeRequest().headers["Authorization"])
        key = "k"
        sse("text-stream.sse")
        ask()
        assertEquals("Bearer k", server.takeRequest().headers["Authorization"])
    }

    @Test fun `401 gives the key message`() {
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"no"}""").build())
        assertEquals(listOf<AiEvent>(AiEvent.Failed("The server rejected the API key")), ask())
    }

    @Test fun `404 and other codes map to their messages`() {
        server.enqueue(MockResponse.Builder().code(404).build())
        assertEquals(listOf<AiEvent>(AiEvent.Failed("The server doesn't have this model")), ask())
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(listOf<AiEvent>(AiEvent.Failed("The server returned an error (500)")), ask())
    }

    @Test fun `a closed port gives the unreachable message`() {
        val dead = MockWebServer().apply { start() }
        val url = dead.url("/v1").toString()
        dead.close()
        val p = OpenAiCompatibleProvider(OkHttpClient(), url) { null }
        val events = runBlocking { p.chat(AiRequest("m", listOf(AiMessage(AiRole.USER, "hi")))).toList() }
        assertEquals(listOf<AiEvent>(AiEvent.Failed("Couldn't reach the server")), events)
        try {
            runBlocking { p.listModels() }
            fail("expected a failure")
        } catch (e: AiProviderException) {
            assertEquals("Couldn't reach the server", e.message)
        }
    }
}
