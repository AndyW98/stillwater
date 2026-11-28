package app.stillwater.core.model

/** Pure helpers for deciding a file's [FileKind] from its MIME type and/or name. */
object FileKinds {
    /** Video and audio extensions the player handles (lower case, no dot). */
    val VIDEO_EXTENSIONS: Set<String> = setOf(
        "mp4", "m4v", "webm", "mkv", "mov", "3gp", "ts", "avi", "mpg", "mpeg", "m4a",
    )

    private val GENERIC_MIMES = setOf("application/octet-stream", "binary/octet-stream")

    /** MP4 is sometimes served under an application type. */
    private val VIDEO_APPLICATION_MIMES = setOf("application/mp4")

    /** True when [mimeType] says nothing about the file: missing, blank or `…/octet-stream`. */
    fun isGeneric(mimeType: String?): Boolean {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        return mime.isNullOrEmpty() || mime in GENERIC_MIMES
    }

    /**
     * The MIME type wins unless it is missing or generic (`application/octet-stream`);
     * then the file name's extension decides. Audio counts as [FileKind.VIDEO] (same player).
     */
    fun detect(mimeType: String?, name: String?): FileKind {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        if (!isGeneric(mime)) {
            return when {
                mime == "application/pdf" -> FileKind.PDF
                mime!!.startsWith("video/") || mime.startsWith("audio/") || mime in VIDEO_APPLICATION_MIMES -> FileKind.VIDEO
                else -> FileKind.OTHER
            }
        }
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when {
            ext == "pdf" -> FileKind.PDF
            ext in VIDEO_EXTENSIONS -> FileKind.VIDEO
            else -> FileKind.OTHER
        }
    }
}
