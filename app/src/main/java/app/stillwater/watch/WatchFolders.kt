package app.stillwater.watch

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.stillwater.StillwaterApp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.FileKinds
import app.stillwater.data.db.WatchedFolderDao
import app.stillwater.data.db.WatchedFolderEntity
import app.stillwater.data.db.WatchedSeenEntity
import app.stillwater.data.local.LocalLibrary
import app.stillwater.ingest.IngestRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

data class FoundFile(val uri: String, val name: String, val size: Long?)

/** Lists the files to pick up inside a folder (port, so scanning logic is testable). */
fun interface FolderLister {
    fun listFiles(treeUri: String): List<FoundFile>
}

/** Lists videos and PDFs in a folder picked with the system picker, a few levels deep. */
class DocumentTreeLister(private val context: Context, private val maxDepth: Int = 4) : FolderLister {

    override fun listFiles(treeUri: String): List<FoundFile> =
        DocumentFile.fromTreeUri(context, Uri.parse(treeUri))?.let(::listUnder).orEmpty()

    internal fun listUnder(root: DocumentFile): List<FoundFile> {
        val out = mutableListOf<FoundFile>()
        fun walk(d: DocumentFile, depth: Int) {
            for (f in d.listFiles()) {
                if (f.isDirectory) { if (depth < maxDepth && f.name?.startsWith(".") != true) walk(f, depth + 1); continue }
                val name = f.name ?: continue
                if (isWatchable(f.type, name) && !name.startsWith(".")) out += FoundFile(f.uri.toString(), name, f.length().takeIf { it > 0 })
            }
        }
        walk(root, 0)
        return out
    }

    companion object {
        /**
         * Only videos and PDFs join from watched folders, so the subtitles, artwork and notes
         * that sit next to videos don't flood the library.
         */
        private val WATCHED_KINDS = setOf(FileKind.VIDEO, FileKind.PDF)

        fun isWatchable(mimeType: String?, name: String): Boolean = FileKinds.detect(mimeType, name) in WATCHED_KINDS
    }
}

/**
 * Device folders whose videos and PDFs join the library automatically. Each file is added once; deleting it
 * from the library doesn't bring it back on the next scan.
 */
class WatchFolders(
    private val dao: WatchedFolderDao,
    private val lister: FolderLister,
    private val library: LocalLibrary,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val folders: Flow<List<WatchedFolderEntity>> = dao.observeAll()

    /** Starts watching; returns how many files were added now (0 unless [includeExisting]). */
    suspend fun add(treeUri: String, name: String, targetFolderId: Long?, copy: Boolean, includeExisting: Boolean): Int {
        if (dao.byUri(treeUri) != null) return 0
        val id = dao.insert(WatchedFolderEntity(treeUri = treeUri, name = name, targetFolderId = targetFolderId, copy = copy))
        val w = dao.all().first { it.id == id }
        return if (includeExisting) scan(w) else {
            val files = withContext(Dispatchers.IO) { lister.listFiles(treeUri) }
            dao.markSeen(files.map { WatchedSeenEntity(id, it.uri) })
            dao.scanned(id, clock())
            0
        }
    }

    suspend fun scan(w: WatchedFolderEntity): Int {
        val files = withContext(Dispatchers.IO) { runCatching { lister.listFiles(w.treeUri) }.getOrDefault(emptyList()) }
        val seen = dao.seen(w.id).toSet()
        val fresh = files.filter { it.uri !in seen }
        for (f in fresh) {
            library.ingest(IngestRequest.File(f.uri, keepInPlace = !w.copy, folderId = w.targetFolderId, displayName = f.name))
            dao.markSeen(listOf(WatchedSeenEntity(w.id, f.uri)))
        }
        dao.scanned(w.id, clock())
        return fresh.size
    }

    suspend fun scanAll(): Int = dao.all().sumOf { scan(it) }

    suspend fun remove(id: Long) {
        dao.clearSeen(id)
        dao.delete(id)
    }
}

class WatchFolderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as StillwaterApp).container.watchFolders.scanAll()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<WatchFolderWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("watch-folders", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
