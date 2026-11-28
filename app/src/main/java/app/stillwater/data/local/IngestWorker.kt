package app.stillwater.data.local

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stillwater.StillwaterApp

/** Runs [app.stillwater.ingest.IngestPipeline.process] for one video, surviving process death. */
class IngestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        // Downloads can exceed WorkManager's 10-minute limit for background work, so run in foreground.
        runCatching { setForeground(getForegroundInfo()) }
        val c = (applicationContext as StillwaterApp).container
        // Waits here (shown as "Queued") while the concurrent-download limit is reached.
        c.downloadGate.withPermit { c.pipeline.process(id) }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val ctx = applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Library imports", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Adding video to library")
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        val notifId = 1000 + (inputData.getString(KEY_ID)?.hashCode() ?: 0).mod(100_000)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, n)
        }
    }

    companion object {
        const val KEY_ID = "videoId"
        private const val CHANNEL = "ingest"
    }
}

class WorkManagerIngestScheduler(
    private val context: Context,
    /** Read at enqueue time: downloads wait for an unmetered network when true. */
    private val wifiOnly: () -> Boolean = { false },
) : IngestScheduler {
    override fun enqueue(videoId: String, needsNetwork: Boolean) {
        val constraints = androidx.work.Constraints.Builder().apply {
            if (needsNetwork) {
                setRequiredNetworkType(if (wifiOnly()) androidx.work.NetworkType.UNMETERED else androidx.work.NetworkType.CONNECTED)
            }
        }.build()
        val req = OneTimeWorkRequestBuilder<IngestWorker>()
            .setInputData(workDataOf(IngestWorker.KEY_ID to videoId))
            .setConstraints(constraints)
            .addTag("ingest")
            .build()
        // KEEP: never cancel a running download (e.g. one WorkManager resumed after a restart).
        // Retries/resumes re-enqueue finished or cancelled work, which KEEP replaces anyway.
        WorkManager.getInstance(context).enqueueUniqueWork(name(videoId), ExistingWorkPolicy.KEEP, req)
    }

    override fun cancel(videoId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name(videoId))
    }

    private fun name(id: String) = "ingest-$id"
}
