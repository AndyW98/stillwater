package app.stillwater.ui.note

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteReadAloudTest {
    @Test fun `reads note words and link labels while skipping destinations and fenced code`() = runTest {
        val read = markdownForSpeech(
            "# Rehearsal\n\nPlay **softly** at [letter B](https://example.com).\n\n" +
                "```\nexecutableCode()\n```",
        )
        assertTrue(read, read.contains("Play softly at letter B."))
        assertTrue(read, read.startsWith("Rehearsal"))
        assertFalse(read, read.contains("https://example.com"))
        assertFalse(read, read.contains("executableCode"))
    }
}
