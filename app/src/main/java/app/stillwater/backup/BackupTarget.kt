package app.stillwater.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** A backup folder: either one the user picked (SAF) or a plain directory (tests). */
interface BackupTarget {
    val displayName: String
    fun exists(path: String): Boolean
    fun openOutput(path: String, mimeType: String = "application/octet-stream"): OutputStream
    fun openInput(path: String): InputStream
    /** A URI the ingest pipeline can copy from. */
    fun uriFor(path: String): String
}

class FileBackupTarget(private val root: File) : BackupTarget {
    override val displayName: String get() = root.name
    override fun exists(path: String) = File(root, path).exists()
    override fun openOutput(path: String, mimeType: String): OutputStream =
        File(root, path).apply { parentFile?.mkdirs() }.outputStream()
    override fun openInput(path: String): InputStream = File(root, path).inputStream()
    override fun uriFor(path: String): String = Uri.fromFile(File(root, path)).toString()
}

/** A folder picked with the system picker (ACTION_OPEN_DOCUMENT_TREE). Paths use '/' separators. */
class DocumentTreeTarget(private val context: Context, private val dir: DocumentFile) : BackupTarget {
    private val resolver: ContentResolver get() = context.contentResolver
    override val displayName: String get() = dir.name ?: "backup"

    private fun find(path: String): DocumentFile? =
        path.split('/').filter { it.isNotEmpty() }.fold(dir as DocumentFile?) { d, part -> d?.findFile(part) }

    override fun exists(path: String) = find(path)?.exists() == true

    override fun openOutput(path: String, mimeType: String): OutputStream {
        val parts = path.split('/').filter { it.isNotEmpty() }
        var d = dir
        for (p in parts.dropLast(1)) d = d.findFile(p)?.takeIf { it.isDirectory } ?: d.createDirectory(p) ?: throw FileNotFoundException(p)
        val name = parts.last()
        d.findFile(name)?.delete()
        // createFile may append an extension based on the MIME type, so pass a neutral one.
        val f = d.createFile("application/octet-stream", name) ?: throw FileNotFoundException(name)
        return resolver.openOutputStream(f.uri) ?: throw FileNotFoundException(name)
    }

    override fun openInput(path: String): InputStream =
        find(path)?.let { resolver.openInputStream(it.uri) } ?: throw FileNotFoundException(path)

    override fun uriFor(path: String): String = find(path)?.uri?.toString() ?: throw FileNotFoundException(path)

    companion object {
        /** Creates `Stillwater backup <stamp>` inside the picked folder. */
        fun createIn(context: Context, tree: Uri, folderName: String): DocumentTreeTarget {
            val root = DocumentFile.fromTreeUri(context, tree) ?: throw FileNotFoundException("Can't open that folder")
            val dir = root.createDirectory(folderName) ?: throw FileNotFoundException("Can't create a folder there")
            return DocumentTreeTarget(context, dir)
        }

        /** Opens a picked backup folder (the one containing stillwater-backup.json). */
        fun open(context: Context, tree: Uri): DocumentTreeTarget {
            val root = DocumentFile.fromTreeUri(context, tree) ?: throw FileNotFoundException("Can't open that folder")
            return DocumentTreeTarget(context, root)
        }
    }
}
