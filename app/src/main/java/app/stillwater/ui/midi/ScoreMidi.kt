package app.stillwater.ui.midi

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.stillwater.AppContainer
import app.stillwater.conversions.ConversionKind
import app.stillwater.midi.MidiFile
import app.stillwater.midi.MidiFormatException
import app.stillwater.midi.MidiParser
import app.stillwater.midi.MidiScoreMap
import app.stillwater.midi.MidiSummary
import app.stillwater.midi.ScoreToMidiException
import app.stillwater.midi.summary
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PlayedBars
import app.stillwater.source.OpenTarget
import app.stillwater.source.SourceId
import app.stillwater.synth.PerformancePlayer
import app.stillwater.ui.appContainer
import app.stillwater.ui.readFrom
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** What is said in place of a highlight when the MIDI's place in the score isn't certain (#102). */
internal const val MIDI_PLACE_UNKNOWN =
    "This MIDI doesn't match the score as it is shown, so its place isn't marked in the other views."

/** A score's MIDI while it is one of the score's views (#102). */
internal sealed interface ScoreMidiState {
    data object Making : ScoreMidiState
    data class Failed(val message: String) : ScoreMidiState
    /** [map] is null when the MIDI isn't known to match the score: it plays, but its place isn't shown elsewhere. */
    class Ready(val file: MidiFile, val summary: MidiSummary, val map: MidiScoreMap?) : ScoreMidiState
}

/** The MIDI playing in place of the practice playback, for the views that follow it. */
internal class MidiFollower(val playback: MidiPlayback, val map: MidiScoreMap?) {
    private val player get() = playback.player
    /** Where it began, when the score had already moved on from its start. */
    private var enteredAt = 0L
    val playing: Boolean get() = player.state.value == PerformancePlayer.State.PLAYING

    /** The place in the written music, or null when it isn't known. */
    fun position(): Pair<Int, Double>? = map?.positionAt(player.positionMicros())

    /** The bars in played order and the one playing, for turning pages (#60); null when the place isn't known. */
    fun bars(): PlayedBars? {
        val loop = playback.loop?.let { l ->
            val end = playback.bars.getOrNull(l.last + 1) ?: playback.piece?.durationMicros ?: return@let null
            playback.bars[l.first] until end
        }
        return map?.barsAt(player.positionMicros(), loop)
    }

    /** Begins where the score was. */
    fun enter(measure: Int, onset: Double) {
        if (goTo(measure, onset)) enteredAt = player.positionMicros()
    }

    /** The place to carry on practising from, or null when the MIDI wasn't moved from where it began. */
    fun leavingAt(): Pair<Int, Double>? =
        player.positionMicros().takeIf { it != 0L && it != enteredAt }?.let { position() }

    /** Moves to a place in the written music. False when the MIDI never plays it, or its place isn't known. */
    fun goTo(measure: Int, onset: Double): Boolean {
        val at = map?.microsAt(measure, onset, near = player.positionMicros()) ?: return false
        playback.seek(at)
        return true
    }
}

/** A score's MIDI view and its transport. It outlives the view, so the music carries on in the others. */
internal class ScoreMidiView(
    val state: ScoreMidiState, val follower: MidiFollower?, val retry: () -> Unit,
) {
    val playing: Boolean get() = follower?.playing == true
}

/**
 * Gets the MIDI of the score [musicXmlId] while [open], making it first when the score or its transposition changed
 * since the last one: that is free, on this device and shared with "Convert to MIDI". [shown] is the score the other
 * views show, which the MIDI is checked against. [startAt] is where to begin, read once. Null while closed.
 */
@Composable
internal fun rememberScoreMidi(
    musicXmlId: String?, shown: MusicXmlScore?, open: Boolean, startAt: () -> Pair<Int, Double>?, onMessage: (String) -> Unit,
): ScoreMidiView? {
    if (!open || musicXmlId == null || shown == null) return null
    val container = appContainer()
    val context = LocalContext.current.applicationContext
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember(musicXmlId, shown) { mutableStateOf<ScoreMidiState>(ScoreMidiState.Making) }
    LaunchedEffect(musicXmlId, shown, attempt) {
        state = ScoreMidiState.Making
        state = loadScoreMidi(context, container, musicXmlId, shown)
    }
    val ready = state as? ScoreMidiState.Ready
    val playback = ready?.takeIf { it.summary.noteCount > 0 }?.let { rememberMidiPlayback(it.file, onMessage) }
    val follower = remember(playback, ready) { playback?.let { MidiFollower(it, ready?.map) } }
    // Begin where the score was, once the piece is laid out.
    LaunchedEffect(follower, playback?.piece) {
        if (follower == null || playback?.piece == null) return@LaunchedEffect
        startAt()?.let { (m, onset) -> if (m > 0 || onset > 0) follower.enter(m, onset) }
    }
    return ScoreMidiView(state, follower) { attempt++ }
}

private suspend fun loadScoreMidi(context: Context, container: AppContainer, musicXmlId: String, shown: MusicXmlScore): ScoreMidiState = try {
    val job = container.midiExports.request(musicXmlId)
    val made = container.conversions.latest(musicXmlId, ConversionKind.MIDI).filterNotNull()
        .map { if (it.id == job) midiExportState(null, it) else MidiExportState.Working }
        .first { it != MidiExportState.Working }
    when (made) {
        is MidiExportState.Failed -> ScoreMidiState.Failed(made.message)
        is MidiExportState.Ready -> {
            val target = container.sources.source(SourceId.ThisDevice)?.open(made.fileId) as? OpenTarget.Midi
            if (target == null) ScoreMidiState.Failed("The MIDI file is no longer in your library. Try again.")
            else {
                val file = readFrom(context, container.http, target.uri) { MidiParser.read(it) }
                withContext(Dispatchers.Default) {
                    ScoreMidiState.Ready(file, file.summary(), MidiScoreMap.verified(file, shown, container.transpositionStore.load(musicXmlId)))
                }
            }
        }
        MidiExportState.Working -> ScoreMidiState.Making
    }
} catch (e: CancellationException) {
    throw e
} catch (e: ScoreToMidiException) {
    ScoreMidiState.Failed(e.message!!)
} catch (e: MidiFormatException) {
    ScoreMidiState.Failed(e.message!!)
} catch (_: Exception) {
    ScoreMidiState.Failed("Stillwater couldn't make the MIDI. Try again.")
}

/** The MIDI view of a score, without its transport ([ScoreMidiBar]). */
@Composable
internal fun ScoreMidiPane(view: ScoreMidiView) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val s = view.state) {
            ScoreMidiState.Making -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text("Making the MIDI on this device…", color = Sw.TextDim)
            }
            is ScoreMidiState.Failed -> Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.message, color = Sw.TextDim)
                TextButton(onClick = view.retry) { Text("Try again") }
            }
            is ScoreMidiState.Ready -> MidiPane(s.file, s.summary, view.follower?.playback)
        }
    }
}

/** The MIDI's transport, in place of the practice bar while the MIDI is in use. [onClose] goes back to practising. */
@Composable
internal fun ScoreMidiBar(view: ScoreMidiView, onClose: () -> Unit) {
    val ready = view.state as? ScoreMidiState.Ready
    Column(Modifier.fillMaxWidth().background(Sw.Sidebar)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (ready != null && ready.map == null) MIDI_PLACE_UNKNOWN else "The score's MIDI",
                Modifier.weight(1f), color = Sw.TextDim, style = MaterialTheme.typography.bodySmall,
            )
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close the MIDI player") }
        }
        val playback = view.follower?.playback
        if (ready != null && playback != null) MidiPlayBar(playback, ready.summary)
    }
}
