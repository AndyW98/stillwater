package app.stillwater.score

import android.Manifest
import android.app.NotificationManager
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.stillwater.StillwaterApp
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiProviderType
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.ingest.IngestRequest
import app.stillwater.versions.FileLinkEntity
import com.google.common.util.concurrent.Futures
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScoreConversionWorkerTest {
    private val app get() = ApplicationProvider.getApplicationContext<StillwaterApp>()
    private val context get() = app.applicationContext

    @After fun reset() { ScoreConversionWorker.root(context).deleteRecursively() }

    @Test fun `a restart after ingest recovers the ready draft and posts one notification for the original PDF`() = runBlocking {
        val db = app.container.db
        // Seed the persisted row that would exist after a restart without scheduling a second ingest.
        val source = app.container.pipeline.submit(IngestRequest.File("content://docs/score.pdf", true, expectedKind = FileKind.PDF))
        db.localFiles().setStatus(source, IngestStatus.READY, null)
        val original = checkNotNull(db.localFiles().get(source)).file
        val job = UUID.randomUUID()
        db.localFiles().insert(original.copy(id = job.toString(), kind = FileKind.OTHER))
        db.versions().link(FileLinkEntity(job.toString(), source, PlayAlongSources.RELATION))
        val journal = ScoreConversionCheckpoint(ScoreConversionWorker.root(context), job).apply {
            markSubmitted()
            writeDraft(ScoreDraft("<score-partwise/>", 1, 4, 4, emptyList()))
        }
        app.container.aiSettings.setEnabled(true)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        fun worker() = TestListenableWorkerBuilder<ScoreConversionWorker>(context).setId(job)
            .setInputData(workDataOf(ScoreConversionWorker.SOURCE to source)).build()

        val result = worker().doWork()
        assertTrue(result.toString(), result is ListenableWorker.Result.Success)
        assertEquals(job.toString(), result.outputData.getString(ScoreConversionWorker.FILE))
        assertEquals(4, result.outputData.getInt(ScoreConversionWorker.MEASURES, 0))
        assertFalse(journal.hasDraft())
        assertEquals(listOf(job.toString()), db.versions().linkedFrom(source, PlayAlongSources.RELATION))
        val notifications = context.getSystemService(NotificationManager::class.java)
        val notification = notifications.activeNotifications.single()
        val intent = shadowOf(notification.notification.contentIntent).savedIntent
        assertEquals(ScoreConversionWorker.OPEN_SCORE, intent.action)
        assertEquals(listOf(source), intent.data?.pathSegments)

        notifications.cancelAll()
        app.container.aiSettings.setEnabled(false)
        val recovered = worker().doWork()
        assertTrue(recovered.toString(), recovered is ListenableWorker.Result.Success)
        assertEquals(job.toString(), recovered.outputData.getString(ScoreConversionWorker.FILE))
        assertTrue(notifications.activeNotifications.isEmpty())
    }

    /** A ready PDF and an approved connection to a provider that isn't on this device. */
    private suspend fun approved(quiet: Boolean): androidx.work.Data {
        val source = app.container.pipeline.submit(IngestRequest.File("content://docs/score.pdf", true, expectedKind = FileKind.PDF))
        app.container.db.localFiles().setStatus(source, IngestStatus.READY, null)
        val connection = AiConnectionEntity(
            "vision", "Vision", AiProviderType.OPENAI_COMPATIBLE, "https://vision.example/v1", "model", null,
            canSeeImages = true, isDefault = true, createdAt = 0,
        )
        app.container.db.ai().upsertConnection(connection)
        app.container.aiSettings.setEnabled(true)
        return workDataOf(
            ScoreConversionWorker.SOURCE to source, ScoreConversionWorker.START to 0, ScoreConversionWorker.COUNT to 1,
            ScoreConversionWorker.CONNECTION to "vision", ScoreConversionWorker.FINGERPRINT to connection.scoreFingerprint(),
            ScoreConversionWorker.QUIET to quiet,
        )
    }

    private fun run(data: androidx.work.Data, foreground: ForegroundUpdater? = null) = runBlocking {
        val id = UUID.randomUUID()
        val worker = TestListenableWorkerBuilder<ScoreConversionWorker>(context).setId(id).setInputData(data)
            .apply { foreground?.let { setForegroundUpdater(it) } }.build()
        val result = worker.doWork()
        assertFalse("nothing was sent", ScoreConversionCheckpoint(ScoreConversionWorker.root(context), id).submitted())
        result
    }

    @Test fun `offline, a batch score waits and a single one says nothing was sent`() {
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setDefaultNetworkActive(false)
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        assertTrue(run(runBlocking { approved(quiet = true) }) is ListenableWorker.Result.Retry)
        val single = run(runBlocking { approved(quiet = false) })
        assertTrue(single is ListenableWorker.Result.Failure)
        assertEquals("This device is offline. Nothing was sent.", single.outputData.getString(ScoreConversionWorker.MESSAGE))
        assertFalse(single.outputData.getBoolean(ScoreConversionWorker.CHARGE, true))
    }

    @Test fun `a batch score Android won't start in the background waits instead of failing`() {
        val refuse = ForegroundUpdater { _, _, _ -> Futures.immediateFailedFuture(IllegalStateException("in background")) }
        assertTrue(run(runBlocking { approved(quiet = true) }, refuse) is ListenableWorker.Result.Retry)
        assertTrue(run(runBlocking { approved(quiet = false) }, refuse) is ListenableWorker.Result.Failure)
    }
}
