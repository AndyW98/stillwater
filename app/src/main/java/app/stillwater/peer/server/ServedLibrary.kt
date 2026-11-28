package app.stillwater.peer.server

import app.stillwater.peer.protocol.LibraryDto
import java.io.File
import java.io.InputStream

/** Seekable media bytes the server can stream ranges from. */
interface MediaHandle {
    val length: Long
    val mimeType: String?
    /** Opens a stream positioned at [offset]; caller closes it. */
    fun openAt(offset: Long): InputStream
}

class FileMediaHandle(private val file: File, override val mimeType: String?) : MediaHandle {
    override val length: Long get() = file.length()
    override fun openAt(offset: Long): InputStream = file.inputStream().also { it.channel.position(offset) }
}

/**
 * What this install exposes to peers: ONLY its own ready, local videos.
 * Content streamed from other peers is never re-served (no relaying).
 */
interface ServedLibrary {
    suspend fun snapshot(): LibraryDto
    suspend fun openMedia(videoId: String): MediaHandle?
    suspend fun thumbnail(videoId: String): File?
    suspend fun subtitle(videoId: String, lang: String): File? = null
}
