package app.stillwater.isolation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stillwater.AppContainer
import app.stillwater.StillwaterApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

enum class JobGate { RUN, WAIT, STOP }

/** STOP if AI or debug mode is off, WAIT while a recording is in progress, else RUN. */
fun gate(aiOn: Boolean, debugOn: Boolean, recording: Boolean): JobGate = when {
    !aiOn || !debugOn -> JobGate.STOP
    recording -> JobGate.WAIT
    else -> JobGate.RUN
}

/** The work folder goes only when the app itself cancelled the job; a system stop will be retried and resumes from it. */
fun shouldDeleteWorkFolder(cancelledByApp: Boolean): Boolean = cancelledByApp

/** Isolates one instrument of one recording in the background; resumable via its work folder. */
class PartIsolationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val recordingId = inputData.getString(KEY_RECORDING) ?: return Result.failure()
        val instrument = inputData.getString(KEY_INSTRUMENT) ?: return Result.failure()
        val c = (applicationContext as StillwaterApp).container
        val separator = try {
            c.partSeparator()
        } catch (e: ModelNotReadyException) {
            // No model yet: fail without touching the library (the sheet offers set-up instead).
            return Result.failure(workDataOf(KEY_ERROR to e.message))
        }
        return try {
            isolate(c, recordingId, instrument, separator)
        } finally {
            separator.close()
        }
    }

    private suspend fun isolate(c: AppContainer, recordingId: String, instrument: String, separator: PartSeparator): Result {
        val dir = workDir(applicationContext.cacheDir, PartIsolationScheduler.workName(recordingId, instrument), separator)

        when (gate(c.aiSettings.enabled.value, c.debugSettings.enabled.value, c.scoreRecorder.state.value != null)) {
            JobGate.STOP -> { dir.deleteRecursively(); return Result.failure() }
            JobGate.WAIT -> return Result.retry()
            JobGate.RUN -> Unit
        }
        try {
            setForeground(getForegroundInfo())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Foreground promotion can be refused (e.g. started from the background); carry on without it.
        }
        return try {
            val recording = c.localLibrary.get(recordingId) ?: run { dir.deleteRecursively(); return Result.failure() }
            val (file, uri) = c.localLibrary.mediaFileOrUri(recording)
            val source = file?.let { Uri.fromFile(it).toString() } ?: uri ?: run { dir.deleteRecursively(); return Result.failure() }
            val output = withContext(Dispatchers.IO) {
                PartIsolator(c.audioCodec, separator, dir).run(source, PartQuery.Instrument(instrument)) { p ->
                    setProgressAsync(workDataOf(KEY_PROGRESS to p))
                }
            }
            val label = if (separator.isPlaceholder) "$instrument (test copy)" else instrument
            c.localLibrary.addPart(recordingId, output, label)
            dir.deleteRecursively()
            Result.success()
        } catch (e: CancellationException) {
            // A system stop (timeout, preemption, quota) is rescheduled, so keep the chunks to resume from.
            // Before API 31 the reason is unavailable: keep the folder (a re-run resumes from it; the cache can be reclaimed).
            val byApp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP
            if (shouldDeleteWorkFolder(byApp)) dir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            dir.deleteRecursively()
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val ctx = applicationContext
        val instrument = inputData.getString(KEY_INSTRUMENT).orEmpty()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Part isolation", NotificationManager.IMPORTANCE_LOW))
        }
        val cancel = WorkManager.getInstance(ctx).createCancelPendingIntent(id)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Isolating $instrument")
            .setOngoing(true)
            .setProgress(0, 0, true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
            .build()
        val notifId = 2000 + id.hashCode().mod(100_000)
        return when {
            Build.VERSION.SDK_INT >= 35 -> ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(notifId, n)
        }
    }

    companion object {
        const val KEY_RECORDING = "recordingId"
        const val KEY_INSTRUMENT = "instrument"
        const val KEY_PROGRESS = "progress"
        const val KEY_ERROR = "error"
        const val ROOT = "part-isolation"
        private const val CHANNEL = "part-isolation"

        /** Work folder named for the job and the separator, so a changed model never reuses stale chunks. */
        fun workDir(cacheDir: File, workName: String, separator: PartSeparator): File {
            val kind = separator.javaClass.simpleName.ifEmpty { "separator" }
            val key = "$kind-${separator.sampleRate}-${separator.chunkSeconds}-${separator.overlapSeconds}"
            return File(File(cacheDir, ROOT), "$workName-$key")
        }
    }
}

class PartIsolationScheduler(private val context: Context) {
    private val work get() = WorkManager.getInstance(context)

    /** Queues isolation of [instrument] from [recordingId]; a second request for the same pair is ignored. */
    fun enqueue(recordingId: String, instrument: String) {
        val req = OneTimeWorkRequestBuilder<PartIsolationWorker>()
            .setInputData(workDataOf(PartIsolationWorker.KEY_RECORDING to recordingId, PartIsolationWorker.KEY_INSTRUMENT to instrument))
            .addTag(TAG)
            .addTag(recordTag(recordingId))
            .build()
        work.enqueueUniqueWork(workName(recordingId, instrument), ExistingWorkPolicy.KEEP, req)
    }

    /** Progress 0..1 of the running job for [recordingId]; null when none is running. */
    fun progress(recordingId: String): Flow<Float?> =
        work.getWorkInfosByTagFlow(recordTag(recordingId)).map { infos ->
            infos.firstOrNull { it.state == WorkInfo.State.RUNNING }?.progress?.progressOrNull() ?: runningWithoutProgress(infos)
        }.distinctUntilChanged()

    private fun runningWithoutProgress(infos: List<WorkInfo>): Float? =
        if (infos.any { it.state == WorkInfo.State.RUNNING }) 0f else null

    private fun Data.progressOrNull(): Float? = if (keyValueMap.containsKey(PartIsolationWorker.KEY_PROGRESS)) getFloat(PartIsolationWorker.KEY_PROGRESS, 0f) else null

    fun cancelAll() {
        work.cancelAllWorkByTag(TAG)
        File(context.cacheDir, PartIsolationWorker.ROOT).deleteRecursively()
    }

    companion object {
        const val TAG = "part-isolation"
        fun recordTag(recordingId: String) = "part-of-$recordingId"
        fun workName(recordingId: String, instrument: String) = "part-$recordingId-${instrument.lowercase()}"
    }
}
