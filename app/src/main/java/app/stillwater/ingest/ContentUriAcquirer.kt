package app.stillwater.ingest

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.StorageMode
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/**
 * Acquirer for [app.stillwater.core.model.Origin.LOCAL_FILE]: either copies the picked file
 * into managed storage, or (REFERENCE) verifies it is readable and indexes it in place.
 * The persistable read grant for references is taken by the picker before submit.
 */
class ContentUriAcquirer(
    private val resolver: ContentResolver,
    private val storage: LibraryStorage,
    /** Called after a copy completes so the picker's persisted read grant can be released. */
    private val afterCopy: suspend (uri: String) -> Unit = {},
) : MediaAcquirer {

    override suspend fun acquire(job: AcquireJob, onProgress: suspend (Float?) -> Unit): Acquired =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(job.input)
            val (name, size) = queryNameAndSize(uri)
            // Android gives no type for file:// URIs (staged photos and shared files): fall back on the name's extension.
            val mime = resolver.getType(uri)?.takeUnless { app.stillwater.core.model.FileKinds.isGeneric(it) }
                ?: (name ?: uri.lastPathSegment)?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() }?.let(MediaTypes::mimeForExtension)
                ?: resolver.getType(uri)
            when (job.storageMode) {
                StorageMode.REFERENCE -> {
                    resolver.openFileDescriptor(uri, "r")?.close()
                        ?: throw FileNotFoundException("Can't read the selected file.")
                    Acquired(MediaLocation.Reference(job.input), size, mime, name?.let(TitleHeuristics::fromFileName), fileName = name)
                }
                StorageMode.MANAGED -> {
                    val tmp = storage.tempFile(job.videoId)
                    val input = resolver.openInputStream(uri) ?: throw FileNotFoundException("Can't read the selected file.")
                    val written = input.use { StreamCopy.copy(it, tmp, size, onProgress) }
                    val rel = storage.commitTemp(job.videoId, job.folderId, MediaTypes.extensionFor(mime, name))
                    runCatching { afterCopy(job.input) }
                    Acquired(MediaLocation.Managed(rel), written, mime, name?.let(TitleHeuristics::fromFileName), fileName = name)
                }
            }
        }

    private fun queryNameAndSize(uri: Uri): Pair<String?, Long?> {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val f = java.io.File(uri.path ?: return null to null)
            return f.name to f.length().takeIf { f.exists() }
        }
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null to null
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                (if (ni >= 0 && !c.isNull(ni)) c.getString(ni) else null) to
                    (if (si >= 0 && !c.isNull(si)) c.getLong(si) else null)
            }
        }.getOrNull() ?: (null to null)
    }
}
