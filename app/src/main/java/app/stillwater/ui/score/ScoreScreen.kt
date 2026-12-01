package app.stillwater.ui.score

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.stillwater.score.ScoreEditor
import app.stillwater.source.OpenTarget
import app.stillwater.source.SourceId
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.ProgressButton
import app.stillwater.ui.openExternally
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
fun ScoreScreen(fileId: String, onBack: () -> Unit, onMessage: (String) -> Unit, handleSystemBack: Boolean = true) {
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
    // Bumped after every edit so the screen redraws from the (non-observable) editor.
    var revision by remember { mutableIntStateOf(0) }

    LaunchedEffect(fileId) {
        val versions = container.localVersions.scores
        val latest = versions.observe(fileId).first().filter { it.local && it.available }.maxByOrNull { it.createdAt }
        val text = withContext(Dispatchers.IO) {
            val file = container.localLibrary.get(fileId) ?: return@withContext null
            title = file.title
            runCatching {
                latest?.let { versions.read(it) } ?: run {
                    val (path, uri) = container.localLibrary.mediaFileOrUri(file)
                    path?.readText() ?: uri?.let { u ->
                        context.contentResolver.openInputStream(android.net.Uri.parse(u))?.use { it.readBytes().decodeToString() }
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

    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (dirty) confirmLeave = true else onBack() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            if (editor != null) {
                IconToggleButton(checked = editing, onCheckedChange = { on ->
                    editing = on
                    if (!on) { editor?.select(null); revision++ }
                }) { Icon(if (editing) Icons.Rounded.EditOff else Icons.Rounded.Edit, if (editing) "Stop editing" else "Edit") }
            }
            IconButton(onClick = {
                scope.launch {
                    val target = container.sources.source(SourceId.ThisDevice)?.shareTarget(fileId)
                    if (target == null || !openExternally(context, target)) onMessage("No app on this device can open this file")
                }
            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open with another app") }
        }
        editor?.let { e ->
            if (editing) EditToolbar(e, revision, saving, onChanged = { revision++ }, onSave = { save() })
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.White /* paper behind the engraving */)) {
            editor?.let { e ->
                val sel = e.selectedNote()
                ScoreWebView(e.xml, sel?.let { it.measure to it.onset }, editing, revision,
                    onSelect = { m, onset -> if (e.selectAt(m, onset)) revision++ }) { error -> status = error }
            }
            status?.let { Text(it, Modifier.align(Alignment.Center), color = Color.DarkGray) }
        }
    }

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

/** Note editing buttons and what's selected; [revision] makes it read the editor afresh. */
@Composable
private fun EditToolbar(e: ScoreEditor, revision: Int, saving: Boolean, onChanged: () -> Unit, onSave: () -> Unit) {
    @Suppress("UNUSED_EXPRESSION") revision
    val note = e.selectedNote()
    val problems = e.problems()
    fun act(block: () -> Unit) { block(); onChanged() }
    Column(Modifier.fillMaxWidth().background(Sw.Card).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            note?.let { n ->
                val pitch = if (n.isRest) "Rest" else "${n.step}${ACC[n.alter].orEmpty()}${n.octave}"
                "Note ${n.index + 1} · measure ${n.measure + 1} · $pitch · ${n.type ?: "?"}${".".repeat(n.dots)}"
            } ?: "Tap a note to select it.",
            style = MaterialTheme.typography.bodySmall, color = Sw.TextDim,
        )
        val enabled = note != null
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = enabled && !note!!.isRest, onClick = { act { e.stepPitch(1) } }) { Text("↑") }
            TextButton(enabled = enabled && !note!!.isRest, onClick = { act { e.stepPitch(-1) } }) { Text("↓") }
            TextButton(enabled = enabled && !note!!.isRest, onClick = { act { e.setAccidental(if (note!!.alter == 1) null else 1) } }) { Text("♯") }
            TextButton(enabled = enabled && !note!!.isRest, onClick = { act { e.setAccidental(if (note!!.alter == -1) null else -1) } }) { Text("♭") }
            TextButton(enabled = enabled && !note!!.isRest, onClick = { act { e.setAccidental(0) } }) { Text("♮") }
            LENGTHS.forEach { (type, label) ->
                TextButton(enabled = enabled, onClick = { act { e.setLength(type, 0) } }) { Text(label) }
            }
            TextButton(enabled = enabled && note!!.type != null, onClick = {
                act { e.setLength(note!!.type!!, if (note.dots == 0) 1 else 0) }
            }) { Text("Dot") }
            TextButton(enabled = enabled, onClick = { act { e.toggleRest() } }) { Text(if (note?.isRest == true) "Note" else "Rest") }
            TextButton(enabled = enabled, onClick = { act { e.insertAfter() } }) { Text("Insert") }
            TextButton(enabled = enabled, onClick = { act { e.delete() } }) { Text("Delete", color = Sw.Danger) }
            IconButton(enabled = e.canUndo, onClick = { act { e.undo() } }) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
            IconButton(enabled = e.canRedo, onClick = { act { e.redo() } }) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo") }
            ProgressButton(label = "Save version", running = saving, runningLabel = "Saving…", enabled = e.isDirty, onClick = onSave)
        }
        problems.firstOrNull()?.let {
            Text(it + if (problems.size > 1) " (and ${problems.size - 1} more)" else "", style = MaterialTheme.typography.bodySmall, color = Sw.Danger)
        }
    }
}

private val ACC = mapOf(2 to "𝄪", 1 to "♯", -1 to "♭", -2 to "𝄫")
private val LENGTHS = listOf("whole" to "1", "half" to "½", "quarter" to "¼", "eighth" to "⅛", "16th" to "1/16")

/**
 * The OSMD page. [xml] is drawn whenever it changes; [selected] is highlighted; with [editing] on, a tap selects the
 * nearest note ([onSelect] gets its index in [app.stillwater.score.MusicXmlScore.notes] order). [onStatus] gets null
 * once drawn, or an error message.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ScoreWebView(
    xml: String, selected: Pair<Int, Double>?, editing: Boolean, revision: Int,
    onSelect: (measure: Int, onset: Double) -> Unit, onStatus: (String?) -> Unit,
) {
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
                web.evaluateJavascript("show(${JSONObject.quote(xml)}, $m, $onset)", null)
            } else {
                web.evaluateJavascript("highlight($m, $onset)", null)
            }
        },
    )
}

/** Called from the page: drawing done (empty) or failed (the error); a note tapped while editing, by position. */
private class ScoreBridge(private val onDone: (String) -> Unit, private val onSelect: (Int, Double) -> Unit) {
    @JavascriptInterface fun done(error: String) = onDone(error)
    @JavascriptInterface fun select(measure: Int, onset: Double) = onSelect(measure, onset)
}

private const val BASE_URL = "file:///android_asset/osmd/"

/**
 * The viewer page. Notes are indexed by walking OSMD's cursor and keeping, at each step, the first note of voice 1
 * that isn't a grace note: the same order as [app.stillwater.score.MusicXmlScore.notes] for single-staff parts.
 */
internal fun scorePage(): String = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;background:#fff}#score{padding:8px}</style>
<script src="opensheetmusicdisplay.min.js"></script></head>
<body><div id="score"></div><script>
// Each drawn note of voice 1 with its measure (0-based) and onset in whole notes within that measure: the same
// position the editing model gives each note, so a tap never selects by counting.
var osmd = null, notes = [], editing = false, colored = null;
function setEditing(on) { editing = on; }
function show(xml, m, onset) {
  try {
    if (!osmd) osmd = new opensheetmusicdisplay.OpenSheetMusicDisplay("score", {autoResize: true, backend: "svg", drawTitle: true});
    osmd.load(xml).then(function () { osmd.render(); indexNotes(); colored = null; highlight(m, onset); Stillwater.done(""); },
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
function highlight(m, onset) {
  if (colored) { paint(colored, null); colored = null; }
  for (var i = 0; i < notes.length; i++) {
    if (notes[i].m === m && Math.abs(notes[i].t - onset) < 1e-6) { colored = elementOf(notes[i]); paint(colored, "#1E88E5"); return; }
  }
}
document.addEventListener("click", function (ev) {
  if (!editing || !notes.length) return;
  var best = null, bestD = Infinity;
  for (var i = 0; i < notes.length; i++) {
    var el = elementOf(notes[i]); if (!el) continue;
    var r = boxOf(el);
    var dx = ev.clientX - (r.left + r.width / 2), dy = ev.clientY - (r.top + r.height / 2);
    var d = dx * dx + dy * dy;
    if (d < bestD) { bestD = d; best = notes[i]; }
  }
  if (best) Stillwater.select(best.m, best.t);
});
</script></body></html>"""
