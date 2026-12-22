package app.stillwater.ui.score

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import app.stillwater.ui.SystemBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditOff
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.score.MusicXml
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PlayStep
import app.stillwater.score.LinkedScore
import app.stillwater.score.LoopRange
import app.stillwater.score.PlayAlongSession
import app.stillwater.score.PracticeSettings
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.stillwater.score.ScorePlayer
import kotlinx.coroutines.delay
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.stillwater.score.ScoreEditor
import app.stillwater.source.SourceId
import app.stillwater.ui.appContainer
import app.stillwater.ui.openExternally
import app.stillwater.ui.reader.ScoreView
import app.stillwater.ui.theme.Sw
import app.stillwater.versions.VersionRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Shows a MusicXML file inside Stillwater (#48) and edits it (#72): **Edit** turns on tapping a note to select it, and
 * a toolbar changes it. Edits are saved as versions (the original stays). Rendering is offline with the bundled
 * OpenSheetMusicDisplay (assets/osmd, BSD-3-Clause) in a WebView that can't load anything from the network.
 * "Open with another app" goes through [openExternally]. Rendering and tapping need a device; the editing logic
 * ([ScoreEditor], [app.stillwater.score.MusicXmlScore]) is unit-tested.
 */
@Composable
fun ScoreScreen(
    fileId: String, onBack: () -> Unit, onMessage: (String) -> Unit, handleSystemBack: Boolean = true,
    /** Playing a concert (#28): the piece controls above the score. */
    setlist: app.stillwater.ui.concerts.ConcertSetlist? = null,
    navigation: (@Composable BoxScope.() -> Unit)? = null,
) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<ScoreEditor?>(null) }
    var parent by remember { mutableStateOf<VersionRef?>(null) }
    var status by remember { mutableStateOf<String?>("Loading…") }
    var editing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showMidi by remember { mutableStateOf(false) }
    // Bumped after every edit so the screen redraws from the (non-observable) editor.
    var revision by remember { mutableIntStateOf(0) }
    // Practice playback (#49): the audio is a port; the settings below are per visit.
    // One session (the shared planning core, #76) per version of the score; its settings and loop carry over edits.
    var playStep by remember { mutableStateOf<PlayStep?>(null) }
    val prefs by container.playerPrefs.value.collectAsStateWithLifecycle()
    var carried by remember { mutableStateOf<PracticeSettings?>(null) }
    var carriedLoop by remember { mutableStateOf<LoopRange?>(null) }
    val xmlNow = editor?.xml
    var startAt by remember(xmlNow) { mutableStateOf<Pair<Int, Double>?>(null) }
    // One metronome for the screen (#87): it keeps its beat across edits, which make a new session.
    val metronome = rememberMetronome()
    val session = remember(xmlNow) {
        xmlNow?.let { x ->
            runCatching { MusicXmlScore.parse(x) }.getOrNull()?.let { s ->
                PlayAlongSession(
                    ScorePlayer(metronome.output), LinkedScore("", x, s, null),
                    carried ?: PracticeSettings.forScore(s, prefs.skipRestBars), carriedLoop, metronome,
                )
            }
        }
    }
    val voice = session?.settings?.collectAsStateWithLifecycle()?.value?.voice
    val targetStaff = remember(session, voice) { session?.renderedStaffIndex(voice) ?: 0 }
    fun stopPlayback() { session?.silence() ?: metronome.silence(); playStep = null }
    // The score's MIDI as a second view with one playhead (#102). It carries on playing behind the score.
    var midiShown by rememberSaveable { mutableStateOf(false) }
    var midiOpen by rememberSaveable { mutableStateOf(false) }
    var midiFrom by remember { mutableStateOf<Pair<Int, Double>?>(null) }
    val midi = app.stillwater.ui.midi.rememberScoreMidi(fileId, session?.linked?.score, midiOpen, { midiFrom }, onMessage)
    val follower = midi?.follower
    val midiState = follower?.playback?.player?.state?.collectAsStateWithLifecycle()?.value
    fun closeMidi() {
        follower?.leavingAt()?.let { (m, onset) -> startAt = session?.select(m, onset) ?: startAt }
        midiOpen = false
        midiShown = false
        playStep = null
    }
    LaunchedEffect(session, follower, midiState, follower?.playback?.moves) {
        if (follower == null || session == null) return@LaunchedEffect
        playStep = follower.position()?.let { (m, into) -> session.stepAt(m, into) }
        while (follower.playing) { delay(40); playStep = follower.position()?.let { (m, into) -> session.stepAt(m, into) } }
    }
    DisposableEffect(session) {
        onDispose { session?.stop() }
    }
    PersistTransposition(session, fileId)
    // Remember the settings and loop as they change, so the next session (after an edit) starts with them.
    LaunchedEffect(session) { session?.settings?.collect { carried = it } }
    LaunchedEffect(session) { session?.loop?.collect { carriedLoop = it } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stopPlayback() }
    // The highlight follows the audio about 25 times a second while playing.
    LaunchedEffect(session) {
        if (session == null) return@LaunchedEffect
        combine(session.state, session.jumps) { state, _ -> state }.collectLatest { state ->
            playStep = session.step()
            while (state == ScorePlayer.State.PLAYING) { delay(40); playStep = session.step() }
        }
    }
    // Skip rests is remembered across scores (#80).
    LaunchedEffect(session) {
        session?.settings?.map { it.skipRests }?.distinctUntilChanged()?.collect { on ->
            if (on != container.playerPrefs.value.value.skipRestBars) container.playerPrefs.update { it.copy(skipRestBars = on) }
        }
    }

    LaunchedEffect(fileId) {
        val versions = container.localVersions.scores
        val latest = app.stillwater.versions.VersionTree.newestLocalSnapshot(versions.observe(fileId).first())
        val text = withContext(Dispatchers.IO) {
            val file = container.localLibrary.get(fileId) ?: return@withContext null
            title = file.title
            runCatching {
                latest?.let { versions.read(it) } ?: run {
                    val (path, uri) = container.localLibrary.mediaFileOrUri(file)
                    val compressed = file.mimeType == MusicXml.MXL_MIME ||
                        path?.extension.equals("mxl", ignoreCase = true) ||
                        uri?.substringBefore('?')?.endsWith(".mxl", ignoreCase = true) == true
                    MusicXml.read(compressed) {
                        path?.inputStream() ?: uri?.let { context.contentResolver.openInputStream(android.net.Uri.parse(it)) }
                            ?: throw java.io.FileNotFoundException()
                    }
                }
            }.getOrNull()
        }
        if (text == null) status = "This score can't be read." else {
            editor = ScoreEditor(text)
            parent = latest?.let { VersionRef.Local(it.id) }
        }
    }

    val dirty = editor?.isDirty == true
    BackHandler(enabled = handleSystemBack) { if (dirty) confirmLeave = true else onBack() }

    fun save(then: () -> Unit = {}) {
        val e = editor ?: return
        saving = true
        scope.launch {
            try {
                val id = container.localVersions.scores.save(fileId, parent, e.xml, null)
                parent = VersionRef.Local(id)
                e.markSaved()
                revision++
                onMessage("Saved a new version")
                then()
            } catch (ex: Exception) {
                onMessage("Couldn't save the version (${ex.message ?: ex.javaClass.simpleName})")
            } finally {
                saving = false
            }
        }
    }

    // The score is never a full-screen mode: whatever hid the bars before (Concert Mode, video fullscreen), show them.
    SystemBars(hidden = false)
    Column(Modifier.fillMaxSize().background(Sw.Content).windowInsetsPadding(WindowInsets.safeDrawing)) {
        ScoreTopBar(
            title = title, loaded = editor != null, editing = editing,
            onBack = { if (dirty) confirmLeave = true else onBack() },
            onSettings = { showSettings = true },
            onMidi = { closeMidi(); stopPlayback(); showMidi = true },
            onToggleEdit = { on ->
                if (midiOpen) closeMidi()
                editing = on
                if (on) stopPlayback()
                if (!on) { editor?.select(null); revision++ }
            },
            onOpenExternally = {
                scope.launch {
                    val target = container.sources.source(SourceId.ThisDevice)?.shareTarget(fileId)
                    if (target == null || !openExternally(context, target)) onMessage("No app on this device can open this file")
                }
            },
        )
        setlist?.let { app.stillwater.ui.concerts.SetlistControls(title, it) }
        if (editor != null && setlist == null && !editing) {
            app.stillwater.ui.reader.ScoreViewChooser(
                if (midiShown) ScoreView.MIDI else ScoreView.MUSICXML,
                onView = { v ->
                    if (v == ScoreView.MIDI) {
                        if (!midiOpen) {
                            midiFrom = session?.position() ?: startAt
                            stopPlayback()
                            midiOpen = true
                        }
                        midiShown = true
                    } else if (midi?.playing == true) midiShown = false else closeMidi()
                },
                Modifier.align(Alignment.CenterHorizontally), views = listOf(ScoreView.MUSICXML, ScoreView.MIDI),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.White /* paper behind the engraving */)) {
            editor?.let { e ->
                val sel = e.selectedNote()
                val shown = playStep?.let { it.measure to it.onset } ?: if (editing) sel?.let { it.measure to it.onset } else startAt.takeIf { midi == null }
                ScoreWebView(e.xml, shown, editing, revision,
                    targetStaff = if (editing) 0 else targetStaff,
                    highlightNotes = editing || session?.tracksReferenceNotes(voice) != false,
                    onSelect = { m, onset -> if (e.selectAt(m, onset)) revision++ },
                    onPick = { m, onset ->
                        if (follower != null) { if (!follower.playing) follower.goTo(m, onset) }
                        else session?.select(m, onset)?.let { selected ->
                            startAt = selected
                            playStep = session.step()
                        }
                    }) { error -> status = error }
            }
            status?.let { Text(it, Modifier.align(Alignment.Center), color = Color.DarkGray) }
            if (midi != null && midiShown) androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Sw.Content, contentColor = Sw.Text) { app.stillwater.ui.midi.ScoreMidiPane(midi) }
            navigation?.invoke(this)
        }
        editor?.let { e ->
            if (editing) EditPanel(e, revision, saving, onChanged = { revision++ }, onSave = { save() })
            else if (midi != null) app.stillwater.ui.midi.ScoreMidiBar(midi, onClose = ::closeMidi)
            else if (session != null) PracticeBar(
                session = session,
                startBar = startAt?.let { it.first + 1 }, onClearStart = { session.select(0); startAt = null },
                onPlayPause = {
                    runCatching { if (!session.playPause()) onMessage("Nothing to play here") }
                        .onFailure { onMessage("Couldn't play this score (${it.message ?: it.javaClass.simpleName})") }
                },
            )
        }
    }

    if (showSettings) editor?.let { e ->
        ScoreSettingsSheet(e.settings(), onApply = { new ->
            e.setSettings(new)
            revision++
            showSettings = false
            editing = true // so Save version is at hand
        }, onDismiss = { showSettings = false })
    }

    if (showMidi) app.stillwater.ui.midi.MidiExport(fileId, onDismiss = { showMidi = false }, unsavedEdits = dirty)

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            containerColor = Sw.Sidebar,
            title = { Text("Save your changes?") },
            text = { Text("Saving keeps them as a new version; the earlier one stays.") },
            confirmButton = { TextButton(onClick = { confirmLeave = false; save(onBack) }) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmLeave = false; onBack() }) { Text("Discard", color = Sw.Danger) }
                    TextButton(onClick = { confirmLeave = false }) { Text("Cancel") }
                }
            },
        )
    }
}

