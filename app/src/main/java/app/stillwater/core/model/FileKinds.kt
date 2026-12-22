package app.stillwater.core.model

/** Pure helpers for deciding a file's [FileKind] from its MIME type and/or name. */
object FileKinds {
    /** Video and audio extensions the player handles (lower case, no dot). */
    val VIDEO_EXTENSIONS: Set<String> = setOf(
        "mp4", "m4v", "webm", "mkv", "mov", "3gp", "ts", "avi", "mpg", "mpeg", "m4a",
    )

    val MARKDOWN_EXTENSIONS: Set<String> = setOf("md", "markdown")
    private val MARKDOWN_MIMES = setOf("text/markdown", "text/x-markdown")

    val MIDI_EXTENSIONS: Set<String> = setOf("mid", "midi")
    val MIDI_MIMES: Set<String> = setOf("audio/midi", "audio/mid", "audio/x-midi", "audio/x-mid", "application/midi", "application/x-midi")

    private val GENERIC_MIMES = setOf("application/octet-stream", "binary/octet-stream")

    /** MP4 is sometimes served under an application type. */
    private val VIDEO_APPLICATION_MIMES = setOf("application/mp4")

    /** True when [mimeType] says nothing about the file: missing, blank or `…/octet-stream`. */
    fun isGeneric(mimeType: String?): Boolean {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        return mime.isNullOrEmpty() || mime in GENERIC_MIMES
    }

    /**
     * A MIME type naming a video, PDF, Markdown or MIDI wins. Otherwise (missing, generic, or some other type, as
     * `application/x-matroska` often is) the file name's extension decides, so a known video or
     * PDF extension isn't lost to a vague or wrong MIME type. Audio counts as [FileKind.VIDEO]
     * (same player), except MIDI: it holds notes, not sound.
     */
    fun detect(mimeType: String?, name: String?): FileKind {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        when {
            isGeneric(mime) -> Unit
            mime == "application/pdf" -> return FileKind.PDF
            mime in MARKDOWN_MIMES -> return FileKind.MARKDOWN
            mime in MIDI_MIMES -> return FileKind.MIDI
            mime!!.startsWith("video/") || mime.startsWith("audio/") || mime in VIDEO_APPLICATION_MIMES -> return FileKind.VIDEO
        }
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when {
            ext == "pdf" -> FileKind.PDF
            ext in MARKDOWN_EXTENSIONS -> FileKind.MARKDOWN
            ext in MIDI_EXTENSIONS -> FileKind.MIDI
            ext in VIDEO_EXTENSIONS -> FileKind.VIDEO
            else -> FileKind.OTHER
        }
    }
}
