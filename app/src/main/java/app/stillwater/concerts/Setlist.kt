package app.stillwater.concerts

import java.time.LocalDate

/** Concerts split for the Concerts view: [upcoming] soonest first (undated last), [past] most recent first. */
data class ConcertSchedule(val upcoming: List<Concert>, val past: List<Concert>) {
    companion object {
        /** Past means dated before [today]; a concert today, or one without a date, is upcoming. */
        fun split(concerts: List<Concert>, today: LocalDate): ConcertSchedule {
            val (past, upcoming) = concerts.partition { c -> c.date?.isBefore(today) == true }
            val byName = compareBy<Concert, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
            return ConcertSchedule(
                upcoming = upcoming.sortedWith(compareBy<Concert> { it.date == null }.thenBy { it.date }.then(byName)),
                past = past.sortedWith(compareByDescending<Concert> { it.date }.then(byName)),
            )
        }
    }
}

/** A row of the programme editor: a piece, or the line between the performance order (above) and Unordered (below). */
sealed interface ProgrammeItem {
    val key: String

    data class Piece(val piece: ConcertPiece) : ProgrammeItem {
        override val key: String get() = piece.fileId
    }

    data object Divider : ProgrammeItem {
        override val key: String get() = "divider"
    }
}

/** The editor's pure list logic: one list with a divider, so dragging a piece across the divider changes its section. */
object ProgrammeOrder {
    /** The performance order, the divider, then Unordered. */
    fun items(pieces: List<ConcertPiece>): List<ProgrammeItem> =
        pieces.filter { it.ordered }.map { ProgrammeItem.Piece(it) } + ProgrammeItem.Divider +
            pieces.filter { !it.ordered }.map { ProgrammeItem.Piece(it) }

    /** [items] with the row at [from] moved to [to] (indices into the list). Out-of-range moves change nothing. */
    fun move(items: List<ProgrammeItem>, from: Int, to: Int): List<ProgrammeItem> {
        if (from !in items.indices || to !in items.indices || from == to) return items
        return items.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** File ids above the divider (performance order) and below it (Unordered). */
    fun split(items: List<ProgrammeItem>): Pair<List<String>, List<String>> {
        val divider = items.indexOf(ProgrammeItem.Divider).let { if (it < 0) items.size else it }
        fun ids(l: List<ProgrammeItem>) = l.filterIsInstance<ProgrammeItem.Piece>().map { it.piece.fileId }
        return ids(items.take(divider)) to ids(items.drop(divider + 1))
    }

    /** Moves the piece [fileId] to the end of the performance order (from Unordered) or to the top of Unordered. */
    fun toSection(items: List<ProgrammeItem>, fileId: String, ordered: Boolean): List<ProgrammeItem> {
        val from = items.indexOfFirst { it.key == fileId }.takeIf { it >= 0 } ?: return items
        val without = items.toMutableList().apply { removeAt(from) }
        val divider = without.indexOf(ProgrammeItem.Divider)
        without.add(if (ordered) divider else divider + 1, items[from])
        return without
    }
}

/** A laid-out row of the programme list, as the lazy list reports it: its [key], [index], and pixel [offset] and [size]. */
data class DragRow(val key: String, val index: Int, val offset: Int, val size: Int)

/** The outcome of one drag step: the new [items], the new drag offset, and which indices swapped. */
data class DragStep(val items: List<ProgrammeItem>, val dragOffset: Float, val from: Int, val to: Int)

/** The pure part of drag-to-reorder: when the dragged row has crossed another row, and where it then sits. */
object ProgrammeDrag {
    /**
     * Decides whether the dragged row [dragKey] (moved [dragOffset] px from where it is laid out) has crossed another
     * row, given the rows the layout currently reports. Returns null when nothing should change: the divider is never
     * dragged, the drag centre is not over another row, or the layout is stale (it doesn't yet reflect [items], because
     * several pointer events can arrive before the next layout pass), in which case the caller just keeps accumulating
     * the offset. The returned offset keeps the row under the finger.
     */
    fun step(items: List<ProgrammeItem>, dragKey: String, visible: List<DragRow>, dragOffset: Float): DragStep? {
        if (dragKey == ProgrammeItem.Divider.key) return null
        val from = items.indexOfFirst { it.key == dragKey }
        if (from < 0) return null
        // Stale layout: every reported row must still be where the list says it is.
        if (visible.any { items.getOrNull(it.index)?.key != it.key }) return null
        val current = visible.firstOrNull { it.key == dragKey } ?: return null
        val centre = current.offset + dragOffset + current.size / 2f
        val target = visible.firstOrNull { it.key != dragKey && centre > it.offset && centre < it.offset + it.size } ?: return null
        val to = target.index
        if (to == from) return null
        // Where the dragged row will be laid out once the move is applied.
        val newOffset = if (to > from) target.offset + target.size - current.size else target.offset
        return DragStep(ProgrammeOrder.move(items, from, to), current.offset + dragOffset - newOffset, from, to)
    }

