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
    fun streamPath(videoId: String) = "/api/v1/videos/$videoId/stream"
    fun thumbnailPath(videoId: String) = "/api/v1/videos/$videoId/thumbnail"
    fun subtitlePath(videoId: String, lang: String) = "/api/v1/videos/$videoId/subtitles/$lang"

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

@Serializable
data class LibraryDto(
    val installId: String,
    val folders: List<FolderDto>,
    val videos: List<VideoDto>,
)
