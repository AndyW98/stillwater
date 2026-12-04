package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Beat alignment, the metronome's grid and typed tempos (#87), as pure logic. */
class BeatMathTest {
    private fun t(beats: Int, type: Int, wholes: Double = beats.toDouble() / type) = MeasureTime(beats, type, wholes)

    @Test fun `a measure start comes in on the downbeat, a note on its beat, a note between beats after it`() {
        val times = listOf(t(4, 4), t(4, 4))
        assertEquals(BeatEntry(0, Meter(4, 4)), BeatMath.entry(times, 1, 0.0))
        assertEquals(BeatEntry(2, Meter(4, 4)), BeatMath.entry(times, 1, 0.5))
        val between = BeatMath.entry(times, 1, 0.375)
        assertEquals(1, between.beat)
        assertEquals(0.125, between.offsetWholes, 1e-9)
    }

    @Test fun `a pickup ends its bar and the next measure starts on a downbeat`() {
        val times = listOf(t(4, 4, 0.25), t(4, 4), t(4, 4))
        assertEquals(0.75, BeatMath.barOffset(times, 0), 1e-9)
        assertEquals(BeatEntry(3, Meter(4, 4)), BeatMath.entry(times, 0, 0.0))
        assertEquals(0.0, BeatMath.barOffset(times, 1), 1e-9)
    }

    @Test fun `a short measure completing the one before carries on its count, others start on a downbeat`() {
        val split = listOf(t(4, 4), t(4, 4, 0.5), t(4, 4, 0.5), t(4, 4, 0.5))
        assertEquals(0.0, BeatMath.barOffset(split, 1), 1e-9)
        assertEquals(0.5, BeatMath.barOffset(split, 2), 1e-9)
        assertEquals(BeatEntry(2, Meter(4, 4)), BeatMath.entry(split, 2, 0.0))
        // The bar after a completed one starts again on a downbeat.
        assertEquals(0.0, BeatMath.barOffset(split, 3), 1e-9)
    }

    @Test fun `metres follow the time signature, 6 8 counts eighths, and anything odd is 4 4`() {
        val times = listOf(t(6, 8), t(3, 4), MeasureTime(0, 4, 1.0))
        assertEquals(Meter(6, 8), BeatMath.meterOf(times, 0))
        assertEquals(BeatEntry(3, Meter(6, 8)), BeatMath.entry(times, 0, 0.375))
        assertEquals(Meter(3, 4), BeatMath.meterOf(times, 1))
        assertEquals(Meter.COMMON, BeatMath.meterOf(times, 2))
        assertEquals(Meter.COMMON, BeatMath.meterOf(emptyList(), 0))
        assertEquals(11_025.0, Meter(6, 8).framesPerBeat(120), 1e-9)
    }

    @Test fun `the grid changes tempo at the next beat and metre at the next downbeat`() {
        val grid = BeatGrid(120, Meter.COMMON)
        assertEquals(0.0, grid.advance().frame, 0.0)
        grid.tempo = 60
        grid.nextMeter = Meter(3, 4)
        assertEquals(22_050.0, grid.advance().frame, 1e-9) // already due
        assertEquals(66_150.0, grid.advance().frame, 1e-9)
        assertEquals(110_250.0, grid.next.frame, 1e-9)
        grid.advance()
        val downbeat = grid.advance()
        assertEquals(0, downbeat.index)
        assertEquals(Meter(3, 4), downbeat.meter)
    }

    @Test fun `the grid finds the next beat with a number, ahead of time, without moving`() {
        val grid = BeatGrid(120, Meter.COMMON)
        grid.advance()
        val found = grid.find(3, Meter.COMMON, 30_000.0)!!
        assertEquals(66_150.0, found.frame, 1e-9)
        assertEquals(22_050.0, grid.next.frame, 1e-9)
        grid.nextMeter = Meter(3, 4)
        assertEquals(88_200.0, grid.find(0, Meter(3, 4), 0.0)!!.frame, 1e-9)
        assertNull(BeatGrid(120, Meter.COMMON).find(0, Meter(5, 4), 0.0))
    }

    @Test fun `the grid carries on from a played beat without a jump`() {
        val grid = BeatGrid(120, Meter.COMMON)
        grid.continueAfter(Beat(100_000.0, 2, Meter(3, 4)), notBefore = 100_000.0)
        assertEquals(Beat(122_050.0, 0, Meter.COMMON), grid.next)
        grid.continueAfter(Beat(100_000.0, 0, Meter.COMMON), notBefore = 150_000.0)
        assertEquals(Beat(166_150.0, 3, Meter.COMMON), grid.next)
    }

    @Test fun `typed tempos are taken, corrected into range or rejected`() {
        assertEquals(TempoInput.Accepted(72), TempoInput.parse("72", 100))
        assertEquals(TempoInput.Accepted(120), TempoInput.parse(" 120 bpm ", 100))
        assertEquals(208, TempoInput.parse("400", 100).let { assertTrue(it is TempoInput.Corrected); it.bpm })
        assertEquals(40, TempoInput.parse("0", 100).bpm)
        assertEquals(40, TempoInput.parse("-80", 100).bpm)
        assertEquals(73, TempoInput.parse("72.6", 100).bpm)
        assertTrue(TempoInput.parse("72,6", 100) is TempoInput.Corrected)
        for (bad in listOf("", "  ", "abc", "1e999", "NaN", "--")) {
            val r = TempoInput.parse(bad, 100)
            assertTrue(bad, r is TempoInput.Rejected)
            assertEquals(100, r.bpm)
            assertTrue(r.note!!.isNotBlank())
        }
        assertEquals(TempoInput.Accepted(208), TempoInput.parse("208", 100))
        assertEquals(76, TempoInput.step(72, 1))
        assertEquals(40, TempoInput.step(42, -1))
        assertEquals(208, TempoInput.step(206, 1))
    }
}
