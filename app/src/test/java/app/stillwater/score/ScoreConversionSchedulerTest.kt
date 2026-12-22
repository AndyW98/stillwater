package app.stillwater.score

import androidx.work.WorkInfo
import androidx.work.workDataOf
import java.util.UUID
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

    @Test fun `worker records become queue updates for the same job`() {
        val id = UUID.randomUUID()
        fun update(info: WorkInfo) = app.stillwater.conversions.WorkManagerConversionRunner.updateOf(info) {
            ScoreConversionCheckpoint(temp.root, it)
        }
        assertEquals(app.stillwater.conversions.RunnerUpdate.Waiting(id.toString()), update(WorkInfo(id, WorkInfo.State.ENQUEUED, emptySet())))
        val done = update(WorkInfo(id, WorkInfo.State.SUCCEEDED, emptySet(), outputData = workDataOf(
            ScoreConversionWorker.FILE to "result", ScoreConversionWorker.MEASURES to 8,
            ScoreConversionWorker.WARNINGS to arrayOf("Check bar 2"),
        )))
        assertEquals(app.stillwater.conversions.RunnerUpdate.Completed(id.toString(), "result", 8, listOf("Check bar 2")), done)
        val failed = update(WorkInfo(id, WorkInfo.State.FAILED, emptySet(), outputData = workDataOf(
            ScoreConversionWorker.MESSAGE to "Provider error", ScoreConversionWorker.CHARGE to true,
            ScoreConversionWorker.DRAFT to false,
        ))) as app.stillwater.conversions.RunnerUpdate.Failed
        assertEquals("Provider error", failed.message)
        assertTrue(failed.chargePossible)
        assertTrue(!failed.cancelled)
        val cancelled = update(WorkInfo(id, WorkInfo.State.CANCELLED, emptySet())) as app.stillwater.conversions.RunnerUpdate.Failed
        assertTrue(cancelled.cancelled)
    }
}