/**
 * The OSMD page. [xml] is drawn whenever it changes; [selected] is highlighted; with [editing] on, a tap selects the
 * nearest note ([onSelect] gets its index in [app.stillwater.score.MusicXmlScore.notes] order). [onStatus] gets null
 * once drawn, or an error message.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ScoreWebView(
    xml: String, selected: Pair<Int, Double>?, editing: Boolean, revision: Int,
    targetStaff: Int = 0, highlightNotes: Boolean = true,
    onSelect: (measure: Int, onset: Double) -> Unit, onPick: (measure: Int, onset: Double) -> Unit, onStatus: (String?) -> Unit,
) {
    val pick by rememberUpdatedState(onPick)
    val select by rememberUpdatedState(onSelect)
    val status by rememberUpdatedState(onStatus)
    var ready by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<String?>(null) }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                addJavascriptInterface(ScoreBridge(
                    onDone = { error -> post { status(error.takeIf { it.isNotBlank() }?.let { "This MusicXML couldn't be shown: $it" }) } },
                    onSelect = { m, onset -> post { select(m, onset) } },
                    onPick = { m, onset -> post { pick(m, onset) } },
                ), "Stillwater")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) { ready = true }
                }
                loadDataWithBaseURL(BASE_URL, scorePage(), "text/html", "utf-8", null)
            }
        },
        update = { web ->
            if (!ready) return@AndroidView
            @Suppress("UNUSED_EXPRESSION") revision
            web.evaluateJavascript("setEditing(${editing})", null)
            val (m, onset) = selected ?: (-1 to 0.0)
            if (shown != xml) {
                shown = xml
                web.evaluateJavascript("show(${JSONObject.quote(xml)}, $m, $onset, $targetStaff, $highlightNotes)", null)
            } else {
                web.evaluateJavascript("highlight($m, $onset, $targetStaff, $highlightNotes)", null)
            }
        },
    )
}

/** Called from the page: drawing done (empty) or failed (the error); a note tapped while editing, by position. */
private class ScoreBridge(
    private val onDone: (String) -> Unit, private val onSelect: (Int, Double) -> Unit, private val onPick: (Int, Double) -> Unit,
) {
    @JavascriptInterface fun done(error: String) = onDone(error)
    @JavascriptInterface fun select(measure: Int, onset: Double) = onSelect(measure, onset)
    @JavascriptInterface fun pick(measure: Int, onset: Double) = onPick(measure, onset)
}

