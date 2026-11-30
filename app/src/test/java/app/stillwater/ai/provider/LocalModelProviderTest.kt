package app.stillwater.ai.provider

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class LocalModelProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private open class FakeEngine(private val reply: FakeEngine.(AiRequest, (AiEvent) -> Unit) -> Unit = { _, _ -> }) : LocalTextEngine {
        var loads = 0
        var closed = false
        @Volatile var stopped = false
        override fun load() { loads++ }
        override fun reset() { stopped = false }
        override fun generate(request: AiRequest, emit: (AiEvent) -> Unit) = reply(request, emit)
        override fun stop() { stopped = true }
        override fun close() { closed = true }
    }

    private fun modelFile(name: String = "model.gguf") = tmp.newFile(name).apply { writeText("GGUF") }

    private fun holder(
        scope: CoroutineScope, engines: MutableList<FakeEngine>, make: () -> FakeEngine, memory: (File) -> Unit = {},
        io: CoroutineDispatcher = Dispatchers.IO,
    ) = LocalChatModel(create = { make().also { engines += it } }, checkMemory = memory, scope = scope, graceMs = 1_000, io = io)

    private fun kotlinx.coroutines.test.TestScope.holder(engines: MutableList<FakeEngine>, make: () -> FakeEngine, memory: (File) -> Unit = {}) =
        holder(backgroundScope, engines, make, memory, StandardTestDispatcher(testScheduler))

    @Test fun `local generation only offers and returns local library tools`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, {
            FakeEngine { request, emit ->
                assertEquals(listOf("search_library"), request.tools.map { it.name })
                emit(AiEvent.InputUsage(12))
                emit(AiEvent.Text("Found it."))
                emit(AiEvent.ToolCalls(listOf(AiToolCall("1", "search_library", "{}"), AiToolCall("2", "web_search", "{}"))))
                emit(AiEvent.ToolCalls(listOf(AiToolCall("3", "web_search", "{}"))))
            }
        })
        val provider = LocalModelProvider({ "Local" }, { file }, model)
        val events = provider.chat(AiRequest("local", emptyList(), listOf(
            AiToolSpec("search_library", "", "{}"),
            AiToolSpec("web_search", "", "{}"),
        ))).toList()
        assertEquals(listOf(
            AiEvent.InputUsage(12), AiEvent.Text("Found it."),
            AiEvent.ToolCalls(listOf(AiToolCall("1", "search_library", "{}"))), AiEvent.Done,
        ), events)
        assertFalse(provider.allowsTool("web_search"))
    }

    @Test fun `the model stays loaded between replies and is freed after the chat closes`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, { FakeEngine { _, emit -> emit(AiEvent.Text("Hi")) } })
        val provider = LocalModelProvider({ "Local" }, { file }, model)
        repeat(2) { provider.chat(AiRequest("local", emptyList())).toList() }
        assertEquals(1, engines.size)
        assertEquals(1, engines.single().loads)

        model.releaseSoon()
        advanceTimeBy(500); runCurrent()
        model.keep() // reopened within the grace period (e.g. the phone turned)
        advanceTimeBy(5_000); runCurrent()
        assertFalse(engines.single().closed)

        model.releaseSoon()
        advanceTimeBy(1_001); runCurrent()
        assertTrue(engines.single().closed)
        assertFalse(model.isLoaded)

        provider.chat(AiRequest("local", emptyList())).toList()
        assertEquals(2, engines.size)
    }

    @Test fun `turning AI off frees the model`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, { FakeEngine() })
        LocalModelProvider({ "Local" }, { file }, model).chat(AiRequest("local", emptyList())).toList()
        model.releaseNow()
        runCurrent()
        assertTrue(engines.single().closed)
    }

    @Test fun `a different model file replaces the loaded one`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val first = modelFile("a.gguf")
        val second = modelFile("b.gguf")
        var current = first
        val model = holder(engines, { FakeEngine() })
        val provider = LocalModelProvider({ "Local" }, { current }, model)
        provider.chat(AiRequest("local", emptyList())).toList()
        current = second
        provider.chat(AiRequest("local", emptyList())).toList()
        assertEquals(2, engines.size)
        assertTrue(engines[0].closed)
        assertFalse(engines[1].closed)
    }

    @Test fun `too little memory gives a clear failure without loading`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, { FakeEngine() }, memory = {
            throw AiProviderException("This phone doesn't have enough free memory for the on-device model.")
        })
        val events = LocalModelProvider({ "Local" }, { file }, model).chat(AiRequest("local", emptyList())).toList()
        assertEquals(listOf(AiEvent.Failed("This phone doesn't have enough free memory for the on-device model.")), events)
        assertTrue(engines.isEmpty())
    }

    @Test fun `engine errors become a terminal failure`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, { FakeEngine { _, _ -> throw IOException("Could not reply") } })
        assertEquals(
            listOf(AiEvent.Failed("Could not reply")),
            LocalModelProvider({ "Local" }, { file }, model).chat(AiRequest("local", emptyList())).toList(),
        )
    }

    @Test fun `a failed load closes the engine and isn't kept`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, {
            object : FakeEngine() { override fun load() = throw IOException("Couldn't load this GGUF as a chat model") }
        })
        val events = LocalModelProvider({ "Local" }, { file }, model).chat(AiRequest("local", emptyList())).toList()
        assertEquals(listOf(AiEvent.Failed("Couldn't load this GGUF as a chat model")), events)
        assertTrue(engines.single().closed)
        assertFalse(model.isLoaded)
    }

    @Test fun `cancelling a reply stops the engine and the next reply starts clean`() = runBlocking {
        val started = CountDownLatch(1)
        var sawStop = false
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(this, engines, {
            FakeEngine { _, emit ->
                emit(AiEvent.Text("…"))
                started.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!stopped && System.nanoTime() < deadline) Thread.sleep(5)
                sawStop = stopped
            }
        })
        val provider = LocalModelProvider({ "Local" }, { file }, model)
        val first = CompletableDeferred<AiEvent>()
        val job = launch { provider.chat(AiRequest("local", emptyList())).collect { first.complete(it) } }
        withTimeout(5_000) { first.await() }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancel()
        job.join()
        assertTrue(sawStop)
        val engine = engines.single()
        assertFalse(engine.closed)
        engine.stopped = true // left over; the next reply resets it
        val next = LocalModelProvider({ "Local" }, { file }, model).chat(AiRequest("local", emptyList())).first()
        assertEquals(AiEvent.Text("…"), next)
        model.releaseNow()
    }

    @Test fun `images are refused`() = runTest {
        val engines = mutableListOf<FakeEngine>()
        val file = modelFile()
        val model = holder(engines, { FakeEngine() })
        val events = LocalModelProvider({ "Local" }, { file }, model)
            .chat(AiRequest("local", listOf(AiMessage(app.stillwater.ai.data.AiRole.USER, "x", images = listOf(byteArrayOf(1)))))).toList()
        assertEquals(1, events.size)
        assertTrue(events.single() is AiEvent.Failed)
        assertTrue(engines.isEmpty())
    }
}
