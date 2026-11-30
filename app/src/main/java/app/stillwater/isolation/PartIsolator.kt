package app.stillwater.isolation

import app.stillwater.ai.models.formatModelSize
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Not enough free storage to isolate a part; the message says how much is needed. */
class InsufficientSpaceException(message: String) : IOException(message)

/**
 * Isolates one part of a recording in a resumable work folder. Stages, each skipped on a rerun once done:
 * `input.pcm` (+ `input.done`) → `chunk-<i>.pcm` (+ `chunks.done`, after which `input.pcm` is deleted) →
 * `part.pcm` (+ `part.done`; each chunk file is deleted once it has been read into the crossfade) → `part.m4a`.
 * A run stopped while crossfading can't resume that stage (its chunks are gone) and starts again from the top.
 * Deleting [workDir] on cancellation is the caller's job.
 */
class PartIsolator(
    private val codec: AudioCodec,
    private val separator: PartSeparator,
    private val workDir: File,
    private val freeBytes: (File) -> Long = { it.usableSpace },
) {
    /** [durationMs] (when known) lets the free-space check run before decoding. */
    suspend fun run(source: String, query: PartQuery, durationMs: Long? = null, onProgress: (Float) -> Unit): File {
        workDir.mkdirs()
        val rate = separator.sampleRate
        val input = File(workDir, "input.pcm")
        val inputDone = File(workDir, "input.done")
        val chunksDone = File(workDir, "chunks.done")
        val partPcm = File(workDir, "part.pcm")
        val partDone = File(workDir, "part.done")
        onProgress(0f)

        if (chunksDone.exists() && !partDone.exists() && (0 until chunkCount(chunksDone)).any { !chunkFile(it).exists() }) {
            // Stopped while crossfading: the consumed chunks are gone, so start over.
            workDir.listFiles()?.forEach { it.deleteRecursively() }
        }

        val total: Long
        if (chunksDone.exists()) {
            total = chunksDone.readText().substringBefore(' ').toLong()
        } else if (inputDone.exists() && input.exists()) {
            total = input.length() / 2
        } else {
            inputDone.delete()
            if (durationMs != null && durationMs > 0) {
                requireRoom((durationMs * rate / 1000 * 2 * SPACE_FACTOR).toLong())
            }
            total = codec.decodeMono(source, rate, input)
            inputDone.writeText(total.toString())
        }
        require(total > 0) { "no audio decoded" }
        onProgress(DECODE_SHARE)

        val plan = ChunkPlan(total, separator.chunkSeconds * rate, separator.overlapSeconds * rate)
        val windows = plan.chunks
        if (!chunksDone.exists()) {
            // Chunks (about 1.1 x the input) plus the stitched part (1 x) still to come.
            requireRoom((total * 2 * (SPACE_FACTOR - 1)).toLong() - existingBytes())
            separator.prepare(query)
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
                        tmp.writeBytes(Pcm16.encode(out))
                        check(tmp.renameTo(file)) { "could not finalise ${file.name}" }
                    }
                    onProgress(DECODE_SHARE + CHUNK_SHARE * (i + 1) / windows.size)
                }
            }
            chunksDone.writeText("$total ${windows.size}")
            input.delete()
            inputDone.delete()
        } else {
            onProgress(DECODE_SHARE + CHUNK_SHARE)
        }

        if (!partDone.exists()) {
            val tmp = File(workDir, "part.pcm.tmp")
            tmp.outputStream().buffered().use { sink ->
                crossfade(plan, { i -> readAndDelete(chunkFile(i)) }) { sink.write(Pcm16.encode(it)) }
            }
            partPcm.delete()
            check(tmp.renameTo(partPcm)) { "could not finalise ${partPcm.name}" }
            partDone.writeText("")
        }
        val m4a = File(workDir, "part.m4a")
        codec.encodeAac(partPcm, rate, m4a)
        onProgress(1f)
        return m4a
    }

    private fun chunkFile(i: Int) = File(workDir, "chunk-$i.pcm")

    private fun chunkCount(chunksDone: File): Int = chunksDone.readText().substringAfter(' ', "0").toIntOrNull() ?: 0

    private fun readAndDelete(file: File): FloatArray = Pcm16.decode(file.readBytes()).also { file.delete() }

    private fun existingBytes(): Long = workDir.listFiles()?.filter { it.name.startsWith("chunk-") }?.sumOf { it.length() } ?: 0L

    private fun requireRoom(needed: Long) {
        if (needed <= 0) return
        val free = freeBytes(workDir)
        if (free < needed) {
            throw InsufficientSpaceException(
                "Not enough space: isolating this needs about ${formatModelSize(needed)} free, and ${formatModelSize(free)} is free",
            )
        }
    }

    private fun readSamples(raf: RandomAccessFile, start: Long, count: Int): FloatArray {
        val bytes = ByteArray(count * 2)
        raf.seek(start * 2)
        raf.readFully(bytes)
        return Pcm16.decode(bytes)
    }

    private companion object {
        const val DECODE_SHARE = 0.1f
        const val CHUNK_SHARE = 0.8f

        /** Peak work-folder use, in multiples of the decoded input: input + chunks (~1.1x) + part, and some spare. */
        const val SPACE_FACTOR = 3.5
    }
}
