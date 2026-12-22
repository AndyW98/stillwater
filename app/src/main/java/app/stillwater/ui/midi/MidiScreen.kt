package app.stillwater.ui.midi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.stillwater.midi.MIDI_PERCUSSION_CHANNEL
import app.stillwater.midi.MidiDivision
import app.stillwater.midi.MidiEvent
import app.stillwater.midi.MidiFile
import app.stillwater.midi.MidiFormat
import app.stillwater.midi.MidiFormatException
import app.stillwater.midi.MidiParser
import app.stillwater.midi.MidiSummary
import app.stillwater.midi.MidiTrackSummary
import app.stillwater.midi.summary
import app.stillwater.source.OpenTarget
import app.stillwater.source.SourceId
import app.stillwater.ui.ShareFiles
import app.stillwater.ui.appContainer
import app.stillwater.ui.components.formatDuration
import app.stillwater.ui.concerts.ConcertSetlist
import app.stillwater.ui.openExternally
import app.stillwater.ui.readFrom
import app.stillwater.ui.reader.ConcertModeWindow
import app.stillwater.ui.reader.DownloadAction
import app.stillwater.ui.reader.PageTurn
import app.stillwater.ui.reader.ReaderFrame
import app.stillwater.ui.reader.pageTurnKeys
import app.stillwater.ui.theme.LocalSwPalette
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private sealed interface MidiState {
    data object Loading : MidiState
    data class Error(val message: String) : MidiState
    data class Ready(val file: MidiFile, val summary: MidiSummary) : MidiState
}

