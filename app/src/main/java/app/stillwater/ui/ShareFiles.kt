package app.stillwater.ui

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import app.stillwater.data.local.LocalLibrary
import app.stillwater.source.OpenTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

/**
 * "Share…": hands library files to another app through Android's chooser, as FileProvider content URIs with a
 * temporary read grant (no file:// paths, no storage permission). Stillwater only does this when the person asks.
 */
object ShareFiles {
    /** One file: ACTION_SEND; several: ACTION_SEND_MULTIPLE. The type is the files' own, or a wildcard when they differ. */
    fun intent(files: List<OpenTarget.External>): Intent {
        require(files.isNotEmpty()) { "Nothing to share" }
        val uris = files.map { it.uri.toUri() }
        val type = commonType(files.map { it.mimeType })
        val send = if (files.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single()).putExtra(Intent.EXTRA_TITLE, files.single().title)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.type = type
        send.clipData = ClipData.newRawUri(files.first().title, uris.first()).also { clip ->
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        }
        return send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** The chooser around [send]; the grant is repeated on it so the picked app can read the files. */
    fun chooser(send: Intent): Intent = Intent.createChooser(send, "Share").apply {
        clipData = send.clipData
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** False when no app can take the files. */
    fun start(context: Context, files: List<OpenTarget.External>): Boolean =
        runCatching { context.startActivity(chooser(intent(files))) }.isSuccess

    /** The shared type when every file has the same one, the top-level wildcard (audio, image...) when only that matches, else any. */
    internal fun commonType(types: List<String?>): String {
        val known = types.map { it?.lowercase() }
        val first = known.first() ?: return "*/*"
        if (known.all { it == first }) return first
        val top = first.substringBefore('/')
        return if (known.all { it?.substringBefore('/') == top }) "$top/*" else "*/*"
    }
}

/**
 * Android's "save as" picker (ACTION_CREATE_DOCUMENT) with the file's own type and name. The stock
 * `CreateDocument` contract fixes the type when it is registered; here it changes per file.
 */
class CreateDocumentOfType : androidx.activity.result.contract.ActivityResultContract<UiEvent.SaveCopy, android.net.Uri?>() {
    override fun createIntent(context: Context, input: UiEvent.SaveCopy): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).setType(input.mimeType).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE, input.suggestedName)

    override fun parseResult(resultCode: Int, intent: Intent?): android.net.Uri? =
        intent.takeIf { resultCode == android.app.Activity.RESULT_OK }?.data
}

/** Reads and writes content URIs; the activity backs it with its ContentResolver, tests with fakes. */
interface ContentIo {
    fun openInput(uri: String): InputStream?
    fun openOutput(uri: String): OutputStream?
}

/** [ContentIo] over Android's own resolver. */
internal class ResolverIo(private val resolver: ContentResolver) : ContentIo {
    override fun openInput(uri: String) = resolver.openInputStream(uri.toUri())
    override fun openOutput(uri: String) = resolver.openOutputStream(uri.toUri(), "wt")
}

/** Copies the library file [fileId] to [destination], byte for byte. Null when it worked, else what went wrong. */
internal suspend fun saveCopy(library: LocalLibrary, fileId: String, destination: String, io: ContentIo): String? = try {
    withContext(Dispatchers.IO) {
        val file = library.get(fileId) ?: error("This file is no longer in your library")
        val (path, uri) = library.mediaFileOrUri(file)
        val input = path?.takeIf { it.exists() }?.inputStream() ?: uri?.let(io::openInput) ?: error("The file is missing")
        val output = try {
            io.openOutput(destination) ?: error("Couldn't write to that location")
        } catch (e: Exception) {
            input.close()
            throw e
        }
        copyTo(input, output)
    }
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    "Couldn't save a copy: ${e.message ?: "unknown error"}"
}

/** Copies a library file's bytes to a place the person picked ("Save a copy…"). Returns the byte count. */
internal fun copyTo(input: InputStream, output: OutputStream): Long = input.use { i -> output.use { o -> i.copyTo(o) } }

/** A file name that is safe on shared storage: the title with characters Android file systems reject made harmless. */
internal fun suggestedFileName(title: String, extension: String?): String {
    val clean = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifEmpty { "file" }
    val ext = extension?.trim('.')?.takeIf { it.isNotEmpty() } ?: return clean
    return if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
}
