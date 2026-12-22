package app.stillwater.ui.concerts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowDropUp
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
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
    /** Every piece's title in performance order, the position of the one being played, and how to go to another (#83). */
    val pieces: List<String> = emptyList(),
    val index: Int = 0,
    val onPiece: ((Int) -> Unit)? = null,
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
            pieces = run.pieces.map { it.title },
            index = run.index,
            onPiece = { i -> play(run.at(i)) },
        )
    }
}

/**
 * The summoned Concert Mode controls while playing a concert: title, position, previous / next piece, end. Tapping the
 * title lists every piece, to go straight to one (#83). The list is part of the controls rather than a popup, which
 * would take the pedal's keys and could bring the system bars back.
 */
@Composable
fun SetlistControls(
    title: String, setlist: ConcertSetlist, modifier: Modifier = Modifier, showEnd: Boolean = true,
    /** Told when the list of pieces opens and closes, so the controls can stay up meanwhile. */
    onChoosing: (Boolean) -> Unit = {},
) {
    var listing by remember { mutableStateOf(false) }
    fun list(open: Boolean) { listing = open; onChoosing(open) }
    val canList = setlist.onPiece != null && setlist.pieces.size > 1
    Column(modifier.fillMaxWidth().background(Sw.Card)) {
        Row(Modifier.padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                    .then(
                        if (canList) Modifier.clickable(onClickLabel = if (listing) "Hide the pieces" else "Show all pieces") { list(!listing) }
                        else Modifier,
                    ).padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(title, color = Sw.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(setlist.label, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (canList) Icon(if (listing) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown, null, tint = Sw.TextDim)
            }
            IconButton(onClick = { setlist.onPrevious?.invoke() }, enabled = setlist.onPrevious != null) {
                Icon(Icons.Rounded.SkipPrevious, "Previous piece")
            }
            IconButton(onClick = { setlist.onNext?.invoke() }, enabled = setlist.onNext != null) {
                Icon(Icons.Rounded.SkipNext, "Next piece")
            }
            if (showEnd) TextButton(onClick = setlist.onEnd) { Text("End concert") }
        }
        if (listing && canList) {
            // Opens with the current piece in view, and the one before it for context.
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 336.dp),
                state = rememberLazyListState(initialFirstVisibleItemIndex = (setlist.index - 1).coerceAtLeast(0)),
            ) {
                itemsIndexed(setlist.pieces) { i, piece ->
                    val current = i == setlist.index
                    Row(
                        Modifier.fillMaxWidth().background(if (current) Sw.Elevated else Sw.Card)
                            .selectable(selected = current, role = Role.Button) {
                                list(false)
                                if (!current) setlist.onPiece?.invoke(i)
                            }
                            .heightIn(min = 48.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}.", color = Sw.TextDim, modifier = Modifier.width(32.dp))
                        Text(piece, color = if (current) Sw.Accent else Sw.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
