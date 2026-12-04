package app.stillwater.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.ui.score.ScoreWebView

/**
 * The rendered MusicXML view of a play-along (#75): the same session keeps playing, so switching here from the
 * original page (and back) neither restarts the audio nor loses the place. The sounding note is highlighted; with
 * nothing playing, the chosen start is. A tap on a note chooses its onset while paused or stopped. Editing stays in the score
 * viewer (Open with › the MusicXML file), so the original page never becomes an editable rendering.
 */
@Composable
internal fun MusicXmlPane(playAlong: PlayAlongView) {
    val start by playAlong.session.start.collectAsStateWithLifecycle()
    val step by playAlong.step
    val settings by playAlong.session.settings.collectAsStateWithLifecycle()
    val voice = settings.voice
    val staff = remember(playAlong, voice) { playAlong.session.renderedStaffIndex(voice) }
    var status by remember(playAlong) { mutableStateOf<String?>("Loading…") }
    Box(Modifier.fillMaxSize().background(Color.White /* paper behind the engraving */)) {
        ScoreWebView(
            xml = playAlong.session.linked.xml,
            selected = step?.let { it.measure to it.onset } ?: playAlong.chosen.value ?: (start to 0.0),
            editing = false, revision = 0,
            targetStaff = staff,
            highlightNotes = playAlong.session.tracksReferenceNotes(voice),
            onSelect = { _, _ -> },
            onPick = playAlong.choosePosition,
            onStatus = { status = it },
        )
        status?.let { Text(it, Modifier.align(Alignment.Center), color = Color.DarkGray /* on the white paper */) }
    }
}
