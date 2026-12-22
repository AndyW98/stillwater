package app.stillwater.ui.reader

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.concerts.ConcertRun
import app.stillwater.concerts.SetlistMove
import app.stillwater.concerts.SetlistPages
import app.stillwater.concerts.SetlistStretch
import app.stillwater.source.OpenTarget
import app.stillwater.source.SourceId
import app.stillwater.ui.appContainer
import app.stillwater.ui.concerts.ConcertSetlist
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.JumpSpot
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * A concert's PDF piece (#93): it and the PDF pieces next to it in the performance order read as one continuous
 * scroll, piece after piece with nothing between them, each from its page one. Falls back to [single] (the piece on
 * its own, as before) when the reading layout is half pages or two pages, or when no neighbour can join: a MusicXML
 * or MIDI piece, a file that isn't a PDF any more, or one that can't be opened. Those open on their own when the scroll
 * reaches them.
 */
@Composable
internal fun ConcertPdfReader(
    run: ConcertRun, play: (ConcertRun) -> Unit, setlist: ConcertSetlist, handleSystemBack: Boolean,
    single: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val chosen by remember { ReaderLayoutPrefs(context, "") }.mode.collectAsStateWithLifecycle()
    val pdfs = remember(run) { run.stretch { run.pieces[it].paged } }
    if (pdfs.count() < 2) {
        single()
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Half pages and two-up step through one score's own pages; those layouts keep a piece on its own.
        if (effectiveMode(chosen, constraints.maxWidth, constraints.maxHeight) != ReadingMode.SCROLL) single()
        else StretchReader(run, pdfs, play, setlist, handleSystemBack, single)
    }
}

@Composable
private fun StretchReader(
    run: ConcertRun, pdfs: IntRange, play: (ConcertRun) -> Unit, setlist: ConcertSetlist, handleSystemBack: Boolean,
    single: @Composable () -> Unit,
) {
    val container = appContainer()
    val targets by produceState<List<OpenTarget.Pdf?>?>(null, run, pdfs) {
        val local = container.sources.source(SourceId.ThisDevice)
        value = pdfs.map { i -> runCatching { local?.open(run.pieces[i].fileId) }.getOrNull() as? OpenTarget.Pdf }
    }
    val found = targets ?: return ConcertWaiting(run.current.title, setlist, handleSystemBack)
    val opened = remember(found) { run.stretch { i -> i in pdfs && found[i - pdfs.first] != null } }
    if (opened.count() < 2) {
        single()
        return
    }
    val activity = LocalActivity.current
    val vms = opened.map { i ->
        val fileId = run.pieces[i].fileId
        val target = checkNotNull(found[i - pdfs.first])
        key(fileId) {
            val vm = readerViewModel(SourceId.ThisDevice, fileId, target)
            DisposableEffect(vm) {
                vm.reopen(target)
                // Concert page turns are never saved as practice positions (#77).
                vm.enterConcertMode()
                onDispose { if (activity?.isChangingConfigurations != true) vm.close() }
            }
            vm
        }
    }
    val states = vms.map { it.state.collectAsStateWithLifecycle().value }
    val inkLoading = vms.map { it.inkLoading.collectAsStateWithLifecycle().value }
    // Decided once, when every piece has opened (or failed to): the pages must not reshuffle under the player.
    var stretch by remember(opened) { mutableStateOf<SetlistStretch?>(null) }
    var alone by remember(opened) { mutableStateOf(false) }
    if (stretch == null && !alone) {
        val settled = states.indices.all { states[it] is ReaderState.Error || (states[it] is ReaderState.Ready && !inkLoading[it]) }
        if (settled) {
            val ready = run.stretch { i -> i in opened && states[i - opened.first] is ReaderState.Ready }
            if (ready.count() < 2) alone = true
            else stretch = SetlistStretch(
                run, ready, SetlistPages(ready.map { i -> (states[i - opened.first] as ReaderState.Ready).pageCount }),
            )
        }
    }
    val s = stretch
    when {
        alone -> single()
        s == null -> ConcertWaiting(run.current.title, setlist, handleSystemBack)
        else -> {
            val prefs by container.playerPrefs.value.collectAsStateWithLifecycle()
            SetlistScrollPages(
                vms.subList(s.range.first - opened.first, s.range.last - opened.first + 1), s, play, setlist.onEnd,
                swapPageTurn = prefs.swapPageTurn, handleSystemBack = handleSystemBack,
            )
        }
    }
}

/** Concert Mode while the setlist's scores open: the exit is there from the start (#92). */
@Composable
private fun ConcertWaiting(title: String, setlist: ConcertSetlist, handleSystemBack: Boolean) {
    BackHandler(enabled = handleSystemBack, onBack = setlist.onEnd)
    ConcertModeWindow(true)
    ReaderFrame(
        title = title, pageLabel = null, onBack = setlist.onEnd, concert = true,
        onExitConcert = setlist.onEnd, setlist = setlist,
    ) { Centered { Spinner() } }
}

