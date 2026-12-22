package app.stillwater.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stillwater.score.ScoreConversionStatus

/** Whether the MusicXML converted from this PDF has been looked for, and found (#123). */
internal enum class ScoreLink { RESOLVING, LINKED, NONE }

/** The one MusicXML action the PDF reader always shows outside Concert Mode (#123). */
internal sealed interface MusicXmlAction {
    /** Nothing to offer: Concert Mode, or no converted score and no way to convert one. */
    data object Hidden : MusicXmlAction

    /** The link is still being looked for; shown disabled rather than missing. */
    data object Resolving : MusicXmlAction

    /** A converted score exists: choose between the page, its MusicXML and its MIDI (#102). */
    data class Choose(val view: ScoreView) : MusicXmlAction

    /** No converted score yet, but converting is available. */
    data object Convert : MusicXmlAction

    /** A conversion is queued, running or stopped; [label] says which. Opens the conversion dialog. */
    data class Converting(val label: String) : MusicXmlAction
}

/**
 * Decides the persistent MusicXML action. Only Concert Mode, the link, conversion availability and the conversion
 * status matter: the play bar being shown, playback state and drawing never hide it.
 */
internal fun musicXmlAction(
    concert: Boolean,
    link: ScoreLink,
    canConvert: Boolean,
    conversion: ScoreConversionStatus?,
    view: ScoreView,
): MusicXmlAction = when {
    concert -> MusicXmlAction.Hidden
    link == ScoreLink.LINKED -> MusicXmlAction.Choose(view)
    link == ScoreLink.RESOLVING -> MusicXmlAction.Resolving
    !canConvert -> MusicXmlAction.Hidden
    conversion == null || conversion is ScoreConversionStatus.Complete -> MusicXmlAction.Convert
    else -> MusicXmlAction.Converting(conversion.label())
}

/** What the action's button says; null when it isn't a button. */
internal fun MusicXmlAction.text(): String? = when (this) {
    MusicXmlAction.Hidden, is MusicXmlAction.Choose -> null
    MusicXmlAction.Resolving -> "Finding MusicXML…"
    MusicXmlAction.Convert -> "Convert to MusicXML"
    is MusicXmlAction.Converting -> label
}

/** The view chooser or the one button; nothing when [action] is hidden. [enabled] is false until the pages are ready. */
@Composable
internal fun MusicXmlActionRow(
    action: MusicXmlAction, enabled: Boolean, views: List<ScoreView> = ScoreView.entries, onView: (ScoreView) -> Unit = {}, onClick: () -> Unit,
) {
    if (action == MusicXmlAction.Hidden) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center) {
        if (action is MusicXmlAction.Choose) ScoreViewChooser(action.view, onView, views = views, enabled = enabled)
        else action.text()?.let { text -> OutlinedButton(onClick = onClick, enabled = enabled && action != MusicXmlAction.Resolving) { Text(text) } }
    }
}
