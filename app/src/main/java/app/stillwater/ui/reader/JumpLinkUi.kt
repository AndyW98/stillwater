package app.stillwater.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.JumpKind
import app.stillwater.versions.JumpLink
import app.stillwater.versions.JumpSpot
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** What the pages show of the score's jump links, and what tapping does. */
internal class JumpMarks(
    val links: List<JumpLink>,
    /** Links already followed this time through: shown faded. */
    val taken: Set<String> = emptySet(),
    /** Links whose destination is marked too. */
    val destinations: List<JumpLink> = emptyList(),
    val selectedId: String? = null,
    /** The first end of the link being placed. */
    val pending: Pair<JumpKind, JumpSpot>? = null,
    /** Follows (or, while editing, selects) a link; null lets touches through to the page. */
    val onTap: ((JumpLink) -> Unit)? = null,
    /** While placing a link: a tap anywhere on a page. */
    val onPlace: ((JumpSpot) -> Unit)? = null,
)

/** The marks while reading: links to follow, plus the spot just landed on. */
@Composable
internal fun readingMarks(jumps: JumpNavigator, onTap: ((JumpLink) -> Unit)?): JumpMarks {
    val links by jumps.links.collectAsStateWithLifecycle()
    val run by jumps.run.collectAsStateWithLifecycle()
    val landed by jumps.landed.collectAsStateWithLifecycle()
    return JumpMarks(links, taken = run.taken.mapTo(HashSet()) { it.id }, destinations = listOfNotNull(landed), onTap = onTap)
}

/** The marks on page [page], placed in page fractions like ink, over everything else on it. */
@Composable
internal fun JumpMarksLayer(marks: JumpMarks, page: Int) {
    val place by rememberUpdatedState(marks.onPlace)
    if (marks.onPlace != null) {
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = "Place on page ${page + 1}" }.pointerInput(page) {
                detectTapGestures { at -> place?.invoke(JumpSpot(page, at.x / size.width, at.y / size.height)) }
            },
        )
    }
    for (link in marks.destinations) if (link.to.page == page) {
        // Above the spot: that is the bar to read next.
        MarkChip("${link.kind.label} lands here", null, link.to, filled = false, above = true)
    }
    for (link in marks.links) if (link.from.page == page) {
        MarkChip(
            "${link.kind.label} → ${link.to.page + 1}", "${link.kind.label}: jump to page ${link.to.page + 1}", link.from,
            filled = true, faded = link.id in marks.taken, selected = link.id == marks.selectedId,
            onTap = marks.onTap?.let { tap -> { tap(link) } },
        )
    }
    marks.pending?.let { (kind, spot) -> if (spot.page == page) MarkChip("${kind.label} → ?", null, spot, filled = true, selected = true) }
}

@Composable
private fun MarkChip(
    text: String, description: String?, spot: JumpSpot, filled: Boolean, faded: Boolean = false, selected: Boolean = false,
    above: Boolean = false, onTap: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.placedAt(spot.x, spot.y, above)
            .then(if (onTap == null) Modifier else Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = onTap))
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description }),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = MaterialTheme.typography.labelMedium, maxLines = 1, color = if (filled) Sw.OnAccent else Sw.Text,
            modifier = Modifier.alpha(if (faded) 0.4f else 0.92f)
                .background(if (filled) Sw.Accent else Sw.Card, shape)
                .border(if (selected) 2.dp else 1.dp, if (selected) Sw.Text else Sw.Accent, shape)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Centres the content on ([x], [y]) (fractions of the page), or sits it just [above] there; kept inside the page. */
private fun Modifier.placedAt(x: Float, y: Float, above: Boolean): Modifier = fillMaxSize().layout { measurable, c ->
    val p = measurable.measure(Constraints(maxWidth = c.maxWidth, maxHeight = c.maxHeight))
    layout(c.maxWidth, c.maxHeight) {
        p.place(
            (c.maxWidth * x - p.width / 2f).roundToInt().coerceIn(0, (c.maxWidth - p.width).coerceAtLeast(0)),
            (c.maxHeight * y - if (above) p.height * 1.25f else p.height / 2f).roundToInt().coerceIn(0, (c.maxHeight - p.height).coerceAtLeast(0)),
        )
    }
}

/** After a jump: goes back to where it was made. Hides when the pages move on, and by itself in Concert Mode. */
@Composable
internal fun BoxScope.JumpBackButton(jumps: JumpNavigator, concert: Boolean, onBack: (JumpSpot) -> Unit) {
    val landed by jumps.landed.collectAsStateWithLifecycle()
    val link = landed ?: return
    if (concert) LaunchedEffect(link) {
        delay(CONCERT_CONTROLS_MS)
        jumps.dismissLanded()
    }
    Surface(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
        shape = RoundedCornerShape(24.dp), color = Sw.Card, shadowElevation = 6.dp,
    ) {
        TextButton(onClick = { jumps.undo()?.let(onBack) }) { Text("Back to page ${link.from.page + 1}") }
    }
}

/** Shows [spot]'s page, scrolled down towards the spot but never so far that the next page counts as the one in view. */
internal suspend fun LazyListState.showSpot(index: Int, y: Float) {
    showPage(index)
    val page = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: return
    val viewport = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
    val offset = (page * y - viewport * SPOT_LEAD).roundToInt().coerceAtMost(page / 2)
    if (offset > 0) scrollToItem(index, offset)
}

/** How far down the screen a spot jumped to is shown, so the staff above it is still visible. */
private const val SPOT_LEAD = 0.25f

/** The bar for placing and removing links; pages turn with its arrows because taps place. */
@Composable
internal fun JumpEditorBar(
    editor: JumpEditor, links: List<JumpLink>, page: Int, pageCount: Int,
    onEditor: (JumpEditor) -> Unit, onPage: (Int) -> Unit, onRemove: (JumpLink) -> Unit, onDone: () -> Unit,
) {
    val selected = links.firstOrNull { it.id == editor.selectedId }
    val kind = editor.kind
    Column(Modifier.fillMaxWidth().background(Sw.Card).padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    editor.samePage -> "Choose a spot on another page"
                    editor.from != null -> "Go to the page it jumps to, then tap the spot"
                    kind != null -> "Tap where ${kind.label} is written"
                    selected != null -> "${selected.kind.label}: page ${selected.from.page + 1} to page ${selected.to.page + 1}"
                    else -> "Choose what to add, or tap a link to remove it"
                },
                color = if (editor.samePage) Sw.Warning else Sw.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onPage(page - 1) }, enabled = page > 0) { Icon(Icons.Rounded.ChevronLeft, "Previous page") }
            IconButton(onClick = { onPage(page + 1) }, enabled = page < pageCount - 1) { Icon(Icons.Rounded.ChevronRight, "Next page") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    kind != null -> TextButton(onClick = { onEditor(editor.cancel()) }) { Text("Cancel") }
                    selected != null -> {
                        TextButton(onClick = { onRemove(selected) }) { Text("Remove link", color = Sw.Danger) }
                        TextButton(onClick = { onEditor(editor.cancel()) }) { Text("Keep") }
                    }
                    else -> JumpKind.entries.forEach { k ->
                        FilterChip(selected = false, onClick = { onEditor(editor.choose(k)) }, label = { Text(k.label) })
                    }
                }
            }
            TextButton(onClick = onDone) { Text("Done") }
        }
    }
}
