package app.stillwater.synth

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AndroidPlaybackFocusTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))

    @Test fun `it asks for focus, passes changes on and gives it back`() {
        val focus = AndroidPlaybackFocus(context)
        val seen = ArrayList<PlaybackFocus.Change>()
        assertTrue(focus.request { seen += it })
        val listener = audio.lastAudioFocusRequest.audioFocusRequest.onAudioFocusChangeListener
        for (c in listOf(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_GAIN, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, AudioManager.AUDIOFOCUS_LOSS)) {
            listener.onAudioFocusChange(c)
        }
        assertEquals(listOf(PlaybackFocus.Change.LOST_BRIEFLY, PlaybackFocus.Change.GAINED, PlaybackFocus.Change.LOST), seen)
        assertNull(audio.lastAbandonedAudioFocusRequest)
        focus.abandon()
        assertNotNull(audio.lastAbandonedAudioFocusRequest)
    }

    @Test fun `a refusal is reported`() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        assertFalse(AndroidPlaybackFocus(context).request { })
    }

    @Test fun `the bundled set opens from the app's assets`() {
        assertEquals("FluidR3Mono", BundledSounds.open(context) { ShortArray(1) }.name.take(11))
    }
}
