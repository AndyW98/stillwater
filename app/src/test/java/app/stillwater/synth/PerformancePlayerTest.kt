package app.stillwater.synth

import app.stillwater.score.Meter
import app.stillwater.score.Metronome
import app.stillwater.score.PcmStream
import app.stillwater.synth.PerformancePlayer.State
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * MIDI performances through the shared metronome and mixer (#101, #105), over a fake [PcmStream] the test pumps. The
 * instrument starts at full level within a millisecond and stops in 16, so notes are found in the audio itself.
 */
class PerformancePlayerTest {
    private class FakeStream : PcmStream {
        var fill: ((ShortArray) -> Boolean)? = null
        var frames = 0L
        val out = ArrayList<Float>()
        override fun start(fill: (ShortArray) -> Boolean) { this.fill = fill; frames = 0 }
        override fun stop() { fill = null }
        override fun playedFrames() = frames
        fun pump(count: Int) {
            var left = count
            while (left > 0) {
                val buffer = ShortArray(minOf(1024, left))
                val f = fill
                if (f != null && !f(buffer)) fill = null
                buffer.forEach { out += it / 32768f }
                frames += buffer.size
                left -= buffer.size
            }
        }
    }

    private class FakeFocus : PlaybackFocus {
        var allow = true
        var held = false
        var change: (PlaybackFocus.Change) -> Unit = {}
        override fun request(onChange: (PlaybackFocus.Change) -> Unit): Boolean { change = onChange; held = allow; return allow }
        override fun abandon() { held = false }
    }

    private val short = sineRegion(Gen.VOL_ENV_RELEASE to -12_000)

    private inner class Rig(piece: Performance, val sounds: FakeSounds = FakeSounds(short)) {
        val stream = FakeStream()
        val metronome = Metronome(stream)
        val focus = FakeFocus()
        val player = PerformancePlayer(metronome, sounds, focus, Dispatchers.Unconfined).also { it.load(piece); runBlocking { it.prepare() } }
        val audio get() = stream.out.toFloatArray()
        fun pump(seconds: Double) = stream.pump((seconds * RATE).toInt())

        /** Where sound starts after at least 10 ms of silence. */
        fun onsets(from: Int = 0): List<Int> {
            val found = ArrayList<Int>()
            var quiet = 441
            for (i in from until stream.out.size) {
                if (abs(stream.out[i]) < 1e-4f) { quiet++; continue }
                if (quiet >= 441) found += i
                quiet = 0
            }
            return found
        }
    }

    private fun assertFrames(expected: List<Int>, actual: List<Int>, within: Int = 3) {
        assertEquals("$expected / $actual", expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertTrue("$expected / $actual", abs(e - a) <= within) }
    }

    private fun ms(v: Int) = v * 1000L

    /** Notes of 100 ms every 500 ms (120 to the minute) in 4/4, rising a semitone each from key 60. */
    private fun steps(count: Int = 16) = Performance.Builder().apply {
        for (i in 0 until count) {
            note(0, 60 + i, 100, ms(500 * i), ms(500 * i + 100))
            beat(ms(500 * i), i % 4, Meter.COMMON)
        }
    }.build(ms(500 * count))

    /** One held note, with beats. */
    private fun held(seconds: Int = 8) = Performance.Builder().apply {
        note(0, 69, 100, 0, ms(seconds * 1000))
        for (i in 0 until seconds * 2) beat(ms(500 * i), i % 4, Meter.COMMON)
    }.build(ms(seconds * 1000))

    @Test fun `notes sound on their exact frame through a tempo change`() {
        // Two beats at 120, then beats of 250 ms.
        val at = listOf(0, 500, 1000, 1250, 1500, 1750)
        val piece = Performance.Builder().apply { at.forEach { note(0, 69, 100, ms(it), ms(it + 60)) } }.build(ms(2000))
        val rig = Rig(piece)
        assertTrue(rig.player.play())
        rig.pump(3.0)
        assertFrames(at.map { it * RATE / 1000 }, rig.onsets())
    }

    @Test fun `it stops by itself at the end, silent, and plays again from the start`() {
        // The last note and its pedal are never let go.
        val piece = Performance.Builder().control(0, 0, 64, 127).noteOn(ms(100), 0, 69, 100).build(ms(1000))
        val rig = Rig(piece)
        rig.player.play()
        rig.pump(1.5)
        assertEquals(piece.durationMicros, rig.player.positionMicros())
        rig.pump(2.0)
        assertEquals(State.STOPPED, rig.player.state.value)
        assertEquals(0, rig.player.positionMicros())
        assertFalse(rig.focus.held)
        assertTrue(rig.audio.rms(RATE / 2, RATE) > 0.02)
        assertEquals(0.0, rig.audio.rms(RATE + 2000), 1e-6)
        rig.player.play()
        assertEquals(State.PLAYING, rig.player.state.value)
    }

    @Test fun `speed stretches the time between notes, not their pitch`() {
        val rig = Rig(steps())
        rig.player.setSpeed(0.5)
        rig.player.play()
        rig.pump(3.5)
        assertFrames(listOf(0, 1000, 2000, 3000).map { it * RATE / 1000 }, rig.onsets())
        assertEquals(60.0, rig.audio.pitchNear(60.0, 500, 8000), 0.05)
        assertEquals(ms(1750).toDouble(), rig.player.positionMicros().toDouble(), 2000.0)
        rig.player.setSpeed(50.0)
        assertEquals(PerformancePlayer.MAX_SPEED, rig.player.speed, 0.0)
    }

    @Test fun `a new speed takes over on the next beat without striking held notes again`() {
        val rig = Rig(held())
        rig.player.play()
        rig.pump(0.7)
        rig.player.setSpeed(2.0)
        rig.pump(0.2)
        assertEquals("still at the old speed until the beat", 900_000.0, rig.player.positionMicros().toDouble(), 2000.0)
        rig.pump(0.6)
        assertEquals("one second in, then twice as fast", 2_000_000.0, rig.player.positionMicros().toDouble(), 4000.0)
        val audio = rig.audio
        val steady = audio.largestStep(10_000, 20_000)
        assertTrue("no click or new attack at the handover", audio.largestStep(20_000) < steady * 1.05)
        rig.pump(3.2)
        assertEquals("the end comes sooner too: at 1 s + 7 s / 2", 0.0, rig.audio.rms((4.55 * RATE).toInt()), 1e-6)
    }

    @Test fun `several speed changes before the beat all count from the same beat`() {
        val rig = Rig(steps())
        rig.player.play()
        rig.pump(0.7)
        rig.player.setSpeed(0.8); rig.player.setSpeed(0.6); rig.player.setSpeed(0.5)
        rig.pump(3.0)
        assertFrames(listOf(0, 500, 1000, 2000, 3000).map { it * RATE / 1000 }, rig.onsets(), within = 50)
    }

    @Test fun `pause keeps the place and seek works while paused`() {
        val rig = Rig(steps())
        rig.player.play(); rig.pump(0.75); rig.player.pause()
        assertEquals(State.PAUSED, rig.player.state.value)
        assertFalse(rig.focus.held)
        assertEquals(750_000.0, rig.player.positionMicros().toDouble(), 2000.0)
        rig.pump(1.0)
        assertEquals(750_000.0, rig.player.positionMicros().toDouble(), 2000.0)
        val resumed = rig.stream.out.size
        rig.player.play(); rig.pump(0.3)
        assertFrames(listOf(resumed + RATE / 4), rig.onsets(resumed), within = 50)

        rig.player.pause()
        rig.player.seek(ms(3000))
        assertEquals(State.PAUSED, rig.player.state.value)
        assertEquals(3_000_000, rig.player.positionMicros())
        val from = rig.stream.out.size
        rig.player.play(); rig.pump(0.4)
        assertFrames(listOf(from), rig.onsets(from))
        assertEquals("the seventh note", 66.0, rig.audio.pitchNear(66.0, from + 300, from + 4400), 0.1)
        rig.player.stop()
        assertEquals(0, rig.player.positionMicros())
    }

    @Test fun `seeking finds the instrument, controllers and held notes of that place`() {
        val piece = Performance.Builder()
            .program(0, 0, 5).control(0, 0, 7, 127).note(0, 69, 127, 0, ms(300))
            .program(ms(1000), 0, 40).control(ms(1000), 0, 7, 64).pitchBend(ms(1000), 0, 8191)
            .note(0, 57, 127, ms(1500), ms(4000))
            .note(9, 38, 127, ms(1500), ms(4000))
            .build(ms(4000))
        val programs = ArrayList<Pair<Int, Int>>()
        val rig = Rig(piece, FakeSounds { b, p -> programs += b to p; listOf(short) })
        rig.player.seek(ms(2000))
        rig.player.play(); rig.pump(1.0)
        assertEquals("struck once, and the drum isn't", listOf(0 to 40), programs)
        assertEquals("with its bend", 59.0, rig.audio.pitchNear(59.0, 4000), 0.03)
        // At the volume set later, 12 dB below full.
        val full = Synth(FakeSounds(short)).run { control(0, 7, 127); noteOn(0, 59, 127); play(20_000).rms(4000) }
        assertEquals(0.254, rig.audio.rms(4000) / full, 0.01)
        // Back before the change, the first instrument is right again.
        rig.player.seek(0); rig.pump(0.1)
        assertEquals(0 to 5, programs.last())
    }

    @Test fun `a loop repeats without a gap and can start inside itself`() {
        val rig = Rig(steps())
        rig.player.setLoop(PlayRange(ms(1000), ms(2000)))
        assertEquals("a stopped player moves into the loop", 1_000_000, rig.player.positionMicros())
        rig.player.seek(ms(1500))
        rig.player.play(); rig.pump(3.3)
        val onsets = rig.onsets()
        assertFrames((0..6).map { it * RATE / 2 }, onsets)
        assertEquals(listOf(63, 62, 63, 62, 63, 62, 63), onsets.map { at -> (60..67).maxBy { k -> rig.audio.strength(hz(k), at + 300, at + 4400) } })
        assertEquals(1_800_000.0, rig.player.positionMicros().toDouble(), 2000.0)
        assertEquals(State.PLAYING, rig.player.state.value)
        rig.player.setLoop(null); rig.pump(2.0)
        assertEquals("plays on past the loop's end", 3_800_000.0, rig.player.positionMicros().toDouble(), 3000.0)
    }

    @Test fun `a note held over the loop's end is struck again at its start`() {
        val piece = Performance.Builder().note(0, 69, 100, ms(500), ms(3000)).build(ms(4000))
        val rig = Rig(piece)
        rig.player.setLoop(PlayRange(0, ms(1000)))
        rig.player.play(); rig.pump(1.9)
        assertFrames(listOf(RATE / 2, RATE * 3 / 2), rig.onsets(), within = 3)
    }

    @Test fun `the metronome clicks on the piece's beats, through tempo and metre changes`() {
        val waltz = Meter(3, 4)
        val piece = Performance.Builder().apply {
            for (i in 0 until 4) beat(ms(500 * i), i, Meter.COMMON)
            for (i in 0 until 6) beat(ms(2000 + 300 * i), i % 3, waltz)
            control(0, 0, 7, 100)
        }.build(ms(3800))
        val rig = Rig(piece)
        rig.player.play()
        rig.metronome.setRunning(true)
        rig.pump(3.7)
        // The metronome was switched on once the run had started, so every beat of the piece clicks.
        assertFrames(((0 until 4).map { 500 * it } + (0 until 6).map { 2000 + 300 * it }).map { it * RATE / 1000 }, rig.onsets(), within = 30)
        assertEquals(waltz, rig.metronome.beat()!!.meter)
    }

    @Test fun `playback comes in on the beat of a running metronome`() {
        val rig = Rig(steps())
        rig.metronome.setTempo(120)
        rig.metronome.setRunning(true)
        rig.pump(1.2)
        rig.player.seek(ms(1500)) // the fourth beat of its bar
        rig.player.play()
        assertTrue(rig.player.waiting())
        rig.pump(1.0)
        assertFalse(rig.player.waiting())
        assertEquals("beat 4 is 1.5 s after the click began", 2_200_000.0 - 1_500_000 + 1_500_000, rig.player.positionMicros().toDouble(), 2000.0)
    }

    @Test fun `after a pause the click goes on at the tempo of that place`() {
        val rig = Rig(steps())
        rig.player.setSpeed(0.75)
        rig.player.play(); rig.pump(1.0)
        rig.player.pause()
        assertEquals(90, rig.metronome.tempo.value)
    }

    @Test fun `a call pauses playback and gives it back`() {
        val rig = Rig(steps())
        rig.player.play(); rig.pump(0.6)
        rig.focus.change(PlaybackFocus.Change.LOST_BRIEFLY)
        assertEquals(State.PAUSED, rig.player.state.value)
        rig.focus.change(PlaybackFocus.Change.GAINED)
        assertEquals(State.PLAYING, rig.player.state.value)

        // Another player taking over for good, or a pause during the call, stays paused.
        rig.focus.change(PlaybackFocus.Change.LOST)
        rig.focus.change(PlaybackFocus.Change.GAINED)
        assertEquals(State.PAUSED, rig.player.state.value)
        rig.player.play()
        rig.focus.change(PlaybackFocus.Change.LOST_BRIEFLY)
        rig.player.pause()
        rig.focus.change(PlaybackFocus.Change.GAINED)
        assertEquals(State.PAUSED, rig.player.state.value)

        rig.focus.allow = false
        assertFalse(rig.player.play())
        assertEquals(State.PAUSED, rig.player.state.value)
    }

    @Test fun `going to the background silences everything and keeps the place`() {
        val rig = Rig(steps())
        rig.player.play(); rig.metronome.setRunning(true); rig.pump(1.2)
        rig.player.silence()
        rig.pump(0.1)
        val from = rig.stream.out.size
        rig.pump(1.0)
        assertEquals(0.0, rig.audio.rms(from), 0.0)
        assertEquals(1_200_000.0, rig.player.positionMicros().toDouble(), 2000.0)
        assertFalse(rig.focus.held)
    }

    @Test fun `loading asks only for the sounds the piece uses`() {
        val piece = Performance.Builder().program(0, 0, 40).note(0, 60, 90, 0, 10).note(0, 60, 90, 20, 30)
            .control(40, 0, 0, 8).note(0, 61, 90, 50, 60).program(70, 0, 41).note(0, 62, 90, 80, 90).note(9, 38, 100, 0, 10).build()
        val rig = Rig(piece)
        assertEquals(
            setOf(NoteUse(0, 40, 60, 90), NoteUse(0, 40, 61, 90), NoteUse(8, 41, 62, 90), NoteUse(128, 0, 38, 100)),
            rig.sounds.prepared.single(),
        )
    }

    @Test fun `it can be set up before its sounds are loaded but not played`() {
        val rig = Rig(steps())
        rig.player.load(steps(20))
        rig.player.seek(ms(3000)); rig.player.setSpeed(1.5)
        assertFalse(rig.player.play())
        assertEquals(State.STOPPED, rig.player.state.value)
        assertEquals(180.0, rig.player.quartersPerMinute(0)!!, 0.01)
        runBlocking { rig.player.prepare() }
        assertTrue(rig.player.play())
        assertEquals(3_000_000, rig.player.positionMicros())
    }

    @Test fun `an empty piece ends at once and nothing loaded doesn't play`() {
        val rig = Rig(Performance.Builder().build())
        rig.player.play(); rig.pump(2.2)
        assertEquals(State.STOPPED, rig.player.state.value)
        assertFalse(PerformancePlayer(rig.metronome, PlainTones).play())
    }

    @Test fun `a long busy piece seeks quickly`() {
        val builder = Performance.Builder()
        for (i in 0 until 100_000) {
            builder.control(i * 20_000L, i % 16, 11, i % 128)
            builder.note(i % 16, 30 + i % 60, 80, i * 20_000L, i * 20_000L + 100_000)
        }
        val rig = Rig(builder.build())
        val began = System.nanoTime()
        rig.player.seek(1_900_000_000); rig.player.play(); rig.pump(0.1)
        // Generous: a slow test machine. It takes a few milliseconds.
        assertTrue((System.nanoTime() - began) / 1_000_000 < 1000)
        assertTrue(rig.audio.rms() > 0.001)
    }
}