private const val BASE_URL = "file:///android_asset/osmd/"

/**
 * The viewer page. Notes are indexed by walking OSMD's cursor and keeping, at each step, the first note of voice 1
 * that isn't a grace note: the same order as [app.stillwater.score.MusicXmlScore.notes] for single-staff parts.
 */
internal fun scorePage(): String = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;background:#fff}#score{padding:8px}.sw-selected-bar .vf-stave path{stroke:#1E88E5}</style>
<script src="opensheetmusicdisplay.min.js"></script></head>
<body><div id="score"></div><script>
// Each drawn note of voice 1 with its measure (0-based) and onset in whole notes within that measure: the same
// position the editing model gives each note, so a tap never selects by counting.
var osmd = null, notes = [], editing = false, colored = null, coloredBar = null;
var selectedMeasure = -1, selectedOnset = 0, selectedStaff = 0, selectedNotes = true;
function setEditing(on) { editing = on; }
function show(xml, m, onset, staffIndex, showNotes) {
  selectedMeasure = m; selectedOnset = onset; selectedStaff = staffIndex; selectedNotes = showNotes;
  try {
    if (!osmd) osmd = new opensheetmusicdisplay.OpenSheetMusicDisplay("score", {autoResize: true, backend: "svg", drawTitle: true});
    osmd.load(xml).then(function () { osmd.render(); indexNotes(); colored = null; coloredBar = null; highlight(selectedMeasure, selectedOnset, selectedStaff, selectedNotes); Stillwater.done(""); },
                        function (e) { Stillwater.done(String(e)); });
  } catch (e) { Stillwater.done(String(e)); }
}
function indexNotes() {
  notes = [];
  var c = osmd.cursor; if (!c) return;
  c.reset();
  while (!c.iterator.EndReached) {
    var ves = c.iterator.CurrentVoiceEntries || [];
    for (var i = 0; i < ves.length; i++) {
      var ve = ves[i];
      if (ve.IsGrace || !ve.Notes || !ve.Notes.length) continue;
      if (ve.ParentVoice && ve.ParentVoice.VoiceId !== 1) continue;
      var measure = ve.ParentSourceStaffEntry.VerticalContainerParent.ParentMeasure.measureListIndex;
      notes.push({ g: osmd.rules.GNote(ve.Notes[0]), m: measure, t: ve.Timestamp.RealValue });
      break;
    }
    c.next();
  }
  c.reset(); c.hide();
}
function elementOf(n) { return n && n.g && n.g.getSVGGElement ? n.g.getSVGGElement() : null; }
/** The notehead's box when there is one (a stem or flag shouldn't pull a tap towards a neighbour). */
function boxOf(el) { var head = el.querySelector(".vf-notehead"); return (head || el).getBoundingClientRect(); }
function paint(el, color) {
  if (!el) return;
  var parts = el.querySelectorAll("path, ellipse, rect");
  for (var i = 0; i < parts.length; i++) {
    if (color) { parts[i].setAttribute("data-old-fill", parts[i].getAttribute("fill") || ""); parts[i].setAttribute("fill", color); }
    else { var f = parts[i].getAttribute("data-old-fill"); if (f) parts[i].setAttribute("fill", f); else parts[i].removeAttribute("fill"); }
  }
}
function highlight(m, onset, staffIndex, showNotes) {
  selectedMeasure = m; selectedOnset = onset; selectedStaff = staffIndex; selectedNotes = showNotes;
  if (coloredBar) { coloredBar.classList.remove("sw-selected-bar"); coloredBar = null; }
  if (colored) { paint(colored, null); colored = null; }
  for (var i = 0; i < notes.length; i++) {
    if (showNotes && notes[i].m === m && Math.abs(notes[i].t - onset) < 1e-6) { colored = elementOf(notes[i]); paint(colored, "#1E88E5"); return; }
  }
  // An empty measure (or one without a note at the barline) still has a visible start.
  var staff = osmd && osmd.GraphicSheet && osmd.GraphicSheet.MeasureList[m];
  if (staff && staff[staffIndex]) {
    coloredBar = staff[staffIndex].getSVGGElement();
    if (coloredBar) coloredBar.classList.add("sw-selected-bar");
  }
}
document.addEventListener("click", function (ev) {
  if (!osmd || !osmd.GraphicSheet) return;
  var best = null, bestD = Infinity;
  for (var i = 0; i < notes.length; i++) {
    var el = elementOf(notes[i]); if (!el) continue;
    var r = boxOf(el);
    var dx = ev.clientX - (r.left + r.width / 2), dy = ev.clientY - (r.top + r.height / 2);
    var d = dx * dx + dy * dy;
    if (d < bestD) { bestD = d; best = notes[i]; }
  }
  if (editing) {
    if (best) Stillwater.select(best.m, best.t);
    return;
  }
  if (best) {
    var head = boxOf(elementOf(best));
    if (ev.clientX >= head.left - 4 && ev.clientX <= head.right + 4 &&
        ev.clientY >= head.top - 4 && ev.clientY <= head.bottom + 4) {
      Stillwater.pick(best.m, best.t);
      return;
    }
  }
  // OSMD gives each rendered staff measure its written measure index, including after a line break.
  var measures = osmd.GraphicSheet.MeasureList;
  for (var m = 0; m < measures.length; m++) {
    for (var staff = 0; staff < measures[m].length; staff++) {
      var measure = measures[m][staff], group = measure && measure.getSVGGElement();
      if (!group) continue;
      var r = group.getBoundingClientRect();
      if (ev.clientX >= r.left && ev.clientX <= r.right && ev.clientY >= r.top && ev.clientY <= r.bottom) {
        Stillwater.pick(measure.parentSourceMeasure.measureListIndex, 0);
        return;
      }
    }
  }
});
</script></body></html>"""

/** The header: always carries a visible Back, which asks about unsaved edits first. */
@Composable
internal fun ScoreTopBar(
    title: String, loaded: Boolean, editing: Boolean,
    onBack: () -> Unit, onSettings: () -> Unit, onToggleEdit: (Boolean) -> Unit, onOpenExternally: () -> Unit,
    onMidi: () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
        if (loaded) {
            IconButton(onClick = onMidi) { Icon(Icons.Rounded.Piano, "Convert to MIDI") }
            IconButton(onClick = onSettings) { Icon(Icons.Rounded.Tune, "Score settings") }
            IconToggleButton(checked = editing, onCheckedChange = onToggleEdit) {
                Icon(if (editing) Icons.Rounded.EditOff else Icons.Rounded.Edit, if (editing) "Stop editing" else "Edit")
            }
        }
        IconButton(onClick = onOpenExternally) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open with another app") }
    }
}
