package app.stillwater.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumePolicyTest {
    private fun s(pos: Long, dur: Long?, watched: Boolean = false) = PlaybackState(pos, dur, watched, 0)

    @Test fun `resumes mid-video only`() {
        assertEquals(60_000L, ResumePolicy.resumeFrom(s(60_000, 600_000)))
        assertNull(ResumePolicy.resumeFrom(null))
        assertNull(ResumePolicy.resumeFrom(s(3_000, 600_000)))          // too close to the start
        assertNull(ResumePolicy.resumeFrom(s(595_000, 600_000)))        // within 10 s of the end
        assertNull(ResumePolicy.resumeFrom(s(580_000, 600_000)))        // past 95 %
        assertNull(ResumePolicy.resumeFrom(s(60_000, 600_000, watched = true)))
        assertEquals(60_000L, ResumePolicy.resumeFrom(s(60_000, null))) // unknown length still resumes
    }

    @Test fun `finished detection`() {
        assertTrue(ResumePolicy.isFinished(9_500, 10_000))
        assertTrue(ResumePolicy.isFinished(25_000, 30_000))   // short video: inside the end margin
        assertFalse(ResumePolicy.isFinished(100_000, 600_000))
        assertFalse(ResumePolicy.isFinished(100_000, null))
    }

    @Test fun `fraction for card bars`() {
        assertEquals(0.5f, s(30_000, 60_000).fraction!!, 0.001f)
        assertEquals(1f, s(0, 60_000, watched = true).fraction!!, 0f)
        assertNull(s(0, 60_000).fraction)
        assertNull(s(30_000, null).fraction)
    }

    @Test fun `keys never collide between local and peer items`() {
        assertEquals("local/v1", PlaybackKeys.local("v1"))
        assertEquals("peer/p/v1", PlaybackKeys.peer("p", "v1"))
    }
}
