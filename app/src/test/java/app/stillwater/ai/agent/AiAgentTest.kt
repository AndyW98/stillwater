package app.stillwater.ai.agent

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.actions.AiActionRegistry
import app.stillwater.ai.actions.AiActionSequence
import app.stillwater.ai.browser.BrowserAction
import app.stillwater.ai.browser.BrowserCapability
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiSiteRuleEntity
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
        val events = agent.run(provider, "model", emptyList(), true) { _, _ -> error("No prompt expected") }.toList()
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
            agent.run(provider, "model", emptyList(), true) { _, _ ->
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
        agent.run(ScriptedProvider(listOf(call)), "model", emptyList(), true) { _, _ -> Decision.ALWAYS_ALLOW }.toList()
        assertEquals(AiTier.ALLOW, db.ai().getApproval(action.id)?.tier)
        assertEquals(1, runs)
    }

    @Test fun `never hides the tool and refuses a hallucinated call`() = runBlocking {
        db.ai().setApproval(AiApprovalEntity(action.id, AiTier.NEVER))
        val provider = ScriptedProvider(listOf(call))
        agent.run(provider, "model", emptyList(), true) { _, _ -> error("No prompt expected") }.toList()
        assertTrue(provider.requests.all { it.tools.isEmpty() })
        assertEquals(0, runs)
    }

    @Test fun `eight tool rounds are allowed before the ninth call is refused`() = runBlocking {
        val provider = ScriptedProvider(List(9) { call.copy(id = "call-$it") })
        val events = agent.run(provider, "model", emptyList(), true) { _, _ -> error("No prompt expected") }.toList()
        assertEquals(8, runs)
        assertEquals(AgentEvent.Failed("Stopped after 8 steps"), events.last())
    }

    @Test fun `invalid JSON and unknown actions produce an invalid action result`() = runBlocking {
        val provider = ScriptedProvider(listOf(call.copy(argumentsJson = "{"), call.copy(name = "unknown")))
        agent.run(provider, "model", emptyList(), true) { _, _ -> error("No prompt expected") }.toList()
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
        AiAgent(plugins, AiApprovals(db.ai())).run(provider, "model", emptyList(), true) { requested, _ ->
            prompts += requested.id
            Decision.ALLOW_ONCE
        }.toList()
        assertEquals(listOf(plugin.id), prompts)
        assertEquals(0, runs)
        assertTrue(provider.requests.last().messages.last().text.contains("denied"))
    }

    private class FakeBrowserAction(override val capability: BrowserCapability) : BrowserAction {
        var runs = 0
        override val id = "browser_${capability.name.lowercase()}"
        override val description = "Browser"
        override val parametersJsonSchema = """{"type":"object"}"""
        override val readOnly = false
        override fun hostFor(argumentsJson: String, currentHost: String?) = currentHost
        override suspend fun run(argumentsJson: String): String { runs++; return "page" }
    }

    private fun browserAgent(vararg actions: AiAction, host: String? = "bad.com") =
        AiAgent(AiActionRegistry(actions.toList()), AiApprovals(db.ai()), currentHost = { host })

    @Test fun `browser capabilities default to browse allow and interact ask`() = runBlocking {
        val approvals = AiApprovals(db.ai())
        assertEquals(AiTier.ALLOW, approvals.tierFor(FakeBrowserAction(BrowserCapability.BROWSE)))
        assertEquals(AiTier.ASK, approvals.tierFor(FakeBrowserAction(BrowserCapability.INTERACT)))
        assertEquals(AiTier.ALLOW, approvals.tierFor(action))
    }

    @Test fun `a capability set to never hides the browser tool`() = runBlocking {
        val browse = FakeBrowserAction(BrowserCapability.BROWSE)
        AiApprovals(db.ai()).setCapabilityTier(BrowserCapability.BROWSE, AiTier.NEVER)
        val provider = ScriptedProvider(emptyList())
        browserAgent(browse, action).run(provider, "model", emptyList(), true) { _, _ -> error("No prompt") }.toList()
        assertEquals(listOf(action.id), provider.requests.single().tools.map { it.name })
    }

    @Test fun `a site rule of never denies the call but keeps the tool listed`() = runBlocking {
        val browse = FakeBrowserAction(BrowserCapability.BROWSE)
        db.ai().setSiteRule(AiSiteRuleEntity("bad.com", BrowserCapability.BROWSE.id, AiTier.NEVER))
        val provider = ScriptedProvider(listOf(call.copy(name = browse.id)))
        browserAgent(browse).run(provider, "model", emptyList(), true) { _, _ -> error("No prompt") }.toList()
        assertEquals(listOf(browse.id), provider.requests.first().tools.map { it.name })
        assertEquals(0, browse.runs)
        assertEquals("Not allowed on bad.com", provider.requests.last().messages.last().text)
    }

    @Test fun `a never rule applies to trailing-dot and mixed-case hosts`() = runBlocking {
        val browse = FakeBrowserAction(BrowserCapability.BROWSE)
        db.ai().setSiteRule(AiSiteRuleEntity("Example.com.", BrowserCapability.BROWSE.id, AiTier.NEVER))
        assertEquals("example.com", db.ai().siteRules().single().host)
        assertEquals(AiTier.NEVER, AiApprovals(db.ai()).tierFor(browse, "{}", "Sub.EXAMPLE.com."))
    }

    @Test fun `an ipv6 never rule applies to the host the browser reports`() = runBlocking {
        val browse = FakeBrowserAction(BrowserCapability.BROWSE)
        db.ai().setSiteRule(AiSiteRuleEntity("[::1]", BrowserCapability.BROWSE.id, AiTier.NEVER))
        assertEquals("::1", db.ai().siteRules().single().host)
        assertEquals(AiTier.NEVER, AiApprovals(db.ai()).tierFor(browse, "{}", "::1"))
        assertEquals(AiTier.NEVER, AiApprovals(db.ai()).tierFor(browse, "{}", "[::1]"))
    }

    @Test fun `deleteSiteRule normalises its host like setSiteRule`() = runBlocking {
        db.ai().setSiteRule(AiSiteRuleEntity("example.com", BrowserCapability.BROWSE.id, AiTier.NEVER))
        db.ai().setSiteRule(AiSiteRuleEntity("::1", BrowserCapability.BROWSE.id, AiTier.NEVER))
        db.ai().deleteSiteRule("Example.COM.", BrowserCapability.BROWSE.id)
        db.ai().deleteSiteRule("[::1]", BrowserCapability.BROWSE.id)
        assertTrue(db.ai().siteRules().isEmpty())
    }

    @Test fun `allowOnSite stores the canonical host and ignores an unusable one`() = runBlocking {
        val approvals = AiApprovals(db.ai())
        approvals.allowOnSite(BrowserCapability.INTERACT, "Example.com.")
        approvals.allowOnSite(BrowserCapability.INTERACT, "not a host")
        assertEquals(listOf("example.com"), db.ai().siteRules().map { it.host })
    }

    @Test fun `an unknown or throwing host falls back to the capability tier`() = runBlocking {
        val approvals = AiApprovals(db.ai())
        db.ai().setSiteRule(AiSiteRuleEntity("example.com", BrowserCapability.INTERACT.id, AiTier.ALLOW))
        val throwing = object : BrowserAction by FakeBrowserAction(BrowserCapability.INTERACT) {
            override fun hostFor(argumentsJson: String, currentHost: String?): String? = error("boom")
        }
        assertEquals(AiTier.ASK, approvals.tierFor(throwing, "{}", "example.com"))
        assertEquals(AiTier.ASK, approvals.tierFor(FakeBrowserAction(BrowserCapability.INTERACT), "{}", "not a host"))
    }

    @Test fun `always allow with an unknown host writes nothing and runs once`() = runBlocking {
        val interact = FakeBrowserAction(BrowserCapability.INTERACT)
        val provider = ScriptedProvider(listOf(call.copy(name = interact.id)))
        browserAgent(interact, host = null).run(provider, "model", emptyList(), true) { _, _ -> Decision.ALWAYS_ALLOW }.toList()
        assertEquals(1, interact.runs)
        assertTrue(db.ai().siteRules().isEmpty())
        assertNull(db.ai().getApproval(BrowserCapability.INTERACT.id))
        assertNull(db.ai().getApproval(interact.id))
    }

    @Test fun `always allow on a browser action writes a site rule not a capability row`() = runBlocking {
        val interact = FakeBrowserAction(BrowserCapability.INTERACT)
        val provider = ScriptedProvider(listOf(call.copy(name = interact.id)))
        browserAgent(interact, host = "Shop.Example.com").run(provider, "model", emptyList(), true) { _, _ -> Decision.ALWAYS_ALLOW }.toList()
        assertEquals(1, interact.runs)
        assertEquals(listOf(AiSiteRuleEntity("shop.example.com", BrowserCapability.INTERACT.id, AiTier.ALLOW)), db.ai().siteRules())
        assertNull(db.ai().getApproval(BrowserCapability.INTERACT.id))
        assertNull(db.ai().getApproval(interact.id))
    }

    @Test fun `allowOnSite writes a site rule only`() = runBlocking {
        AiApprovals(db.ai()).allowOnSite(BrowserCapability.INTERACT, "example.com")
        assertEquals(1, db.ai().siteRules().size)
        assertNull(db.ai().getApproval(BrowserCapability.INTERACT.id))
        val interact = FakeBrowserAction(BrowserCapability.INTERACT)
        assertEquals(AiTier.ALLOW, AiApprovals(db.ai()).tierFor(interact, "{}", "a.example.com"))
        assertEquals(AiTier.ASK, AiApprovals(db.ai()).tierFor(interact, "{}", "other.org"))
    }

    @Test fun `the offered filter hides a tool`() = runBlocking {
        val provider = ScriptedProvider(emptyList())
        AiAgent(AiActionRegistry(listOf(action)), AiApprovals(db.ai()), isOffered = { false })
            .run(provider, "model", emptyList(), true) { _, _ -> error("No prompt") }.toList()
        assertTrue(provider.requests.single().tools.isEmpty())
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
            .run(provider, "model", emptyList(), true) { _, _ -> Decision.ALLOW_ONCE }.toList()
        assertTrue(provider.requests.last().messages.last().text.contains("web_search is no longer available; use the browser"))
        assertEquals(0, runs)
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
