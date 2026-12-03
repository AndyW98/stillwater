package app.stillwater.score

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** MusicXML as a file type: how it's recognised and handed to other apps (#48, #71). */
object MusicXml {
    /** The registered media type of uncompressed MusicXML (`.musicxml`). */
    const val MIME = "application/vnd.recordare.musicxml+xml"

    /** Compressed MusicXML (`.mxl`). */
    const val MXL_MIME = "application/vnd.recordare.musicxml"

    fun isMusicXml(mimeType: String?) = mimeType == MIME || mimeType == MXL_MIME

    private const val CONTAINER = "META-INF/container.xml"
    private const val MAX_CONTAINER = 256 * 1024
    private const val MAX_SCORE = 16 * 1024 * 1024
    private const val MAX_SCAN = 64 * 1024 * 1024

    /**
     * Reads the stored score. For MXL, [open] can reopen the archive to find the primary rootfile,
     * even when the ZIP lists the score before the container. Nothing is extracted onto disk.
     */
    fun read(compressed: Boolean, open: () -> InputStream): String {
        if (!compressed) return open().bufferedReader().use { it.readText().removePrefix("\uFEFF") }
        val container = readMember(open, CONTAINER, MAX_CONTAINER)
        val bytes = readMember(open, primaryRootfile(container), MAX_SCORE)
        return if (bytes.size >= 2 && (
                bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ||
                    bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()
                )
        ) bytes.toString(Charsets.UTF_16) else bytes.decodeToString().removePrefix("\uFEFF")
    }

    /** The first rootfile is the primary score, regardless of additional representations. */
    internal fun primaryRootfile(container: ByteArray): String {
        val document = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }.parse(container.inputStream())
        val root = document.documentElement
        val files = root.firstChildElement("rootfiles")
        val path = files?.firstChildElement("rootfile")?.getAttribute("full-path").orEmpty()
        if (root.localName != "container" || document.doctype != null || path.isBlank() ||
            path.contains('\\') || path.contains(':') || path.any(Char::isISOControl) ||
            path.split('/').any { it.isEmpty() || it == "." || it == ".." }
        ) throw IOException("This MXL file has no valid primary score")
        return path
    }

    private fun Element.firstChildElement(name: String): Element? =
        generateSequence(firstChild) { it.nextSibling }.filterIsInstance<Element>().firstOrNull { it.localName == name }

    private fun readMember(open: () -> InputStream, name: String, limit: Int): ByteArray {
        ZipInputStream(open().buffered()).use { zip ->
            var budget = MAX_SCAN
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val entry = zip.nextEntry ?: throw IOException("This MXL file is missing $name")
                if (!entry.isDirectory && entry.name == name) return readLimited(zip, minOf(limit, budget))
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    budget -= count
                    if (budget < 0) throw IOException("This MXL archive is too large to read")
                }
            }
        }
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            if (count > limit - output.size()) throw IOException("This MusicXML file is too large to read")
            output.write(buffer, 0, count)
        }
    }
}
