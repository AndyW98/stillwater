package app.stillwater.peer.server

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.LocalFile
import app.stillwater.data.local.LocalLibrary
import app.stillwater.peer.protocol.FolderDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.VideoDto
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.InputStream

/** Exposes THIS device's ready local videos to peers. */
class LocalServedLibrary(
    private val library: LocalLibrary,
    private val resolver: ContentResolver,
    private val installId: String,
) : ServedLibrary {

    override suspend fun snapshot(): LibraryDto {
        val folders = library.folderOverview().first().folders.map { FolderDto(it.id, it.name) }
        // Until the typed catalog, peers see videos only (an older peer would try to play anything listed).
        val videos = library.allReady().filter { it.kind == FileKind.VIDEO }.map { v ->
            VideoDto(
                id = v.id, title = v.title, folderId = v.folderId, durationMs = v.video?.durationMs,
                sizeBytes = v.sizeBytes, mimeType = v.mimeType, width = v.video?.width, height = v.video?.height,
                addedAt = v.addedAt, hasThumbnail = library.thumbnailFile(v) != null,
                subtitles = library.subtitles(v.id).keys.sorted(),
            )
        }
        return LibraryDto(installId, folders, videos)
    }

    /** A file this install serves on the `/videos` routes: a video, present in the library. */
    private suspend fun servedVideo(id: String): LocalFile? = library.get(id)?.takeIf { it.kind == FileKind.VIDEO }

    override suspend fun openMedia(videoId: String): MediaHandle? {
        val v = servedVideo(videoId)?.takeIf { it.status == IngestStatus.READY } ?: return null
        val (file, uri) = library.mediaFileOrUri(v)
        return when {
            file != null && file.exists() -> FileMediaHandle(file, v.mimeType)
            uri != null -> ContentMediaHandle(resolver, Uri.parse(uri), v.mimeType, v.sizeBytes).takeIf { it.length > 0 }
            else -> null
        }
    }

    override suspend fun subtitle(videoId: String, lang: String): File? =
        servedVideo(videoId)?.let { library.subtitles(it.id)[lang] }

    override suspend fun thumbnail(videoId: String): File? =
        servedVideo(videoId)?.let { library.thumbnailFile(it) }
}

/** Range-capable access to a user file the library only references. */
private class ContentMediaHandle(
    private val resolver: ContentResolver,
    private val uri: Uri,
    override val mimeType: String?,
    knownSize: Long?,
) : MediaHandle {
    override val length: Long = runCatching {
        resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
    }.getOrNull()?.takeIf { it > 0 } ?: (knownSize ?: -1)

    override fun openAt(offset: Long): InputStream {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: throw java.io.FileNotFoundException(uri.toString())
        val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
        runCatching { stream.channel.position(offset) }.onFailure { stream.skipFully(offset) }
        return stream
    }

    private fun InputStream.skipFully(n: Long) {
        var left = n
        while (left > 0) {
            val s = skip(left)
            if (s <= 0) { if (read() < 0) return else left-- } else left -= s
        }
    }
}
