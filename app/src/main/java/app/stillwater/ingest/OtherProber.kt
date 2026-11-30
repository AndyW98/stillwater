package app.stillwater.ingest

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import java.io.File

/**
 * Files with nothing to read beyond the size and MIME type the acquirer found: [FileKind.OTHER], and
 * Markdown (shown as text, with no thumbnail).
 */
class OtherProber(private val kind: FileKind = FileKind.OTHER) : FileProber {
    override suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult =
        ProbeResult(
            durationMs = null, width = null, height = null, embeddedTitle = null,
            mimeType = null, wroteThumbnail = false, kind = kind,
        )
}
