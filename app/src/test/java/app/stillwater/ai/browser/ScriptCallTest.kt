package app.stillwater.ai.browser

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptCallTest {
    @Test fun `a script's answer is returned`() = runTest {
        assertEquals("\"ok\"", awaitScript(stopped = { false }) { done -> done("\"ok\"") })
        assertEquals("null", awaitScript(stopped = { false }) { done -> done(null) })
    }

    @Test fun `a script that never answers times out instead of hanging`() = runTest {
        val error = runCatching { awaitScript(stopped = { false }) { } }.exceptionOrNull()
        assertEquals(SCRIPT_TIMEOUT, error?.message)
    }

    @Test fun `a dead page says so instead of hanging`() = runTest {
        assertEquals(STOPPED, runCatching { awaitScript(stopped = { true }) { } }.exceptionOrNull()?.message)
        var dead = false
        val error = runCatching { awaitScript(stopped = { dead }) { dead = true } }.exceptionOrNull()
        assertEquals(STOPPED, error?.message)
        assertEquals("The browser stopped — start a new browser session", STOPPED)
    }
}
