package app.stillwater.peer

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharingPrefsTest {
    @Test fun `background sharing is off by default and persists`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertFalse(SharingPrefs(ctx).background.value)
        SharingPrefs(ctx).setBackground(true)
        assertTrue(SharingPrefs(ctx).background.value)
    }
}
