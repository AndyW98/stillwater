package app.stillwater.downloads

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadGateTest {
    @Test fun `never runs more than the limit, and picks up a raised limit`() = runTest {
        var limit = 2
        val gate = DownloadGate { limit }
        val release = List(5) { CompletableDeferred<Unit>() }
        var running = 0
        var maxSeen = 0
        val jobs = release.map { r ->
            launch { gate.withPermit { running++; maxSeen = maxOf(maxSeen, running); r.await(); running-- } }
        }
        advanceUntilIdle()
        assertEquals(2, running)

        limit = 3
        release[0].complete(Unit)  // frees a slot; two waiters may start now (limit 3)
        advanceUntilIdle()
        assertEquals(3, running)
        assertEquals(3, maxSeen)

        release.forEach { it.complete(Unit) }
        jobs.forEach { it.join() }
        assertEquals(0, gate.active.value)
    }

    @Test fun `permit is released when the work fails`() = runTest {
        val gate = DownloadGate { 1 }
        runCatching { gate.withPermit { error("boom") } }
        assertEquals(0, gate.active.value)
        assertEquals("ok", gate.withPermit { "ok" })
    }
}
