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
 * magic, page count, then per page: index, stroke count, then per stroke the fields above, the two blobs length-prefixed.
 */
@OptIn(androidx.ink.brush.ExperimentalInkCustomBrushApi::class)
class AndroidInkStore : InkStore<InkStroke> {
    override fun save(path: File, strokes: Map<Int, List<InkStroke>>) {
        val pages = strokes.filterValues { it.isNotEmpty() }
        val tmp = File(path.parentFile, path.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(MAGIC)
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
        check(tmp.renameTo(path) || (path.delete() && tmp.renameTo(path))) { "Could not write $path" }
    }

    override fun load(path: File): Map<Int, List<InkStroke>> {
        if (!path.exists()) return emptyMap()
        return DataInputStream(path.inputStream().buffered()).use { inp ->
            require(inp.readInt() == MAGIC) { "Not an ink layer: $path" }
            buildMap {
                repeat(inp.readInt()) {
                    val page = inp.readInt()
                    put(page, List(inp.readInt()) {
                        val color = inp.readInt()
                        val size = inp.readFloat()
                        val epsilon = inp.readFloat()
                        val family = inp.readBlob { BrushFamily.decode(it) }
                        val inputs: ImmutableStrokeInputBatch = inp.readBlob { StrokeInputBatch.decode(it) }
                        InkStroke(Brush.createWithColorIntArgb(family, color, size, epsilon), inputs)
                    })
                }
            }
        }
    }

    private fun DataOutputStream.writeBlob(encode: (java.io.OutputStream) -> Unit) {
        val bytes = ByteArrayOutputStream().also(encode).toByteArray()
        writeInt(bytes.size)
        write(bytes)
    }

    private fun <T> DataInputStream.readBlob(decode: (java.io.InputStream) -> T): T {
        val bytes = ByteArray(readInt()).also { readFully(it) }
        return decode(ByteArrayInputStream(bytes))
    }

    private companion object {
        const val MAGIC = 0x53574E4B // "SWNK"
    }
}
