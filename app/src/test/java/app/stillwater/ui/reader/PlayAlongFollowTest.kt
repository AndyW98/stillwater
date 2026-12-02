package app.stillwater.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayAlongFollowTest {
    private val none = HalfDividers.None

    @Test fun `scrolling and two-page layouts turn when the music reaches another page, forwards only`() {
        val scroll = PageSequencer(4, ReadingMode.SCROLL)
        assertNull(PlayAlongFollow.turnFor(scroll, 1, 1, 0.8f, none))
        assertEquals(2, PlayAlongFollow.turnFor(scroll, 1, 2, 0.1f, none))
        // The musician turned ahead with the pedal: the music still on page 2 doesn't pull them back.
        assertNull(PlayAlongFollow.turnFor(scroll, 3, 2, 0.9f, none))
        // Choosing a start on the play bar jumps back.
        assertEquals(0, PlayAlongFollow.turnFor(scroll, 3, 0, 0.5f, none, jump = true))

        val two = PageSequencer(5, ReadingMode.TWO_UP)
        assertNull(PlayAlongFollow.turnFor(two, 0, 1, 0.5f, none))
        assertEquals(1, PlayAlongFollow.turnFor(two, 0, 2, 0.1f, none))
        assertEquals(2, PlayAlongFollow.turnFor(two, 1, 4, 0.1f, none))
    }

    @Test fun `half pages turn a half at a time as the music moves down the page`() {
        val seq = PageSequencer(3, ReadingMode.HALF_PAGE)
        // Step 0: page 0 whole. Its bottom half playing: show page 1's top above it.
        assertNull(PlayAlongFollow.turnFor(seq, 0, 0, 0.3f, none))
        assertEquals(1, PlayAlongFollow.turnFor(seq, 0, 0, 0.7f, none))
        // Step 1 shows page 1's top: the music arriving there needs no turn.
        assertNull(PlayAlongFollow.turnFor(seq, 1, 1, 0.2f, none))
        // Page 1's bottom half: top of page 2 over it.
        assertEquals(3, PlayAlongFollow.turnFor(seq, 1, 1, 0.8f, none))
        // The last page's bottom: shown whole.
        assertEquals(4, PlayAlongFollow.turnFor(seq, 3, 2, 0.8f, none))
        // A moved divider decides which half a line is in.
        val moved = none.with(0, 0.75f)
        assertNull(PlayAlongFollow.turnFor(seq, 0, 0, 0.7f, moved))
        assertTrue(PlayAlongFollow.visible(seq, 1, 0, 0.8f, moved))
    }
}
