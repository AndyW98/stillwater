package app.stillwater.downloads

import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.local.LocalVideo
import app.stillwater.ui.downloads.queueStatusText
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueStatusTextTest {
    private fun v(status: IngestStatus, progress: Float? = null, error: String? = null, url: String? = "https://h") = LocalVideo(
        "id", "T", Origin.REMOTE_LINK, StorageMode.MANAGED, url, null, null, null, null, null, null, null, null,
        0, status, progress, error,
    )

    @Test fun texts() {
        assertEquals("Queued", queueStatusText(v(IngestStatus.PENDING)))
        assertEquals("Queued · waits for Wi-Fi", queueStatusText(v(IngestStatus.PENDING), wifiOnly = true))
        assertEquals("Queued", queueStatusText(v(IngestStatus.PENDING, url = null), wifiOnly = true)) // file copies don't wait
        assertEquals("Downloading 42%", queueStatusText(v(IngestStatus.ACQUIRING, 0.42f)))
        assertEquals("Downloading…", queueStatusText(v(IngestStatus.ACQUIRING)))
        assertEquals("Paused at 10%", queueStatusText(v(IngestStatus.PAUSED, 0.1f)))
        assertEquals("Failed: 404", queueStatusText(v(IngestStatus.FAILED, error = "404")))
    }
}
