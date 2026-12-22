package app.stillwater.ui.reader

import app.stillwater.versions.JumpKind
import app.stillwater.versions.JumpLink
import app.stillwater.versions.JumpSpot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One time through a score with jumps (#32): the links [taken] so far, in order. A link is followed once, so the
 * second time round a repeat reads on; turning back walks the same way in reverse and un-takes it.
 */
data class JumpRun(val taken: List<JumpLink> = emptyList()) {

    /** The run after a page turn, and where it jumped to; null [to] means the turn is an ordinary one. */
    data class Turn(val run: JumpRun, val to: JumpSpot?)

    fun due(link: JumpLink): Boolean = taken.none { it.id == link.id } &&
        (link.kind != JumpKind.TO_CODA || taken.any { it.kind == JumpKind.DAL_SEGNO || it.kind == JumpKind.DA_CAPO })

    /** A forward turn at [step]: follows the first due link in the part of the score this turn finishes. */
    fun forward(seq: PageSequencer, step: Int, links: List<JumpLink>, dividers: HalfDividers = HalfDividers.None): Turn {
        val here = links.filter { finishes(seq, step, it.from, dividers) }
            .sortedWith(compareBy({ it.from.page }, { it.from.y }, { it.from.x }))
        var run = this
        while (true) {
            val link = here.firstOrNull { run.due(it) } ?: return Turn(run, null)
            run = JumpRun(run.taken + link)
            // Both ends on screen (two pages): nothing to turn to, but it counts, so a later "To Coda" is due.
            if (seq.stepFor(link.to.page) != step) return Turn(run, link.to)
        }
    }

    /** A backward turn at [step]: undoes the last jump when it landed here. */
    fun back(seq: PageSequencer, step: Int): Turn {
        var run = this
        while (true) {
            val last = run.taken.lastOrNull()?.takeIf { seq.stepFor(it.to.page) == step } ?: return Turn(run, null)
            run = JumpRun(run.taken.dropLast(1))
            if (seq.stepFor(last.from.page) != step) return Turn(run, last.from)
        }
    }

    private companion object {
        /**
         * Whether turning forward at [step] means the music at [spot] has been played. A half-page turn finishes only
         * the half it replaces: the top one, or the bottom one when the next page's top is already above it.
         */
        fun finishes(seq: PageSequencer, step: Int, spot: JumpSpot, dividers: HalfDividers): Boolean = when (val v = seq.view(step)) {
            is PageView.Single -> spot.page == v.page
            is PageView.Spread -> spot.page == v.left || spot.page == v.right
            is PageView.Halves -> spot.page == v.bottom && when {
                v.top != v.bottom -> spot.y >= dividers.get(spot.page)
                step == seq.stepCount - 1 -> true
                else -> spot.y < dividers.get(spot.page)
            }
        }
    }
}

/**
 * The jump links of the score on screen and the current [JumpRun] through them. The page layouts ask it on every
 * turn and do the moving themselves. Used on the main thread only.
 */
class JumpNavigator {
    private val _links = MutableStateFlow<List<JumpLink>>(emptyList())
    private val _run = MutableStateFlow(JumpRun())
    private val _landed = MutableStateFlow<JumpLink?>(null)

    val links: StateFlow<List<JumpLink>> = _links.asStateFlow()
    val run: StateFlow<JumpRun> = _run.asStateFlow()

    /** The jump just made, until the pages move on: what the "Back to page" button undoes. */
    val landed: StateFlow<JumpLink?> = _landed.asStateFlow()

    private var lastPage = 0

    /** Shows [links] (another version's, or edited); jumps taken through links that are gone or changed are forgotten. */
    fun show(links: List<JumpLink>) {
        _links.value = links
        val taken = _run.value.taken
        if (!links.containsAll(taken)) _run.value = JumpRun(taken.filter { it in links })
        if (_landed.value !in links) _landed.value = null
    }

    /** A page turn at [step]: the spot to jump to, or null to turn the page as usual. */
    fun turn(seq: PageSequencer, step: Int, turn: PageTurn, dividers: HalfDividers = HalfDividers.None): JumpSpot? {
        val before = _run.value
        val result = if (turn == PageTurn.NEXT) before.forward(seq, step, _links.value, dividers) else before.back(seq, step)
        _run.value = result.run
        _landed.value = result.run.taken.lastOrNull().takeIf { result.to != null && turn == PageTurn.NEXT }
        result.to?.let { placedAt(it.page) }
        return result.to
    }

    /** Follows [link] because it was tapped, due or not. */
    fun take(link: JumpLink): JumpSpot {
        _run.value = JumpRun(_run.value.taken + link)
        _landed.value = link
        placedAt(link.to.page)
        return link.to
    }

    /**
     * Playback turned from [fromPage] to [toPage] at a repeat or D.S. (#60): the due link between them, if there is
     * one, counts as taken, so the next turn by hand carries on from there.
     */
    fun followed(fromPage: Int, toPage: Int) {
        val run = _run.value
        val link = _links.value.firstOrNull { it.from.page == fromPage && it.to.page == toPage && run.due(it) } ?: return
        _run.value = JumpRun(run.taken + link)
    }

    /** Stops offering to undo the jump just made; turning back still does. */
    fun dismissLanded() { _landed.value = null }

    /** Undoes the jump just made: where it came from. */
    fun undo(): JumpSpot? {
        val link = _landed.value ?: return null
        _landed.value = null
        val taken = _run.value.taken
        if (taken.lastOrNull() == link) _run.value = JumpRun(taken.dropLast(1))
        placedAt(link.from.page)
        return link.from
    }

    /** The reader itself is about to show [page] (a turn, or following playback), as opposed to a finger scrolling there. */
    fun placedAt(page: Int) { lastPage = page }

    /** The scroll now shows [page]. Scrolling back to page one by hand starts the piece again. */
    fun scrolledTo(page: Int) {
        if (_landed.value?.to?.page != page) _landed.value = null
        if (page == 0 && lastPage != 0) reset()
        lastPage = page
    }

    /** Starts from the beginning: every link is due again. */
    fun reset() {
        _run.value = JumpRun()
        _landed.value = null
        lastPage = 0
    }
}

/**
 * Placing and removing links (#32), one step at a time: choose a [kind], tap where the jump is, then tap where it goes
 * on another page. With no [kind] chosen, tapping a link selects it.
 */
data class JumpEditor(val kind: JumpKind? = null, val from: JumpSpot? = null, val selectedId: String? = null, val samePage: Boolean = false) {
    fun choose(kind: JumpKind) = JumpEditor(kind = kind)
    fun select(link: JumpLink) = if (kind == null) JumpEditor(selectedId = link.id) else this
    fun cancel() = JumpEditor()

    /** A tap on a page: the next step, and the finished link after the second one. */
    fun tap(spot: JumpSpot, newId: () -> String): Pair<JumpEditor, JumpLink?> {
        val k = kind ?: return JumpEditor() to null
        val start = from ?: return copy(from = spot) to null
        if (start.page == spot.page) return copy(samePage = true) to null
        return JumpEditor() to JumpLink(newId(), k, start, spot)
    }
}
