package app.stillwater.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.score.ProcessingStatus
import app.stillwater.score.ScorePipeline
import app.stillwater.score.ScoreProcessing
import app.stillwater.ui.appContainer
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.flow.flowOf

/** Whether a score can be converted again from here, and why not. */
internal enum class Reconversion { AVAILABLE, AI_OFF, ORIGINAL_MISSING, NOT_A_PDF }

internal fun reconversion(processing: ScoreProcessing, sourceKind: FileKind?, sourceReady: Boolean, aiOn: Boolean): Reconversion = when {
    processing.sourceId == null || sourceKind == null || !sourceReady -> Reconversion.ORIGINAL_MISSING
    sourceKind != FileKind.PDF -> Reconversion.NOT_A_PDF
    !aiOn -> Reconversion.AI_OFF
    else -> Reconversion.AVAILABLE
}

/** [ScoreProcessingSection] for a library score: looks up its original and whether it can be converted again. */
@Composable
internal fun ScoreConversionDetails(processing: ScoreProcessing, onConvertAgain: () -> Unit) {
    val container = appContainer()
    val source by remember(processing.sourceId) {
        processing.sourceId?.let(container.localLibrary::video) ?: flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    val aiOn by container.aiSettings.enabled.collectAsStateWithLifecycle()
    // Wait for the original's row, so "missing" never flashes up while it loads.
    if (processing.sourceId != null && source == null) return
    ScoreProcessingSection(
        processing, reconversion(processing, source?.kind, source?.status == IngestStatus.READY, aiOn), onConvertAgain,
    )
}

/** How the selected score's MusicXML was made, and whether converting it again is worthwhile (#120). */
@Composable
internal fun ScoreProcessingSection(
    processing: ScoreProcessing,
    reconversion: Reconversion,
    onConvertAgain: () -> Unit,
    changes: List<ScorePipeline.Change> = ScorePipeline.CHANGES,
) {
    val made = processing.provenance
    val reasons = ScorePipeline.reasons(made, changes)
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("MusicXML conversion", style = MaterialTheme.typography.titleMedium)
        Text(processing.status.label(), color = if (processing.status == ProcessingStatus.RECOMMENDED) Sw.Accent else Sw.Text)
        val explanation = when (processing.status) {
            ProcessingStatus.CURRENT -> null
            ProcessingStatus.COMPATIBLE -> "Made by an earlier version. Everything in Stillwater still works with it."
            ProcessingStatus.RECOMMENDED -> "Converting again may add: ${reasons.joinToString("; ")}."
            ProcessingStatus.UNKNOWN ->
                "This score was converted before Stillwater kept track. It may be fine as it is."
        }
        explanation?.let { Small(it) }
        if (made != null) {
            Small(listOfNotNull(made.appVersion?.let { "Converted with Stillwater $it" }, made.model).joinToString(" · "))
            Small("Conversion version ${made.pipelineVersion}. The current one is ${ScorePipeline.version(changes)}.")
        }
        if (processing.status == ProcessingStatus.CURRENT) return@Column
        when (reconversion) {
            Reconversion.AVAILABLE -> OutlinedButton(onConvertAgain) { Text("Convert again…") }
            // Only worth mentioning when there is a reason to convert again.
            Reconversion.AI_OFF -> if (processing.status == ProcessingStatus.RECOMMENDED) {
                Small("Converting again needs the AI assistant, which is off.")
            }
            Reconversion.ORIGINAL_MISSING -> Small("The original isn't in your library, so this can't be converted again.")
            Reconversion.NOT_A_PDF -> Small("To convert this again, add the photo again from Add › Sheet music to MusicXML.")
        }
    }
}

internal fun ProcessingStatus.label(): String = when (this) {
    ProcessingStatus.CURRENT -> "Up to date"
    ProcessingStatus.COMPATIBLE -> "Older, still compatible"
    ProcessingStatus.RECOMMENDED -> "Update available"
    ProcessingStatus.UNKNOWN -> "Conversion version unknown"
}

@Composable
private fun Small(text: String) {
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = Sw.TextDim)
}
