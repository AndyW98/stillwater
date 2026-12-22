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

    @Test fun `a draft saved later keeps the version that read it, and an older saved draft has none`() = runBlocking {
        val made = ScoreProvenance(1, "3.4.0", "vision-1", 2, 3, 9)
        val id = UUID.randomUUID()
        ScoreConversionCheckpoint(temp.root, id).writeDraft(ScoreDraft("<score-partwise/>", 1, 1, 1, emptyList(), provenance = made))
        assertEquals(made, ScoreConversionCheckpoint(temp.root, id).readDraft()?.provenance)

        val old = UUID.randomUUID()
        java.io.File(temp.root, old.toString()).apply { mkdirs() }.resolve("draft.json")
            .writeText("""{"xml":"<score-partwise/>","lines":1,"measures":4,"warnings":[]}""")
        val draft = checkNotNull(ScoreConversionCheckpoint(temp.root, old).readDraft())
        assertEquals(4, draft.measures)
        assertEquals(null, draft.provenance)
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
