package app.stillwater.score

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayAlongSessionTest {
    private class FakeAudio : PcmPlayer {
        var starts = 0
        var pos = 0L
        var paused = false
        var done: () -> Unit = {}
        override fun start(pcm: ShortArray, onDone: () -> Unit) { starts++; pos = 0; done = onDone }
        override fun pause() { paused = true }
        override fun resume() { paused = false }
        override fun stop() {}
        override fun positionMs() = pos
    }

    /** 20 bars of 4/4 quarters (C D E F), at 120 bpm: a bar lasts 2 s. */
    private val xml = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\n" + (1..20).joinToString("") { "C D E F|" }).musicXml

    /** A map that puts bars 0-9 on page 0 (two lines) and 10-19 on page 1, all at measure level. */
    private fun map(): ScoreMap {
        val line = MapLine(0, 1000, 100.0, 0.0, 0.0, 10.0)
        val line2 = MapLine(0, 1000, 600.0, 0.0, 0.0, 10.0)
        val pages = listOf(MapPage(0, 1000, 1400, listOf(line, line2)), MapPage(1, 1000, 1400, listOf(line, line2)))
        val shapes = ScoreMap.shapes(MusicXmlScore.parse(xml))
        return ScoreMap(pages = pages, measures = List(20) { i ->
            val inLine = i % 5
            val notes = if (i == 0) List(4) { n -> MapNote(n * 0.25, 20.0 + n * 40, 0, exact = true) } else emptyList()
            MapMeasure(page = i / 10, line = (i / 5) % 2, level = if (i == 0) Tracking.NOTE else Tracking.MEASURE,
                start = inLine * 200.0, end = inLine * 200.0 + 200, notes = notes, shape = shapes[i])
        })
    }

    private fun session(audio: FakeAudio = FakeAudio()): Pair<PlayAlongSession, FakeAudio> {
        val score = MusicXmlScore.parse(xml)
        val linked = LinkedScore("x", xml, score, PlayAlong(map(), score))
        return PlayAlongSession(ScorePlayer(audio), linked).also { it.updateSettings { s -> s.copy(tempo = 120) } } to audio
    }

    @Test fun `pick bar 17 on the play bar, press play, and it starts at bar 17 with the marker on that bar of the page`() {
        val (session, audio) = session()
        val cells = PlayBar.cells(session.measureCount, session.linked.playAlong)
        // Bar 17 is the 17th of 20 equal slices of the bar.
        val picked = PlayBar.measureAt(16.5f / 20, cells.size)
        assertEquals(16, picked)
        session.select(picked)
        assertTrue(session.playPause())
        assertEquals(1, audio.starts)
        audio.pos = 0
        assertEquals(16 to 0.0, session.position())
        val marker = session.linked.playAlong!!.marker(16, 0.0, TrackingMode.CURSOR)!!
        assertEquals(1, marker.page) // bar 17 is on page 2
        assertEquals(PageMarker.Kind.MEASURE, marker.kind)
        assertEquals(0.2f, marker.points[0].x, 0.001f) // its span on the line: x 200..400 of 1000
        // A second later the music is half way through bar 17.
        audio.pos = 1000
        val (m, into) = session.position()!!
        assertEquals(16, m)
        assertEquals(0.5, into, 1e-9)
    }

    @Test fun `active taps during count-in or music leave the run and its start untouched`() {
        val (session, audio) = session()
        session.updateSettings { it.copy(countIn = true) }
        session.playPause()
        val jumps = session.jumps.value
        audio.pos = 1500
        session.select(5)
        assertNull(session.position())
        audio.pos = 2500
        session.select(8, 0.75)
        assertEquals(0 to 0.25, session.position())
        assertEquals(0, session.start.value)
        assertEquals(jumps, session.jumps.value)
        assertEquals(1, audio.starts)
    }

    @Test fun `paused selection moves the shared cursor silently and play begins at the chosen bar or earlier note`() {
        val (session, audio) = session()
        session.playPause()
        session.playPause()
        session.select(8)
        assertEquals(8 to 0.0, session.position())
        assertEquals(PlayStep(0, 8, 0.0), session.step())
        assertEquals(1, audio.starts)
        session.playPause()
        assertEquals(8 to 0.0, session.position())
        session.playPause()
        session.select(0, 0.5)
        val page = session.linked.playAlong!!
        val marker = page.marker(0, 0.5, TrackingMode.HIGHLIGHT)
        assertEquals(PageMarker.Kind.NOTE, marker?.kind)
        assertEquals(0 to 0.5, session.position())
        assertEquals(PlayStep(0, 0, 0.5), session.step())
        assertEquals(ScorePlayer.State.PAUSED, session.state.value)
        session.updateSettings { it.copy(tempo = 60) }
        assertEquals(2, audio.starts)
        session.playPause()
        assertEquals(0 to 0.5, session.position())
        audio.pos = 1000
        assertEquals(0 to 0.75, session.position())
        session.stop()
        assertNull(session.position())
        assertNull(session.step())
    }

    @Test fun `a chosen note sounds first after the count-in and the next loop pass plays the whole bar`() {
        val plan = ScorePlayback.plan(MusicXmlScore.parse(xml), 120, countIn = true, metronome = false,
            loop = LoopRange(0, 0), fromOnset = 0.5)
        assertEquals(2000L, plan.countInMs)
        assertEquals(0 to 0.5, plan.positionAt(2000))
        assertEquals(ToneEvent(2000, 500, 64), plan.tones.first())
        assertEquals(3000L, plan.loopStartMs)
        assertEquals(ToneEvent(3000, 500, 60), plan.tones.first { it.startMs == plan.loopStartMs })
    }

    @Test fun `pause without choosing resumes the same audio including its fraction of a beat`() {
        val (session, audio) = session()
        session.playPause()
        audio.pos = 3125
        session.playPause()
        assertEquals(1 to 0.5625, session.position())
        session.playPause()
        assertEquals(1 to 0.5625, session.position())
        assertEquals(1, audio.starts)
    }

    @Test fun `exact mapped notehead selects its onset and other reliable bar hits select the downbeat`() {
        val map = session().first.linked.playAlong!!
        assertEquals(0 to 0.5, map.positionAt(0, 0.10f, 120f / 1400))
        assertEquals(0 to 0.0, map.positionAt(0, 0.10f, 85f / 1400))
        assertEquals(1 to 0.0, map.positionAt(0, 0.30f, 120f / 1400))
        assertNull(map.positionAt(0, 0.10f, 0.9f))
    }

    @Test fun `most settings change only while stopped, the end of the audio stops, and positions follow the clock`() {
        val (session, audio) = session()
        session.playPause()
        session.updateSettings { it.copy(countIn = true, skipRests = true, repeats = false) }
        assertEquals(PracticeSettings(tempo = 120), session.settings.value)
        audio.pos = 4500 // 2 bars and a quarter in
        assertEquals(2 to 0.25, session.position()!!.let { it.first to it.second })
        audio.done()
        assertEquals(app.stillwater.score.ScorePlayer.State.STOPPED, session.state.value)
        assertNull(session.position())
        session.updateSettings { it.copy(tempo = 300) }
        assertEquals(208, session.settings.value.tempo)
    }

    @Test fun `the play bar marks page and line breaks and labels without crowding`() {
        val (session, _) = session()
        val cells = PlayBar.cells(session.measureCount, session.linked.playAlong)
        assertEquals(listOf(10), cells.filter { it.newPage }.map { it.index })
        assertEquals(listOf(5, 10, 15), cells.filter { it.newLine }.map { it.index })
        assertEquals(0.475f, PlayBar.fractionOf(9, 1.0, 2.0, 20), 1e-6f)
        assertEquals(1, PlayBar.labelEvery(20, 1000f, 30f))
        assertEquals(5, PlayBar.labelEvery(100, 500f, 24f))
        // Without a map: no breaks, nothing tracked.
        val plain = PlayBar.cells(3, null)
        assertTrue(plain.none { it.newLine || it.newPage })
        assertTrue(plain.all { it.tracking == Tracking.NONE })
    }

    @Test fun `the newest linked MusicXML with a map is used, as edited now, with the map it was converted with`() = runBlocking {
        val mapped = ScoreMap.embed(xml, map())
        val edited = MusicXmlScore.parse(xml).apply { setLength(0, "eighth", 0) }.toXml() // no map in the edit
        val sources = PlayAlongSources(
            linked = { listOf("old" to 1L, "new" to 3L, "plain" to 5L) },
            original = { id -> if (id == "plain") xml else mapped },
            current = { id -> if (id == "new") edited else if (id == "plain") xml else mapped },
        )
        val found = sources.forSource("pdf")!!
        assertEquals("new", found.musicXmlId)
        assertEquals(edited, found.xml)
        val play = found.playAlong!!
        assertEquals(Tracking.NOTE, PlayAlong(map(), MusicXmlScore.parse(xml)).levels[0])
        assertEquals("the edited bar drops to measure level", Tracking.MEASURE, play.levels[0])
        assertFalse(PlayAlongSources({ emptyList() }, { null }, { null }).forSource("pdf") != null)
        // Only MusicXML without a map: it still plays, untracked.
        val onlyPlain = PlayAlongSources({ listOf("plain" to 1L) }, { xml }, { xml }).forSource("pdf")!!
        assertNull(onlyPlain.playAlong)
    }

    @Test fun `the bars being played are known in order, through a loop and a restart`() {
        val (session, audio) = session()
        assertNull(session.bars())
        session.playPause()
        audio.pos = 4_500
        assertEquals(PlayedBars(List(20) { it }, 2), session.bars())
        session.stop()
        session.setLoop(LoopRange(3, 5))
        session.select(4)
        session.playPause()
        // Bars 5 and 6 once, then the loop from bar 4.
        assertEquals(PlayedBars(listOf(4, 5, 3, 4, 5), 0, loopTo = 2), session.bars())
        audio.pos = 10_500 // past the end: the loop's first bar again
        assertEquals(2, session.bars()!!.at)
        assertEquals(session.position()!!.first, session.bars()!!.let { it.bars[it.at] })
        assertEquals(2, session.bars()!!.next(4))
    }
}
