package app.stillwater.isolation

import android.content.ContentResolver
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * [AudioCodec] on Android's `MediaExtractor`, `MediaCodec` and `MediaMuxer`.
 *
 * **Device-only.** Robolectric has no real codecs, so this class is not covered by JVM tests; check it on a device.
 *
 * [decodeMono] averages all channels to mono and resamples with one [StreamingResampler] per decode, which carries its
 * read position across decoder buffers so the output stays in sync with the source (a new one starts if the decoder
 * reports a different sample rate mid-stream). [encodeAac] writes AAC-LC (mono, 96 kbps) into an MPEG-4 container.
 */
class AndroidAudioCodec(private val resolver: ContentResolver) : AudioCodec {

    override suspend fun decodeMono(source: String, sampleRate: Int, out: File): Long = withContext(Dispatchers.IO) {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val extractor = MediaExtractor()
        var descriptor: Closeable? = null
        var codec: MediaCodec? = null
        var codecStarted = false
        try {
            descriptor = setSource(extractor, source)
            val track = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track")
            extractor.selectTrack(track)
            val trackFormat = extractor.getTrackFormat(track)
            val mime = checkNotNull(trackFormat.getString(MediaFormat.KEY_MIME))

            var channels = trackFormat.intOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var inputRate = trackFormat.intOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
            var encoding = trackFormat.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            var resampler = StreamingResampler(inputRate, sampleRate)

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()
            codecStarted = true

            val info = MediaCodec.BufferInfo()
            var written = 0L
            var inputDone = false
            var outputDone = false
            BufferedOutputStream(out.outputStream()).use { sink ->
                while (!outputDone) {
                    ensureActive()
                    if (!inputDone) {
                        val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val buffer = checkNotNull(decoder.getInputBuffer(inIndex))
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                // No more compressed samples: send an empty end-of-stream buffer.
                                decoder.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val format = decoder.outputFormat
                            channels = format.intOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            val newRate = format.intOr(MediaFormat.KEY_SAMPLE_RATE, inputRate)
                            if (newRate != inputRate) {
                                inputRate = newRate
                                resampler = StreamingResampler(inputRate, sampleRate)
                            }
                            encoding = format.intOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        }
                        outIndex >= 0 -> {
                            if (info.size > 0) {
                                val buffer = checkNotNull(decoder.getOutputBuffer(outIndex))
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val mono = toMono(buffer.slice().order(ByteOrder.nativeOrder()), channels, encoding)
                                val resampled = resampler.process(mono)
                                sink.write(toPcm16(resampled))
                                written += resampled.size
                            }
                            decoder.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                        // INFO_TRY_AGAIN_LATER (and the deprecated INFO_OUTPUT_BUFFERS_CHANGED): poll again.
                    }
                }
            }
            written
        } finally {
            codec?.let { c ->
                if (codecStarted) runCatching { c.stop() }
                c.release()
            }
            extractor.release()
            runCatching { descriptor?.close() }
        }
    }

