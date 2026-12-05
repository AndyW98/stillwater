package app.stillwater.ui.concerts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stillwater.concerts.ConcertRun
import app.stillwater.ui.theme.Sw

/**
 * A concert being played (#28), as the reader and the score viewer see it: where you are ("2 / 7 · Next: …"), the
 * previous and next piece (null at the ends), ending the concert, and what a turn that can't move does.
 */
class ConcertSetlist(
    val label: String,
    val onPrevious: (() -> Unit)?,
    val onNext: (() -> Unit)?,
    val onEnd: () -> Unit,
    /** The run being played and how to open another piece of it: a PDF reader scrolls on through its neighbours (#93). */
    val run: ConcertRun? = null,
    val play: ((ConcertRun) -> Unit)? = null,
    /** A page turn that couldn't move ([ConcertRun.afterTurn]): forward past the last page plays the next piece. */
    val onEdgeTurn: (forward: Boolean, page: Int, pageCount: Int) -> Unit,
) {
    companion object {
        /** The controls for [run]; [play] opens another piece of the same run, [end] goes back to the concert. */
        fun of(run: ConcertRun, play: (ConcertRun) -> Unit, end: () -> Unit) = ConcertSetlist(
            label = run.label,
            onPrevious = run.previous()?.let { p -> { play(p) } },
            onNext = run.next()?.let { n -> { play(n) } },
            onEnd = end,
            onEdgeTurn = { forward, page, count -> run.afterTurn(forward, page, count)?.let(play) },
            run = run,
            play = play,
        )
    }
}

/** The summoned Concert Mode controls while playing a concert: title, position, previous / next piece, end. */
@Composable
fun SetlistControls(title: String, setlist: ConcertSetlist, modifier: Modifier = Modifier, showEnd: Boolean = true) {
    Row(
        modifier.fillMaxWidth().background(Sw.Card).padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Sw.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(setlist.label, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { setlist.onPrevious?.invoke() }, enabled = setlist.onPrevious != null) {
            Icon(Icons.Rounded.SkipPrevious, "Previous piece")
        }
        IconButton(onClick = { setlist.onNext?.invoke() }, enabled = setlist.onNext != null) {
            Icon(Icons.Rounded.SkipNext, "Next piece")
        }
        if (showEnd) TextButton(onClick = setlist.onEnd) { Text("End concert") }
    }
}
