package app.stillwater.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Runs a backup export or a restore in the foreground, reporting progress to the Settings screen. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = (applicationContext as StillwaterApp).container
        val tree = Uri.parse(inputData.getString(KEY_TREE) ?: return Result.failure())
        runCatching { setForeground(getForegroundInfo()) }
        return try {
            when (inputData.getString(KEY_MODE)) {
                MODE_EXPORT -> {
                    val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.ROOT).format(Date())
                    val target = DocumentTreeTarget.createIn(applicationContext, tree, "Stillwater backup $stamp")
                    val r = c.backupExporter.export(target, inputData.getBoolean(KEY_FILES, false)) { done, total, current ->
                        setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total, KEY_CURRENT to current))
                    }
                    c.backupInfo.recordBackup(target.displayName)
                    Result.success(workDataOf(KEY_SUMMARY to exportSummary(r.videos, r.otherFiles, r.filesCopied)))
                }
                MODE_RESTORE -> {
                    val target = DocumentTreeTarget.open(applicationContext, tree)
                    val plan = c.planRestore(target, inputData.getBoolean(KEY_REDOWNLOAD, true))
                    val r = c.backupRestorer.restore(target, plan)
                    Result.success(workDataOf(KEY_SUMMARY to "Restoring ${r.queued} files (see Downloads)" + if (r.skipped > 0) ", ${r.skipped} skipped" else ""))
                }
                else -> Result.failure()
            }
        } catch (e: Exception) {
            Result.failure(workDataOf(KEY_SUMMARY to (e.message ?: "Backup failed")))
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Backup", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(if (inputData.getString(KEY_MODE) == MODE_RESTORE) "Restoring library" else "Backing up library")
            .setOngoing(true).setProgress(0, 0, true).build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_ID, n)
    }

    companion object {
        /** "Backed up 3 videos and 2 other files (4 copied)": entries by kind, then files copied into the backup. */
        fun exportSummary(videos: Int, otherFiles: Int, filesCopied: Int): String =
            "Backed up $videos videos" + (if (otherFiles > 0) " and $otherFiles other files" else "") +
                if (filesCopied > 0) " ($filesCopied copied)" else ""

        const val UNIQUE = "backup"
        const val KEY_MODE = "mode"; const val MODE_EXPORT = "export"; const val MODE_RESTORE = "restore"
        const val KEY_TREE = "tree"; const val KEY_FILES = "files"; const val KEY_REDOWNLOAD = "redownload"
        const val KEY_DONE = "done"; const val KEY_TOTAL = "total"; const val KEY_CURRENT = "current"; const val KEY_SUMMARY = "summary"
        private const val CHANNEL = "backup"
        private const val NOTIFICATION_ID = 900

        fun export(context: Context, tree: Uri, includeFiles: Boolean) = enqueue(
            context, workDataOf(KEY_MODE to MODE_EXPORT, KEY_TREE to tree.toString(), KEY_FILES to includeFiles),
        )

        fun restore(context: Context, tree: Uri, redownload: Boolean) = enqueue(
            context, workDataOf(KEY_MODE to MODE_RESTORE, KEY_TREE to tree.toString(), KEY_REDOWNLOAD to redownload),
        )

        private fun enqueue(context: Context, data: androidx.work.Data) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().setInputData(data).build(),
            )
        }
    }
}

/** Remembers when and where the last backup was made. */
class BackupInfo(context: Context) {
    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val _last = kotlinx.coroutines.flow.MutableStateFlow(read())
    val last: kotlinx.coroutines.flow.StateFlow<Pair<Long, String>?> = _last

    private fun read(): Pair<Long, String>? =
        prefs.getLong("at", 0).takeIf { it > 0 }?.let { it to (prefs.getString("where", null) ?: "") }

    fun recordBackup(where: String) {
        prefs.edit().putLong("at", System.currentTimeMillis()).putString("where", where).apply()
        _last.value = read()
    }
}
