package app.stillwater.ui.concerts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.concerts.Concert
import app.stillwater.concerts.ConcertPiece
import app.stillwater.concerts.DragRow
import app.stillwater.concerts.ProgrammeDrag
import app.stillwater.concerts.PreflightReport
import app.stillwater.concerts.ProgrammeItem
import app.stillwater.concerts.ProgrammeOrder
import app.stillwater.recording.Preflight
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.EmptyState
import app.stillwater.ui.components.SectionLabel
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
private fun concertsViewModel(): ConcertsViewModel {
    val c = appContainer()
    return viewModel(key = "concerts") { ConcertsViewModel(c.concerts, c.localLibrary) }
}

/** "Sat 20 Dec 2026 · Town hall · 6 pieces", leaving out what isn't known. */
internal fun concertSummary(concert: Concert, withCount: Boolean = true): String = listOfNotNull(
    concert.date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) ?: "No date",
    concert.venue,
    if (withCount) (if (concert.pieceCount == 1) "1 piece" else "${concert.pieceCount} pieces") else null,
).joinToString(" · ")

@Composable
private fun TopBar(title: String, subtitle: String?, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        actions()
    }
}

// ---------------------------------------------------------------- Concerts index

/** This device's concerts: Upcoming (undated ones too) and Past, with New concert (#28, #64). */
@Composable
fun ConcertsScreen(onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val vm = concertsViewModel()
    val schedule by vm.schedule.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Concert?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Concert?>(null) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    BackHandler(onBack = onBack)
    Scaffold(
        containerColor = Sw.Content,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true }, icon = { Icon(Icons.Rounded.Add, null) }, text = { Text("New concert") },
                containerColor = Sw.Accent, contentColor = Sw.OnAccent, shape = MaterialTheme.shapes.large,
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopBar("Concerts", "Programmes of your sheet music; scores are never copied", onBack)
            if (schedule.upcoming.isEmpty() && schedule.past.isEmpty()) {
                EmptyState(
                    Icons.Rounded.Event, "No concerts yet",
                    "Make a concert, then add scores from your library and put them in performance order.",
                ) { TextButton(onClick = { creating = true }) { Text("New concert") } }
                return@Column
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp)) {
                item { SectionLabel("Upcoming", Modifier.padding(start = 8.dp, top = 8.dp)) }
                if (schedule.upcoming.isEmpty()) item {
                    Text("Nothing coming up", color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                }
                items(schedule.upcoming, key = { "u" + it.id }) { c -> ConcertRow(c, onOpen, { editing = c }, { deleting = c }) }
                if (schedule.past.isNotEmpty()) {
                    item { SectionLabel("Past", Modifier.padding(start = 8.dp, top = 16.dp)) }
                    items(schedule.past, key = { "p" + it.id }) { c -> ConcertRow(c, onOpen, { editing = c }, { deleting = c }, past = true) }
                }
            }
        }
    }
    if (creating) ConcertDetailsDialog(null, onDismiss = { creating = false }) { name, date, venue, notes ->
        creating = false
        vm.create(name, date, venue, notes) { onOpen(it) }
    }
    editing?.let { c ->
        ConcertDetailsDialog(c, onDismiss = { editing = null }) { name, date, venue, notes -> editing = null; vm.update(c.id, name, date, venue, notes) }
    }
    deleting?.let { c -> DeleteConcertDialog(c, onDismiss = { deleting = null }) { deleting = null; vm.delete(c.id) } }
}