    /**
     * How far to scroll this frame while dragging: negative near the top edge, positive near the bottom, 0 elsewhere or
     * when the list can't scroll that way. [centre] is the dragged row's centre between [start] and [end]; the speed
     * grows to [maxStep] as the centre reaches [edge] px past the boundary.
     */
    fun edgeScroll(
        centre: Float, start: Float, end: Float, edge: Float, maxStep: Float,
        canScrollBackward: Boolean, canScrollForward: Boolean,
    ): Float {
        if (edge <= 0f) return 0f
        return when {
            canScrollBackward && centre < start + edge -> -maxStep * ((start + edge - centre) / edge).coerceIn(0f, 1f)
            canScrollForward && centre > end - edge -> maxStep * ((centre - (end - edge)) / edge).coerceIn(0f, 1f)
            else -> 0f
        }
    }
}

/**
 * A concert being played (#28): the performance order as it was when the concert started (editing happens outside
 * Concert Mode, so nothing here can reorder it) and the piece on the stand.
 */
data class ConcertRun(val concertId: Long, val pieces: List<SetlistPiece>, val index: Int = 0) {
    init { require(pieces.isNotEmpty() && index in pieces.indices) { "A concert run needs a piece to play" } }

    val current: SetlistPiece get() = pieces[index]
    val hasNext: Boolean get() = index < pieces.lastIndex
    val hasPrevious: Boolean get() = index > 0

    fun next(): ConcertRun? = if (hasNext) copy(index = index + 1) else null
    fun previous(): ConcertRun? = if (hasPrevious) copy(index = index - 1) else null

    /** The same run at piece [index] (#83). */
    fun at(index: Int): ConcertRun = copy(index = index)

    /** "2 / 7 · Next: Title", or "7 / 7 · Last piece". */
    val label: String get() = "${index + 1} / ${pieces.size} · " + (pieces.getOrNull(index + 1)?.let { "Next: ${it.title}" } ?: "Last piece")

    /**
     * Where a forward turn (pedal, key or tap) on [page] of [pageCount] (0-based) leads: the next piece when it is
     * already on the last page, otherwise null (an ordinary page turn). Turning back never leaves the piece, so a
     * stray back press on page one can't lose the place; the previous piece is in the summoned controls.
     */
    fun afterTurn(forward: Boolean, page: Int, pageCount: Int): ConcertRun? =
        if (forward && pageCount > 0 && page >= pageCount - 1) next() else null

    /**
     * The run indices around the current piece that read as one continuous scroll (#93): the current piece and its
     * neighbours on both sides for which [joins] holds, up to the first that doesn't. Just the current piece when it
     * doesn't join itself.
     */
    fun stretch(joins: (Int) -> Boolean): IntRange {
        if (!joins(index)) return index..index
        var first = index
        while (first > 0 && joins(first - 1)) first--
        var last = index
        while (last < pieces.lastIndex && joins(last + 1)) last++
        return first..last
    }

    companion object {
        /** A run of [pieces]' performance order, or null when nothing is in it yet. */
        fun start(concertId: Long, pieces: List<ConcertPiece>): ConcertRun? =
            pieces.filter { it.ordered && it.status == app.stillwater.core.model.IngestStatus.READY }
                .map { SetlistPiece(it.fileId, it.title, musicXml = it.isMusicXml, midi = it.isMidi) }
                .takeIf { it.isNotEmpty() }?.let { ConcertRun(concertId, it) }
    }
}

/** One entry of a [ConcertRun]: what to open and how. */
data class SetlistPiece(val fileId: String, val title: String, val musicXml: Boolean = false, val midi: Boolean = false) {
    /** Has pages of its own, which can join its neighbours' in one scroll (#93). */
    val paged: Boolean get() = !musicXml && !midi
}
