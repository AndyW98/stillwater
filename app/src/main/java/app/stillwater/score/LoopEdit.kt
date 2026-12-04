package app.stillwater.score

/** The arithmetic of choosing a loop's bars with steppers and drags, kept apart from the UI (#76). */
object LoopEdit {
    /** The bars chosen when Loop is switched on at bar [start] of [count]: that bar and the next three (or up to the end). */
    fun around(start: Int, count: Int, length: Int = 4): LoopRange {
        val first = start.coerceIn(0, (count - 1).coerceAtLeast(0))
        return LoopRange(first, (first + length - 1).coerceAtMost((count - 1).coerceAtLeast(first)))
    }

    /** [range] with its first bar moved by [delta], never past its last. */
    fun moveFirst(range: LoopRange, delta: Int): LoopRange = LoopRange((range.first + delta).coerceIn(0, range.last), range.last)

    /** [range] with its last bar moved by [delta], never before its first or past bar [count]. */
    fun moveLast(range: LoopRange, delta: Int, count: Int): LoopRange =
        LoopRange(range.first, (range.last + delta).coerceIn(range.first, (count - 1).coerceAtLeast(range.first)))

    /** The range a drag from bar [a] to bar [b] chooses, in either direction. */
    fun dragged(a: Int, b: Int, count: Int): LoopRange {
        val top = (count - 1).coerceAtLeast(0)
        return LoopRange.between(a.coerceIn(0, top), b.coerceIn(0, top))
    }
}
