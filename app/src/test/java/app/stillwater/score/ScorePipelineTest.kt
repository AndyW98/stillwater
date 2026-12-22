package app.stillwater.score

import app.stillwater.score.ScorePipeline.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScorePipelineTest {
    private val history = listOf(
        Change(2, "tidier part names", recommended = false),
        Change(3, "following every staff", recommended = true),
        Change(4, "faster reading", recommended = false),
    )

    private fun made(version: Int, app: String = "3.0.0") = ScoreProvenance(version, app, "vision-1", 0, 2, 5)

    @Test fun `a score made by the current version is current, whichever app version made it`() {
        assertEquals(ProcessingStatus.CURRENT, ScorePipeline.status(made(4, "1.0.0"), history))
        assertEquals(ProcessingStatus.CURRENT, ScorePipeline.status(made(4, "9.9.9"), history))
    }

    @Test fun `an older version is compatible when nothing since recommends converting again`() {
        assertEquals(ProcessingStatus.COMPATIBLE, ScorePipeline.status(made(3), history))
        assertTrue(ScorePipeline.reasons(made(3), history).isEmpty())
    }

    @Test fun `converting again is recommended with the reasons that apply to that version`() {
        for (version in 1..2) {
            assertEquals(ProcessingStatus.RECOMMENDED, ScorePipeline.status(made(version), history))
            assertEquals(listOf("following every staff"), ScorePipeline.reasons(made(version), history))
        }
    }

    @Test fun `a score without a recorded version is unknown, never outdated`() {
        assertEquals(ProcessingStatus.UNKNOWN, ScorePipeline.status(null, history))
        assertTrue(ScorePipeline.reasons(null, history).isEmpty())
    }

    @Test fun `a score restored from a newer app isn't called outdated`() {
        assertEquals(ProcessingStatus.CURRENT, ScorePipeline.status(made(5), history))
    }

    @Test fun `the recorded version is the newest listed change`() {
        assertEquals(4, ScorePipeline.version(history))
        assertEquals(1, ScorePipeline.version(emptyList()))
        assertEquals("changes are listed oldest first, once each",
            ScorePipeline.CHANGES.map { it.version }.distinct().sorted(), ScorePipeline.CHANGES.map { it.version })
    }
}