/** One MIDI file: its facts and tracks (#99), its piano roll (#100), and the controls to play it (#101). */
@Composable
fun MidiScreen(
    source: SourceId,
    fileId: String,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    onDownload: (() -> Unit)? = null,
    /** Playing a concert (#103): Concert Mode, with the piece controls. Nothing sounds until Play is tapped. */
    setlist: ConcertSetlist? = null,
    /** Opens the score a MIDI file was made from (#102), where the MIDI is one of its views. */
    onOpenScore: ((String) -> Unit)? = null,
) {
    val container = appContainer()
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    val state by produceState<MidiState>(MidiState.Loading, source, fileId) {
        value = try {
            val opened = container.sources.source(source)?.open(fileId) as? OpenTarget.Midi
            title = opened?.title.orEmpty()
            if (opened == null) MidiState.Error("This MIDI file is not available")
            else readFrom(context, container.http, opened.uri) { MidiParser.read(it).let { f -> MidiState.Ready(f, f.summary()) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: MidiFormatException) {
            MidiState.Error(e.message!!)
        } catch (_: Exception) {
            MidiState.Error("Couldn't read this MIDI file")
        }
    }
    val scoreId by produceState<String?>(null, source, fileId) {
        value = if (source == SourceId.ThisDevice) container.localLibrary.scoreOfMidi(fileId) else null
    }
    val actions: @Composable () -> Unit = {
        scoreId?.let { id -> if (onOpenScore != null) TextButton(onClick = { onOpenScore(id) }) { Text("Open score") } }
        if (source is SourceId.Peer && onDownload != null) DownloadAction(source, fileId, onDownload)
        if (source == SourceId.ThisDevice) {
            fun withFile(use: (OpenTarget.External) -> Unit) {
                scope.launch { midiTarget(context, container, fileId)?.let(use) ?: onMessage("This file isn't available") }
            }
            val save = rememberMidiSaver { error -> onMessage(error ?: "Saved a copy") }
            IconButton(onClick = {
                withFile { if (!ShareFiles.start(context, listOf(it))) onMessage("No app on this device can take this file") }
            }) { Icon(Icons.Rounded.Share, "Share") }
            IconButton(onClick = { withFile { save(fileId, it.title) } }) { Icon(Icons.Rounded.SaveAlt, "Save a copy") }
            IconButton(onClick = {
                withFile { if (!openExternally(context, it)) onMessage("No app on this device can open this file") }
            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open with another app") }
        }
    }
    val content: @Composable () -> Unit = {
        when (val s = state) {
            MidiState.Loading -> Centered { CircularProgressIndicator() }
            is MidiState.Error -> Centered { Text(s.message, color = Sw.TextDim) }
            is MidiState.Ready -> Column {
                val playback = if (s.summary.noteCount > 0) rememberMidiPlayback(s.file, onMessage) else null
                Box(Modifier.weight(1f)) {
                    // On stage only the roll; the facts and tracks are for practising.
                    if (setlist != null && playback != null) PianoRollView(s.file, s.summary, playback, remember(s.file) { ShownTracks() })
                    else MidiPane(s.file, s.summary, playback)
                }
                if (playback != null) MidiPlayBar(playback, s.summary, staysOn = setlist != null)
            }
        }
    }
    if (setlist == null) ReaderFrame(title, null, onBack, actions) { content() }
    else ConcertMidi(title, setlist, content)
}

/**
 * A MIDI piece of a concert (#103) in Concert Mode. It has no pages: a forward turn plays the next piece, also when
 * the file can't be read, and a backward one stays, as on page one of a PDF. The pedal never starts or pauses the
 * music, and leaving the piece stops it.
 */
@Composable
private fun ConcertMidi(title: String, setlist: ConcertSetlist, content: @Composable () -> Unit) {
    val prefs by appContainer().playerPrefs.value.collectAsStateWithLifecycle()
    var controls by rememberSaveable { mutableStateOf(false) }
    BackHandler { if (controls) controls = false else setlist.onEnd() }
    ConcertModeWindow(true)
    ReaderFrame(
        title = title, pageLabel = null, onBack = setlist.onEnd, concert = true,
        concertControlsShown = controls, onShowConcertControls = { controls = true },
        onHideConcertControls = { controls = false }, onExitConcert = setlist.onEnd, setlist = setlist,
    ) {
        // Around the play bar too, so the pedal still works after a button there was used. The roll and its buttons
        // start below the exit and the piece controls.
        Box(
            Modifier.fillMaxSize().pageTurnKeys(prefs.swapPageTurn) { turn -> setlist.onEdgeTurn(turn == PageTurn.NEXT, 0, 1) }
                .padding(top = 52.dp),
        ) { content() }
    }
}

/**
 * What a MIDI file holds: its piano roll (#100) beside its facts and tracks, or one at a time on a narrow screen.
 * The roll follows and moves [playback]. A file without notes has no roll, and no [playback].
 */
@Composable
internal fun MidiPane(file: MidiFile, summary: MidiSummary, playback: MidiPlayback?) {
    if (playback == null) return MidiOverview(file, summary, null)
    val tracks = remember(file) { ShownTracks() }
    BoxWithConstraints {
        if (maxWidth >= 840.dp) Row {
            Box(Modifier.width(340.dp)) { MidiOverview(file, summary, tracks) }
            Box(Modifier.weight(1f)) { PianoRollView(file, summary, playback, tracks) }
        } else Column {
            var roll by rememberSaveable { mutableStateOf(true) }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                listOf(true to "Piano roll", false to "Tracks").forEachIndexed { i, (choice, label) ->
                    SegmentedButton(roll == choice, { roll = choice }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            if (roll) PianoRollView(file, summary, playback, tracks) else MidiOverview(file, summary, tracks)
        }
    }
}

/** Which tracks the roll leaves out. They still play. */
@Stable
internal class ShownTracks {
    var hidden by mutableStateOf(emptySet<Int>())
        private set

    fun toggle(track: Int) { hidden = if (track in hidden) hidden - track else hidden + track }
}

/** The facts and tracks. With [shown], each track has its colour in the roll and a button to leave it out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MidiOverview(file: MidiFile, summary: MidiSummary, shown: ShownTracks?) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (file.format == MidiFormat.INDEPENDENT) item {
                Notice("This file holds ${count(file.tracks.size, "separate pattern")}, not one piece. Each has its own length and timing.")
            } else item {
                FlowRow(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    facts(file, summary).forEach { (label, value) ->
                        Column {
                            Text(label, color = Sw.TextMuted, style = MaterialTheme.typography.labelMedium)
                            Text(value, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
            items(file.warnings) { Notice(it) }
            items(summary.tracks, key = { it.index }) { track ->
                val name = track.name ?: "Track ${track.index + 1}"
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Sw.Card).padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val hidden = shown != null && track.index in shown.hidden
                    if (shown != null && track.noteCount > 0) {
                        val color = trackColor(LocalSwPalette.current, track.index)
                        Box(Modifier.padding(end = 12.dp).size(12.dp).clip(CircleShape).background(if (hidden) Sw.Hairline else color))
                    }
                    Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = MaterialTheme.typography.titleSmall)
                        Text(trackLine(track), color = Sw.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    // Independent patterns are shown one at a time, chosen on the play bar.
                    if (shown != null && track.noteCount > 0 && file.format != MidiFormat.INDEPENDENT) {
                        IconButton(onClick = { shown.toggle(track.index) }) {
                            Icon(
                                if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                "${if (hidden) "Show" else "Hide"} $name in the piano roll", tint = Sw.TextDim,
                            )
                        }
                    } else Box(Modifier.size(16.dp))
                }
            }
            item { Box(Modifier.padding(bottom = 16.dp)) }
        }
    }
}

@Composable
private fun Notice(text: String) = Text(
    text, color = Sw.TextDim, style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Sw.CardHigh).padding(horizontal = 16.dp, vertical = 10.dp),
)

@Composable
private fun Centered(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

private fun facts(file: MidiFile, s: MidiSummary): List<Pair<String, String>> = listOfNotNull(
    "Length" to (formatDuration(s.durationMs) ?: "0:00"),
    "Tempo" to when (val d = file.division) {
        is MidiDivision.Ppq -> startAndChanges(s.tempos) { bpm(it) } ?: "120 bpm (not set in the file)"
        // Tempo events don't move notes in a file timed by the clock.
        is MidiDivision.Smpte -> "Fixed clock time, ${if (d.framesPerSecond == 29) "29.97" else d.framesPerSecond} frames per second"
    },
    startAndChanges(s.meters) { "${it.numerator}/${it.denominator}" }?.let { "Meter" to it },
    startAndChanges(s.keys) { keyName(it.fifths, it.minor) }?.let { "Key" to it },
    "Notes" to "%,d".format(Locale.ROOT, s.noteCount),
)

/** The first value, and how often it changes after that. Null when there is none. */
private fun <T : MidiEvent> startAndChanges(events: List<T>, label: (T) -> String): String? {
    if (events.isEmpty()) return null
    // Of several at one position only the last counts, and repeating a value changes nothing.
    val values = events.groupBy { it.tick }.toSortedMap().values.map { label(it.last()) }
    val changes = values.zipWithNext().count { (a, b) -> a != b }
    return if (changes == 0) values.first() else "${values.first()} at the start, ${count(changes, "change")}"
}

private fun bpm(tempo: MidiEvent.Tempo): String = "%.1f".format(Locale.ROOT, tempo.bpm).removeSuffix(".0") + " bpm"

private fun trackLine(t: MidiTrackSummary): String {
    if (t.noteCount == 0) return "No notes"
    val channels = (if (t.channels.size == 1) "Channel " else "Channels ") + t.channels.joinToString { "${it + 1}" }
    // Drum keys name instruments, not pitches.
    val range = if (MIDI_PERCUSSION_CHANNEL in t.channels) null else {
        val (low, high) = noteName(t.lowestKey!!) to noteName(t.highestKey!!)
        if (low == high) low else "$low to $high"
    }
    return listOfNotNull(
        channels, t.instruments.joinToString().ifEmpty { null }, count(t.noteCount, "note"), range, formatDuration(t.durationMs),
    ).joinToString(" · ")
}

private fun count(n: Int, noun: String) = "%,d %s".format(Locale.ROOT, n, if (n == 1) noun else "${noun}s")

/** Middle C (60) is C4. */
internal fun noteName(key: Int): String =
    listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")[key % 12] + (key / 12 - 1)

internal fun keyName(fifths: Int, minor: Boolean): String {
    val circle = listOf("C♭", "G♭", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯", "G♯", "D♯", "A♯")
    return if (minor) "${circle[fifths + 10]} minor" else "${circle[fifths + 7]} major"
}
