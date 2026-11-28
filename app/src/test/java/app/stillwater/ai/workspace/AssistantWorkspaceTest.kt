package app.stillwater.ai.workspace

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ai.plugins.AssistantPlugins
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantWorkspaceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun `workspace accepts flat text names and enforces its size limits`() {
        assertTrue(validWorkspace(mapOf("report.py" to "print(1)")))
        assertFalse(validWorkspace(mapOf("../report.py" to "print(1)")))
        assertFalse(validWorkspace(mapOf("nested/report.py" to "print(1)")))
        assertFalse(validWorkspace(mapOf("large.txt" to "😀".repeat(5_000))))
        assertFalse(validWorkspace((1..17).associate { "$it.txt" to "" }))
    }

    @Test fun `saved scripts receive workspace files and preserve only validated output`() = runBlocking {
        var captured: PythonInput? = null
        var result = PythonResult(output = "42", files = mapOf("output.txt" to "42"))
        val workspace = AiWorkspace(context) { input -> captured = input; result }
        val actions = workspace.actions.associateBy { it.id }
        assertEquals("Saved demo.py.", actions.getValue("write_sandbox_file").run("""{"name":"demo.py","text":"print(42)"}"""))
        assertEquals("42", actions.getValue("run_python").run("""{"name":"demo.py"}"""))
        assertEquals(PythonInput("print(42)", mapOf("demo.py" to "print(42)")), captured)
        result = PythonResult(files = mapOf("../outside.txt" to "bad"))
        assertTrue(actions.getValue("run_python").run("""{"code":"print(1)"}""").contains("could not save"))
        assertEquals("42", actions.getValue("read_sandbox_file").run("""{"name":"output.txt"}"""))
    }

    @Test fun `plugins register disabled and follow both owner approval and sandbox availability`() = runBlocking {
        val store = AssistantPlugins(context)
        val proposal = """{"name":"Report","description":"Produce a report","python":"print(42)","steps":[{"action":"search_library","arguments":{"query":"demo"}}]}"""
        assertTrue(store.proposalAction.run(proposal).startsWith("Created Report"))
        val saved = store.plugins.value.single()
        assertEquals(listOf("search_library", "run_python"), saved.permissions)
        assertTrue(store.enabledActions(true).isEmpty())
        assertTrue(store.enable(saved.id, true))
        assertTrue(store.enabledActions(false).isEmpty())
        assertEquals(saved.id, AssistantPlugins(context).enabledActions(true).single().id)
        assertTrue(store.delete(saved.id))
        assertTrue(store.enabledActions(true).isEmpty())
    }

    @Test fun `plugins cannot register recursive or unknown actions`() {
        val store = AssistantPlugins(context)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                store.proposalAction.run("""{"name":"Unknown","description":"Invalid","steps":[{"action":"create_plugin","arguments":{}}]}""")
            }
        }
        assertTrue(store.plugins.value.isEmpty())
    }

    @Test fun `new plugins cannot use web_search and the schema no longer offers it`() {
        val store = AssistantPlugins(context)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                store.proposalAction.run("""{"name":"Search","description":"Old","steps":[{"action":"web_search","arguments":{"query":"x"}}]}""")
            }
        }
        assertFalse("web_search" in store.proposalAction.parametersJsonSchema)
    }
}
