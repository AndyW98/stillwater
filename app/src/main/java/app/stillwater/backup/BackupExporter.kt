package app.stillwater.backup

import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.StillwaterDatabase
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ExportResult(val videos: Int, val filesCopied: Int, val bytesCopied: Long)

/** Writes the library's metadata (and optionally its own video files) into a [BackupTarget]. */
class BackupExporter(
    private val db: StillwaterDatabase,
    private val storage: LibraryStorage,
    private val appVersion: String,
    private val device: String,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Extra sections contributed by other features (tags, subscriptions, …). */
    private val extend: suspend (BackupManifest) -> BackupManifest = { it },
) {
    /** Total size of the video files an export with files would copy. */
    suspend fun filesSize(): Long = db.localFiles().all().map { it.file }
        .filter { it.status == IngestStatus.READY && it.storageMode == StorageMode.MANAGED }
        .sumOf { v -> v.location?.let { runCatching { storage.resolve(it).length() }.getOrDefault(0) } ?: 0 }

    suspend fun export(
        target: BackupTarget,
        includeFiles: Boolean,
        onProgress: suspend (done: Int, total: Int, current: String?) -> Unit = { _, _, _ -> },
    ): ExportResult = withContext(Dispatchers.IO) {
        val folders = db.folders().all()
        val folderNames = folders.associate { it.id to it.name }
        val rows = db.localFiles().all()
        val tagLinks = db.tags().allLinks().groupBy({ it.fileId }, { it.tagId })
        val taken = mutableSetOf<String>()
        var copied = 0
        var bytes = 0L

        val videos = rows.mapIndexed { i, row ->
            val v = row.file
            currentCoroutineContext().ensureActive()
            onProgress(i, rows.size, v.title)
            val file = if (includeFiles && v.status == IngestStatus.READY && v.storageMode == StorageMode.MANAGED) {
                v.location?.let { rel -> runCatching { storage.resolve(rel) }.getOrNull() }?.takeIf { it.exists() }?.let { src ->
                    val path = BackupNames.videoPath(v.folderId?.let(folderNames::get), v.title, src.extension, taken)
                    src.inputStream().use { input -> target.openOutput(path, v.mimeType ?: "video/*").use { input.copyTo(it, 256 * 1024) } }
                    copied++
                    bytes += src.length()
                    path
                }
            } else null
            BackupVideo(
                id = v.id, title = v.title, folderId = v.folderId, origin = v.origin.name, storageMode = v.storageMode.name,
                sourceUrl = v.sourceUrl, referenceUri = if (v.storageMode == StorageMode.REFERENCE) v.location else null,
                durationMs = row.video?.durationMs, sizeBytes = v.sizeBytes, mimeType = v.mimeType, width = row.video?.width, height = row.video?.height,
                addedAt = v.addedAt, file = file, favorite = v.favorite, tagIds = tagLinks[v.id].orEmpty(),
            )
        }
        val manifest = extend(
            BackupManifest(
                exportedAt = clock(), appVersion = appVersion, device = device,
                folders = folders.map { BackupFolder(it.id, it.name) },
                videos = videos,
                playback = db.playback().all().map { BackupPlayback(it.key, it.positionMs, it.durationMs, it.watched, it.updatedAt) },
                peers = db.peers().all().map { BackupPeer(it.installId, it.name) },
                tags = db.tags().all().map { BackupTag(it.id, it.name) },
            ),
        )
        // Written last: a backup with a manifest is a complete backup.
        target.openOutput(BackupManifest.FILE_NAME, "application/json").use {
            it.write(BackupManifest.json.encodeToString(BackupManifest.serializer(), manifest).toByteArray())
        }
        onProgress(rows.size, rows.size, null)
        ExportResult(videos.size, copied, bytes)
    }
}
