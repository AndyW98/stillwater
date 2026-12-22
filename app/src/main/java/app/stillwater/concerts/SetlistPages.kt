package app.stillwater.concerts

/** A page of one piece of a [SetlistPages]: [piece] is the piece's position in it, [page] is 0-based within it. */
data class PiecePage(val piece: Int, val page: Int)

/**
 * The pages of consecutive setlist pieces read as one document (#93): piece after piece, each from its page one,
 * with nothing between them. A global page index runs over all of them; it maps to a [PiecePage] and back, so each
 * page is still rendered (and its ink drawn) from its own score in that score's own page coordinates.
 */
class SetlistPages(pageCounts: List<Int>) {
    init {
        require(pageCounts.isNotEmpty() && pageCounts.all { it > 0 }) { "Every piece needs at least one page" }
    }

    val pageCounts: List<Int> = pageCounts.toList()

    /** Global index of each piece's first page. */
    private val starts: IntArray = IntArray(pageCounts.size).also { s ->
        for (i in 1 until s.size) s[i] = s[i - 1] + pageCounts[i - 1]
    }

    val pieceCount: Int get() = pageCounts.size

    /** All pages of all pieces. */
    val pageCount: Int = pageCounts.sum()

    /** The piece and page shown at global [index] (clamped to the sequence). */
    fun pieceAt(index: Int): PiecePage {
        val g = index.coerceIn(0, pageCount - 1)
        var piece = starts.size - 1
        while (starts[piece] > g) piece--
        return PiecePage(piece, g - starts[piece])
    }

    /** The global index of [page] (clamped to the piece) of [piece]. */
    fun indexOf(piece: Int, page: Int): Int {
        require(piece in pageCounts.indices) { "No piece $piece" }
        return starts[piece] + page.coerceIn(0, pageCounts[piece] - 1)
    }

    fun firstPage(piece: Int): Int = indexOf(piece, 0)
    fun lastPage(piece: Int): Int = indexOf(piece, pageCounts[piece] - 1)

    /** Where a page turn from global [index] goes, across piece boundaries; null at either end of the sequence. */
    fun turn(index: Int, forward: Boolean): Int? {
        val to = index.coerceIn(0, pageCount - 1) + if (forward) 1 else -1
        return to.takeIf { it in 0 until pageCount }
    }
}

/** What a setlist control or a turn at the end of a [SetlistStretch] does. */
sealed interface SetlistMove {
    /** Scroll the continuous pages to global page [page]. */
    data class Scroll(val page: Int) : SetlistMove

    /** Leave the stretch: open [run]'s current piece on its own (a MusicXML or MIDI piece, or one that can't join). */
    data class Play(val run: ConcertRun) : SetlistMove
}

/**
 * The part of a [run] that reads as one continuous scroll in Concert Mode (#93): the pieces [range] (run indices)
 * whose pages are [pages]. [run]'s current piece is the one the concert was opened at; it starts on its page one.
 */
class SetlistStretch(val run: ConcertRun, val range: IntRange, val pages: SetlistPages) {
    init {
        require(run.index in range && range.first >= 0 && range.last <= run.pieces.lastIndex) { "The stretch must hold the current piece" }
        require(pages.pieceCount == range.count()) { "One page count per piece" }
    }

    /** Page one of the piece the concert was opened at (#77). */
    val startPage: Int get() = pages.firstPage(run.index - range.first)

    /** The run as it stands with global page [index] in view: its current piece is the one that page belongs to. */
    fun runAt(index: Int): ConcertRun = run.copy(index = range.first + pages.pieceAt(index).piece)

    /** The previous piece from global page [index]: its page one here, or opened on its own before the stretch. */
    fun previous(index: Int): SetlistMove? {
        val piece = pages.pieceAt(index).piece
        return when {
            piece > 0 -> SetlistMove.Scroll(pages.firstPage(piece - 1))
            range.first > 0 -> SetlistMove.Play(run.copy(index = range.first - 1))
            else -> null
        }
    }

    /** The next piece from global page [index]: its page one here, or opened on its own after the stretch. */
    fun next(index: Int): SetlistMove? {
        val piece = pages.pieceAt(index).piece
        return when {
            piece < pages.pieceCount - 1 -> SetlistMove.Scroll(pages.firstPage(piece + 1))
            range.last < run.pieces.lastIndex -> SetlistMove.Play(run.copy(index = range.last + 1))
            else -> null
        }
    }

    /**
     * A turn that couldn't move (forward on the last page of the stretch, back on its first). Forward plays the piece
     * after the stretch, as [ConcertRun.afterTurn] does for a single piece; back never leaves, so a stray back press
     * can't lose the place (the previous piece is in the summoned controls).
     */
    fun edgeTurn(forward: Boolean): SetlistMove? =
        if (forward && range.last < run.pieces.lastIndex) SetlistMove.Play(run.copy(index = range.last + 1)) else null
}
