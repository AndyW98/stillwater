package app.stillwater.ai.provider

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class LocalModelProviderTest {
    @Test fun `local generation only offers and returns local library tools`() = runTest {
        var closed = false
        val provider = LocalModelProvider({ "Local" }, open = {
            object : LocalTextEngine {
                override fun generate(request: AiRequest, emit: (AiEvent) -> Unit) {
                    assertEquals(listOf("search_library"), request.tools.map { it.name })
                    emit(AiEvent.InputUsage(12))
                    emit(AiEvent.Text("Found it."))
                    emit(AiEvent.ToolCalls(listOf(
                        AiToolCall("1", "search_library", "{}"),
                        AiToolCall("2", "web_search", "{}"),
                    )))
                }
                override fun stop() = Unit
                override fun close() { closed = true }
            }
        }, session = Mutex())
        val events = provider.chat(AiRequest("local", emptyList(), listOf(
            AiToolSpec("search_library", "", "{}"),
            AiToolSpec("web_search", "", "{}"),
        ))).toList()
        assertEquals(listOf(
            AiEvent.InputUsage(12), AiEvent.Text("Found it."),
            AiEvent.ToolCalls(listOf(AiToolCall("1", "search_library", "{}"))), AiEvent.Done,
        ), events)
        assertEquals(true, closed)
    }

    @Test fun `engine errors become a terminal failure and close the engine`() = runTest {
        var closed = false
        val provider = LocalModelProvider({ "Local" }, open = {
            object : LocalTextEngine {
                override fun generate(request: AiRequest, emit: (AiEvent) -> Unit) {
                    throw IOException("Could not load the model")
                }
                override fun stop() = Unit
                override fun close() { closed = true }
            }
        }, session = Mutex())
        assertEquals(listOf(AiEvent.Failed("Could not load the model")), provider.chat(AiRequest("local", emptyList())).toList())
        assertEquals(true, closed)
    }
}
