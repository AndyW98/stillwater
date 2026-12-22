package app.stillwater.synth

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import app.stillwater.audio.interleavedToMono
import java.io.IOException
import java.nio.ByteOrder

/** [SampleDecoder] with Android's own Vorbis decoder. Needs a device: Robolectric has no codecs. */
class VorbisSampleDecoder : SampleDecoder {
    override fun decode(ogg: ByteArray): ShortArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(Bytes(ogg))
            if (extractor.trackCount == 0) throw IOException("An instrument sample has no audio")
            val format = extractor.getTrackFormat(0)
            extractor.selectTrack(0)
            val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            return drain(extractor, decoder)
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            extractor.release()
        }
    }

    private fun drain(extractor: MediaExtractor, decoder: MediaCodec): ShortArray {
        var channels = 1
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var pcm = ShortArray(16 * 1024)
        var size = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idle = 0
        while (true) {
            if (!inputDone) {
                val i = decoder.dequeueInputBuffer(TIMEOUT_US)
                if (i >= 0) {
                    val read = extractor.readSampleData(checkNotNull(decoder.getInputBuffer(i)), 0)
                    if (read < 0) {
                        decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(i, 0, read, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = decoder.outputFormat
                if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
            }
            if (o < 0) {
                if (inputDone && ++idle > MAX_IDLE) throw IOException("An instrument sample could not be decoded")
                continue
            }
            idle = 0
            if (info.size > 0) {
                val buffer = checkNotNull(decoder.getOutputBuffer(o))
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val mono = interleavedToMono(buffer.slice().order(ByteOrder.nativeOrder()), channels, encoding)
                if (size + mono.size > pcm.size) pcm = pcm.copyOf(maxOf(pcm.size * 2, size + mono.size))
                for (x in mono) pcm[size++] = (x * 32_767).toInt().coerceIn(-32_768, 32_767).toShort()
            }
            decoder.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return pcm.copyOf(size)
        }
    }

    private class Bytes(private val data: ByteArray) : MediaDataSource() {
        override fun getSize() = data.size.toLong()
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val n = minOf(size, data.size - position.toInt())
            data.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
            return n
        }
        override fun close() = Unit
    }

    private companion object {
        const val TIMEOUT_US = 5_000L
        const val MAX_IDLE = 400
    }
}
