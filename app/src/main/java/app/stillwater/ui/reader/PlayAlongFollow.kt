package app.stillwater.ui.reader

/**
 * Page turns that follow playback (#75). Decided only when the music moves to another line ([PlayAlongFollow.turnFor]
 * is edge-triggered by the caller), and only forwards: a turn the musician made (pedal, key or tap) is never undone,
 * so turning early just means there's nothing left to do. Choosing a start measure on the play bar jumps either way.
 */
object PlayAlongFollow {
    /**
     * Whether [page]'s part at [y] (a fraction of its height: the line being played) is on screen at [step] of [seq],
     * with [dividers] splitting pages in half-page mode.
     */
    fun visible(seq: PageSequencer, step: Int, page: Int, y: Float, dividers: HalfDividers): Boolean =
        when (val v = seq.view(step)) {
            is PageView.Single -> v.page == page
            is PageView.Spread -> v.left == page || v.right == page
            is PageView.Halves -> when {
                v.top == v.bottom -> v.top == page
                page == v.top -> y <= dividers.get(page)
                page == v.bottom -> y >= dividers.get(page)
                else -> false
            }
        }

    /** The step that shows line [y] of [page]: in half-page mode, its half together with the next page's top. */
    fun stepShowing(seq: PageSequencer, page: Int, y: Float, dividers: HalfDividers): Int = when (seq.mode) {
        ReadingMode.HALF_PAGE ->
            if (y >= dividers.get(page)) seq.clamp(2 * page + 1).let { if (seq.view(it).let { v -> v is PageView.Halves && v.bottom == page }) it else seq.stepFor(page) }
            else if (page > 0) seq.clamp(2 * page - 1) else 0
        else -> seq.stepFor(page)
    }

    /**
     * The step to turn to when the music reaches line [y] of [page] while [current] is shown: null to stay. Only
     * forwards unless [jump] (the person chose where to start). In half-page mode, reaching a page's bottom half
     * brings the next page's top in above it, as a musician turns half pages.
     */
    fun turnFor(seq: PageSequencer, current: Int, page: Int, y: Float, dividers: HalfDividers, jump: Boolean = false): Int? {
        val target = stepShowing(seq, page, y, dividers)
        if (target == current) return null
        // Already on screen: move on only to show what comes next (the next page's top in half-page mode).
        if (visible(seq, current, page, y, dividers)) return target.takeIf { it > current && visible(seq, it, page, y, dividers) }
        return target.takeIf { jump || it > current }
    }
}
