package app.stillwater.score

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiProviderType
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScoreConversionSchedulerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `two submission attempts keep the already queued score job`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = WorkManager.getInstance(context)
        val source = "waiting-score"
        val name = ScoreConversionScheduler.name(source)
        val existing = OneTimeWorkRequestBuilder<ScoreConversionWorker>().setInitialDelay(1, TimeUnit.DAYS).build()
        val connection = AiConnectionEntity("vision", "Vision", AiProviderType.OPENAI_COMPATIBLE,
            "https://example.test/v1", "model", null, canSeeImages = true, isDefault = true, createdAt = 1L)
        manager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, existing).await()
        try {
            val scheduler = ScoreConversionScheduler(context)
            scheduler.enqueue(source, 0, 1, connection)
            scheduler.enqueue(source, 0, 2, connection)
            assertEquals(listOf(existing.id), manager.getWorkInfosForUniqueWork(name).get().map { it.id })
        } finally {
            manager.cancelUniqueWork(name).await()
        }
    }

    @Test fun `running jobs reattach with honest progress and cancellation preserves a saved draft`() {
        val id = UUID.randomUUID()
        fun snapshot(info: WorkInfo) = ScoreConversionScheduler.statusOf(listOf(info)) {
            ScoreConversionCheckpoint(temp.root, it)
        }
        fun running(progress: Int? = null) = WorkInfo(id, WorkInfo.State.RUNNING, emptySet(),
            progress = progress?.let { workDataOf(ScoreConversionWorker.PROGRESS to it) } ?: androidx.work.Data.EMPTY)
        assertNull((snapshot(running()) as ScoreConversionStatus.Running).percent)
        assertEquals(35, (snapshot(running(35)) as ScoreConversionStatus.Running).percent)
        ScoreConversionCheckpoint(temp.root, id).apply {
            markSubmitted()
            writeDraft(ScoreDraft("<score-partwise/>", 1, 1, 1, emptyList()))
        }
        val cancelled = snapshot(WorkInfo(id, WorkInfo.State.CANCELLED, emptySet())) as ScoreConversionStatus.Failed
        assertTrue(cancelled.chargePossible)
        assertEquals(id, cancelled.savedDraft)
    }
}
