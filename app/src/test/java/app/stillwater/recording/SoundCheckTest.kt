package app.stillwater.recording

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SoundCheckTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private class FakeInput(private val chunks: List<ShortArray>) : LevelInput {
        @Volatile var closed = false
        private var i = 0
        override fun read(buffer: ShortArray): Int {
            if (i >= chunks.size) {
                Thread.sleep(5)
                buffer.fill(0)
                return buffer.size
            }
            val c = chunks[i++]
            c.copyInto(buffer)
            return c.size
        }
        override fun close() { closed = true }
    }

    private fun check(factory: LevelInputFactory) = SoundCheck(factory, scope, Dispatchers.Default, clock = { 0L })

    @Test fun `listens, reports levels and closes the microphone on stop`() = runBlocking {
        val input = FakeInput(listOf(shortArrayOf(0, 16384, -16384, 0)))
        val sc = check { input }
        sc.start(null, microphoneAllowed = true)
        val m = withTimeout(5_000) { sc.meter.first { it != null && it.readings > 0 } }!!
        assertEquals(LevelMath.position(0.5f), m.held, 1e-4f)
        sc.stop()
        withTimeout(5_000) { sc.meter.first { it == null } }
        withTimeout(5_000) { while (!input.closed) delay(5) }
        assertTrue(input.closed)
        assertFalse(sc.running)
    }

    @Test fun `without permission it says so and never opens the microphone`() {
        val opened = AtomicInteger()
        val sc = check { opened.incrementAndGet(); FakeInput(emptyList()) }
        sc.start(null, microphoneAllowed = false)
        assertEquals("Allow the microphone to check the sound", sc.message.value)
        assertNull(sc.meter.value)
        assertEquals(0, opened.get())
    }

    @Test fun `a microphone that can't be opened is reported`() = runBlocking {
        val sc = check { throw IllegalStateException("busy") }
        sc.start(null, microphoneAllowed = true)
        withTimeout(5_000) { sc.message.filter { it != null }.first() }
        assertNotNull(sc.message.value)
        assertNull(sc.meter.value)
    }

    @Test fun `clipping seen in the sound check stays until acknowledged`() = runBlocking {
        val sc = check { FakeInput(listOf(shortArrayOf(Short.MAX_VALUE))) }
        sc.start(null, true)
        withTimeout(5_000) { sc.meter.first { it?.clipped == true } }
        delay(50)
        assertTrue(sc.meter.value!!.clipped) // later silent readings don't clear it
        sc.acknowledgeClip()
        assertFalse(sc.meter.value!!.clipped)
        sc.stop()
    }
}
