package app.stillwater.extract

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

class SubtitleFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `collects yt-dlp subtitle files for one video only`() {
        listOf("v1.en.srt", "v1.de.srt", "v1.mp4", "v2.en.srt", "v1.en.vtt", "v1..srt").forEach { tmp.newFile(it) }
        assertEquals(setOf("en", "de"), SubtitleFiles.collect(tmp.root, "v1").keys)
    }

    @Test fun `preferred languages`() {
        assertEquals(listOf("de", "en"), SubtitleFiles.preferredLanguages(Locale.GERMANY))
        assertEquals(listOf("en"), SubtitleFiles.preferredLanguages(Locale.US))
    }
}
