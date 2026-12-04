package app.stillwater.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LegacyBrowserProfilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private class FakeStore(var supported: Boolean = true, names: List<String>) : LegacyBrowserProfiles.Store {
        val profiles = names.toMutableList()
        var lists = 0
        override fun supported() = supported
        override fun names(): List<String> { lists++; return profiles.toList() }
        override fun delete(name: String) {
            if (name == "assistant-busy") throw IllegalStateException("in use")
            profiles.remove(name)
        }
    }

    @Test fun `deletes only the retired browser's profiles, once`() {
        val store = FakeStore(names = listOf("Default", "assistant-1", "assistant-busy", "assistant-2", "other"))
        LegacyBrowserProfiles(context, store).sweepOnce()
        assertEquals(listOf("Default", "assistant-busy", "other"), store.profiles)

        store.profiles += "assistant-3"
        LegacyBrowserProfiles(context, store).sweepOnce()
        assertEquals(1, store.lists)
        assertEquals(listOf("Default", "assistant-busy", "other", "assistant-3"), store.profiles)
    }

    @Test fun `a WebView without profiles is left alone and not asked again`() {
        val store = FakeStore(supported = false, names = listOf("assistant-1"))
        LegacyBrowserProfiles(context, store).sweepOnce()
        store.supported = true
        LegacyBrowserProfiles(context, store).sweepOnce()
        assertEquals(0, store.lists)
        assertEquals(listOf("assistant-1"), store.profiles)
    }
}
