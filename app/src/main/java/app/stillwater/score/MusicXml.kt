package app.stillwater.score

/** MusicXML as a file type: how it's recognised and handed to other apps (#48, #71). */
object MusicXml {
    /** The registered media type of uncompressed MusicXML (`.musicxml`). */
    const val MIME = "application/vnd.recordare.musicxml+xml"

    /** Compressed MusicXML (`.mxl`). */
    const val MXL_MIME = "application/vnd.recordare.musicxml"

    fun isMusicXml(mimeType: String?) = mimeType == MIME || mimeType == MXL_MIME
}
