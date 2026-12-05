package app.stillwater.score

import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScoreConversionCheckpointTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `a submitted conversion is never sent again after reopening the journal`() = runBlocking {
        val id = UUID.randomUUID()
        ScoreConversionCheckpoint(temp.root, id).apply {
            markSubmitted()
            recordRequestId("req-123")
        }

        val restarted = ScoreConversionCheckpoint(temp.root, id)
        val failure = runCatching {
            restarted.recoverOrConvert(saveOnly = false) { _, _ -> error("A paid request must not be sent again") }
        }.exceptionOrNull()
        assertTrue(failure is InterruptedScoreConversion)
        assertEquals(listOf("req-123"), restarted.requestIds())
    }

    @Test fun `a saved draft is recovered without contacting the provider`() = runBlocking {
        val id = UUID.randomUUID()
        val first = ScoreConversionCheckpoint(temp.root, id).recoverOrConvert(saveOnly = false) { before, request ->
            before()
            request("req-1")
            request("req-2")
            request("req-2")
            ScoreDraft("<score-partwise/>", 2, 8, 16, listOf("Review bar 3."))
        }
        val restarted = ScoreConversionCheckpoint(temp.root, id)
        val recovered = restarted.recoverOrConvert(saveOnly = true) { _, _ -> error("Only the import should retry") }
        assertEquals(first, recovered)
        assertEquals(listOf("req-1", "req-2"), restarted.requestIds())
    }
}
