package app.stillwater.score

import android.Manifest
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.stillwater.StillwaterApp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.ingest.IngestRequest
import app.stillwater.versions.FileLinkEntity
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
}
