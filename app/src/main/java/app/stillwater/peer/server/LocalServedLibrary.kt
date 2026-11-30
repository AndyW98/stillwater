package app.stillwater.peer.server

import android.content.ContentResolver
import android.net.Uri
import androidx.core.net.toUri
import android.os.ParcelFileDescriptor
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.FileKinds
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.data.local.LocalFile
import app.stillwater.data.local.LocalLibrary
import app.stillwater.ingest.MediaTypes
import app.stillwater.peer.protocol.FileDto
import app.stillwater.peer.protocol.FolderDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.VideoDto
import app.stillwater.peer.protocol.VersionDto
import app.stillwater.storage.LibraryStorage
import app.stillwater.versions.LocalVersions
import app.stillwater.versions.VersionDao
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.InputStream

/** Exposes THIS device's ready local files to peers. */
class LocalServedLibrary(
    private val library: LocalLibrary,
    private val resolver: ContentResolver,
    private val installId: String,
    private val versions: VersionDao? = null,
    private val storage: LibraryStorage? = null,
    private val hashFor: suspend (String) -> String? = { null },
) : ServedLibrary {

    override suspend fun snapshot(): LibraryDto {
        val folders = library.folderOverview().first().folders.map { FolderDto(it.id, it.name) }
        val layers = versions?.allVersions().orEmpty().groupBy { it.fileId }
        val files = library.allReady().map { f ->
            val subtitles = if (f.kind == FileKind.VIDEO) library.subtitles(f.id).keys.sorted() else emptyList()
            FileDto(
                id = f.id, title = f.title, kind = f.kind.name, folderId = f.folderId, sizeBytes = f.sizeBytes,
                mimeType = f.mimeType, addedAt = f.addedAt, hasThumbnail = library.thumbnailFile(f) != null,
                durationMs = f.video?.durationMs, width = f.video?.width, height = f.video?.height,
                subtitles = subtitles, pageCount = f.pdf?.pageCount,
                sha256 = if (f.kind == FileKind.PDF || f.kind == FileKind.MARKDOWN || f.id in layers) hashFor(f.id) else null,
                versions = layers[f.id].orEmpty().map {
                    VersionDto(it.id, it.parentVersionId ?: it.parentId, it.parentPeerId, it.name, it.deviceName, it.createdAt, it.kind)
                },
            )
        }
        // `videos` stays video-only: an older peer would try to play anything listed there.
        val videos = files.filter { it.kind == FileKind.VIDEO.name }.map { v ->
            VideoDto(
                id = v.id, title = v.title, folderId = v.folderId, durationMs = v.durationMs,
                sizeBytes = v.sizeBytes, mimeType = v.mimeType, width = v.width, height = v.height,
                addedAt = v.addedAt, hasThumbnail = v.hasThumbnail, subtitles = v.subtitles,
            )
        }
        return LibraryDto(installId, folders, videos, files)
    }

    /** A file this install serves on the `/videos` routes: a video, present in the library. */
    private suspend fun servedVideo(id: String): LocalFile? = library.get(id)?.takeIf { it.kind == FileKind.VIDEO }

    override suspend fun openMedia(videoId: String): MediaHandle? =
        servedVideo(videoId)?.let { handle(it, it.mimeType, fileName = null) }

    /** Any kind. A generic type is replaced by the kind's, and the name carries the stored extension. */
    override suspend fun openFile(id: String): MediaHandle? {
        val f = library.get(id) ?: return null
        val ext = when (val loc = f.location) {
            is MediaLocation.Managed -> fileExtension(loc.relativePath)
            is MediaLocation.Reference, null -> null
        } ?: if (f.kind == FileKind.PDF) "pdf" else null
        val mime = f.mimeType?.takeUnless { FileKinds.isGeneric(it) } ?: ext?.let(MediaTypes::mimeForExtension) ?: when (f.kind) {
            FileKind.VIDEO -> "video/*"
            FileKind.PDF -> "application/pdf"
            FileKind.MARKDOWN -> "text/markdown"
            FileKind.OTHER -> null
        }
        val name = f.title.takeIf { it.isNotBlank() }?.let { t -> if (ext == null || t.endsWith(".$ext", ignoreCase = true)) t else "$t.$ext" }
        return handle(f, mime, name)
    }

    private fun handle(f: LocalFile, mime: String?, fileName: String?): MediaHandle? {
        if (f.status != IngestStatus.READY) return null
        val (file, uri) = library.mediaFileOrUri(f)
        return when {
            file != null && file.exists() -> FileMediaHandle(file, mime, fileName)
            uri != null -> ContentMediaHandle(resolver, uri.toUri(), mime, f.sizeBytes, fileName).takeIf { it.length > 0 }
            else -> null
        }
    }

    override suspend fun subtitle(videoId: String, lang: String): File? =
        servedVideo(videoId)?.let { library.subtitles(it.id)[lang] }

    override suspend fun thumbnail(videoId: String): File? =
        servedVideo(videoId)?.let { library.thumbnailFile(it) }

    override suspend fun versionInk(fileId: String, versionId: String): File? {
        val row = versions?.version(versionId) ?: return null
        if (row.fileId != fileId || row.kind !in LocalVersions.KINDS) return null
        if (library.get(fileId)?.status != IngestStatus.READY) return null
        return storage?.resolve(row.payloadPath)?.takeIf { it.isFile }
    }

    override suspend fun fileThumbnail(id: String): File? =
        library.get(id)?.takeIf { it.status == IngestStatus.READY }?.let { library.thumbnailFile(it) }
}

/** Lower-case extension of a path's last segment, or null. */
private fun fileExtension(path: String): String? =
    path.substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() && it.length <= 8 }

/** Range-capable access to a user file the library only references. */
private class ContentMediaHandle(
    private val resolver: ContentResolver,
    private val uri: Uri,
    override val mimeType: String?,
    knownSize: Long?,
    override val fileName: String?,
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
