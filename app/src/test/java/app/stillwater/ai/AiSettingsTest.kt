package app.stillwater.ai

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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

    @Test fun `the browser home page defaults to Google, accepts web addresses and persists`() {
        val settings = AiSettings(context)
        assertEquals("https://www.google.com/", settings.browserHomePage.value)
        assertTrue(settings.setBrowserHomePage(" en.wikipedia.org "))
        assertEquals("https://en.wikipedia.org/", AiSettings(context).browserHomePage.value)
        assertFalse(settings.setBrowserHomePage("file:///sdcard/page.html"))
        assertFalse(settings.setBrowserHomePage("not an address"))
        assertEquals("https://en.wikipedia.org/", settings.browserHomePage.value)
        assertTrue(settings.setBrowserHomePage(""))
        assertEquals("https://www.google.com/", AiSettings(context).browserHomePage.value)
    }

    @Test fun `sandbox network access defaults off and requires AI and Python`() {
        val settings = AiSettings(context)
        assertFalse(settings.sandboxNetworkEnabled.value)
        settings.setSandboxNetworkEnabled(true)
        assertFalse(settings.sandboxNetworkAllowed)
        settings.setEnabled(true)
        assertFalse(settings.sandboxNetworkAllowed)
        settings.setSandboxEnabled(true)
        assertTrue(settings.sandboxNetworkAllowed)
        assertTrue(AiSettings(context).sandboxNetworkAllowed)
        settings.setSandboxEnabled(false)
        assertFalse(settings.sandboxNetworkAllowed)
        settings.setSandboxNetworkEnabled(false)
        assertFalse(AiSettings(context).sandboxNetworkEnabled.value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `turning network access off revokes an online run`() = runTest {
        val settings = AiSettings(context)
        settings.setEnabled(true)
        settings.setSandboxEnabled(true)
        settings.setSandboxNetworkEnabled(true)
        val revocation = async { settings.awaitSandboxRevocation(online = true) }
        runCurrent()
        assertFalse(revocation.isCompleted)
        settings.setSandboxNetworkEnabled(false)
        runCurrent()
        assertTrue(revocation.isCompleted)
    }
}
