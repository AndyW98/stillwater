package app.stillwater.ai.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDiagnosticsTest {
    private val sample = BrowserDiagnostics(
        webViewPackage = "com.google.android.webview 131.0.6778.39",
        multiProfile = true,
        profile = "assistant-1234",
        widthPx = 1200, heightPx = 0,
        attached = true, shown = false, hardwareAccelerated = true,
        url = "https://en.wikipedia.org/", progress = 10,
        committedUrl = null, pageReady = false, ownerInControl = true,
        lastError = "-2 net::ERR_NAME_NOT_RESOLVED (https://en.wikipedia.org/)",
    )

    @Test fun `lists every field on its own line`() {
        assertEquals(
            listOf(
                "WebView: com.google.android.webview 131.0.6778.39",
                "Separate storage (multi-profile): yes",
                "Profile: assistant-1234",
                "View size: 1200 × 0 px",
                "Attached: yes · Shown: no · Hardware accelerated: yes",
                "Address: https://en.wikipedia.org/",
                "Load progress: 10%",
                "Committed page: none",
                "Page read by assistant: no",
                "In control: you",
                "Last error: -2 net::ERR_NAME_NOT_RESOLVED (https://en.wikipedia.org/)",
            ),
            sample.format().lines(),
        )
    }

    @Test fun `unknown values read as unknown or none`() {
        val text = sample.copy(webViewPackage = null, url = null, lastError = null, ownerInControl = false).format()
        assertTrue(text, "WebView: unknown" in text)
        assertTrue(text, "Address: none" in text)
        assertTrue(text, "Last error: none" in text)
        assertTrue(text, "In control: assistant" in text)
        assertFalse(text, "null" in text)
    }
}
