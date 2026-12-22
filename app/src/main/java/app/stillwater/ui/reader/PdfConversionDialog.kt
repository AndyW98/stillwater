package app.stillwater.ui.reader

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.stillwater.AppContainer
import app.stillwater.conversions.ConversionItem
import app.stillwater.conversions.RetryResult
import app.stillwater.score.CurrentScoreConversion
import app.stillwater.score.ScoreConversionStatus
import app.stillwater.score.ScoreProcessing
import app.stillwater.score.ScoreProvenance
import app.stillwater.score.approvedForScores
import app.stillwater.score.toScoreStatus
import app.stillwater.ui.appContainer
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Asks to show notifications, once a conversion is queued and if that isn't allowed yet. */
@Composable
internal fun rememberNotificationPrompt(): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * [BackgroundScoreDialog] for the library PDF [fileId], wired to the conversion queue. The reader and Music details
 * (converting an older score again, #120) both use it, so both ask for the same approval before sending pages.
 */
@Composable
internal fun PdfConversionDialog(
    container: AppContainer,
    fileId: String,
    title: String,
    pageCount: Int,
    currentPage: Int,
    conversion: CurrentScoreConversion?,
    onDismiss: () -> Unit,
    onQueued: () -> Unit,
    onOpenFile: ((String) -> Unit)?,
    again: ConvertAgain? = null,
) {
    val scope = rememberCoroutineScope()
    BackgroundScoreDialog(
        pageCount, currentPage, conversion,
        findConnection = container.scoreConversions::connection,
        enqueue = { start, count, connection ->
            val retryOf = (conversion?.status as? ScoreConversionStatus.Failed)?.journalId
            container.conversions.convertScore(
                ConversionItem(fileId, title, start, count), connection.approvedForScores(), retryOf?.toString(),
            )
        },
        saveDraft = { journal ->
            val saved = container.conversions.saveDraft(fileId, journal.toString())
            check(saved is RetryResult.Queued) { "The saved draft is no longer available." }
        },
        cancel = { id -> scope.launch { container.conversions.cancel(id.toString()) } },
        onDismiss = onDismiss, onQueued = onQueued, onOpenFile = onOpenFile, again = again,
    )
}

/** Converting a score that already has a MusicXML: starts from the pages used [before], when they are known. */
internal data class ConvertAgain(val before: ScoreProvenance?)

/** Music details' **Convert again…** for the score [processing] describes. Nothing is sent before the person confirms. */
@Composable
internal fun ConvertAgainDialog(processing: ScoreProcessing, onDismiss: () -> Unit, onOpenFile: (String) -> Unit) {
    val container = appContainer()
    val sourceId = processing.sourceId ?: return
    val source by remember(sourceId) { container.localLibrary.video(sourceId) }.collectAsStateWithLifecycle(initialValue = null)
    val conversion by remember(sourceId) {
        container.conversions.latest(sourceId).map { CurrentScoreConversion(it?.toScoreStatus()) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val askForNotifications = rememberNotificationPrompt()
    val pdf = source ?: return
    val before = processing.provenance
    PdfConversionDialog(
        container, sourceId, pdf.title, pdf.pdf?.pageCount ?: 0,
        // The page converted before, or for an unknown one the page the reader was left on.
        currentPage = before?.takeIf { it.pageCount == 1 }?.startPage ?: pdf.pdf?.lastPage ?: 0,
        conversion = conversion, onDismiss = onDismiss,
        onQueued = {
            onDismiss()
            askForNotifications()
        },
        onOpenFile = onOpenFile, again = ConvertAgain(before),
    )
}
