package app.stillwater.ai.agent

import app.stillwater.ai.actions.AiActionRegistry
import app.stillwater.ai.actions.QueueDownloadAction
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiTier
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiRequest
import app.stillwater.ai.provider.AiToolCall
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real library-changing action, driven through the agent: what lands in the library follows the owner's decision. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiApprovalBoundaryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private val call = AiToolCall("c1", "queue_download", """{"urls":["https://example.org/a.mp4"]}""")

    @Before fun setUp() { t = TestLibrary(tmp.newFolder("lib")) }
    @After fun tearDown() = t.close()

    private fun agent() = AiAgent(AiActionRegistry(listOf(QueueDownloadAction(t.library))), AiApprovals(t.db.ai()))
    private suspend fun stored() = t.db.localFiles().all().map { it.file.input }

    @Test fun `a fresh install asks first and a denial leaves the library untouched`() = runBlocking {
        val prompts = mutableListOf<String>()
        agent().run(Scripted(call), "m", emptyList(), true) { p -> prompts += p.action.id; Decision.DENY }.toList()
        assertEquals(listOf("queue_download"), prompts)
        assertEquals(emptyList<String>(), stored())
        assertNull(t.db.ai().getApproval("queue_download")) // denying does not silently store a policy
    }

    @Test fun `allow once queues exactly that link and keeps asking next time`() = runBlocking {
        agent().run(Scripted(call), "m", emptyList(), true) { Decision.ALLOW_ONCE }.toList()
        assertEquals(listOf("https://example.org/a.mp4"), stored())
        assertNull(t.db.ai().getApproval("queue_download"))
    }

    @Test fun `with the tools switched off a model cannot queue downloads even by naming the action`() = runBlocking {
        val provider = Scripted(call)
        agent().run(provider, "m", emptyList(), toolsEnabled = false) { error("No prompt expected") }.toList()
        assertTrue(provider.requests.all { it.tools.isEmpty() })
        assertEquals(emptyList<String>(), stored())
    }

    @Test fun `never blocks the action even if the model names it`() = runBlocking {
        t.db.ai().setApproval(AiApprovalEntity("queue_download", AiTier.NEVER))
        agent().run(Scripted(call), "m", emptyList(), true) { error("No prompt expected") }.toList()
        assertEquals(emptyList<String>(), stored())
    }

    private class Scripted(private val call: AiToolCall) : AiProvider {
        val requests = mutableListOf<AiRequest>()
        override suspend fun listModels() = listOf("m")
        override fun chat(request: AiRequest) = flowOf(
            if (requests.isEmpty()) AiEvent.ToolCalls(listOf(call)) else AiEvent.Text("ok"), AiEvent.Done,
        ).also { requests += request }
    }
}
