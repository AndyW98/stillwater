package app.stillwater.ui

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.stillwater.source.OpenTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    private val target = OpenTarget.External("content://app.stillwater.files/library/x.musicxml", "application/vnd.recordare.musicxml+xml", "Etude")

    private fun install(pkg: String, vararg types: String) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(target.uri.toUri(), target.mimeType)
        shadowOf(app.packageManager).addResolveInfoForIntent(intent, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = pkg; name = "$pkg.Open"; applicationInfo = app.applicationInfo }
            filter = IntentFilter(Intent.ACTION_VIEW).apply { types.forEach(::addDataType) }
        })
    }

    @Test fun `a catch-all app like Termux doesn't take MusicXML, so Stillwater's viewer can`() {
        install("com.termux", "*/*")
        assertFalse(openExternally(app, target))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `a notation app that declares MusicXML opens it directly`() {
        install("com.termux", "*/*")
        install("org.example.notation", "application/vnd.recordare.musicxml+xml")
        assertTrue(openExternally(app, target))
        assertEquals("org.example.notation.Open", shadowOf(app).nextStartedActivity.component?.className)
    }

    @Test fun `Open with another app offers every app through the chooser`() {
        install("com.termux", "*/*")
        assertTrue(openExternally(app, target, anyApp = true))
        assertEquals(Intent.ACTION_CHOOSER, shadowOf(app).nextStartedActivity.action)
    }

    @Test fun `wildcard filters are recognised in both stored forms`() {
        assertTrue(isCatchAll(IntentFilter(Intent.ACTION_VIEW).apply { addDataType("*/*") }))
        assertTrue(isCatchAll(null))
        assertFalse(isCatchAll(IntentFilter(Intent.ACTION_VIEW).apply { addDataType("application/xml") }))
    }
}
