package app.stillwater.ui.reader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stillwater.score.PlayedBars

/** Where a bar is on the pages: its page, and its line's height on it (a fraction), or null when no line was found. */
data class BarPlace(val page: Int, val y: Float?)

/**
 * The next turn that following the music will make (#60): when bar [atBar] starts, to bar [toBar] on page [toPage],
 * [early] bars before the music gets there. Bars are written measures, 0-based.
 */
data class UpcomingTurn(
    val atBar: Int, val toBar: Int, val toPage: Int, val early: Int,
    /** Half pages: the turn brings in the rest of the page being played. */
    val restOfPage: Boolean = false,
)

/**
 * When to turn ahead of the music (#60). Pure logic over the bars in played order, so repeats, D.S. jumps, loops and
 * skipped rests count as they are heard, and a tempo change makes no difference.
 *
 * - The turn comes `lead` bars before the first bar that the layout shows somewhere else.
 * - What is on screen is never left before half of its bars have been played, so a short page is still seen.
 * - In half pages, an early turn to the bottom of the page being played shows that page whole, so what is left of its
 *   top half stays; the next page's top comes in when the music reaches the bottom half.
 * - Where the map doesn't say where a bar is, there is no early turn: the page turns when the music gets there.
 */
object TurnAhead {
    /** Bars ahead that can be chosen; 0 turns when the music reaches the next page. */
    val LEADS = 0..8

    /** The coming turn and how many bars away it is; [now] when it is due in the bar being played. */
    data class Plan(val turn: UpcomingTurn, val barsAway: Int) {
        val now: Boolean get() = turn.early > 0 && barsAway <= turn.early
    }

    fun plan(order: PlayedBars, lead: Int, seq: PageSequencer, dividers: HalfDividers, placeOf: (Int) -> BarPlace?): Plan? {
        val bars = order.bars
        val playing = placeOf(bars[order.at]) ?: return null
        val here = step(playing, seq, dividers)
        // How much of what's on screen has been played, back to where the music came onto it.
        var played = 0
        var certain = true
        var i = order.at
        while (true) {
            val place = placeOf(bars[i])
            if (place != null && step(place, seq, dividers) != here) break
            if (!sure(place, seq)) certain = false
            played++
            if (i == 0 || i == order.loopTo) break
            i--
        }
        val coming = ArrayList<Int>()
        i = order.at
        while (coming.size <= bars.size) {
            i = order.next(i) ?: return null
            val place = placeOf(bars[i])
            coming += bars[i]
            if (place != null && step(place, seq, dividers) != here) {
                if (!sure(place, seq)) certain = false
                val away = coming.size
                val rest = seq.mode == ReadingMode.HALF_PAGE && place.page == playing.page && bars[i] > bars[order.at]
                // The first page is whole from the start: nothing to bring in early.
                val early = if (!certain || rest && seq.stepFor(place.page) == here) 0 else minOf(lead, (played + away - 1) / 2)
                // Already within the lead (it was just raised, say): the turn is due in this bar.
                val at = if (away <= early) bars[order.at] else coming[away - early - 1]
                return Plan(UpcomingTurn(at, bars[i], place.page, early, rest), away)
            }
            if (!sure(place, seq)) certain = false
        }
        return null // a loop that stays on screen
    }

    fun step(place: BarPlace, seq: PageSequencer, dividers: HalfDividers): Int =
        PlayAlongFollow.stepShowing(seq, place.page, place.y ?: 0f, dividers)

    /** Half pages need the bar's line; whole pages only the page. */
    private fun sure(place: BarPlace?, seq: PageSequencer) = place != null && (place.y != null || seq.mode != ReadingMode.HALF_PAGE)
}

/**
 * Page turns that follow playback, and their truce with the musician's own (#60). The page layouts report every turn
 * made by hand and ask [decide] what each new bar needs; they do the moving. A hand turn always wins:
 *
 * - Turning back an early turn (the bar being played is on screen again): that turn then waits for the music.
 * - Turning anywhere the music isn't: following is [paused] until the music gets there, goes back (a repeat or a
 *   loop), or [resume].
 *
 * Used on the main thread only.
 */
internal class AutoTurn(private val prefs: PlayAlongPrefs, private val placeOf: (Int) -> BarPlace?) {
    /** The bars being played and where the music is in them; null while stopped or counting in. */
    var order by mutableStateOf<PlayedBars?>(null)

    /** Turns wait because the musician turned to where the music isn't. */
    var paused by mutableStateOf(false)
        private set

    /** The coming turn, for the page and the play bar to show; null when none is. */
    var upcoming by mutableStateOf<UpcomingTurn?>(null)
        private set

