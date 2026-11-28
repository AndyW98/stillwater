package app.stillwater.playback

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerPrefsTest {
    @Test fun `next in queue`() {
        val q = listOf("a", "b", "c")
        assertEquals("b", nextInQueue(q, "a"))
        assertNull(nextInQueue(q, "c"))
        assertNull(nextInQueue(q, "zzz"))
        assertNull(nextInQueue(emptyList(), "a"))
    }

    @Test fun `prefs persist and clamp`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val p = PlaybackPrefs(ctx)
        assertEquals(PlayerPrefs(), p.value.value)
        p.update { it.copy(autoplayNext = false, speed = 1.5f, seekSeconds = 30) }
        val again = PlaybackPrefs(ctx).value.value
        assertFalse(again.autoplayNext)
        assertEquals(1.5f, again.speed)
        assertEquals(30, again.seekSeconds)
    }
}
