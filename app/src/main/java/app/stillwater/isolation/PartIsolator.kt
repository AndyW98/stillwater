package app.stillwater.isolation

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Isolates one part of a recording in a resumable work folder: `input.pcm` (+ `input.done`), `chunk-<i>.pcm`,
 * `part.pcm`, `part.m4a`. Rerunning over the same [workDir] skips finished stages. Deleting [workDir] on
 * cancellation is the caller's job.
 */
class PartIsolator(
    private val codec: AudioCodec,
    private val separator: PartSeparator,
    private val workDir: File,
) {
    suspend fun run(source: String, query: PartQuery, onProgress: (Float) -> Unit): File {
        workDir.mkdirs()
        val rate = separator.sampleRate
        val input = File(workDir, "input.pcm")
        val done = File(workDir, "input.done")
        onProgress(0f)
        val total: Long
        if (done.exists() && input.exists()) {
            total = input.length() / 2
        } else {
            done.delete()
            total = codec.decodeMono(source, rate, input)
            done.writeText(total.toString())
        }
        require(total > 0) { "no audio decoded" }
        onProgress(DECODE_SHARE)

        separator.prepare(query)
        val plan = ChunkPlan(total, separator.chunkSeconds * rate, separator.overlapSeconds * rate)
        val windows = plan.chunks
        RandomAccessFile(input, "r").use { raf ->
            for ((i, range) in windows.withIndex()) {
                val file = chunkFile(i)
                currentCoroutineContext().ensureActive()
                if (!file.exists()) {
                    val inChunk = readSamples(raf, range.first, (range.last - range.first + 1).toInt())
                    val out = separator.separate(inChunk)
                    require(out.size == inChunk.size) {
                        "separator returned ${out.size} samples for a ${inChunk.size}-sample chunk"
                    }
                    val tmp = File(workDir, "chunk-$i.pcm.tmp")
                    tmp.writeBytes(toPcm16(out))
                    check(tmp.renameTo(file)) { "could not finalise ${file.name}" }
                }
                onProgress(DECODE_SHARE + CHUNK_SHARE * (i + 1) / windows.size)
            }
        }

        val partPcm = File(workDir, "part.pcm")
        partPcm.outputStream().buffered().use { sink ->
            crossfade(plan, { i -> fromPcm16(chunkFile(i).readBytes()) }) { sink.write(toPcm16(it)) }
        }
        val m4a = File(workDir, "part.m4a")
        codec.encodeAac(partPcm, rate, m4a)
        onProgress(1f)
        return m4a
    }

    private fun chunkFile(i: Int) = File(workDir, "chunk-$i.pcm")

    private fun readSamples(raf: RandomAccessFile, start: Long, count: Int): FloatArray {
        val bytes = ByteArray(count * 2)
        raf.seek(start * 2)
        raf.readFully(bytes)
        return fromPcm16(bytes)
    }

    private fun fromPcm16(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 2) { b.short / 32768f }
    }

    private fun toPcm16(samples: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) b.putShort((s * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
        return b.array()
    }

    private companion object {
        const val DECODE_SHARE = 0.1f
        const val CHUNK_SHARE = 0.8f
    }
}