@Composable
private fun ConcertRow(concert: Concert, onOpen: (Long) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, past: Boolean = false) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).background(Sw.Card, MaterialTheme.shapes.medium)
            .clickable { onOpen(concert.id) }.padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(concert.name, color = if (past) Sw.TextDim else Sw.Text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(concertSummary(concert), color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Concert options", tint = Sw.TextMuted) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Edit details") }, { menu = false; onEdit() })
                DropdownMenuItem({ Text("Delete concert", color = Sw.Danger) }, { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun DeleteConcertDialog(concert: Concert, onDismiss: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = Sw.Sidebar,
    title = { Text("Delete \"${concert.name}\"?") },
    text = { Text("The programme is removed. Its scores stay in your library.") },
    confirmButton = { TextButton(onClick = onDelete) { Text("Delete", color = Sw.Danger) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

/** Name (required), then an optional date, venue and notes. [concert] null: a new concert. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConcertDetailsDialog(
    concert: Concert?,
    onDismiss: () -> Unit,
    onSave: (name: String, date: LocalDate?, venue: String?, notes: String?) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(concert?.name.orEmpty()) }
    var dateDay by rememberSaveable { mutableStateOf(concert?.date?.toEpochDay()) }
    var venue by rememberSaveable { mutableStateOf(concert?.venue.orEmpty()) }
    var notes by rememberSaveable { mutableStateOf(concert?.notes.orEmpty()) }
    var picking by remember { mutableStateOf(false) }
    val date = dateDay?.let(LocalDate::ofEpochDay)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sw.Sidebar,
        title = { Text(if (concert == null) "New concert" else "Concert details") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(80) }, singleLine = true, label = { Text("Name") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) ?: "No date",
                        Modifier.weight(1f), color = if (date == null) Sw.TextDim else Sw.Text,
                    )
                    TextButton(onClick = { picking = true }) { Text(if (date == null) "Set date" else "Change") }
                    if (date != null) TextButton(onClick = { dateDay = null }) { Text("Clear") }
                }
                OutlinedTextField(venue, { venue = it.take(120) }, singleLine = true, label = { Text("Venue (optional)") })
                OutlinedTextField(notes, { notes = it.take(1000) }, label = { Text("Notes (optional)") }, minLines = 2)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, date, venue, notes) }, enabled = name.isNotBlank()) { Text(if (concert == null) "Create" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (picking) {
        // The picker works in UTC midnights; a LocalDate is converted exactly, never through the device's zone.
        val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms -> dateDay = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
                    picking = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

// ---------------------------------------------------------------- Programme editor

/**
 * A concert's programme (#64): the performance order, then Unordered (where scores added from the library wait).
 * Long-press a row's handle and drag to reorder, or across the line to move a piece between the two; the menu does
 * the same without dragging. Removing a piece never deletes the file. Start concert plays the performance order.
 */
@Composable
fun ConcertScreen(concertId: Long, onBack: () -> Unit, onStart: (Long) -> Unit) {
    val container = appContainer()
    val vm = concertsViewModel()
    LaunchedEffect(concertId) { vm.open(concertId) }
    val concert by vm.concert.collectAsStateWithLifecycle()
    val programme by vm.programme.collectAsStateWithLifecycle()
    val candidates by vm.candidates.collectAsStateWithLifecycle()
    val searchNames by vm.searchNames.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var checking by rememberSaveable(concertId) { mutableStateOf(false) }
    var refreshCheck by remember(concertId) { mutableIntStateOf(0) }
    var report by remember(concertId) { mutableStateOf<PreflightReport?>(null) }
    var checkError by remember(concertId) { mutableStateOf(false) }
    var minutesText by rememberSaveable(concertId) { mutableStateOf(Preflight.PLANNED_MINUTES.toString()) }
    var pedalResponded by remember(concertId) { mutableStateOf(false) }
    val recording by container.recordingPrefs.value.collectAsStateWithLifecycle()
    val minutes = recordingMinutes(minutesText)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshCheck++ }
    LaunchedEffect(concertId, programme, refreshCheck) {
        report = null
        checkError = false
        try {
            report = container.concertPreflight.inspect(concertId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            checkError = true
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }
    BackHandler(onBack = onBack)
    val c = concert
    val (ordered, unordered) = ProgrammeOrder.split(programme)
    Scaffold(
        containerColor = Sw.Content,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            TopBar(c?.name ?: "", c?.let { concertSummary(it, withCount = false) }, onBack) {
                if (c?.id == concertId) {
                    ConcertCheckButton(
                        ready = if (checkError) false else report?.let { minutes != null && it.ready(minutes, recording.quality, pedalResponded) },
                        onClick = { checking = true; refreshCheck++ },
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Concert options") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Edit details") }, { menu = false; editing = true })
                        DropdownMenuItem({ Text("Delete concert", color = Sw.Danger) }, { menu = false; deleting = true })
                    }
                }
            }
            c?.notes?.let { Text(it, color = Sw.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp)) }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(onClick = { onStart(concertId) }, enabled = ordered.isNotEmpty(), shape = MaterialTheme.shapes.medium) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                    Text("Start concert", Modifier.padding(start = 6.dp))
                }
                TextButton(onClick = { adding = true }) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Text("Add pieces", Modifier.padding(start = 6.dp))
                }
            }
            SectionLabel("Performance order", Modifier.padding(start = 20.dp, top = 4.dp))
            if (ordered.isEmpty()) {
                Text(
                    if (unordered.isEmpty()) "Add pieces from your sheet music to build the programme."
                    else "Drag pieces up from Unordered, or use a piece's menu.",
                    color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            ProgrammeList(
                programme, onArrange = vm::arrange, onMove = vm::moveToSection, onRemove = vm::remove,
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (checking && c?.id == concertId) ConcertPreflightDialog(
        report = report,
        error = checkError,
        minutesText = minutesText,
        quality = recording.quality,
        pedalResponded = pedalResponded,
        onMinutesChange = { minutesText = it },
        onPedalResponse = { pedalResponded = true },
        onRefresh = { pedalResponded = false; refreshCheck++ },
        onDismiss = { checking = false },
    )
    if (adding) PiecePicker(candidates, searchNames, onDismiss = { adding = false }) { ids -> adding = false; vm.addPieces(ids) }
    if (editing && c != null) ConcertDetailsDialog(c, onDismiss = { editing = false }) { name, date, venue, notes ->
        editing = false
        vm.update(c.id, name, date, venue, notes)
    }
    if (deleting && c != null) DeleteConcertDialog(c, onDismiss = { deleting = false }) { deleting = false; vm.delete(c.id); onBack() }
}

/**
 * The pieces with the Unordered line between them. A drag only moves rows here; the new order is saved when the
 * finger lifts ([onArrange]), so a cancelled drag changes nothing.
 */
@Composable
internal fun ProgrammeList(
    items: List<ProgrammeItem>,
    onArrange: (List<ProgrammeItem>) -> Unit,
    onMove: (String, Boolean) -> Unit,
    onRemove: (ConcertPiece) -> Unit,
    modifier: Modifier = Modifier,
) {
    var local by remember { mutableStateOf(items) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // New data from the database replaces the rows, except mid-drag.
    LaunchedEffect(items) { if (dragKey == null) local = items }
    val arrange by rememberUpdatedState(onArrange)
    val list = rememberLazyListState()
    var autoScroll by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val edgePx = with(density) { 48.dp.toPx() }
    val maxStepPx = with(density) { 14.dp.toPx() }
    /** Swaps the dragged row with the one it has crossed, if the layout is current. */
    fun evaluate() {
        val key = dragKey ?: return
        val info = list.layoutInfo
        val rows = info.visibleItemsInfo.map { DragRow(it.key.toString(), it.index, it.offset, it.size) }
        val step = ProgrammeDrag.step(local, key, rows, dragOffset)
        if (step != null) {
            // Without this the lazy list keeps its scroll anchored to the first visible row's key and scrolls to
            // follow it when it is the one that moved.
            val first = list.firstVisibleItemIndex
            if (step.from == first || step.to == first) list.requestScrollToItem(first, list.firstVisibleItemScrollOffset)
            local = step.items
            dragOffset = step.dragOffset
        }
        // Edge auto-scroll, so a piece can be dragged beyond the visible rows.
        val current = rows.firstOrNull { it.key == key }
        autoScroll = if (current == null) 0f else ProgrammeDrag.edgeScroll(
            centre = current.offset + dragOffset + current.size / 2f,
            start = info.viewportStartOffset.toFloat(), end = info.viewportEndOffset.toFloat(),
            edge = edgePx, maxStep = maxStepPx,
            canScrollBackward = list.canScrollBackward, canScrollForward = list.canScrollForward,
        )
    }
    // Pointer events can arrive faster than layout passes, and a swap waits for a current layout: look again after
    // every layout while dragging, so a quick drag still lands where the finger stopped.
    var releasing by remember { mutableStateOf(false) }
    LaunchedEffect(dragKey != null) {
        if (dragKey != null) snapshotFlow { list.layoutInfo }.collect { evaluate() }
    }
    // On release, let the last swaps land (a few frames at most) before saving the order.
    LaunchedEffect(releasing) {
        if (!releasing) return@LaunchedEffect
        var settled = 0
        var frames = 0
        while (settled < 2 && frames < 30) {
            val before = local
            withFrameNanos { }
            evaluate()
            if (local == before) settled++ else settled = 0
            frames++
        }
        val order = local
        dragKey = null; dragOffset = 0f; autoScroll = 0f; releasing = false
        arrange(order)
    }
    LaunchedEffect(autoScroll != 0f) {
        while (autoScroll != 0f && dragKey != null) {
            val consumed = list.scrollBy(autoScroll)
            dragOffset += consumed // the row scrolls with the list; keep it under the finger
            withFrameNanos { }
            evaluate()
        }
    }
    val divider = local.indexOf(ProgrammeItem.Divider)
    LazyColumn(modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 32.dp)) {
        itemsIndexed(local, key = { _, it -> it.key }) { index, item ->
            val dragging = item.key == dragKey
            Box(
                Modifier.zIndex(if (dragging) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging) dragOffset else 0f; shadowElevation = if (dragging) 8f else 0f }
                    .then(if (dragging) Modifier else Modifier.animateItem()),
            ) {
                when (item) {
                    ProgrammeItem.Divider -> Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp)) {
                        HorizontalDivider(color = Sw.Hairline)
                        SectionLabel("Unordered", Modifier.padding(start = 8.dp, top = 8.dp))
                        if (index == local.lastIndex) Text(
                            "Scores added from the library wait here until you place them.",
                            color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp, top = 2.dp),
                        )
                    }
                    is ProgrammeItem.Piece -> {
                        val ordered = index < divider
                        PieceRow(
                            piece = item.piece, number = if (ordered) index + 1 else null, dragging = dragging,
                            handle = Modifier.pointerInput(item.key) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { releasing = false; dragKey = item.key; dragOffset = 0f },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        evaluate()
                                    },
                                    onDragEnd = { autoScroll = 0f; releasing = true },
                                    onDragCancel = { releasing = false; dragKey = null; dragOffset = 0f; autoScroll = 0f; local = items },
                                )
                            },
                            onMoveUp = if (ordered && index > 0) ({ arrange(ProgrammeOrder.move(local, index, index - 1)) }) else null,
                            onMoveDown = if (ordered && index < divider - 1) ({ arrange(ProgrammeOrder.move(local, index, index + 1)) }) else null,
                            onSection = { onMove(item.piece.fileId, !ordered) },
                            ordered = ordered,
                            onRemove = { onRemove(item.piece) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PieceRow(
    piece: ConcertPiece, number: Int?, dragging: Boolean, handle: Modifier, ordered: Boolean,
    onMoveUp: (() -> Unit)?, onMoveDown: (() -> Unit)?, onSection: () -> Unit, onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp)
            .background(if (dragging) Sw.Elevated else Sw.Card, MaterialTheme.shapes.medium).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Touch-friendly handle: long-press, then drag.
        Box(
            handle.size(48.dp).semantics { contentDescription = "Reorder ${piece.title}: long-press and drag" },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.DragHandle, null, tint = Sw.TextMuted) }
        Text(number?.let { "$it." } ?: "", color = Sw.TextDim, modifier = Modifier.padding(end = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(piece.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (piece.isMusicXml) "MusicXML" else if (piece.isMidi) "MIDI" else "PDF", color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Piece options", tint = Sw.TextMuted) }
            DropdownMenu(menu, { menu = false }) {
                onMoveUp?.let { DropdownMenuItem({ Text("Move up") }, { menu = false; it() }) }
                onMoveDown?.let { DropdownMenuItem({ Text("Move down") }, { menu = false; it() }) }
                DropdownMenuItem({ Text(if (ordered) "Move to Unordered" else "Add to performance order") }, { menu = false; onSection() })
                DropdownMenuItem({ Text("Remove from concert") }, { menu = false; onRemove() })
            }
        }
    }
}

/** Sheet music on this device not yet in the concert; tick several, then Add. Files are linked, never copied. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PiecePicker(
    candidates: List<app.stillwater.data.local.LocalFile>, names: Map<String, List<String>>,
    onDismiss: () -> Unit, onAdd: (List<String>) -> Unit,
) {
    var picked by remember { mutableStateOf(emptyList<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(candidates, names, query) {
        val search = app.stillwater.data.local.LibrarySearch(query)
        candidates.filter { search.matches(it.title, names[it.id].orEmpty()) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Sw.Sidebar) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Add pieces", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { onAdd(picked) }, enabled = picked.isNotEmpty()) {
                    Text(if (picked.isEmpty()) "Add" else "Add ${picked.size}")
                }
            }
            Text("Sheet music on this device. They join the end of the performance order.", style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true, label = { Text("Search by title, composer, instrument…") })
            if (candidates.isEmpty()) {
                Text("No more sheet music to add. Add PDFs, MusicXML or MIDI files to your library first.", color = Sw.TextMuted, modifier = Modifier.padding(vertical = 16.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                items(shown, key = { it.id }) { f ->
                    val on = f.id in picked
                    Row(
                        Modifier.fillMaxWidth().clickable { picked = if (on) picked - f.id else picked + f.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, { picked = if (on) picked - f.id else picked + f.id })
                        Text(f.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ---------------------------------------------------------------- Add to concert (from the library)

/**
 * "Add to concert" for the selected scores (#64, the approved flow): every concert with a checkbox (ticked when all
 * the scores are in it, half when some are), and New concert inline. Ticking adds the scores to the concert's
 * Unordered pieces; nothing is copied.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToConcertSheet(
    count: Int,
    concerts: List<Concert>,
    /** How many of the scores are already in each concert. */
    carried: Map<Long, Int>,
    onToggle: (Concert, Boolean) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Sw.Sidebar) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(if (count == 1) "Add to concert" else "Add $count scores to concert", style = MaterialTheme.typography.titleLarge)
            Text("A score can be in many concerts; it's never copied. New pieces wait in the concert's Unordered list.",
                style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
            if (concerts.isEmpty()) Text("No concerts yet", color = Sw.TextMuted, modifier = Modifier.padding(top = 12.dp))
            concerts.forEach { c ->
                val n = carried[c.id] ?: 0
                val state = when { n == 0 -> ToggleableState.Off; n >= count -> ToggleableState.On; else -> ToggleableState.Indeterminate }
                Row(
                    Modifier.fillMaxWidth().clickable { onToggle(c, state != ToggleableState.On) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TriStateCheckbox(state, onClick = { onToggle(c, state != ToggleableState.On) })
                    Column(Modifier.weight(1f)) {
                        Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(concertSummary(c, withCount = false), color = Sw.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            var name by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                OutlinedTextField(name, { name = it.take(80) }, Modifier.weight(1f), singleLine = true, label = { Text("New concert") })
                TextButton({ onCreate(name); name = "" }, enabled = name.isNotBlank()) { Text("Add") }
            }
            TextButton(onDismiss, Modifier.align(Alignment.End).padding(vertical = 8.dp)) { Text("Done") }
        }
    }
}
