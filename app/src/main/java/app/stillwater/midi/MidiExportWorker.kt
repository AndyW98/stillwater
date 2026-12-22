package app.stillwater.midi

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stillwater.MainActivity
import app.stillwater.StillwaterApp
import app.stillwater.conversions.ConversionJobEntity
import app.stillwater.core.model.FileKind
import app.stillwater.score.PlayAlongSources
import app.stillwater.score.ScoreConversionWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs one MIDI export (#97) from the conversion queue. It reports in the same terms as [ScoreConversionWorker], so
 * the queue reads both alike. Restarting it is harmless: nothing is sent and the result keeps its id.
 */
class MidiExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val source = inputData.getString(ScoreConversionWorker.SOURCE) ?: return@withContext Result.failure()
        val resultId = inputData.getString(RESULT) ?: return@withContext Result.failure()
        val exports = (applicationContext as StillwaterApp).container.midiExports
        try {
            val done = exports.export(source, resultId)
            if (!inputData.getBoolean(ScoreConversionWorker.QUIET, false)) notifyComplete(source)
            Result.success(workDataOf(
                ScoreConversionWorker.FILE to done.fileId, ScoreConversionWorker.MEASURES to done.measures,
                ScoreConversionWorker.WARNINGS to done.warnings.take(8).map { it.take(256) }.toTypedArray(),
                ScoreConversionWorker.FINISHED to System.currentTimeMillis(),
            ))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScoreToMidiException) {
            failure(e.message!!)
        } catch (_: Exception) {
            failure("Stillwater could not make the MIDI file.")
        }
    }

    private fun failure(message: String) = Result.failure(workDataOf(
        ScoreConversionWorker.MESSAGE to message, ScoreConversionWorker.FINISHED to System.currentTimeMillis(),
    ))

    /** Only when the person has left the app: on screen, the export dialog and Downloads already show it. */
    private suspend fun notifyComplete(musicXmlId: String) {
        val context = applicationContext
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val container = (context as StillwaterApp).container
        val original = container.versionDao.linkTargets(musicXmlId, PlayAlongSources.RELATION)
            .firstOrNull { container.localLibrary.get(it)?.kind == FileKind.PDF }
        val open = Intent(context, MainActivity::class.java).apply {
            // The original PDF opens in the reader; a MusicXML with none just brings Stillwater back.
            if (original != null) {
                action = ScoreConversionWorker.OPEN_SCORE
                data = Uri.Builder().scheme("stillwater").authority("score-conversion").appendPath(original).build()
            }
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Score conversion", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_edit)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentTitle("MIDI file ready")
            .setContentText("Open the score and choose Convert to MIDI to play or share it.").setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)).build()
        runCatching { manager.notify("midi:$musicXmlId", 0, notification) }
    }

    companion object {
        internal const val RESULT = "result"
        private const val CHANNEL = "score_conversion"

        internal fun input(job: ConversionJobEntity, quiet: Boolean): Data = workDataOf(
            ScoreConversionWorker.SOURCE to job.sourceId, RESULT to job.journal, ScoreConversionWorker.QUIET to quiet,
        )
    }
}
