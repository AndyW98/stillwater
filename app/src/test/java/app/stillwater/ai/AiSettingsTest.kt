package app.stillwater.ai

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiSettingsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun `AI is off by default`() {
        assertFalse(AiSettings(context).enabled.value)
    }

    @Test fun `toggling persists across a new instance`() {
        val first = AiSettings(context)
        first.setEnabled(true)
        assertTrue(first.enabled.value)
        assertTrue(AiSettings(context).enabled.value)
        first.setEnabled(false)
        assertFalse(AiSettings(context).enabled.value)
    }

    @Test fun `custom instructions default empty and persist across a new instance`() {
        val first = AiSettings(context)
        assertEquals("", first.customInstructions.value)
        first.setCustomInstructions("Be terse.")
        assertEquals("Be terse.", first.customInstructions.value)
        assertEquals("Be terse.", AiSettings(context).customInstructions.value)
    }
}
