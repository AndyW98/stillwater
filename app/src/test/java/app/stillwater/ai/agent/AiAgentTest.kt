package app.stillwater.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.actions.AiActionRegistry
import app.stillwater.ai.actions.AiActionSequence
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiTier
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiRequest
import app.stillwater.ai.provider.AiToolCall
import app.stillwater.data.db.StillwaterDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiAgentTest {
    private lateinit var db: StillwaterDatabase
    private var runs = 0
    private val action = object : AiAction {
        override val id = "search_library"
        override val description = "Search the library"
        override val parametersJsonSchema = """{"type":"object"}"""
        override val readOnly = true
        override suspend fun run(argumentsJson: String): String {
            runs++
            return "Found an item"
        }
    }
    private val call = AiToolCall("call", action.id, """{"query":"item"}""")
    private val agent get() = AiAgent(AiActionRegistry(listOf(action)), AiApprovals(db.ai()))

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java).build()
    }
    @After fun tearDown() = db.close()

    @Test fun `default allow runs the action and continues to the answer`() = runBlocking {
        val provider = ScriptedProvider(listOf(call))
        val events = agent.run(provider, "model", emptyList(), true) { _ -> error("No prompt expected") }.toList()
        assertEquals(1, runs)
        assertEquals("Found an item", provider.requests.last().messages.last().text)
        assertTrue(AgentEvent.Text("Answer") in events)
        assertEquals(AgentEvent.Done, events.last())
    }

    @Test fun `ask waits for a decision and denial goes back to the model`() = runBlocking {
        db.ai().setApproval(AiApprovalEntity(action.id, AiTier.ASK))
        val provider = ScriptedProvider(listOf(call))
        val approval = CompletableDeferred<Unit>()
        val decision = CompletableDeferred<Decision>()
        val events = mutableListOf<AgentEvent>()
        val job = launch {
            agent.run(provider, "model", emptyList(), true) { _ ->
                approval.complete(Unit)
                decision.await()
            }.toList(events)
        }
        approval.await()
        assertTrue(events.any { it is AgentEvent.NeedsApproval })
        assertEquals(0, runs)
        decision.complete(Decision.DENY)
        job.join()
        assertEquals(0, runs)
        assertTrue(provider.requests.last().messages.last().text.contains("denied", ignoreCase = true))
    }

    @Test fun `always allow persists and runs the action`() = runBlocking {
        db.ai().setApproval(AiApprovalEntity(action.id, AiTier.ASK))
        agent.run(ScriptedProvider(listOf(call)), "model", emptyList(), true) { _ -> Decision.ALWAYS_ALLOW }.toList()
        assertEquals(AiTier.ALLOW, db.ai().getApproval(action.id)?.tier)
        assertEquals(1, runs)
    }

    @Test fun `never hides the tool and refuses a hallucinated call`() = runBlocking {
        db.ai().setApproval(AiApprovalEntity(action.id, AiTier.NEVER))
        val provider = ScriptedProvider(listOf(call))
        agent.run(provider, "model", emptyList(), true) { _ -> error("No prompt expected") }.toList()
        assertTrue(provider.requests.all { it.tools.isEmpty() })
        assertEquals(0, runs)
    }

    @Test fun `eight tool rounds are allowed before the ninth call is refused`() = runBlocking {
        val provider = ScriptedProvider(List(9) { call.copy(id = "call-$it") })
        val events = agent.run(provider, "model", emptyList(), true) { _ -> error("No prompt expected") }.toList()
        assertEquals(8, runs)
        assertEquals(AgentEvent.Failed("Stopped after 8 steps"), events.last())
    }

    @Test fun `invalid JSON and unknown actions produce an invalid action result`() = runBlocking {
        val provider = ScriptedProvider(listOf(call.copy(argumentsJson = "{"), call.copy(name = "unknown")))
        agent.run(provider, "model", emptyList(), true) { _ -> error("No prompt expected") }.toList()
        assertEquals(0, runs)
        assertEquals(2, provider.requests.last().messages.count { it.text == "The model sent an invalid action" })
    }

    @Test fun `enabling a plugin cannot bypass a built-in action approval`() = runBlocking {
        val plugin = object : AiActionSequence {
            override val id = "plugin_test"
            override val description = "Test plugin"
            override val parametersJsonSchema = """{"type":"object"}"""
            override val readOnly = false
            override fun steps() = listOf(action.id to "{}")
            override suspend fun run(argumentsJson: String): String = error("Plugin must delegate")
        }
        val plugins = AiActionRegistry(listOf(action)) { listOf(plugin) }
        db.ai().setApproval(AiApprovalEntity(action.id, AiTier.NEVER))
        val provider = ScriptedProvider(listOf(call.copy(name = plugin.id)))
        val prompts = mutableListOf<String>()
        AiAgent(plugins, AiApprovals(db.ai())).run(provider, "model", emptyList(), true) { requested ->
            prompts += requested.action.id
            Decision.ALLOW_ONCE
        }.toList()
        assertEquals(listOf(plugin.id), prompts)
        assertEquals(0, runs)
        assertTrue(provider.requests.last().messages.last().text.contains("denied"))
    }

    @Test fun `a plugin step naming web_search says it is gone`() = runBlocking {
        val plugin = object : AiActionSequence {
            override val id = "plugin_old"
            override val description = "Old plugin"
            override val parametersJsonSchema = """{"type":"object"}"""
            override val readOnly = false
            override fun steps() = listOf("web_search" to """{"query":"x"}""", action.id to "{}")
            override suspend fun run(argumentsJson: String): String = error("Plugin must delegate")
        }
        val provider = ScriptedProvider(listOf(call.copy(name = plugin.id)))
        AiAgent(AiActionRegistry(listOf(action)) { listOf(plugin) }, AiApprovals(db.ai()))
            .run(provider, "model", emptyList(), true) { _ -> Decision.ALLOW_ONCE }.toList()
        assertTrue(provider.requests.last().messages.last().text.contains("web_search is no longer available"))
        assertEquals(0, runs)
    }

    @Test fun `obsolete browser calls cannot start an action`() = runBlocking {
        val provider = ScriptedProvider(listOf(call.copy(name = "browser_open", argumentsJson = """{"url":"https://example.org"}""")))
        val events = agent.run(provider, "model", emptyList(), true) { error("No prompt expected") }.toList()
        assertTrue(provider.requests.all { request -> request.tools.none { it.name.startsWith("browser_") } })
        assertTrue(events.none { it is AgentEvent.ActionStarted })
        assertEquals("The model sent an invalid action", provider.requests.last().messages.last().text)
    }

    private class ScriptedProvider(private val calls: List<AiToolCall>) : AiProvider {
        val requests = mutableListOf<AiRequest>()
        override suspend fun listModels() = listOf("model")
        override fun chat(request: AiRequest) = flowOf(
            calls.getOrNull(requests.size)?.let { AiEvent.ToolCalls(listOf(it)) } ?: AiEvent.Text("Answer"),
            AiEvent.Done,
        ).also { requests += request }
    }
}
