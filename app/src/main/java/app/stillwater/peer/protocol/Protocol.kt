package app.stillwater.peer.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The entire peer-to-peer contract: each install serves its OWN library read-only over plain
 * LAN HTTP; peers stream from it with range requests. No relaying, no WebRTC.
 */
object PeerProtocol {
    const val VERSION = 1
    const val SERVICE_TYPE = "_stillwater._tcp."
    const val TXT_INSTALL_ID = "id"
    const val TXT_VERSION = "v"

    const val PATH_INFO = "/api/v1/info"
    const val PATH_LIBRARY = "/api/v1/library"
    /** Video-only routes: every Stillwater version serves them, and they 404 for other kinds. */
    fun streamPath(videoId: String) = "/api/v1/videos/$videoId/stream"
    fun thumbnailPath(videoId: String) = "/api/v1/videos/$videoId/thumbnail"
    fun subtitlePath(videoId: String, lang: String) = "/api/v1/videos/$videoId/subtitles/$lang"

    /** Any kind (added with the typed catalog, [LibraryDto.files]); same range support. */
    fun fileStreamPath(id: String) = "/api/v1/files/$id/stream"
    fun fileThumbnailPath(id: String) = "/api/v1/files/$id/thumbnail"

    /** A version's payload: ink for a PDF version, text for a Markdown one (the path predates notes). */
    fun versionInkPath(id: String, versionId: String) = "/api/v1/files/$id/versions/$versionId/ink"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
}

@Serializable
data class PeerInfoDto(val protocol: Int, val installId: String, val name: String)

@Serializable
data class FolderDto(val id: Long, val name: String)

@Serializable
data class VideoDto(
    val id: String,
    val title: String,
    val folderId: Long? = null,
    val durationMs: Long? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val addedAt: Long = 0,
    val hasThumbnail: Boolean = false,
    /** Subtitle languages available at [PeerProtocol.subtitlePath]. Added later; defaults keep old peers working. */
    val subtitles: List<String> = emptyList(),
)

/**
 * One file of any kind in the typed catalog. [kind] is a `FileKind` name; a client maps names it
 * doesn't know to OTHER. Kind-specific fields are null (or empty) for the other kinds.
 */
@Serializable
data class FileDto(
    val id: String,
    val title: String,
    val kind: String = "VIDEO",
    val folderId: Long? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val addedAt: Long = 0,
    val hasThumbnail: Boolean = false,
    /** Videos only. */
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val subtitles: List<String> = emptyList(),
    /** PDFs only. */
    val pageCount: Int? = null,
    val sha256: String? = null,
    val versions: List<VersionDto> = emptyList(),
)

@Serializable
data class VersionDto(
    val id: String,
    val parentId: String? = null,
    val parentPeerId: String? = null,
    val name: String? = null,
    val deviceName: String,
    val createdAt: Long,
    val kind: String,
)

@Serializable
data class LibraryDto(
    val installId: String,
    val folders: List<FolderDto>,
    /** Videos only, so a peer from before the typed catalog never sees a file it can't play. */
    val videos: List<VideoDto>,
    /**
     * Every ready file, videos included (added later; empty from older peers). A client reads
     * this when it is non-empty and [videos] otherwise, never both.
     */
    val files: List<FileDto> = emptyList(),
)