    override suspend fun encodeAac(pcm: File, sampleRate: Int, out: File) = withContext(Dispatchers.IO) {
        require(sampleRate > 0) { "sampleRate must be positive" }
        if (pcm.length() < 2) throw IOException("No PCM samples to encode")
        val format = MediaFormat.createAudioFormat(AAC_MIME, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_BYTES)
        }
        var codec: MediaCodec? = null
        var codecStarted = false
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var succeeded = false
        try {
            val encoder = MediaCodec.createEncoderByType(AAC_MIME)
            codec = encoder
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            codecStarted = true
            val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux

            val info = MediaCodec.BufferInfo()
            var track = -1
            var samplesQueued = 0L
            var samplesWritten = 0
            var inputDone = false
            var outputDone = false
            pcm.inputStream().buffered().use { input ->
                val chunk = ByteArray(MAX_INPUT_BYTES)
                while (!outputDone) {
                    ensureActive()
                    if (!inputDone) {
                        val inIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val buffer = checkNotNull(encoder.getInputBuffer(inIndex))
                            buffer.clear()
                            val want = minOf(buffer.capacity(), chunk.size) and 1.inv() // whole 16-bit samples
                            val read = readUpTo(input, chunk, want) and 1.inv() // drops a trailing odd byte
                            val ptsUs = samplesQueued * 1_000_000L / sampleRate
                            if (read == 0) {
                                encoder.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                buffer.put(chunk, 0, read)
                                encoder.queueInputBuffer(inIndex, 0, read, ptsUs, 0)
                                samplesQueued += read / 2
                            }
                        }
                    }
                    val outIndex = encoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) throw IOException("Encoder output format changed twice")
                            track = mux.addTrack(encoder.outputFormat)
                            mux.start()
                            muxerStarted = true
                        }
                        outIndex >= 0 -> {
                            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            // Codec config (CSD) already reached the muxer through the output format.
                            if (!isConfig && info.size > 0) {
                                if (!muxerStarted) throw IOException("Encoder produced data before its format")
                                val buffer = checkNotNull(encoder.getOutputBuffer(outIndex))
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                mux.writeSampleData(track, buffer, info)
                                samplesWritten++
                            }
                            encoder.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                        // INFO_TRY_AGAIN_LATER (and the deprecated INFO_OUTPUT_BUFFERS_CHANGED): poll again.
                    }
                }
            }
            if (samplesWritten == 0) throw IOException("Encoder produced no audio")
            succeeded = true
            Unit
        } finally {
            codec?.let { c ->
                if (codecStarted) runCatching { c.stop() }
                c.release()
            }
            muxer?.let { m ->
                // stop() finalises the MP4; it throws when nothing was written, so only call it after a clean run.
                val stop = if (muxerStarted) runCatching { m.stop() } else Result.success(Unit)
                m.release()
                if (succeeded) stop.getOrElse { throw IOException("Could not finalise ${out.name}", it) }
            }
            if (!succeeded) out.delete()
        }
    }

    /** Points [extractor] at [source]; returns the descriptor to close after the extractor is released, if any. */
    private fun setSource(extractor: MediaExtractor, source: String): Closeable? {
        val uri = source.toUri()
        return when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> {
                val afd = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("Cannot open $source")
                try {
                    extractor.setDataSource(afd)
                } catch (e: Throwable) {
                    afd.close()
                    throw e
                }
                afd
            }
            ContentResolver.SCHEME_FILE -> {
                extractor.setDataSource(uri.path ?: throw IOException("No path in $source"))
                null
            }
            null -> {
                extractor.setDataSource(source) // a bare file path
                null
            }
            else -> throw IOException("Unsupported source scheme: ${uri.scheme}")
        }
    }

    private fun MediaFormat.intOr(key: String, fallback: Int): Int = if (containsKey(key)) getInteger(key) else fallback

    private companion object {
        const val AAC_MIME = MediaFormat.MIMETYPE_AUDIO_AAC // "audio/mp4a-latm"
        const val AAC_BIT_RATE = 96_000
        const val MAX_INPUT_BYTES = 16 * 1024
        const val TIMEOUT_US = 10_000L

        /** Averages interleaved [channels] of [pcm] (16-bit or float, native order) to mono floats in [-1, 1]. */
        fun toMono(pcm: ByteBuffer, channels: Int, encoding: Int): FloatArray {
            val ch = channels.coerceAtLeast(1)
            return when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> {
                    val shorts = pcm.asShortBuffer()
                    FloatArray(shorts.remaining() / ch) { f ->
                        var sum = 0f
                        for (c in 0 until ch) sum += shorts.get(f * ch + c)
                        sum / ch / 32768f
                    }
                }
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val floats = pcm.asFloatBuffer()
                    FloatArray(floats.remaining() / ch) { f ->
                        var sum = 0f
                        for (c in 0 until ch) sum += floats.get(f * ch + c)
                        sum / ch
                    }
                }
                else -> throw IOException("Unsupported PCM encoding: $encoding")
            }
        }

        /** PCM16 little-endian, clamped; the same conversion as [PartIsolator]. */
        fun toPcm16(samples: FloatArray): ByteArray {
            val b = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (s in samples) b.putShort((s * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
            return b.array()
        }

        /** Reads until [want] bytes are in [into] or the stream ends; returns the number read. */
        fun readUpTo(input: InputStream, into: ByteArray, want: Int): Int {
            var total = 0
            while (total < want) {
                val n = input.read(into, total, want - total)
                if (n < 0) break
                total += n
            }
            return total
        }
    }
}