/**
 * The pages of [stretch] as one scroll in Concert Mode: [vms] has one open reader per piece of the stretch, in order.
 * Each page comes from its own score's reader with that score's version, so saved ink lands on its own page in its
 * own coordinates. Nothing is drawn here (Concert Mode never draws) and no page is saved. Scrolling, pedals and keys
 * run straight from the last page of one piece into page one of the next and back; a forward turn on the very last
 * page plays the piece after the stretch on its own ([SetlistStretch.edgeTurn]).
 */
@Composable
internal fun <S> SetlistScrollPages(
    vms: List<PdfReaderViewModel<S>>, stretch: SetlistStretch, play: (ConcertRun) -> Unit, onEnd: () -> Unit,
    swapPageTurn: Boolean = false, handleSystemBack: Boolean = true,
) {
    require(vms.size == stretch.pages.pieceCount) { "One reader per piece" }
    val pages = stretch.pages
    val versions = vms.map { it.selected.collectAsStateWithLifecycle().value }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = stretch.startPage)
    val inView by remember(list, pages) { derivedStateOf { pageInView(list, pages.pageCount) } }
    val here = stretch.runAt(inView)
    var controls by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val go: (SetlistMove?) -> Unit = { move ->
        when (move) {
            is SetlistMove.Scroll -> {
                vms[pages.pieceAt(move.page).piece].jumps.reset() // that piece starts from its beginning
                scope.launch { list.showPage(move.page) }
            }
            is SetlistMove.Play -> play(move.run)
            null -> Unit
        }
    }
    // Each piece keeps its own run through its repeats (#32).
    LaunchedEffect(list, pages) {
        snapshotFlow { inView }.distinctUntilChanged().collect { index ->
            val at = pages.pieceAt(index)
            vms.forEachIndexed { i, vm -> if (i == at.piece) vm.jumps.scrolledTo(at.page) else vm.jumps.dismissLanded() }
        }
    }
    val showSpot: (piece: Int, JumpSpot) -> Unit = { piece, spot ->
        scope.launch { list.showSpot(pages.indexOf(piece, spot.page), spot.y) }
    }
    val pieceControls = ConcertSetlist(
        label = here.label,
        onPrevious = stretch.previous(inView)?.let { m -> { controls = false; go(m) } },
        onNext = stretch.next(inView)?.let { m -> { controls = false; go(m) } },
        onEnd = onEnd,
        pieces = here.pieces.map { it.title },
        index = here.index,
        onPiece = { i -> controls = false; go(stretch.to(i)) },
        onEdgeTurn = { forward, _, _ -> go(stretch.edgeTurn(forward)) },
    )
    BackHandler(enabled = handleSystemBack) { if (controls) controls = false else onEnd() }
    ConcertModeWindow(true)
    ReaderFrame(
        title = here.current.title, pageLabel = null, onBack = onEnd, concert = true,
        concertControlsShown = controls, onShowConcertControls = { controls = true },
        onHideConcertControls = { controls = false }, onExitConcert = onEnd, setlist = pieceControls,
    ) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offsetX by remember { mutableFloatStateOf(0f) }
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Sw.Rail).pageTurnKeys(swapPageTurn) { turn ->
                val forward = turn == PageTurn.NEXT
                val index = pageInView(list, pages.pageCount)
                val at = pages.pieceAt(index)
                val jump = vms[at.piece].jumps.turn(PageSequencer(pages.pageCounts[at.piece], ReadingMode.SCROLL), at.page, turn)
                val to = pages.turn(index, forward)
                when {
                    jump != null -> showSpot(at.piece, jump)
                    to != null -> {
                        pages.pieceAt(to).let { vms[it.piece].jumps.placedAt(it.page) }
                        scope.launch { list.showPage(to) }
                    }
                    else -> go(stretch.edgeTurn(forward))
                }
            },
        ) {
            val widthPx = constraints.maxWidth
            val zoom = rememberTransformableState { _, zoomChange, pan, _ ->
                scale = (scale * zoomChange).coerceIn(1f, 4f)
                val maxX = (scale - 1f) * widthPx / 2f
                offsetX = (offsetX + pan.x).coerceIn(-maxX, maxX)
                if (scale > 1f) list.dispatchRawDelta(-pan.y / scale)
            }
            val marks = vms.mapIndexed { i, vm -> readingMarks(vm.jumps, onTap = { link -> showSpot(i, vm.jumps.take(link)) }) }
            // The same spacing between every page: a piece boundary looks like any other page break.
            LazyColumn(
                state = list,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize()
                    .transformable(zoom, canPan = { scale > 1f })
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offsetX },
            ) {
                items(pages.pageCount) { index ->
                    val at = pages.pieceAt(index)
                    val title = stretch.run.pieces[stretch.range.first + at.piece].title
                    Page(
                        vms[at.piece], at.page, widthPx, versions[at.piece], emptyList(), emptyList(), null,
                        label = "$title, page ${at.page + 1}", jumps = marks[at.piece],
                    )
                }
            }
            val piece = pages.pieceAt(inView).piece
            JumpBackButton(vms[piece].jumps, concert = true) { spot -> showSpot(piece, spot) }
        }
    }
}
