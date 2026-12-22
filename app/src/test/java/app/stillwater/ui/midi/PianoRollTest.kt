package app.stillwater.ui.midi

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.stillwater.midi.MidiParser
import app.stillwater.midi.summary
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.MidiBytes.track
import app.stillwater.ui.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PianoRollTest {
    private fun roll(vararg tracks: ByteArray, format: Int = 1, pattern: Int? = null) =
        PianoRoll.of(MidiParser.parse(MidiBytes.file(format, *tracks)), pattern)

    private val trio = PianoRoll.of(MidiParser.parse(MidiBytes.trio()), null)

    private fun PianoRoll.found(from: Long, to: Long) = buildList { forEachIn(from, to) { add(it) } }

    @Test fun `notes of every track are placed in time across a tempo change`() {
        // The drums come first in time order of equal starts only by track; the second flute note is at 60 bpm.
        assertEquals(
            listOf(
                RollNote(1, 0, 74, 80, 0, 1_500_000), RollNote(2, 9, 36, 80, 0, 250_000),
                RollNote(2, 9, 42, 80, 250_000, 500_000), RollNote(1, 0, 78, 80, 1_500_000, 4_500_000),
            ),
            trio.notes,
        )
        assertEquals(4_500_000, trio.durationMicros)
        assertEquals(36, trio.lowestKey)
        assertEquals(78, trio.highestKey)
    }

    @Test fun `an independent pattern is laid out alone`() {
        val r = roll(track { on(0, 60); off(480, 60) }, track { on(0, 72); off(960, 72) }, format = 2, pattern = 1)
        assertEquals(listOf(RollNote(1, 0, 72, 80, 0, 1_000_000)), r.notes)
        assertEquals(1_000_000, r.durationMicros)
    }

    @Test fun `a file without notes has an empty roll`() {
        val r = roll(track { name("Silence") })
        assertTrue(r.notes.isEmpty())
        assertNull(r.noteAt(0, 60, 1000, 1, emptySet()))
        assertNull(r.step(null, 1, 0, emptySet()))
    }

    @Test fun `only notes sounding in a stretch are found, also long ones that began before it`() {
        val random = Random(7)
        val notes = List(5_000) {
            val start = random.nextLong(1_000_000)
            // A few drones among many short notes.
            RollNote(0, 0, random.nextInt(128), 80, start, start + if (it % 500 == 0) 900_000 else random.nextLong(2_000))
        }
        val r = PianoRoll(notes, 2_000_000)
        repeat(200) {
            val from = random.nextLong(1_500_000)
            val to = from + random.nextLong(50_000)
            val expected = r.notes.indices.filter { i -> r.notes[i].startMicros < to && r.notes[i].endMicros >= from }
            assertEquals(expected, r.found(from, to))
        }
    }

    @Test fun `a touch picks the note under it, or the nearest within reach`() {
        fun at(micros: Long, key: Int, reach: Long = 10_000, keys: Int = 1, hidden: Set<Int> = emptySet()) =
            trio.noteAt(micros, key, reach, keys, hidden)?.let { trio.notes[it] }
        assertEquals(74, at(700_000, 74)?.key)
        assertEquals(74, at(700_000, 75)?.key)
        assertNull(at(700_000, 76))
        // Just after a short note.
        assertEquals(36, at(255_000, 36)?.key)
        assertNull(at(300_000, 36))
        // Between two notes, the one under the finger wins over a neighbour.
        assertEquals(78, at(1_505_000, 78)?.key)
        assertNull(at(700_000, 74, hidden = setOf(1)))
    }

    @Test fun `where notes overlap a touch picks the one that started last`() {
        val r = PianoRoll(listOf(RollNote(0, 0, 60, 80, 0, 1_000), RollNote(1, 0, 60, 80, 500, 800)), 1_000)
        assertEquals(1, r.noteAt(600, 60, 10, 0, emptySet()))
        assertEquals(0, r.noteAt(900, 60, 10, 0, emptySet()))
    }

    @Test fun `stepping goes through the shown notes in time order`() {
        assertEquals(0, trio.step(null, 1, 0, emptySet()))
        assertEquals(3, trio.step(null, 1, 600_000, emptySet())) // from the playhead
        assertEquals(2, trio.step(null, -1, 600_000, emptySet()))
        assertEquals(1, trio.step(0, 1, 0, emptySet()))
        assertEquals(3, trio.step(0, 1, 0, setOf(2)))
        assertEquals(0, trio.step(3, -1, 0, setOf(2)))
        assertNull(trio.step(3, 1, 0, emptySet()))
        assertNull(trio.step(0, -1, 0, emptySet()))
    }

    // ---- what part of the piece is in view ----

    private val view = RollView(widthPx = 1000f, durationMicros = 100_000_000, pxPerSecond = 100f, minPxPerSecond = 5f, maxPxPerSecond = 1000f)

    @Test fun `places and times convert both ways`() {
        val v = view.copy(startMicros = 20_000_000.0)
        assertEquals(0f, v.xOf(20_000_000), 0f)
        assertEquals(500f, v.xOf(25_000_000), 0.01f)
        assertEquals(25_000_000, v.microsAt(500f))
        assertEquals(30_000_000, v.endMicros)
    }

    @Test fun `an hour in, a touch still lands to the millisecond`() {
        val v = RollView(1000f, 7_200_000_000, 1000f, 5f, 1000f, startMicros = 3_600_000_000.0)
        assertEquals(3_600_123_000, v.microsAt(123f))
        assertEquals(123f, v.xOf(3_600_123_000), 0.01f)
    }

    @Test fun `scrolling stops at both ends`() {
        assertEquals(0.0, view.scrolledBy(-500f).startMicros, 0.0)
        assertEquals(5_000_000.0, view.scrolledBy(500f).startMicros, 1.0)
        assertEquals(90_000_000.0, view.scrolledBy(1e9f).startMicros, 1.0)
        assertEquals(0.0, view.copy(durationMicros = 3_000_000).scrolledBy(500f).startMicros, 0.0)
    }

    @Test fun `zooming keeps the place under the fingers and stays within its limits`() {
        val v = view.copy(startMicros = 20_000_000.0)
        val closer = v.zoomedBy(2f, 250f)
        assertEquals(200f, closer.pxPerSecond, 0f)
        assertEquals(v.microsAt(250f).toDouble(), closer.microsAt(250f).toDouble(), 10.0)
        assertEquals(1000f, v.zoomedBy(100f, 0f).pxPerSecond, 0f)
        assertEquals(5f, v.zoomedBy(0.0001f, 0f).pxPerSecond, 0f)
    }

    @Test fun `following moves on before the playhead reaches the edge and leaves a visible place alone`() {
        assertEquals(view, view.showing(8_000_000))
        val next = view.showing(9_500_000)
        assertEquals(100f, next.xOf(9_500_000), 0.01f)
        val back = next.showing(1_000_000)
        assertEquals(0.0, back.startMicros, 1.0)
        // At the end there is nowhere further to go.
        val end = view.showing(99_900_000)
        assertEquals(end, end.showing(99_950_000))
    }

    // ---- the roll on screen ----

    /** Ten minutes of notes over the whole keyboard, in a window 1000 by 500 beside the keys and ruler. */
    private fun onScreen(at: Long = 0) =
        PianoRollState(PianoRoll(List(600) { RollNote(0, 0, it % 128, 80, it * 1_000_000L, it * 1_000_000L + 500_000) }, 600_000_000), Density(1f))
            .apply { measured(IntSize(1044, 524), at) }

    @Test fun `a roll opened part-way through shows the playhead`() {
        assertTrue(onScreen(at = 400_000_000).view!!.xOf(400_000_000) in 0f..1000f)
    }

    @Test fun `picking a note brings it into view`() {
        val s = onScreen()
        for (i in listOf(300, 5, 127, 599, 0)) {
            s.select(i)
            val n = s.roll.notes[i]
            assertTrue(s.view!!.xOf(n.startMicros) in 0f..1000f)
            assertTrue("$n at ${s.yOf(n.key)}", s.yOf(n.key) >= 23.9f && s.yOf(n.key) + s.rowPx <= 524.1f)
            assertEquals(n.key, s.keyAt(s.yOf(n.key) + s.rowPx / 2))
        }
    }

    @Test fun `turning the device keeps the place and the zoom`() {
        val s = onScreen(at = 400_000_000)
        val before = s.view!!
        s.measured(IntSize(544, 1024), 0)
        assertEquals(before.startMicros, s.view!!.startMicros, 1.0)
        assertEquals(before.pxPerSecond, s.view!!.pxPerSecond, 0f)
    }

    // ---- bars ----

    @Test fun `bar lines thin out when they get too close`() {
        val bars = List(100) { it * 2_000_000L }
        assertEquals(1, barStep(bars, pxPerSecond = 100f, minPx = 50f))
        assertEquals(2, barStep(bars, pxPerSecond = 20f, minPx = 50f))
        assertEquals(20, barStep(bars, pxPerSecond = 1.5f, minPx = 50f))
        assertEquals(1, barStep(listOf(0L), pxPerSecond = 1f, minPx = 50f))
    }

    @Test fun `seconds are marked at round steps`() {
        assertEquals(1, secondStep(pxPerSecond = 100f, minPx = 50f))
        assertEquals(5, secondStep(pxPerSecond = 12f, minPx = 50f))
        assertEquals(60, secondStep(pxPerSecond = 1f, minPx = 50f))
    }

    // ---- colours and names ----

    @Test fun `every track colour stands out from the background in every theme`() {
        for (p in Palettes.all) for (track in 0 until 24) {
            val (a, b) = listOf(trackColor(p, track), p.content).map { it.luminance() + 0.05f }.sortedDescending()
            assertTrue("${p.name}, track $track: ${a / b}", a / b >= 3f)
        }
    }

    @Test fun `neighbouring tracks have different colours`() {
        for (p in Palettes.all) assertEquals(12, List(12) { trackColor(p, it) }.distinct().size)
    }

    @Test fun `a note is described in words`() {
        val file = MidiParser.parse(MidiBytes.trio())
        val names = rollTrackNames(file.summary())
        assertEquals("Flute · D5 · bar 1 · 0:00.00, 1.50 s · velocity 80", describe(trio.notes[0], names, listOf(0L, 1_500_000L)))
        assertEquals("Kit · Bass Drum 1 · bar 1 · 0:00.00, 0.25 s · velocity 80", describe(trio.notes[1], names, listOf(0L, 1_500_000L)))
        assertEquals("Flute · F♯5 · 0:01.50, 3.00 s · velocity 80", describe(trio.notes[3], names, emptyList()))
    }

    @Test fun `drum keys outside the General MIDI kit are numbered`() {
        assertEquals("Acoustic Bass Drum", drumName(35))
        assertEquals("Open Triangle", drumName(81))
        assertEquals("Drum 100", drumName(100))
    }
}
