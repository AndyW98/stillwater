package app.stillwater.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.stillwater.score.PlayedBars
import app.stillwater.versions.JumpKind
import app.stillwater.versions.JumpLink
import app.stillwater.versions.JumpSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Turning ahead of the music, and hand turns winning over it (#60). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoTurnTest {
    private val none = HalfDividers.None
    private lateinit var prefs: PlayAlongPrefs

    @Before fun prefs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("play_along", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = PlayAlongPrefs(context, "a")
    }

    /** Plays [order] over pages laid out as [mode], as the reader does: each bar is a request, and moves are applied. */
    private inner class Reader(
        val order: List<Int>, pages: Int = 4, mode: ReadingMode = ReadingMode.SCROLL, var step: Int = 0, val loopTo: Int = -1,
        val concert: Boolean = false, val placeOf: (Int) -> BarPlace?,
    ) {
        val seq = PageSequencer(pages, mode)
        val auto = AutoTurn(prefs, placeOf)
        val moves = ArrayList<AutoTurn.Move>()
        private var id = 0
        private var before: Int? = null

        fun play(at: Int, bars: List<Int> = order, index: Int = at): Int {
            val o = PlayedBars(bars, index, loopTo)
            val m = bars[index]
            auto.order = o
            val from = before
            before = m
            val place = placeOf(m) ?: return step
            auto.decide(FollowRequest(place.page, place.y ?: 0f, from != null && m < from, ++id, o, from), seq, step, none, concert)
                ?.let { moves += it; step = it.step }
            return step
        }

        fun hand(to: Int) { step = to; auto.turnedByHand(to, seq, none) }
        fun preview() = auto.preview(seq, none, concert, prefs.turnPages.value, prefs.turnLead.value)
    }

    /** 10 bars a page, 5 on each of two lines. */
    private val tens: (Int) -> BarPlace? = { BarPlace(it / 10, if (it % 10 < 5) 0.2f else 0.8f) }

    @Test fun `out of the box pages turn when the music gets there, and never early`() {
        val r = Reader(List(40) { it }, placeOf = tens)
        for (i in 0 until 40) { assertEquals(i / 10, r.play(i)); assertNull(r.preview()) }
    }

    @Test fun `the lead turns that many bars before the page ends, and says where`() {
        for (lead in 1..5) {
            prefs.setTurnLead(lead)
            val r = Reader(List(40) { it }, placeOf = tens)
            r.play(0)
            assertEquals(UpcomingTurn(10 - lead, 10, 1, lead), r.preview())
            for (i in 1 until 40) assertEquals("lead $lead bar $i", minOf(3, (i + lead) / 10), r.play(i))
        }
    }

    @Test fun `a short page stays for at least half its bars`() {
        prefs.setTurnLead(8)
        // Pages of 10, 2, 1 and 10 bars.
        val page = List(10) { 0 } + listOf(1, 1, 2) + List(10) { 3 }
        val r = Reader(page.indices.toList()) { BarPlace(page[it], 0.2f) }
        val shown = page.indices.map { r.play(it) }
        assertEquals(List(5) { 0 } + List(5) { 1 } + listOf(1, 2, 2) + List(10) { 3 }, shown)
    }

    @Test fun `a repeat turns back early, takes its link, and the pedal undoes it`() {
        prefs.setTurnLead(2)
        val r = Reader((0..19) + (0..29), placeOf = tens)
        for (i in 0..17) r.play(i)
        assertEquals(1, r.step)
        assertEquals(0, r.play(18)) // two bars before the repeat
        assertEquals(1 to 0, r.moves.last().jumped)
        assertEquals(1, r.auto.undo(r.step))
        val link = JumpLink("r", JumpKind.REPEAT, JumpSpot(1, 0.9f, 0.9f), JumpSpot(0, 0.1f, 0.1f))
        val jumps = JumpNavigator().apply { show(listOf(link)) }
        jumps.followed(1, 0)
        assertEquals(listOf(link), jumps.run.value.taken)
        assertNull(jumps.landed.value)
        assertEquals(link.from, jumps.turn(r.seq, 0, PageTurn.PREVIOUS))
        // Taken back: it comes again only when the music does.
        r.hand(1)
        assertEquals(1, r.play(19))
        assertEquals(0, r.play(20))
        // The second time round reads on.
        for (i in 21..37) r.play(i)
        assertEquals(2, r.play(38))
    }

    @Test fun `a loop turns back early each time round`() {
        prefs.setTurnLead(1)
        val r = Reader((8..13).toList(), loopTo = 0, placeOf = tens)
        val pass = listOf(0, 1, 1, 1, 1, 0)
        assertEquals(pass, (0..5).map { r.play(it) })
        assertEquals(pass, (0..5).map { r.play(it) })
    }

    @Test fun `turning an early turn back keeps the page until the music leaves it`() {
        prefs.setTurnLead(4)
        val r = Reader(List(40) { it }, placeOf = tens)
        for (i in 0..6) r.play(i)
        assertEquals(1, r.step)
        r.hand(0)
        assertFalse(r.auto.paused)
        for (i in 7..9) assertEquals(0, r.play(i))
        assertEquals(1, r.play(10))
        // The next page turns early again.
        for (i in 11..15) assertEquals(1, r.play(i))
        assertEquals(2, r.play(16))
    }

    @Test fun `turning ahead waits for the music, and turning away from it pauses until asked`() {
        prefs.setTurnLead(2)
        val r = Reader(List(40) { it }, placeOf = tens)
        r.play(0)
        r.hand(2)
        assertTrue(r.auto.paused)
        for (i in 1..19) assertEquals(2, r.play(i))
        r.play(20)
        assertFalse(r.auto.paused)
        for (i in 21..27) r.play(i)
        assertEquals(3, r.play(28))
        for (i in 29..32) r.play(i)
        // Back to something already played: it stays there.
        r.hand(1)
        for (i in 33..36) assertEquals(1, r.play(i))
        assertTrue(r.auto.paused)
        assertNull(r.preview())
        r.auto.follow()
        assertEquals(3, r.play(37))
    }

    @Test fun `playback going back to the start of a loop ends a pause`() {
        val r = Reader((0..19).toList(), loopTo = 0, placeOf = tens)
        for (i in 0..15) r.play(i)
        r.hand(3)
        for (i in 16..19) assertEquals(3, r.play(i))
        assertEquals(0, r.play(0))
        assertFalse(r.auto.paused)
    }

    @Test fun `switched off, pages stay, even part way through`() {
        prefs.setTurnLead(3)
        val r = Reader(List(40) { it }, placeOf = tens)
        for (i in 0..5) r.play(i)
        prefs.setTurnPages(false)
        for (i in 6..39) assertEquals(0, r.play(i))
        assertNull(r.preview())
    }

    @Test fun `where the map isn't sure, the turn waits for the music`() {
        prefs.setTurnLead(3)
        // Bar 9 is on no known page.
        val r = Reader(List(20) { it }, placeOf = { if (it == 8) null else tens(it) })
        for (i in 0..9) assertEquals(0, r.play(i))
        assertEquals(1, r.play(10))
        // Half pages need the line too; whole pages only the page.
        val noLines: (Int) -> BarPlace? = { BarPlace(it / 10, null) }
        val half = Reader(List(20) { it }, mode = ReadingMode.HALF_PAGE, placeOf = noLines)
        for (i in 0..9) assertEquals(0, half.play(i))
        assertEquals(1, half.play(10))
        val whole = Reader(List(20) { it }, placeOf = noLines)
        assertEquals(listOf(0, 1), listOf(whole.play(6), whole.play(7)))
    }

    @Test fun `half pages show the whole page early, then the next top when the music is below the divider`() {
        prefs.setTurnLead(2)
        val r = Reader(List(30) { it }, pages = 3, mode = ReadingMode.HALF_PAGE, placeOf = tens)
        // Page 1 is whole from the start; its bottom half brings page 2's top.
        assertEquals(List(5) { 0 } + List(5) { 1 }, (0..9).map { r.play(it) })
        // Page 2: its bottom comes in two bars early, with its top still there.
        assertEquals(listOf(1, 1, 1, 2, 2) + List(5) { 3 }, (10..19).map { r.play(it) })
        assertEquals(listOf(3, 3, 3, 4, 4) + List(5) { 4 }, (20..29).map { r.play(it) })
    }

    @Test fun `a tempo change after an early turn back leaves it alone`() {
        prefs.setTurnLead(3)
        val order = (0..19) + (0..19)
        val r = Reader(order, placeOf = tens)
        for (i in 0..17) r.play(i)
        assertEquals(0, r.step)
        // Planned again from bar 18: the run now starts there.
        for (i in 17..19) assertEquals(0, r.play(i, order.drop(17), i - 17))
        assertEquals(0, r.play(20, order.drop(17), 3))
    }

    @Test fun `in Concert Mode nothing turns early`() {
        prefs.setTurnLead(4)
        val r = Reader(List(20) { it }, concert = true, placeOf = tens)
        for (i in 0..19) assertEquals(i / 10, r.play(i))
    }

    /** The trust gate's count over whole pieces: every turn on its bar, none missed, none that isn't the music's. */
    @Test fun `over whole pieces there are no late, too early or false turns`() {
        val pieces = mapOf(
            "straight" to (0..39).toList(),
            "repeats" to (0..19) + (0..19) + (20..39) + (20..39),
            "D.S. al Coda" to (0..34) + (12..24) + (36..39),
            "skipped rests" to (0..39).filterNot { it in 8..11 || it in 25..33 },
        )
        for ((name, order) in pieces) for (lead in TurnAhead.LEADS) for (mode in listOf(ReadingMode.SCROLL, ReadingMode.TWO_UP)) {
            prefs.setTurnLead(lead)
            val r = Reader(order, mode = mode, placeOf = tens)
            val music = order.map { r.seq.stepFor(it / 10) }
            var late = 0; var tooEarly = 0; var false0 = 0
            for (i in order.indices) {
                val was = r.step
                val now = r.play(i)
                val ahead = music.drop(i).take(lead + 1)
                if (now != music[i] && now !in ahead) late++
                if (now != was && now !in ahead) tooEarly++
                if (now != was && now != music[i] && now != ahead.first { it != music[i] }) false0++
            }
            val turns = music.zipWithNext().count { (a, b) -> a != b }
            assertEquals("$name, lead $lead, $mode", listOf(0, 0, 0, turns), listOf(late, tooEarly, false0, r.moves.size))
        }
    }

    @Test fun `choices are remembered for every score`() {
        assertEquals(true to 0, prefs.turnPages.value to prefs.turnLead.value)
        prefs.setTurnPages(false)
        prefs.setTurnLead(99)
        val other = PlayAlongPrefs(ApplicationProvider.getApplicationContext(), "b")
        assertEquals(false to 8, other.turnPages.value to other.turnLead.value)
    }

    @Test fun `the play bar says what will happen`() {
        assertNull(pageTurnStatus(true, 0, false, null))
        assertEquals("Turns to page 2 at bar 9", pageTurnStatus(true, 2, false, UpcomingTurn(8, 10, 1, 2)))
        assertEquals("Turns to page 2 when the music gets there", pageTurnStatus(true, 2, false, UpcomingTurn(10, 10, 1, 0)))
        assertEquals("Paused: you turned the page", pageTurnStatus(true, 0, true, null))
        assertEquals("Pages stay until you turn them", pageTurnStatus(false, 2, true, null))
    }
}
