package app.stillwater.extract

import org.junit.Assert.assertEquals
import org.junit.Test

class QualityTest {
    @Test fun `format selectors (validated against yt-dlp 2026-11-23)`() {
        assertEquals("bv*+ba/b", Quality.BEST.formatSelector())
        assertEquals("bv*[height<=1080]+ba/b[height<=1080]/bv*+ba/b", Quality.P1080.formatSelector())
        assertEquals("bv*[height<=480]+ba/b[height<=480]/bv*+ba/b", Quality.P480.formatSelector())
    }

    @Test fun `options offered match what the video has`() {
        assertEquals(listOf(Quality.BEST), Quality.optionsFor(emptyList()))
        assertEquals(
            listOf(Quality.BEST, Quality.P1080, Quality.P720, Quality.P360),
            Quality.optionsFor(listOf(2160, 1080, 720, 360)),
        )
        assertEquals(listOf(Quality.BEST, Quality.P360), Quality.optionsFor(listOf(720, 360)))
        assertEquals(listOf(Quality.BEST, Quality.P1080), Quality.optionsFor(listOf(1440, 1072)))
        assertEquals(listOf(Quality.BEST), Quality.optionsFor(listOf(360)))
    }

    @Test fun `unknown ids fall back to best`() {
        assertEquals(Quality.P720, Quality.fromId("P720"))
        assertEquals(Quality.BEST, Quality.fromId(null))
        assertEquals(Quality.BEST, Quality.fromId("8K"))
    }
}
