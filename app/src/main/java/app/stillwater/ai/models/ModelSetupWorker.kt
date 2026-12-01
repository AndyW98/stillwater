package app.stillwater.ai.models

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stillwater.StillwaterApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Downloads and prepares a use case's default model ([ModelSetup]) in the background, with a progress
 * notification. Cancelling goes through [ModelStore.cancelSetup] (Settings → AI), so the notification has no
 * Cancel action: a job cancelled behind the store's back would leave it showing a download.
 */
class ModelSetupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private var shown: Pair<Boolean, Int>? = null
    private var promoted = false

    override suspend fun doWork(): Result {
        val useCase = UseCase.entries.firstOrNull { it.id == inputData.getString(KEY_USE_CASE) } ?: return Result.failure()
        val c = (applicationContext as StillwaterApp).container
        val store = c.modelStore
        if (!store.pending(useCase)) return Result.failure()
        if (!c.aiSettings.enabled.value) {
            store.finishSetup(useCase) // AI is off: nothing runs (turning it off normally cancels set-up already)
            return Result.failure()
        }
        try {
            setForeground(foregroundInfo(useCase, preparing = false, percent = 0))
            promoted = true
            shown = false to 0
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Foreground promotion can be refused (e.g. started from the background); carry on without it.
        }
        return try {
            c.modelSetup.run(store.activeSpec(useCase), store.setupDir(useCase), store.activeFile(useCase)) { state ->
                store.report(useCase, state)
                updateNotification(useCase, state)
            }
            withContext(Dispatchers.IO) { store.finishSetup(useCase) } // may hash a large file
            Result.success()
        } catch (e: CancellationException) {
            throw e // the store already knows when the app cancelled; a system stop is retried and resumes
        } catch (e: ModelSetupException) {
            store.failSetup(useCase, e.message ?: "Set-up failed")
            Result.failure(workDataOf(KEY_ERROR to e.message))
        } catch (e: IOException) {
            if (runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                val message = "Download failed: ${e.message ?: "network error"}. Try again."
                store.failSetup(useCase, message)
                Result.failure(workDataOf(KEY_ERROR to message))
            }
        } finally {
            if (promoted) runCatching { notificationManager().cancel(NOTIFICATION_BASE + useCase.ordinal) }
        }
    }

    /**
     * Updates the foreground notification in place when the stage or whole percent changes (the service is
     * promoted once, in [doWork]; an un-promoted job posts nothing, as that notification would outlive it).
     */
    private fun updateNotification(useCase: UseCase, state: ModelState) {
        if (!promoted) return
        val (preparing, progress) = when (state) {
            is ModelState.Downloading -> false to state.progress
            is ModelState.Preparing -> true to state.progress
            else -> return
        }
        val key = preparing to (progress * 100).roundToInt()
        if (key == shown) return
        shown = key
        val info = foregroundInfo(useCase, preparing, key.second)
        runCatching { notificationManager().notify(info.notificationId, info.notification) }
    }

    private fun notificationManager(): NotificationManager = applicationContext.getSystemService(NotificationManager::class.java)

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val useCase = UseCase.entries.firstOrNull { it.id == inputData.getString(KEY_USE_CASE) } ?: UseCase.ISOLATE_PART
        return foregroundInfo(useCase, preparing = false, percent = 0)
    }

    private fun foregroundInfo(useCase: UseCase, preparing: Boolean, percent: Int): ForegroundInfo {
        val ctx = applicationContext
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "AI model set-up", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Setting up: ${useCase.title}")
            .setContentText(progressLabel(if (preparing) ModelState.Preparing(percent / 100f) else ModelState.Downloading(percent / 100f)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, false)
            .build()
        val notifId = NOTIFICATION_BASE + useCase.ordinal
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, n)
        }
    }

    companion object {
        const val KEY_USE_CASE = "useCase"
        const val KEY_ERROR = "error"
        const val TAG = "model-setup"
        private const val CHANNEL = "model-setup"
        private const val MAX_RETRIES = 5
        private const val NOTIFICATION_BASE = 3000

        fun workName(useCase: UseCase) = "model-setup-${useCase.id}"
    }
}

/** "Downloading 34%", "Preparing model 60%"; null for other states. */
fun progressLabel(state: ModelState): String? = when (state) {
    is ModelState.Downloading -> "Downloading ${(state.progress * 100).roundToInt()}%"
    is ModelState.Preparing -> "Preparing model ${(state.progress * 100).roundToInt()}%"
    else -> null
}

/** [ModelSetupJobs] on WorkManager: one unique job per use case, Wi-Fi only unless the owner allows mobile data. */
class WorkManagerModelSetupJobs(private val context: Context) : ModelSetupJobs {
    private val work get() = WorkManager.getInstance(context)

    override fun enqueue(useCase: UseCase, wifiOnly: Boolean, replace: Boolean) {
        val req = OneTimeWorkRequestBuilder<ModelSetupWorker>()
            .setInputData(workDataOf(ModelSetupWorker.KEY_USE_CASE to useCase.id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .addTag(ModelSetupWorker.TAG)
            .build()
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        work.enqueueUniqueWork(ModelSetupWorker.workName(useCase), policy, req)
    }

    override fun cancel(useCase: UseCase) {
        work.cancelUniqueWork(ModelSetupWorker.workName(useCase))
    }
}