    val enabled get() = prefs.turnPages
    val lead get() = prefs.turnLead

    /** The step whose early turn was taken back. */
    private var noEarlyFrom by mutableStateOf<Int?>(null)
    /** The bar an early turn has already been made for, until the music gets there. */
    private var ahead by mutableStateOf<Int?>(null)
    private var handled = 0
    private var last: Pair<Int, Int>? = null

    /** A move to [step]. [jumped]: the pages the music jumps between there, when it doesn't simply read on. */
    data class Move(val step: Int, val jumped: Pair<Int, Int>? = null)

    /** What request [r] needs when step [current] is shown: null to stay. Each request is answered once. */
    fun decide(r: FollowRequest, seq: PageSequencer, current: Int, dividers: HalfDividers, concert: Boolean): Move? {
        if (r.id == handled) return null
        handled = r.id
        val order = r.order
        if (order == null) { // a start was chosen
            follow()
            return PlayAlongFollow.turnFor(seq, current, r.page, r.y, dividers, r.jump)?.let { moved(current, Move(it)) }
        }
        if (!prefs.turnPages.value) return null
        val bar = order.bars[order.at]
        val here = PlayAlongFollow.stepShowing(seq, r.page, r.y, dividers)
        if (r.jump || PlayAlongFollow.visible(seq, current, r.page, r.y, dividers)) paused = false
        if (r.jump || noEarlyFrom != here) noEarlyFrom = null
        if (r.jump) ahead = null
        if (paused) return null
        val plan = TurnAhead.plan(order, lead(concert), seq, dividers, placeOf)
        // Turned already: a new tempo or a smaller lead doesn't take it back.
        if (ahead != null && plan?.turn?.toBar == ahead) return null
        ahead = null
        if (plan != null && plan.now) {
            val to = plan.turn.toBar
            val place = placeOf(to) ?: return null
            ahead = to
            val step = (if (plan.turn.restOfPage) seq.stepFor(place.page).takeIf { it > current }
            else PlayAlongFollow.turnFor(seq, current, place.page, place.y ?: 0f, dividers, jump = to < bar)) ?: return null
            val before = order.before(to, plan.barsAway)
            return moved(current, Move(step, jump(before, to)))
        }
        val step = PlayAlongFollow.turnFor(seq, current, r.page, r.y, dividers, r.jump) ?: return null
        return moved(current, Move(step, r.from?.let { jump(it, bar) }))
    }

    private fun jump(from: Int, to: Int): Pair<Int, Int>? {
        if (to == from + 1) return null
        return (placeOf(from)?.page ?: return null) to (placeOf(to)?.page ?: return null)
    }

    private fun moved(from: Int, move: Move): Move { last = from to move.step; return move }

    /** The musician turned to [step] (pedal, key, tap, scroll or a link). */
    fun turnedByHand(step: Int, seq: PageSequencer, dividers: HalfDividers) {
        last = null
        ahead = null
        val o = order ?: return
        val place = placeOf(o.bars[o.at]) ?: return
        val shown = PlayAlongFollow.visible(seq, step, place.page, place.y ?: 0f, dividers)
        paused = !shown
        noEarlyFrom = if (shown) TurnAhead.step(place, seq, dividers) else null
    }

    /** Turning back at [step] straight after an automatic turn: where it came from, even across a repeat. */
    fun undo(step: Int): Int? = last?.takeIf { it.second == step }?.first

    /** Turns follow the music again from now on. */
    fun follow() {
        paused = false
        noEarlyFrom = null
        ahead = null
    }

    /** Works out [upcoming] for this layout; reads snapshot state, so call it where that is observed. */
    fun preview(seq: PageSequencer, dividers: HalfDividers, concert: Boolean, on: Boolean, lead: Int): UpcomingTurn? {
        val o = order ?: return null
        if (!on || paused || lead == 0 || concert) return null
        val here = placeOf(o.bars[o.at])?.let { TurnAhead.step(it, seq, dividers) }
        val plan = TurnAhead.plan(o, if (noEarlyFrom != null && noEarlyFrom == here) 0 else lead, seq, dividers, placeOf) ?: return null
        return plan.turn.takeUnless { plan.now || it.toBar == ahead } // already turned
    }

    fun show(turn: UpcomingTurn?) { upcoming = turn }

    /** Early turns are for practice: in Concert Mode pages turn only when the music gets there. */
    private fun lead(concert: Boolean) = if (concert || noEarlyFrom != null) 0 else prefs.turnLead.value

    /** The bar played just before the one [away] bars ahead. */
    private fun PlayedBars.before(to: Int, away: Int): Int {
        var i = at
        repeat(away - 1) { i = next(i) ?: return to }
        return bars[i]
    }
}
