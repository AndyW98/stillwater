package app.stillwater.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelsTest {
    @Test fun `peak and rms of a buffer`() {
        val r = LevelMath.reading(shortArrayOf(0, 16384, -16384, 0))
        assertEquals(0.5f, r.peak, 1e-4f)
        assertEquals(0.3535f, r.rms!!, 1e-3f) // 0.5 / sqrt(2)
    }

    @Test fun `negative full scale counts as full scale and an empty buffer is silent`() {
        assertEquals(1f, LevelMath.reading(shortArrayOf(Short.MIN_VALUE)).peak, 0f)
        assertEquals(LevelReading(0f, 0f), LevelMath.reading(ShortArray(0)))
        assertEquals(0f, LevelMath.reading(ShortArray(4), count = 0).peak, 0f)
    }

    @Test fun `only the first count samples are measured`() {
        val r = LevelMath.reading(shortArrayOf(100, 200, Short.MAX_VALUE), count = 2)
        assertEquals(200 / 32768f, r.peak, 1e-6f)
    }

    @Test fun `max amplitude has a peak but no rms`() {
        val r = LevelMath.fromMaxAmplitude(16384)
        assertEquals(0.5f, r.peak, 1e-4f)
        assertNull(r.rms)
        assertEquals(1f, LevelMath.fromMaxAmplitude(40000).peak, 0f)
    }

    @Test fun `meter position is on a decibel scale`() {
        assertEquals(0f, LevelMath.position(0f), 0f)
        assertEquals(0f, LevelMath.position(0.0005f), 0f) // below -60 dB
        assertEquals(1f, LevelMath.position(1f), 1e-6f)
        assertEquals(0.5f, LevelMath.position(0.0316f), 1e-2f) // -30 dB
        assertEquals(-6.02f, LevelMath.toDb(0.5f), 1e-2f)
    }

    @Test fun `clipping starts just under full scale`() {
        assertTrue(LevelMath.isClipping(1f))
        assertTrue(LevelMath.isClipping(0.99f))
        assertFalse(LevelMath.isClipping(0.9f))
    }

    @Test fun `peak hold stays then falls back slowly`() {
        var m = MeterState().next(LevelReading(0.5f), 0)
        val top = m.held
        m = m.next(LevelReading(0.01f), 500)
        assertEquals(top, m.held, 0f) // still holding
        m = m.next(LevelReading(0.01f), 5_000)
        assertTrue(m.held < top)
        assertTrue(m.held > m.level)
        repeat(200) { i -> m = m.next(LevelReading(0.01f), 6_000L + i) }
        assertEquals(m.level, m.held, 1e-6f) // never below the current level
    }

    @Test fun `a new louder peak replaces the hold at once`() {
        val m = MeterState().next(LevelReading(0.1f), 0).next(LevelReading(0.6f), 10)
        assertEquals(LevelMath.position(0.6f), m.held, 0f)
    }

    @Test fun `clipping latches until acknowledged`() {
        var m = MeterState().next(LevelReading(1f), 0)
        assertTrue(m.clipped)
        m = m.next(LevelReading(0.1f), 100)
        assertTrue(m.clipped) // still shown although the signal dropped
        assertEquals(1, m.clipCount)
        m = m.acknowledgeClip()
        assertFalse(m.clipped)
        assertEquals(1, m.clipCount)
        m = m.next(LevelReading(1f), 200)
        assertTrue(m.clipped)
        assertEquals(2, m.clipCount)
    }

    @Test fun `average follows rms when known and the peak otherwise`() {
        val withRms = MeterState().next(LevelReading(0.5f, 0.1f), 0)
        assertEquals(LevelMath.position(0.1f), withRms.average, 0f)
        val peakOnly = MeterState().next(LevelReading(0.5f), 0)
        assertEquals(LevelMath.position(0.5f), peakOnly.average, 0f)
        val smoothed = withRms.next(LevelReading(0.5f, 0.5f), 10)
        assertTrue(smoothed.average > withRms.average && smoothed.average < LevelMath.position(0.5f))
    }

    @Test fun `advice waits for enough readings then judges the loudest peak`() {
        var m = MeterState()
        repeat(MeterState.MIN_READINGS_FOR_ADVICE - 1) { m = m.next(LevelReading(0.005f), it.toLong()) }
        assertEquals(LevelAdvice.NONE, m.advice())
        m = m.next(LevelReading(0.005f), 99)
        assertEquals(LevelAdvice.TOO_QUIET, m.advice())
        m = m.next(LevelReading(0.4f), 100)
        assertEquals(LevelAdvice.GOOD, m.advice())
        m = m.next(LevelReading(1f), 101)
        assertEquals(LevelAdvice.CLIPPING, m.advice())
    }
}
