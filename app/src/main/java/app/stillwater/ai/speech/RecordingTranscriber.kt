package app.stillwater.ai.speech

import app.stillwater.ai.models.formatModelSize
import app.stillwater.isolation.AudioCodec
import app.stillwater.isolation.InsufficientSpaceException
import app.stillwater.isolation.Pcm16
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

/**
 * Transcribes a recording in a resumable work folder. Stages, each skipped on a rerun once done:
 * `input.pcm` (+ `input.done`: the recording decoded to 16 kHz mono) → `seg-<i>.tsv` per 30 s chunk (its segments,
 * times from the start of the recording) → the segments in order. A rerun after a stop continues with the
 * first chunk without a file, primed with the text before it. Deleting [workDir] is the caller's job.
 */
class RecordingTranscriber(
    private val codec: AudioCodec,
    private val engine: SpeechToText,
    private val workDir: File,
    private val language: String? = null,
    private val freeBytes: (File) -> Long = { it.usableSpace },
) {
    suspend fun run(source: String, durationMs: Long? = null, onProgress: (Float) -> Unit): List<TranscriptSegment> {
        workDir.mkdirs()
        val input = File(workDir, "input.pcm")
        val inputDone = File(workDir, "input.done")
        onProgress(0f)
        val total: Long = if (inputDone.exists() && input.exists()) {
            input.length() / 2
        } else {
            inputDone.delete()
            if (durationMs != null && durationMs > 0) requireRoom(durationMs * SAMPLE_RATE / 1000 * 2 + SPARE_BYTES)
            codec.decodeMono(source, SAMPLE_RATE, input).also { inputDone.writeText(it.toString()) }
        }
        onProgress(DECODE_SHARE)
        if (total <= 0) return emptyList()

        val chunks = transcriptionChunks(total, CHUNK_SECONDS * SAMPLE_RATE.toLong(), MIN_LAST_SECONDS * SAMPLE_RATE.toLong())
        var previousText: String? = null
        var resumed = true // the first chunk this run transcribes follows a stop (or is the first): prime it
        RandomAccessFile(input, "r").use { raf ->
            for ((i, range) in chunks.withIndex()) {
                currentCoroutineContext().ensureActive()
                val file = segmentFile(i)
                if (file.exists()) {
                    previousText = readSegments(file).lastOrNull()?.text ?: previousText
                    resumed = true
                } else {
                    val samples = readSamples(raf, range.first, (range.last - range.first + 1).toInt())
                    val offsetMs = range.first * 1000 / SAMPLE_RATE
                    val segments = if (isSilent(samples)) {
                        emptyList() // whisper tends to invent words for silence
                    } else {
                        val prompt = if (resumed) previousText?.takeLast(PROMPT_CHARS) else null
                        transcribeCancellable(engine, samples, language, prompt)
                            .map { it.copy(startMs = it.startMs + offsetMs, endMs = it.endMs + offsetMs) }
                    }
                    resumed = false
                    val tmp = File(workDir, "${file.name}.tmp")
                    tmp.writeText(encodeSegments(segments))
                    check(tmp.renameTo(file)) { "could not finalise ${file.name}" }
                    previousText = segments.lastOrNull()?.text ?: previousText
                }
                onProgress(DECODE_SHARE + (1 - DECODE_SHARE) * (i + 1) / chunks.size)
            }
        }
        return chunks.indices.flatMap { readSegments(segmentFile(it)) }
    }

    private fun segmentFile(i: Int) = File(workDir, "seg-$i.tsv")

    private fun readSegments(file: File) = decodeSegments(file.readText())

    private fun readSamples(raf: RandomAccessFile, start: Long, count: Int): FloatArray {
        val bytes = ByteArray(count * 2)
        raf.seek(start * 2)
        raf.readFully(bytes)
        return Pcm16.decode(bytes)
    }

    private fun requireRoom(needed: Long) {
        val free = freeBytes(workDir)
        if (free < needed) {
            throw InsufficientSpaceException(
                "Not enough space: transcribing this needs about ${formatModelSize(needed)} free, and ${formatModelSize(free)} is free",
            )
        }
    }

    companion object {
        /** whisper.cpp's input rate. */
        const val SAMPLE_RATE = 16_000

        /** Whisper's own window: each chunk is one model pass. */
        const val CHUNK_SECONDS = 30

        /** A shorter tail joins the chunk before it (whisper does poorly on a second or two of audio). */
        const val MIN_LAST_SECONDS = 5

        private const val DECODE_SHARE = 0.05f
        private const val PROMPT_CHARS = 200
        private const val SPARE_BYTES = 20_000_000L
    }
}

/** Sample ranges of [total] samples in chunks of [chunk]; a final piece under [minLast] joins the one before. */
fun transcriptionChunks(total: Long, chunk: Long, minLast: Long): List<LongRange> {
    if (total <= 0) return emptyList()
    val ranges = mutableListOf<LongRange>()
    var start = 0L
    while (start < total) {
        val end = minOf(start + chunk, total)
        ranges += start until end
        start = end
    }
    if (ranges.size > 1 && ranges.last().let { it.last - it.first + 1 } < minLast) {
        val tail = ranges.removeAt(ranges.lastIndex)
        ranges[ranges.lastIndex] = ranges.last().first..tail.last
    }
    return ranges
}

/** True when [samples] never rise above a whisper (peak under about -50 dBFS). */
fun isSilent(samples: FloatArray, threshold: Float = 0.003f): Boolean = samples.none { abs(it) > threshold }

/** One segment per line: `start<TAB>end<TAB>text` (tabs and line breaks in the text become spaces). */
fun encodeSegments(segments: List<TranscriptSegment>): String = segments.joinToString("") {
    "${it.startMs}\t${it.endMs}\t${it.text.replace(Regex("[\\t\\r\\n]"), " ")}\n"
}

fun decodeSegments(text: String): List<TranscriptSegment> = text.lineSequence().filter { it.isNotEmpty() }.mapNotNull { line ->
    val parts = line.split('\t', limit = 3)
    if (parts.size < 3) return@mapNotNull null
    val start = parts[0].toLongOrNull() ?: return@mapNotNull null
    val end = parts[1].toLongOrNull() ?: return@mapNotNull null
    TranscriptSegment(start, end, parts[2])
}.toList()
