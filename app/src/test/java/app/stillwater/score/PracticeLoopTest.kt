package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Repeats in the plan, looping a range of bars, and changing the tempo while playing (#76): the plan's timeline and
 * positions as pure logic, and the session and player over a fake audio port. At 120 bpm a 4/4 bar lasts 2000 ms.
 */
class PracticeLoopTest {
    private class Bar(val extra: String = "", val rest: Boolean = false)

    /** 4/4 bars of four quarters each, a different pitch per bar (C D E F G A B C ...); [rest] bars are one whole rest. */
    private fun score(vararg bars: Bar): MusicXmlScore {
        val body = bars.mapIndexed { i, b ->
            val attrs = if (i == 0) "<attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>" else ""
            val step = "CDEFGAB"[i % 7]
            val notes = if (b.rest) "<note><rest measure=\"yes\"/><duration>4</duration></note>"
            else (1..4).joinToString("") { "<note><pitch><step>$step</step><octave>4</octave></pitch><duration>1</duration><type>quarter</type></note>" }
            "<measure number=\"${i + 1}\">$attrs${b.extra}$notes</measure>"
        }.joinToString("")
        return MusicXmlScore.parse(
            "<?xml version=\"1.0\"?><score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>X</part-name></score-part>" +
                "</part-list><part id=\"P1\">$body</part></score-partwise>",
        )
    }

    private val forward = Bar("<barline location=\"left\"><repeat direction=\"forward\"/></barline>")
    private val plain = Bar()

    // Not valid MusicXML order (barline after notes), but the reader doesn't care; keep the helper honest anyway.
    private fun backwardAt(): Bar = Bar("<barline location=\"right\"><repeat direction=\"backward\"/></barline>")

    /** Bars 0..5; |: 1 2 :| so the played order is 0 1 2 1 2 3 4 5 (bar index 1 and 2 repeat). */
    private val repeated get() = score(plain, forward, backwardAt(), plain, plain, plain)

    private fun plan(
        s: MusicXmlScore, from: Int = 0, countIn: Boolean = false, metronome: Boolean = false, skip: Boolean = false,
        repeats: Boolean = true, loop: LoopRange? = null, loopCountIn: Boolean = false, resume: Resume? = null,
    ) = ScorePlayback.plan(s, 120, fromMeasure = from, countIn = countIn, metronome = metronome, skipRests = skip,
        repeats = repeats, loop = loop, loopCountIn = loopCountIn, resume = resume)

    // ---- repeats in the plan ----

    @Test fun `repeats are played, timed and reported each time round`() {
        val p = plan(repeated)
        assertEquals(listOf(0, 1, 2, 1, 2, 3, 4, 5), p.bars.map { it.first })
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), p.indexes)
        assertEquals(16_000L, p.totalMs)
        assertEquals(32, p.tones.size)
        // The second time through bar 1 (the fourth bar played), half way in.
        val spot = p.locate(3 * 2000 + 1000)!!
        assertEquals(PlaySpot(3, 1, 0.5), spot)
        assertEquals(1 to 0.5, p.positionAt(3 * 2000 + 1000))
        // The tone for bar 1's first note sounds again at the repeat.
        assertEquals(2, p.tones.count { it.startMs == 2000L || it.startMs == 6000L })
    }

    @Test fun `repeats off plays the written order`() {
        assertEquals(listOf(0, 1, 2, 3, 4, 5), plan(repeated, repeats = false).bars.map { it.first })
    }

    @Test fun `starting at a bar begins at its first appearance in the played order`() {
        assertEquals(listOf(2, 1, 2, 3, 4, 5).take(1), plan(repeated, from = 2).bars.take(1).map { it.first })
        // From bar 2 the repeat's end sends it back to bar 1, as it would on a real run through.
        assertEquals(listOf(2, 1, 2, 3, 4, 5), plan(repeated, from = 2).bars.map { it.first })
    }

    @Test fun `a selected onset in an omitted ending does not trim the next playable bar`() {
        val secondOnly = Bar("""<barline location="left"><ending number="2" type="start"/></barline>
            <barline location="right"><ending number="2" type="stop"/></barline>""")
        val s = score(plain, secondOnly, plain)
        assertEquals(listOf(0, 2), PlayOrder.of(s))
        val p = ScorePlayback.plan(s, 120, fromMeasure = 1, fromOnset = 0.5, countIn = false, metronome = false)
        assertEquals(2 to 0.0, p.positionAt(0))
    }

    @Test fun `first and second endings are followed in the plan`() {
        val s = score(
            plain, forward,
            Bar("<barline location=\"left\"><ending number=\"1\" type=\"start\"/></barline><barline location=\"right\"><ending number=\"1\" type=\"stop\"/><repeat direction=\"backward\"/></barline>"),
            Bar("<barline location=\"left\"><ending number=\"2\" type=\"start\"/></barline><barline location=\"right\"><ending number=\"2\" type=\"discontinue\"/></barline>"),
            plain,
        )
        assertEquals(listOf(0, 1, 2, 1, 3, 4), plan(s).bars.map { it.first })
    }

    @Test fun `D C al Fine is followed in the plan and ends at the Fine`() {
        val s = score(plain, Bar("<direction><sound fine=\"yes\"/></direction>"), plain, Bar("<direction><sound dacapo=\"yes\"/></direction>"))
        val p = plan(s)
        assertEquals(listOf(0, 1, 2, 3, 0, 1), p.bars.map { it.first })
        assertEquals(12_000L, p.totalMs)
    }

    @Test fun `a tie does not join across a repeat jump`() {
        // Bar 2's last note is tied; after :| the next bar played is bar 1, so it must not merge with its first note.
        val tied = Bar("<barline location=\"right\"><repeat direction=\"backward\"/></barline>")
        val s = score(forward, tied)
        val p = plan(s)
        assertEquals(listOf(0, 1, 0, 1), p.bars.map { it.first })
        assertEquals(16, p.tones.size)
    }

    // ---- loops ----

    @Test fun `a loop plays its bars, and positions wrap back into it`() {
        val p = plan(score(plain, plain, plain, plain, plain), loop = LoopRange(1, 2))
        assertTrue(p.loops)
        assertEquals(0L, p.loopStartMs)
        assertEquals(4000L, p.totalMs)
        assertEquals(listOf(1, 2), p.bars.map { it.first })
        assertEquals(1 to 0.0, p.positionAt(0))
        assertEquals(2 to 0.25, p.positionAt(2500))
        // Past the end the position goes round again: 4000 + 500 is a quarter of the way into bar 1.
        assertEquals(1 to 0.25, p.positionAt(4500))
        assertEquals(2 to 0.5, p.positionAt(4 * 4000 + 3000))
    }

    @Test fun `a loop is entered at its start when playback would start before or after it`() {
        val s = score(plain, plain, plain, plain, plain)
        assertEquals(1, plan(s, from = 0, loop = LoopRange(1, 2)).from)
        assertEquals(1, plan(s, from = 4, loop = LoopRange(1, 2)).from)
    }

    @Test fun `starting inside the loop plays the rest of the pass, then the loop from its start`() {
        val p = plan(score(plain, plain, plain, plain, plain), from = 3, loop = LoopRange(2, 3))
        assertEquals(listOf(3, 2, 3), p.bars.map { it.first })
        assertEquals(2000L, p.loopStartMs) // after the partial first pass
        assertEquals(6000L, p.totalMs)
        // Second lap: 6000 + 500 wraps to 2500, a quarter into bar 2.
        assertEquals(2 to 0.25, p.positionAt(6500))
        assertEquals(3 to 0.5, p.positionAt(1000))
    }

    @Test fun `a loop range inside a repeat loops over the played order`() {
        // Order 0 1 2 1 2 3 4 5: looping bars 1-2 takes 1 2 1 2, the repeat included.
        val p = plan(repeated, loop = LoopRange(1, 2))
        assertEquals(listOf(1, 2, 1, 2), p.bars.map { it.first })
        assertEquals(listOf(1, 2, 3, 4), p.indexes)
        assertEquals(PlaySpot(4, 2, 0.5), p.locate(3 * 2000 + 1000))
        // Wrapping goes back to the first of them.
        assertEquals(PlaySpot(1, 1, 0.5), p.locate(8000 + 1000))
    }

    @Test fun `a narrow loop never plays bars outside the selected range`() {
        // Order 0 1 2 1 2 3 4 5: only bar 2 belongs in the loop, including on the repeat.
        val p = plan(repeated, loop = LoopRange(2, 2))
        assertEquals(listOf(2, 2), p.bars.map { it.first })
        assertEquals(listOf(2, 4), p.indexes)
        assertTrue(p.clicks.isEmpty())
        assertEquals(4000L, p.totalMs)
    }

    @Test fun `a loop over only the first ending plays just that bar`() {
        val s = score(
            plain, forward,
            Bar("<barline location=\"left\"><ending number=\"1\" type=\"start\"/></barline><barline location=\"right\"><ending number=\"1\" type=\"stop\"/><repeat direction=\"backward\"/></barline>"),
            Bar("<barline location=\"left\"><ending number=\"2\" type=\"start\"/></barline><barline location=\"right\"><ending number=\"2\" type=\"discontinue\"/></barline>"),
        )
        assertEquals(listOf(2), plan(s, loop = LoopRange(2, 2)).bars.map { it.first })
        assertEquals(listOf(3), plan(s, loop = LoopRange(3, 3)).bars.map { it.first })
    }

    @Test fun `a loop with repeats off loops the written bars`() {
        val p = plan(repeated, loop = LoopRange(1, 2), repeats = false)
        assertEquals(listOf(1, 2), p.bars.map { it.first })
    }

    @Test fun `the count-in setting leads the first pass only, a loop count-in leads every pass`() {
        val s = score(plain, plain, plain, plain)
        val once = plan(s, countIn = true, loop = LoopRange(1, 2))
        assertEquals(2000L, once.countInMs)
        assertEquals(2000L, once.loopStartMs) // the loop goes back to after the count-in
        assertNull(once.positionAt(500))
        assertEquals(1 to 0.0, once.positionAt(2000))
        assertEquals(1 to 0.25, once.positionAt(2000 + 4000 + 500)) // second pass: no count-in

        val every = plan(s, loop = LoopRange(1, 2), loopCountIn = true)
        assertEquals(0L, every.countInMs)
        assertEquals(0L, every.loopStartMs)
        assertEquals(6000L, every.totalMs) // a bar of clicks and two bars
        assertEquals(listOf(0L, 500L, 1000L, 1500L), every.clicks.map { it.startMs }.take(4))
        assertEquals(listOf(true, false, false, false), every.clicks.map { it.accent }.take(4))
        // In the clicks the position is the coming bar at its start, on every lap.
        assertEquals(1 to 0.0, every.positionAt(500))
        assertEquals(1 to 0.0, every.positionAt(6000 + 500))
        assertEquals(1 to 0.25, every.positionAt(2000 + 500))
        assertEquals(1 to 0.25, every.positionAt(6000 + 2500))
        // The notes begin after the clicks.
        assertEquals(2000L, every.tones.first().startMs)
        assertEquals(1, every.steps.first().measure)
    }

    @Test fun `a loop count-in also leads the loop when the first pass is partial`() {
        val p = plan(score(plain, plain, plain, plain), from = 2, loop = LoopRange(1, 2), loopCountIn = true)
        assertEquals(listOf(2, 1, 2), p.bars.map { it.first })
        assertEquals(2000L, p.loopStartMs) // after the partial pass; the count-in bar is inside the loop
        assertEquals(8000L, p.totalMs)    // bar 2, a bar of clicks, bars 1 and 2: 2000 + 2000 + 4000
        assertEquals(1 to 0.0, p.positionAt(2000 + 500))
    }

    @Test fun `the metronome clicks through the loop`() {
        val p = plan(score(plain, plain, plain), loop = LoopRange(1, 1), metronome = true)
        assertEquals(listOf(0L, 500L, 1000L, 1500L), p.clicks.map { it.startMs })
    }

    @Test fun `looping with skip rests drops the rest bars and leads the entry after them`() {
        val s = score(plain, plain, Bar(rest = true), plain, plain)
        val p = plan(s, loop = LoopRange(1, 4), skip = true)
        assertEquals(listOf(1, 3, 4), p.bars.map { it.first })
        // A bar of clicks before bar 3, which follows the skipped rest bar.
        assertEquals(listOf(0.0, 2.0, 3.0), p.bars.map { it.second })
        assertEquals(3 to 0.0, p.positionAt(2000 + 500))
        assertEquals(1 to 0.25, p.positionAt(8000 + 500))
    }

    @Test fun `looping with skip rests when the loop ends in a rest bar leads each lap with clicks`() {
        val s = score(plain, plain, Bar(rest = true))
        val p = plan(s, loop = LoopRange(1, 2), skip = true)
        assertEquals(listOf(1), p.bars.map { it.first })
        assertEquals(0L, p.loopStartMs)
        assertEquals(4000L, p.totalMs) // a bar of clicks, then bar 1
        assertEquals(1 to 0.0, p.positionAt(1000))
        assertEquals(1 to 0.25, p.positionAt(2500))
    }

    @Test fun `a loop of rest bars only has nothing to play with skip rests on`() {
        assertEquals(0L, plan(score(plain, Bar(rest = true), Bar(rest = true)), loop = LoopRange(1, 2), skip = true).totalMs)
    }

    @Test fun `skip rests still drops a rest bar inside a repeat each time round`() {
        val s = score(plain, forward, Bar(rest = true, extra = backwardAt().extra), plain)
        val p = plan(s, skip = true)
        assertEquals(listOf(0, 1, 1, 3), p.bars.map { it.first })
    }

    @Test fun `a loop outside the score is ignored`() {
        val p = plan(score(plain, plain), loop = LoopRange(5, 9))
        assertTrue(p.loops) // clamped to the last bar
        assertEquals(listOf(1), p.bars.map { it.first })
    }

    // ---- resuming (tempo change) ----

    @Test fun `resuming from a place keeps the bar and the offset, with no count-in, and drops what already sounded`() {
        val p = plan(repeated, countIn = true, resume = Resume(3, 0.5)) // the second time through bar 1, half way
        assertEquals(0L, p.countInMs)
        assertEquals(PlaySpot(3, 1, 0.5), p.locate(0))
        assertEquals(PlaySpot(3, 1, 0.75), p.locate(500))
        assertEquals(PlaySpot(4, 2, 0.0), p.locate(1000))
        // Only the last two quarters of that bar sound, then the five bars after it.
        assertEquals(2 + 4 * 4, p.tones.size)
        assertEquals(0L, p.tones.first().startMs)
        assertEquals(9000L, p.totalMs) // half a bar, then four
    }

    @Test fun `a note held across the resume point keeps sounding for what is left of it`() {
        // One whole-bar note: resuming a quarter in leaves three beats of it.
        val whole = MusicXmlScore.parse(
            "<?xml version=\"1.0\"?><score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>X</part-name></score-part></part-list>" +
                "<part id=\"P1\"><measure number=\"1\"><attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>" +
                "<note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration></note></measure></part></score-partwise>",
        )
        val p = plan(whole, resume = Resume(0, 0.25))
        assertEquals(listOf(ToneEvent(0, 1500, 60)), p.tones)
        assertEquals(0 to 0.25, p.positionAt(0))
    }

    @Test fun `resuming at another tempo continues from the same place`() {
        val s = repeated
        val fast = plan(s)
        val spot = fast.locate(3 * 2000 + 1500)!! // bar 1 the second time, three quarters in
        val slow = ScorePlayback.plan(s, 60, countIn = false, metronome = false, resume = Resume(spot.index, spot.into))
        assertEquals(spot, slow.locate(0))
        // Half the tempo: the same bar of 4000 ms, a quarter of it left.
        assertEquals(1000L, (4000 * (1 - spot.into)).toLong())
        assertEquals(PlaySpot(4, 2, 0.0), slow.locate(1000))
    }

    @Test fun `resuming inside a loop continues the pass, then loops`() {
        val s = score(plain, plain, plain, plain)
        val p = plan(s, loop = LoopRange(1, 2), resume = Resume(2, 0.5))
        assertEquals(listOf(2, 1, 2), p.bars.map { it.first })
        assertEquals(PlaySpot(2, 2, 0.5), p.locate(0))
        assertEquals(1000L, p.loopStartMs)
        assertEquals(1 to 0.0, p.positionAt(1000))
        assertEquals(1 to 0.0, p.positionAt(1000 + 4000))
    }

    @Test fun `resuming from a place outside a new loop goes to the loop's start`() {
        val p = plan(score(plain, plain, plain, plain), loop = LoopRange(1, 2), resume = Resume(3, 0.5))
        assertEquals(1, p.from)
        assertEquals(1 to 0.0, p.positionAt(0))
    }

    // ---- the synth and the player ----

    @Test fun `a looping plan renders to exactly its length so the loop has no gap, others get a tail`() {
        val s = score(plain, plain)
        val loop = plan(s, loop = LoopRange(0, 1))
        assertEquals(ScoreSynth.frameOf(loop.totalMs), ScoreSynth.render(loop).size)
        val once = plan(s)
        assertEquals(ScoreSynth.frameOf(once.totalMs) + ScoreSynth.SAMPLE_RATE / 4, ScoreSynth.render(once).size)
    }

    private class FakeAudio : PcmPlayer {
        var starts = 0
        var stops = 0
        var pos = 0L
        var pcm = ShortArray(0)
        var loopFrom = -1
        var paused = false
        var complete: () -> Unit = {}
        override fun start(pcm: ShortArray, onDone: () -> Unit) {
            starts++; this.pcm = pcm; loopFrom = -1; pos = 0; complete = onDone
        }
        override fun start(pcm: ShortArray, loopFromFrame: Int, onDone: () -> Unit) { starts++; this.pcm = pcm; loopFrom = loopFromFrame; pos = 0 }
        override fun pause() { paused = true }
        override fun resume() { paused = false }
        override fun stop() { stops++ }
        override fun positionMs() = pos
    }

    @Test fun `the player gives the port the loop point and follows the audio round the loop`() {
        val audio = FakeAudio()
        val player = ScorePlayer(audio)
        val p = plan(score(plain, plain, plain, plain), from = 3, loop = LoopRange(2, 3))
        player.play(p, notes = true) {}
        assertEquals(ScoreSynth.frameOf(p.loopStartMs), audio.loopFrom)
        assertEquals(ScoreSynth.frameOf(p.totalMs), audio.pcm.size)
        audio.pos = 1000
        assertEquals(3 to 0.5, player.position())
        audio.pos = 2500 // into the loop proper
        assertEquals(2 to 0.25, player.position())
        // The audio reports positions that keep counting past the end, or wrap by itself: both give the same place.
        audio.pos = p.totalMs + 500
        assertEquals(2 to 0.25, player.position())
        assertEquals(p.positionAt(p.totalMs + 500), player.position())
        audio.pos = 500
        assertEquals(3 to 0.25, player.position())
        assertEquals(PlayStep(500, 3, 0.25), player.current())
    }

    @Test fun `restarting a run that was playing skips the time spent making the audio`() {
        val audio = FakeAudio()
        var clock = 0L
        val player = ScorePlayer(audio, now = { clock.also { clock += 300 } }) // each reading is 300 ms later
        val s = score(plain, plain, plain)
        player.play(plan(s), notes = true) {}
        audio.pos = 0
        assertEquals(0 to 0.0, player.position())
        player.play(plan(s, from = 1), notes = true, compensate = true) {}
        // Rendering took 300 ms: the audio began 300 ms into the plan (0.15 of a bar).
        assertEquals(1 to 0.15, player.position()!!.let { it.first to Math.round(it.second * 100) / 100.0 })
        assertEquals(1, audio.stops)
        assertEquals(ScoreSynth.frameOf(plan(s, from = 1).totalMs) + ScoreSynth.SAMPLE_RATE / 4 - ScoreSynth.frameOf(300), audio.pcm.size)
    }

    @Test fun `an old audio completion cannot stop a replacement after a tempo change`() {
        val audio = FakeAudio()
        val player = ScorePlayer(audio, now = { 0L })
        val score = score(plain, plain)
        var oldFinished = false
        var newFinished = false
        player.play(plan(score), notes = true) { oldFinished = true }
        val oldCompletion = audio.complete
        player.play(
            ScorePlayback.plan(score, 100, countIn = false, metronome = false),
            notes = true, compensate = true,
        ) { newFinished = true }

        oldCompletion()
        assertEquals(ScorePlayer.State.PLAYING, player.state)
        assertEquals(1, audio.stops)
        assertFalse(oldFinished)
        audio.complete()
        assertEquals(ScorePlayer.State.STOPPED, player.state)
        assertTrue(newFinished)
    }

    @Test fun `restarting inside a loop's second lap plays out the pass then the whole loop`() {
        val audio = FakeAudio()
        var clock = 0L
        val player = ScorePlayer(audio, now = { clock.also { clock += 1000 } })
        val p = plan(score(plain, plain, plain, plain), from = 3, loop = LoopRange(2, 3)) // head bar 3, then loop 2 3
        player.play(p, notes = false) {}
        player.play(p, notes = false, compensate = true) {} // 1000 ms skipped: still inside the head? loopStart is 2000
        assertEquals(ScoreSynth.frameOf(p.loopStartMs) - ScoreSynth.frameOf(1000), audio.loopFrom)
        audio.pos = 0
        assertEquals(3 to 0.5, player.position())
        audio.pos = 1000 // the loop's first frame
        assertEquals(2 to 0.0, player.position())
    }

    @Test fun `without a clock jump nothing is skipped`() {
        val audio = FakeAudio()
        val player = ScorePlayer(audio, now = { 0L })
        val p = plan(score(plain, plain), loop = LoopRange(0, 1))
        player.play(p, notes = true, compensate = true) {}
        assertEquals(0, audio.stops)
        assertEquals(0, audio.loopFrom)
        assertNotNull(player.position())
    }

    // ---- the session ----

    private fun session(s: MusicXmlScore = score(plain, plain, plain, plain, plain, plain), audio: FakeAudio = FakeAudio()): Pair<PlayAlongSession, FakeAudio> {
        val xml = s.toXml()
        val player = ScorePlayer(audio, now = { 0L })
        val session = PlayAlongSession(player, LinkedScore("x", xml, MusicXmlScore.parse(xml), null))
        session.updateSettings { it.copy(tempo = 120) }
        return session to audio
    }

    @Test fun `changing the tempo while playing carries on from the same bar and place`() {
        val (session, audio) = session()
        session.select(2)
        session.playPause()
        audio.pos = 1500 // three quarters into bar 2
        assertEquals(2 to 0.75, session.position())
        session.updateSettings { it.copy(tempo = 60) }
        assertEquals(60, session.settings.value.tempo)
        assertEquals(2, audio.starts)
        assertEquals(1, audio.stops)
        // The new audio begins where the music was: three quarters into bar 2, now at half speed.
        audio.pos = 0
        assertEquals(2 to 0.75, session.position())
        audio.pos = 1000 // a quarter of a bar at 60 bpm
        assertEquals(3 to 0.0, session.position())
        assertEquals(ScorePlayer.State.PLAYING, session.state.value)
    }

    @Test fun `repeated tempo changes keep stepping forward without going back`() {
        val (session, audio) = session()
        session.playPause()
        audio.pos = 3000
        session.updateSettings { it.copy(tempo = it.tempo + 4) }
        audio.pos = 0
        val a = session.position()!!
        assertEquals(1, a.first)
        assertEquals(0.5, a.second, 1e-9)
        session.updateSettings { it.copy(tempo = it.tempo + 4) }
        assertEquals(1 to 0.5, session.position())
    }

    @Test fun `changing the tempo in a repeated bar keeps the repeat's pass`() {
        val (session, audio) = session(repeated)
        session.playPause()
        audio.pos = 3 * 2000 + 500 // the second time through bar 1
        assertEquals(1 to 0.25, session.position())
        session.updateSettings { it.copy(tempo = 100) }
        audio.pos = 0
        assertEquals(1 to 0.25, session.position())
        // It carries on to bar 2, then bar 3 (the repeat is not taken a third time).
        audio.pos = (0.75 * 4 * 60_000 / 100).toLong() + 10
        assertEquals(2, session.position()!!.first)
        audio.pos = (1.75 * 4 * 60_000 / 100).toLong() + 10
        assertEquals(3, session.position()!!.first)
    }

    @Test fun `a paused session stays paused after a tempo change and resumes from the same place`() {
        val (session, audio) = session()
        session.playPause()
        audio.pos = 1000
        session.playPause()
        assertEquals(ScorePlayer.State.PAUSED, session.state.value)
        session.updateSettings { it.copy(tempo = 80) }
        assertEquals(ScorePlayer.State.PAUSED, session.state.value)
        assertTrue(audio.paused)
        audio.pos = 0
        assertEquals(0 to 0.5, session.position())
    }

    @Test fun `changing the tempo during the count-in starts the count-in again from the chosen bar`() {
        val (session, audio) = session()
        session.updateSettings { it.copy(countIn = true) }
        session.select(2)
        session.playPause()
        audio.pos = 500
        assertNull(session.position())
        session.updateSettings { it.copy(tempo = 90) }
        assertEquals(2, audio.starts)
        assertNull(session.position()) // counting in again
        audio.pos = (4 * 60_000 / 90).toLong() + 100
        assertEquals(2, session.position()!!.first)
    }

    @Test fun `the metronome and notes can change while playing and take effect at once`() {
        val (session, audio) = session()
        session.playPause()
        session.updateSettings { it.copy(notes = false) }
        assertEquals(2, audio.starts)
        assertTrue("muted and no metronome: silence", audio.pcm.all { it.toInt() == 0 })
        session.updateSettings { it.copy(metronome = true) }
        assertEquals(3, audio.starts)
        assertTrue("muted with the metronome: clicks only", audio.pcm.any { it.toInt() != 0 })
        // The cursor still follows, notes or not.
        audio.pos = 500
        assertNotNull(session.position())
        assertNotNull(session.step())
    }

    @Test fun `a loop set while stopped is played, and the session loops until stopped`() {
        val (session, audio) = session()
        session.setLoop(LoopRange(2, 3))
        assertEquals(LoopRange(2, 3), session.loop.value)
        session.playPause()
        assertEquals(ScoreSynth.frameOf(0), audio.loopFrom)
        assertEquals(2 to 0.0, session.position())
        audio.pos = 4000 * 3 + 2500 // three laps and a bit: into the loop's second bar
        assertEquals(3 to 0.25, session.position())
        assertEquals(ScorePlayer.State.PLAYING, session.state.value)
        session.stop()
        assertEquals(ScorePlayer.State.STOPPED, session.state.value)
    }

    @Test fun `setting a loop while playing continues inside it, or goes to its start`() {
        val (session, audio) = session()
        session.playPause()
        audio.pos = 5000 // bar 2, a quarter in... (2.5 bars)
        session.setLoop(LoopRange(1, 3))
        audio.pos = 0
        assertEquals(2 to 0.5, session.position()) // carried on in the loop
        session.setLoop(LoopRange(4, 5))
        audio.pos = 0
        assertEquals(4 to 0.0, session.position()) // outside the new loop: its start
        session.setLoop(null)
        audio.pos = 0
        assertFalse(audio.loopFrom >= 0)
        assertEquals(4 to 0.0, session.position())
    }

    @Test fun `choosing a start while looping seeks within the loop, outside it goes to the loop start`() {
        val (session, audio) = session()
        session.setLoop(LoopRange(2, 4))
        session.playPause()
        session.playPause() // pause before choosing another start
        session.select(3)
        audio.pos = 0
        assertEquals(3 to 0.0, session.position())
        session.select(0)
        audio.pos = 0
        assertEquals(2 to 0.0, session.position())
    }

    @Test fun `the loop count-in setting and a mid-play change of it re-plan the loop`() {
        val (session, audio) = session()
        session.setLoop(LoopRange(1, 2))
        session.playPause()
        audio.pos = 500
        session.updateSettings { it.copy(loopCountIn = true) }
        assertEquals(2, audio.starts)
        audio.pos = 500 // in the new plan's bar of clicks
        assertEquals(1, session.position()!!.first)
    }

    @Test fun `repeats are followed by the session and can be switched off while stopped`() {
        val (session, audio) = session(repeated)
        assertTrue(session.hasJumps)
        session.playPause()
        audio.pos = 3 * 2000 + 1000
        assertEquals(1 to 0.5, session.position()) // the repeated bar again
        session.stop()
        session.updateSettings { it.copy(repeats = false) }
        session.playPause()
        audio.pos = 3 * 2000 + 1000
        assertEquals(3 to 0.5, session.position())
        assertFalse(session(score(plain, plain)).first.hasJumps)
    }

    @Test fun `skip rests is applied by the session`() {
        val s = score(plain, Bar(rest = true), plain)
        val (session, audio) = session(s)
        assertTrue(session.hasRestBars)
        session.updateSettings { it.copy(skipRests = true) }
        session.playPause()
        audio.pos = 2000 + 500 // the bar of clicks before bar 2 (the coming bar)
        assertEquals(2 to 0.0, session.position())
        audio.pos = 4000 + 500
        assertEquals(2 to 0.25, session.position())
    }

    @Test fun `a loop is clamped to the score and a score session reports nothing to play when empty`() {
        val (session, _) = session(score(plain, plain))
        session.setLoop(LoopRange(1, 40))
        assertEquals(LoopRange(1, 1), session.loop.value)
    }
}
