package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Test

class LoopEditTest {
    @Test fun `a new loop is the start bar and the three after it, within the score`() {
        assertEquals(LoopRange(4, 7), LoopEdit.around(4, 20))
        assertEquals(LoopRange(18, 19), LoopEdit.around(18, 20))
        assertEquals(LoopRange(0, 0), LoopEdit.around(0, 1))
        assertEquals(LoopRange(19, 19), LoopEdit.around(50, 20))
    }

    @Test fun `the ends move one bar and never cross or leave the score`() {
        val r = LoopRange(3, 5)
        assertEquals(LoopRange(2, 5), LoopEdit.moveFirst(r, -1))
        assertEquals(LoopRange(5, 5), LoopEdit.moveFirst(r, 9))
        assertEquals(LoopRange(0, 5), LoopEdit.moveFirst(r, -9))
        assertEquals(LoopRange(3, 6), LoopEdit.moveLast(r, 1, 20))
        assertEquals(LoopRange(3, 3), LoopEdit.moveLast(r, -9, 20))
        assertEquals(LoopRange(3, 19), LoopEdit.moveLast(r, 99, 20))
    }

    @Test fun `a drag in either direction chooses the bars between its ends`() {
        assertEquals(LoopRange(4, 9), LoopEdit.dragged(4, 9, 20))
        assertEquals(LoopRange(4, 9), LoopEdit.dragged(9, 4, 20))
        assertEquals(LoopRange(12, 12), LoopEdit.dragged(12, 12, 20))
        assertEquals(LoopRange(0, 19), LoopEdit.dragged(-3, 80, 20))
    }
}
