package app.stillwater.peer.server

import app.stillwater.peer.protocol.LibraryDto
import java.io.File
import java.io.InputStream

/** Seekable media bytes the server can stream ranges from. */
interface MediaHandle {
    val length: Long
    val mimeType: String?
    /** A file name with its extension, sent so a download keeps it; null when unknown. */
    val fileName: String? get() = null
    /** Opens a stream positioned at [offset]; caller closes it. */
    fun openAt(offset: Long): InputStream
}

class FileMediaHandle(
    private val file: File,
    override val mimeType: String?,
    override val fileName: String? = null,
) : MediaHandle {
    override val length: Long get() = file.length()
    override fun openAt(offset: Long): InputStream = file.inputStream().also { it.channel.position(offset) }
}

/**
 * What this install exposes to peers: ONLY its own ready, local files.
 * Content streamed from other peers is never re-served (no relaying).
 */
interface ServedLibrary {
    suspend fun snapshot(): LibraryDto
    /** Any kind. */
    suspend fun openFile(id: String): MediaHandle?
    suspend fun fileThumbnail(id: String): File?
    /** Subtitles of a video, by language. */
    suspend fun subtitle(id: String, lang: String): File? = null
    /** A version's payload: a PDF ink layer, or a Markdown note's whole text. */
    suspend fun versionInk(fileId: String, versionId: String): File? = null
}
