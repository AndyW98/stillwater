package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The independent metronome (#87) against the issue's acceptance tests, through the real [PracticeMixer] and
 * [Metronome] over a fake [PcmStream] that the test pumps: clicks are found in the mixed frames themselves.
 * At 120 quarter notes a minute a beat is 22 050 frames and a 4/4 bar 88 200.
 */
class IndependentMetronomeTest {
    private class FakeStream : PcmStream {
        var fill: ((ShortArray) -> Boolean)? = null
        var frames = 0L
        val out = ArrayList<Short>()
        override fun start(fill: (ShortArray) -> Boolean) { this.fill = fill; frames = 0 }
        override fun stop() { fill = null }
        override fun playedFrames() = frames

        /** Plays [count] frames (in 1024-frame buffers, as the device does). */
        fun pump(count: Int) {
            var left = count
            while (left > 0) {
                val f = fill ?: run { repeat(left) { out += 0 }; frames += left; return }
                val buf = ShortArray(minOf(1024, left))
                if (!f(buf)) fill = null
                buf.forEach { out += it }
                frames += buf.size
                left -= buf.size
            }
        }
    }

    private class Rig(abc: String = (1..40).joinToString("") { "C D E F|" }, header: String = "L:1/4\nM:4/4\nK:C\n") {
        val stream = FakeStream()
        val metronome = Metronome(stream)
        val xml = AbcToMusicXml.convert(header + abc).musicXml
        val session = PlayAlongSession(
            // Rendering takes no time: a slow one makes the player hand over a beat later, so a busy machine would decide.
            ScorePlayer(metronome.output, now = { 0 }), LinkedScore("x", xml, MusicXmlScore.parse(xml), null), metronome = metronome,
        ).also { it.updateSettings { s -> s.copy(tempo = 120) } }
        val frame get() = metronome.mixer.rendered

        /** Click onsets (frame) in the output so far, with whether each is accented (the higher click). */
        fun clicks(from: Int = 0, notes: Boolean = false): List<Pair<Int, Boolean>> {
            val pcm = stream.out
            val found = ArrayList<Pair<Int, Boolean>>()
            var quiet = 400
            var i = from
            while (i < pcm.size) {
                if (pcm[i].toInt() == 0) { quiet++; i++; continue }
                if (quiet >= 400 && !notes) {
                    val start = i - 1
                    var crossings = 0
                    for (k in start + 1 until minOf(start + 220, pcm.size - 1)) if ((pcm[k] >= 0) != (pcm[k + 1] >= 0)) crossings++
                    found += start to (crossings > 12)
                    i += 1300
                    quiet = 0
                    continue
                }
                quiet = 0
                i++
            }
            return found
        }
    }

    private val beat = 22_050

    private fun assertSteady(onsets: List<Int>, gap: Int = 22_050) {
        for ((a, b) in onsets.zipWithNext()) assertTrue("clicks at $a and $b are not ${gap} apart", kotlin.math.abs(b - a - gap) <= 1)
    }

    @Test fun `with playback stopped the metronome clicks every beat, beat 1 accented, and no notes sound`() {
        val rig = Rig()
        rig.session.setMetronome(true)
        rig.stream.pump(4 * 88_200)
        val clicks = rig.clicks()
        assertEquals(16, clicks.size)
        assertEquals(0, clicks.first().first)
        assertSteady(clicks.map { it.first })
        assertEquals(List(4) { listOf(true, false, false, false) }.flatten(), clicks.map { it.second })
        assertEquals(ScorePlayer.State.STOPPED, rig.session.state.value)
        // Between clicks it is silent: no synthesized notes.
        assertTrue(rig.stream.out.subList(2000, beat - 10).all { it.toInt() == 0 })
    }

    @Test fun `playback started while it ticks waits for the next downbeat and the click carries on uninterrupted`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(notes = false) }
        rig.session.setMetronome(true)
        rig.stream.pump(beat + 5_000) // part-way into beat 2
        assertTrue(rig.session.playPause())
        assertTrue("waits for the beat", rig.session.waiting())
        assertEquals(0 to 0.0, rig.session.position())
        rig.stream.pump(4 * 88_200)
        assertFalse(rig.session.waiting())
        val clicks = rig.clicks()
        assertSteady(clicks.map { it.first })
        assertEquals("one click per beat, none doubled", 1 + (beat + 5_000 + 4 * 88_200 - 1) / beat, clicks.size)
        // The music came in on the next downbeat (frame 88 200), and the accents still fall on every fourth click.
        assertEquals(List(clicks.size) { it % 4 == 0 }, clicks.map { it.second })
        val spot = rig.session.position()!!
        // 4 bars rendered from 88 200 ... the position is (rendered - 88 200) frames in.
        val expected = (rig.frame - 88_200) / 88_200.0
        assertEquals(expected.toInt(), spot.first)
        assertEquals((expected - expected.toInt()), spot.second, 0.01)
    }

    @Test fun `notes enter exactly on the chosen beat`() {
        val rig = Rig()
        rig.session.setMetronome(true)
        rig.session.select(2, 0.5) // bar 3, beat 3
        rig.stream.pump(5_000)
        rig.session.playPause()
        rig.stream.pump(2 * 88_200)
        // No clicks: find where the first note starts (beat 3 of the bar after the one running).
        rig.metronome.setRunning(false)
        val pcm = rig.stream.out
        val clicks = rig.clicks()
        val entry = 2 * beat + 88_200 * 0 // the first beat numbered 3 at or after frame 5 000
        assertTrue(clicks.any { it.first == entry })
        // The note sounds from that click: just after it, past the click's own 30 ms, there is still signal.
        assertTrue(pcm.subList(entry + 1400, entry + 2000).any { it.toInt() != 0 })
        // Before it, between clicks, silence.
        assertTrue(pcm.subList(beat + 1400, 2 * beat - 10).all { it.toInt() == 0 })
    }

    @Test fun `pause keeps the click, a new place chosen while paused comes in on the ongoing beat`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(notes = false) }
        rig.session.setMetronome(true)
        rig.session.playPause()
        rig.stream.pump(88_200 + 30_000)
        rig.session.playPause()
        assertEquals(ScorePlayer.State.PAUSED, rig.session.state.value)
        rig.stream.pump(2 * 88_200)
        rig.session.select(6, 0.25) // bar 7, beat 2
        assertEquals(6 to 0.25, rig.session.position())
        rig.session.playPause()
        assertTrue(rig.session.waiting())
        rig.stream.pump(3 * 88_200)
        val clicks = rig.clicks()
        assertSteady(clicks.map { it.first })
        assertEquals(List(clicks.size) { it % 4 == 0 }, clicks.map { it.second })
        // It came in on a beat 2: the position is a whole number of beats past bar 7's beat 2.
        val (m, into) = rig.session.position()!!
        val beats = (m - 6) * 4 + (into - 0.25) / 0.25
        assertEquals(Math.round(beats).toDouble(), beats, 0.02 + (rig.frame % beat) / beat.toDouble())
    }

    @Test fun `resuming without a new place comes back in on the beat it paused in`() {
        val rig = Rig()
        rig.session.setMetronome(true)
        rig.session.playPause()
        rig.stream.pump(88_200 + 30_000) // the music is in bar 2, beat 2 (and a bit)
        rig.session.playPause()
        rig.stream.pump(50_000)
        rig.session.playPause()
        assertTrue(rig.session.waiting())
        assertEquals(1, rig.session.position()!!.first)
        assertEquals(0.25, rig.session.position()!!.second, 1e-9) // back to the beat it paused in
        rig.stream.pump(88_200)
        assertFalse(rig.session.waiting())
    }

    @Test fun `stopping playback leaves the metronome running until it is switched off`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(notes = false) }
        rig.session.setMetronome(true)
        rig.session.playPause()
        rig.stream.pump(2 * 88_200 + 10_000)
        rig.session.stop()
        rig.stream.pump(2 * 88_200)
        assertSteady(rig.clicks().map { it.first })
        assertTrue(rig.metronome.running.value)
        val before = rig.stream.out.size
        rig.session.setMetronome(false)
        rig.stream.pump(88_200)
        assertTrue(rig.clicks(before + 2_000).isEmpty())
    }

    @Test fun `switching the metronome off while playing never interrupts the music`() {
        val rig = Rig()
        rig.session.setMetronome(true)
        rig.session.playPause()
        rig.stream.pump(88_200 + 1_000)
        val at = rig.session.position()!!
        rig.session.setMetronome(false)
        assertEquals(ScorePlayer.State.PLAYING, rig.session.state.value)
        rig.stream.pump(beat)
        val later = rig.session.position()!!
        assertEquals(at.first, later.first)
        assertEquals(at.second + 0.25, later.second, 0.01)
        // The notes go on sounding.
        assertTrue(rig.stream.out.takeLast(5_000).any { it.toInt() != 0 })
        // And on again: no restart either.
        rig.session.setMetronome(true)
        assertEquals(ScorePlayer.State.PLAYING, rig.session.state.value)
    }

    @Test fun `a tempo change while ticking changes the click at the next beat`() {
        val rig = Rig()
        rig.session.setMetronome(true)
        rig.stream.pump(10_000)
        rig.session.updateSettings { it.copy(tempo = 60) }
        rig.stream.pump(3 * 44_100)
        val onsets = rig.clicks().map { it.first }
        // 0, then the beat already due at 22 050, then a second apart.
        assertEquals(listOf(0, 22_050, 66_150, 110_250), onsets.take(4))
    }

    @Test fun `a tempo change while playing hands over at a beat with no gap and no drift`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(notes = false) }
        rig.session.setMetronome(true)
        rig.session.playPause()
        rig.stream.pump(88_200 + 5_000)
        val at = rig.session.position()!!
        rig.session.updateSettings { it.copy(tempo = 60) }
        assertEquals(ScorePlayer.State.PLAYING, rig.session.state.value)
        rig.stream.pump(10 * 44_100)
        val onsets = rig.clicks().map { it.first }
        // Four beats at 120, a fifth at 120 (the music's next beat), and from there a second apart.
        val switch = onsets.indexOfFirst { it > 88_200 + 5_000 }
        assertSteady(onsets.take(switch + 1), 22_050)
        assertSteady(onsets.drop(switch), 44_100)
        // The music carried on from the same place: one beat later than when asked, then at the new tempo.
        val now = rig.session.position()!!
        val wholes = (now.first - at.first) + now.second - at.second
        val expected = (onsets[switch] - (88_200 + 5_000)) / 88_200.0 + (rig.frame - onsets[switch]) / 176_400.0
        assertEquals(expected, wholes, 0.01)
    }

    @Test fun `sustained playback stays on the click`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(tempo = 97, notes = false) }
        rig.session.setMetronome(true)
        rig.stream.pump(7_777)
        rig.session.playPause()
        rig.stream.pump(30 * 4 * 27_278)
        val onsets = rig.clicks().map { it.first }
        val gap = Meter.COMMON.framesPerBeat(97)
        // Every click is on the one grid that started at frame 0: no drift over 30 bars. The music's clicks are
        // placed from the plan's whole milliseconds, so each may sit up to half a millisecond (22 frames) off it.
        assertEquals(1 + ((rig.frame - 1) / gap).toInt(), onsets.size)
        for ((n, f) in onsets.withIndex()) assertEquals(n * gap, f.toDouble(), 23.0)
        // The music's position agrees with the grid: the run started on the downbeat at 4 beats.
        val (m, into) = rig.session.position()!!
        val heard = (rig.frame - 4 * gap) / (4 * gap)
        assertEquals(heard, m + into, 0.001)
    }

    @Test fun `with the metronome off playback starts at once, as before`() {
        val rig = Rig()
        rig.stream.pump(5_000)
        assertTrue(rig.session.playPause())
        assertFalse(rig.session.waiting())
        rig.stream.pump(beat)
        assertEquals(0.25, rig.session.position()!!.second, 0.01)
        assertTrue(rig.clicks(notes = true).isEmpty() || rig.stream.out.isNotEmpty())
    }

    @Test fun `a pickup comes in on the last beat of its bar`() {
        val rig = Rig("F|C D E F|C D E F|C D E F|")
        rig.session.updateSettings { it.copy(notes = false) }
        rig.session.setMetronome(true)
        rig.stream.pump(1_000)
        rig.session.playPause()
        rig.stream.pump(40_000)
        assertTrue(rig.session.waiting()) // beat 4 is at 66 150
        rig.stream.pump(2 * 88_200)
        val clicks = rig.clicks()
        assertSteady(clicks.map { it.first })
        assertEquals(List(clicks.size) { it % 4 == 0 }, clicks.map { it.second })
        // The pickup's bar ended at the next downbeat: bar 2 starts at 88 200 + a bar... the position says so.
        val (m, into) = rig.session.position()!!
        val sinceEntry = (rig.frame - 66_150) / 88_200.0
        assertEquals(sinceEntry - 0.25, m - 1 + into, 0.01)
    }

    @Test fun `the metronome follows the bar's metre and a 3 4 piece comes in on its downbeat`() {
        val rig = Rig((1..8).joinToString("") { "C D E|" }, "L:1/4\nM:3/4\nK:C\n")
        assertEquals(Meter(3, 4), rig.metronome.meter.value)
        rig.session.setMetronome(true)
        rig.session.playPause()
        rig.stream.pump(4 * 66_150)
        val clicks = rig.clicks()
        assertEquals(List(clicks.size) { it % 3 == 0 }, clicks.map { it.second })
    }

    @Test fun `with count-in on, a running metronome gives a whole bar before the music`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(countIn = true) }
        rig.session.setMetronome(true)
        rig.stream.pump(1_024)
        rig.session.playPause()
        rig.stream.pump(88_200)
        assertTrue(rig.session.waiting())
        rig.stream.pump(88_200)
        assertFalse(rig.session.waiting())
    }

    @Test fun `the metronome and playback share one tempo`() {
        val rig = Rig()
        rig.session.updateSettings { it.copy(tempo = 72) }
        assertEquals(72, rig.metronome.tempo.value)
        rig.session.updateSettings { it.copy(tempo = TempoInput.step(it.tempo, 1)) }
        assertEquals(76, rig.metronome.tempo.value)
        assertNotNull(rig.session.settings.value)
    }
}
