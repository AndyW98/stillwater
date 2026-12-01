package app.stillwater.ui

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.stillwater.source.OpenTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenExternallyTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun `Open with always asks the person to choose, with read access to the file`() {
        val target = OpenTarget.External("content://app.stillwater.files/library/x.musicxml", "application/vnd.recordare.musicxml+xml", "Etude")
        assertTrue(openExternally(app, target))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        @Suppress("DEPRECATION") val view = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("application/vnd.recordare.musicxml+xml", view.type)
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }
}
