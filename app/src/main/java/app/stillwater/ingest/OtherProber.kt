package app.stillwater.ingest

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import java.io.File

/** Files with no viewer of their own: nothing to read beyond the size and MIME type the acquirer found. */
class OtherProber : FileProber {
    override suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult =
        ProbeResult(
            durationMs = null, width = null, height = null, embeddedTitle = null,
            mimeType = null, wroteThumbnail = false, kind = FileKind.OTHER,
        )
}
