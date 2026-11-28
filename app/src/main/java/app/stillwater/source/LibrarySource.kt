package app.stillwater.source

import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Provenance
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderOverview
import kotlinx.coroutines.flow.Flow

/**
 * Identifies one library the UI can browse. "This device" is always present; each configured
 * peer is another. A future server source would add a variant here (deliberately not built yet).
 */
sealed interface SourceId {
    data object ThisDevice : SourceId
    data class Peer(val peerId: String) : SourceId
}

/** Grid/list summary of a video. Each source only ever emits its own items. */
data class VideoCard(
    val sourceId: SourceId,
    val id: String,
    val title: String,
    val durationMs: Long?,
    /** Anything Coil can load: a File for local thumbnails, a URL string for remote ones. */
    val thumbnail: Any?,
    val sizeBytes: Long? = null,
    val status: IngestStatus = IngestStatus.READY,
    val progress: Float? = null,
    val error: String? = null,
    val addedAt: Long? = null,
    /** Playback progress 0..1 (null = not started); 1 when watched. */
    val watchFraction: Float? = null,
    val watched: Boolean = false,
    /** When it was last played, for "Continue watching" ordering. */
    val lastPlayedAt: Long? = null,
    /** True when there's a position worth resuming from. */
    val resumable: Boolean = false,
    /** Local only (for now). */
    val favorite: Boolean = false,
)

data class VideoDetail(
    val card: VideoCard,
    val provenance: Provenance,
    val folderId: Long?,
    val folderName: String?,
    val sourceUrl: String?,
    val addedAt: Long?,
    val width: Int?,
    val height: Int?,
    val mimeType: String?,
    /** Local only: whether the library owns the bytes or references a user file. */
    val isReference: Boolean = false,
)

/** What the player needs. Same shape for file://, content:// and peer http:// URLs. */
data class Playback(
    val uri: String,
    val mimeType: String?,
    val title: String,
    /** Sidecar subtitles: language code → URI (file:// locally, http:// from a peer). */
    val subtitles: Map<String, String> = emptyMap(),
)

/**
 * The seam between UI and where a library lives. Local and remote sources share this
 * contract; only the backing URL scheme of [playback] differs. Remote sources are read-only.
 */
interface LibrarySource {
    val id: SourceId
    val provenance: Provenance
    val readOnly: Boolean

    fun folders(): Flow<FolderOverview>
    fun videos(filter: FolderFilter, query: String): Flow<List<VideoCard>>
    fun video(videoId: String): Flow<VideoDetail?>
    suspend fun playback(videoId: String): Playback?
}
