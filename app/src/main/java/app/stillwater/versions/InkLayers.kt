package app.stillwater.versions

import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.ImmutableStrokeInputBatch
import androidx.ink.strokes.StrokeInputBatch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One drawn stroke (brush plus input points); the Ink library's own type. */
typealias InkStroke = androidx.ink.strokes.Stroke

/**
 * Persists one version's ink layer: strokes per 0-based PDF page. A port, generic in the stroke type because
 * Ink's strokes need its native library, which doesn't load on the JVM: tests use a fake with plain values.
 */
interface InkStore<S> {
    fun save(path: File, strokes: Map<Int, List<S>>)

    /** Empty when [path] doesn't exist. */
    fun load(path: File): Map<Int, List<S>>
}

/**
 * [InkStore] on `androidx.ink` storage. The library encodes brush families and stroke inputs but not whole
 * strokes, so each stroke is written as brush family + colour/size/epsilon + inputs. Layout (big endian):
 * magic, format version, page count, then per page: index, stroke count, then per stroke the fields above,
 * the two blobs length-prefixed. Older versions get their own branch in [load]; newer ones are rejected.
 *
 * [load] throws only [IOException] for any damaged or unreadable file ("Corrupt ink layer: path").
 */
@OptIn(androidx.ink.brush.ExperimentalInkCustomBrushApi::class)
class AndroidInkStore : InkStore<InkStroke> {
    override fun save(path: File, strokes: Map<Int, List<InkStroke>>) {
        val pages = strokes.filterValues { it.isNotEmpty() }
        val tmp = File(path.parentFile, path.name + ".tmp")
        try {
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeInt(pages.size)
                for ((page, list) in pages) {
                    out.writeInt(page)
                    out.writeInt(list.size)
                    for (s in list) {
                        out.writeInt(s.brush.colorIntArgb)
                        out.writeFloat(s.brush.size)
                        out.writeFloat(s.brush.epsilon)
                        out.writeBlob { s.brush.family.encode(it) }
                        out.writeBlob { s.inputs.encode(it) }
                    }
                }
            }
            Files.move(tmp.toPath(), path.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete() // no-op after a successful move
        }
    }

    override fun load(path: File): Map<Int, List<InkStroke>> {
        if (!path.exists()) return emptyMap()
        try {
            val inp = DataInputStream(ByteArrayInputStream(path.readBytes()))
            if (inp.readInt() != MAGIC) throw IOException("Not an ink layer")
            val version = inp.readInt()
            if (version > VERSION) throw IOException("Written by a newer app version ($version)")
            if (version < 1) throw IOException("Unknown format version $version")
            // Version 1 is the only one so far; a future version branches here.
            return buildMap {
                repeat(inp.readCount(MIN_PAGE_BYTES)) {
                    val page = inp.readInt()
                    put(page, List(inp.readCount(MIN_STROKE_BYTES)) {
                        val color = inp.readInt()
                        val size = inp.readFloat()
                        val epsilon = inp.readFloat()
                        val family = inp.readBlob { BrushFamily.decode(it) }
                        val inputs: ImmutableStrokeInputBatch = inp.readBlob { StrokeInputBatch.decode(it) }
                        InkStroke(Brush.createWithColorIntArgb(family, color, size, epsilon), inputs)
                    })
                }
            }
        } catch (e: IOException) {
            throw IOException("Corrupt ink layer: $path (${e.message})", e)
        } catch (e: RuntimeException) { // Ink decoders and constructors don't document their failure types
            throw IOException("Corrupt ink layer: $path", e)
        }
    }

    /** A count that the bytes still unread could possibly hold at [minBytesEach] per item. */
    private fun DataInputStream.readCount(minBytesEach: Int): Int {
        val n = readInt()
        if (n < 0 || n.toLong() * minBytesEach > available()) throw IOException("Bad count $n")
        return n
    }

    private fun DataOutputStream.writeBlob(encode: (java.io.OutputStream) -> Unit) {
        val bytes = ByteArrayOutputStream().also(encode).toByteArray()
        writeInt(bytes.size)
        write(bytes)
    }

    private fun <T> DataInputStream.readBlob(decode: (java.io.InputStream) -> T): T {
        val n = readInt()
        if (n < 0 || n > available()) throw IOException("Bad length $n")
        val bytes = ByteArray(n).also { readFully(it) }
        return decode(ByteArrayInputStream(bytes))
    }

    private companion object {
        const val MAGIC = 0x53574E4B // "SWNK"
        const val VERSION = 1
        const val MIN_PAGE_BYTES = 8 // index + stroke count
        const val MIN_STROKE_BYTES = 20 // colour, size, epsilon, two blob lengths
    }
}
