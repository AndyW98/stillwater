package app.stillwater.debug

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DebugSettingsTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun `debug mode is off by default and persists`() {
        val settings = DebugSettings(context)
        assertFalse(settings.enabled.value)
        settings.setEnabled(true)
        assertTrue(settings.enabled.value)
        assertTrue(DebugSettings(context).enabled.value)
        settings.setEnabled(false)
        assertFalse(DebugSettings(context).enabled.value)
    }
}
