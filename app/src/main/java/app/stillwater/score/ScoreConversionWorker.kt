package app.stillwater.score

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stillwater.MainActivity
import app.stillwater.StillwaterApp
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.ingest.AndroidPdfPages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/** Owns a local PDF renderer independently of the reader. Never automatically repeats a submitted conversion. */
class ScoreConversionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val sourceId = inputData.getString(SOURCE) ?: return@withContext Result.failure()
        val resumeId = inputData.getString(RESUME)?.let(UUID::fromString)
        val resultId = (resumeId ?: id).toString()
        // Items of a batch finish quietly: Downloads › Conversions shows them without a notification each (#122).
        val quiet = inputData.getBoolean(QUIET, false)
        val checkpoint = ScoreConversionCheckpoint(root(applicationContext), resumeId ?: id)
        val app = (applicationContext as StillwaterApp).container
        val library = app.localLibrary
        val source = library.get(sourceId)
            ?.takeIf { it.kind == FileKind.PDF && it.status == IngestStatus.READY }
            ?: return@withContext failure(checkpoint, "The original PDF is no longer available.")
        try {
            val saved = checkpoint.readDraft()
            if (library.get(resultId)?.status == IngestStatus.READY) {
                return@withContext complete(sourceId, resultId, saved, checkpoint, notify = app.aiClient.enabled && !quiet)
            }
            if (!app.aiClient.enabled) return@withContext failure(checkpoint, "Turn on AI before continuing.")

            // If Android refuses foreground execution, stop before sending any images.
            try {
                setForeground(foreground(sourceId))
            } catch (e: IllegalStateException) {
                // The next score of a batch can start while the app is in the background, where Android may refuse.
                // Nothing was sent, so the score waits and WorkManager tries again.
                if (quiet && !checkpoint.submitted()) return@withContext Result.retry()
                return@withContext failure(checkpoint, "Android could not start background conversion. Open the score and try again.")
            }
            var shownPercent = -1
            val draft = checkpoint.recoverOrConvert(saveOnly = resumeId != null) { beforeSubmit, requestId ->
                val connection = app.scoreConversions.approvedConnection(
                    checkNotNull(inputData.getString(CONNECTION)), checkNotNull(inputData.getString(FINGERPRINT)),
                )
                // Before the submission is recorded, so a later try isn't mistaken for a second charge.
                if (offline(connection)) throw NotSentException()
                val (path, uri) = library.mediaFileOrUri(source)
                val descriptor = path?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }
                    ?: uri?.let { applicationContext.contentResolver.openFileDescriptor(it.toUri(), "r") }
                    ?: throw AiProviderException("Stillwater could not read the original PDF.")
                AndroidPdfPages().open(descriptor).use { pdf ->
                    val start = inputData.getInt(START, -1)
                    val count = inputData.getInt(COUNT, 0)
                    if (start !in 0 until pdf.pageCount || count !in 1..pdf.pageCount - start) {
                        throw AiProviderException("The PDF's pages changed. Open it and select the pages again.")
                    }
                    app.scoreConversions.convertPdf(source.title, (start until start + count).toList(), connection, { page ->
                        pdf.renderPage(page, 2200)
                    }, { progress ->
                        val percent = (progress * 100).roundToInt().coerceIn(0, 100)
                        if (percent > shownPercent) {
                            shownPercent = percent
                            setProgressAsync(workDataOf(PROGRESS to percent))
                        }
                    }, beforeSubmit, requestId)
                }
            }
            setProgress(workDataOf(SAVING to true))
            library.addMusicXml(sourceId, draft.xml, "${source.title} (MusicXML)", source.folderId, resultId, draft.provenance)
            if (!app.scoreConversions.awaitReady(resultId)) {
                return@withContext failure(checkpoint, "The draft was read, but it could not be added to the library yet.")
            }
            complete(sourceId, resultId, draft, checkpoint, notify = app.aiClient.enabled && !quiet)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            failure(checkpoint, "Conversion stopped when AI became unavailable.")
        } catch (_: NotSentException) {
            // A score of a batch waits until the device is online again; a single one says so.
            if (quiet) Result.retry() else failure(checkpoint, "This device is offline. Nothing was sent.")
        } catch (e: InterruptedScoreConversion) {
            failure(checkpoint, checkNotNull(e.message))
        } catch (e: app.stillwater.ai.AiKeyException) {
            failure(checkpoint, e.message ?: "Stillwater could not read your provider key.")
        } catch (e: AiProviderException) {
            failure(checkpoint, e.message ?: "Your provider could not read this PDF.")
        } catch (_: Exception) {
            failure(checkpoint, "Stillwater could not finish the conversion.")
        }
    }

    private class NotSentException : Exception()

    /** No network at all, for a provider that needs one. Wi-Fi without internet still reaches a provider at home. */
    private fun offline(connection: AiConnectionEntity): Boolean {
        val host = connection.baseUrl.toUri().host
        if (host == "localhost" || host == "127.0.0.1" || host == "[::1]") return false
        return applicationContext.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork == null } == true
    }

    private fun failure(checkpoint: ScoreConversionCheckpoint, message: String) = Result.failure(workDataOf(
        MESSAGE to message.take(800), CHARGE to checkpoint.submitted(), DRAFT to checkpoint.hasDraft(),
        FINISHED to System.currentTimeMillis(),
    ))

    private fun complete(
        sourceId: String, resultId: String, draft: StoredScoreDraft?, checkpoint: ScoreConversionCheckpoint, notify: Boolean,
    ): Result {
        if (notify) notifyComplete(sourceId)
        checkpoint.clearDraft()
        return Result.success(workDataOf(
            FILE to resultId, MEASURES to (draft?.measures ?: 0),
            WARNINGS to draft?.warnings.orEmpty().take(8).map { it.take(256) }.toTypedArray(),
            FINISHED to System.currentTimeMillis(),
        ))
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(inputData.getString(SOURCE))

    private fun foreground(sourceId: String?): ForegroundInfo {
        val notification = builder(sourceId)
            .setContentTitle("Converting sheet music to MusicXML")
            .setProgress(0, 0, true).setOngoing(true).setOnlyAlertOnce(true).build()
        val notificationId = 50_000 + id.hashCode().mod(100_000)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(notificationId, notification)
    }

    private fun notifyComplete(sourceId: String) {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val notification = builder(sourceId).setContentTitle("MusicXML draft ready")
            .setContentText("Open the original score to review it.").setAutoCancel(true).build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify("score:$sourceId", 0, notification) }
    }

    private fun builder(sourceId: String?): NotificationCompat.Builder {
        val context = applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Score conversion", NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_edit)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).apply {
                if (sourceId != null) {
                    val intent = Intent(context, MainActivity::class.java).setAction(OPEN_SCORE)
                        .setData(Uri.Builder().scheme("stillwater").authority("score-conversion").appendPath(sourceId).build())
                    setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE))
                }
            }
    }

    companion object {
        internal const val OPEN_SCORE = "app.stillwater.action.OPEN_CONVERTED_SCORE"
        internal const val SOURCE = "source"
        internal const val CONNECTION = "connection"
        internal const val FINGERPRINT = "connectionFingerprint"
        internal const val START = "startPage"
        internal const val COUNT = "pageCount"
        internal const val RESUME = "savedDraftId"
        internal const val QUIET = "quiet"
        internal const val PROGRESS = "progress"
        internal const val SAVING = "saving"
        internal const val CHARGE = "chargePossible"
        internal const val DRAFT = "draftAvailable"
        internal const val MESSAGE = "message"
        internal const val FINISHED = "finishedAt"
        internal const val FILE = "resultFile"
        internal const val MEASURES = "measures"
        internal const val WARNINGS = "warnings"
        private const val CHANNEL = "score_conversion"

        internal fun root(context: Context): File = File(context.noBackupFilesDir, "score-conversions")
    }
}
