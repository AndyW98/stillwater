package app.stillwater.audio

import android.media.AudioFormat
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.roundToInt

/** Sample-rate conversion on mono float PCM. */
object Resampler {
    /** Linear-interpolation resample of [input] from [fromRate] to [toRate]; returns [input] itself when the rates match. */
    fun linear(input: FloatArray, fromRate: Int, toRate: Int): FloatArray {
        require(fromRate > 0 && toRate > 0) { "rates must be positive" }
        if (fromRate == toRate || input.isEmpty()) return input
        val outSize = (input.size.toLong() * toRate / fromRate).toInt()
        val step = fromRate.toDouble() / toRate
        val last = input.size - 1
        return FloatArray(outSize) { i ->
            val pos = i * step
            val idx = floor(pos).toInt()
            if (idx >= last) input[last] else {
                val frac = (pos - idx).toFloat()
                input[idx] + (input[idx + 1] - input[idx]) * frac
            }
        }
    }
}

/**
 * Linear-interpolation resampler for a stream of mono float buffers (e.g. one per decoder output buffer).
 * It carries the fractional read position and the previous buffer's last sample, so feeding a signal in pieces gives
 * the same samples as one [process] call over the whole signal (within float rounding). Output sample j sits at input
 * position j * fromRate / toRate, tracked in exact integer arithmetic. Same-rate buffers are returned unchanged.
 */
class StreamingResampler(private val fromRate: Int, private val toRate: Int) {
    init {
        require(fromRate > 0 && toRate > 0) { "rates must be positive" }
    }

    /**
     * Next output position relative to the current buffer's first sample, in input samples times [toRate]. Between calls
     * it lies in (-toRate, fromRate - toRate]: negative means between the previous buffer's last sample and the next
     * buffer's first (interpolated from [previous]); when downsampling it can also be past the next buffer's first sample.
     */
    private var position = 0L
    private var previous = 0f

    fun process(input: FloatArray): FloatArray {
        if (fromRate == toRate || input.isEmpty()) return input
        val n = input.size
        val to = toRate.toLong()
        val lastPosition = (n - 1) * to // positions past the last sample need the next buffer
        val count = if (position > lastPosition) 0 else ((lastPosition - position) / fromRate + 1).toInt()
        val out = FloatArray(count)
        var p = position
        for (j in 0 until count) {
            val idx = Math.floorDiv(p, to).toInt()
            val frac = (p - idx * to).toFloat() / toRate
            val a = if (idx < 0) previous else input[idx]
            out[j] = if (frac == 0f) a else a + (input[idx + 1] - a) * frac
            p += fromRate
        }
        position = p - n * to
        previous = input[n - 1]
        return out
    }
}

/**
 * Averages the interleaved [channels] of decoder output [pcm] (in [pcm]'s byte order) to mono floats in [-1, 1].
 * Handles the encodings `MediaCodec` decoders produce: 16-bit, float, 24-bit packed and 32-bit integer PCM.
 */
@Suppress("InlinedApi") // the 24- and 32-bit constants are plain ints; older decoders simply never report them
fun interleavedToMono(pcm: ByteBuffer, channels: Int, encoding: Int): FloatArray {
    val ch = channels.coerceAtLeast(1)
    fun average(frames: Int, sample: (Int) -> Float) = FloatArray(frames) { f ->
        var sum = 0f
        for (c in 0 until ch) sum += sample(f * ch + c)
        sum / ch
    }
    return when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> {
            val shorts = pcm.asShortBuffer()
            average(shorts.remaining() / ch) { shorts.get(it) / 32768f }
        }
        AudioFormat.ENCODING_PCM_FLOAT -> {
            val floats = pcm.asFloatBuffer()
            average(floats.remaining() / ch) { floats.get(it) }
        }
        AudioFormat.ENCODING_PCM_32BIT -> {
            val ints = pcm.asIntBuffer()
            average(ints.remaining() / ch) { ints.get(it) / 2_147_483_648f }
        }
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
            val base = pcm.position()
            val little = pcm.order() == ByteOrder.LITTLE_ENDIAN
            average(pcm.remaining() / 3 / ch) { i ->
                val o = base + i * 3
                val b0 = pcm.get(o).toInt() and 0xFF
                val b1 = pcm.get(o + 1).toInt() and 0xFF
                val b2 = pcm.get(o + 2).toInt() and 0xFF
                val v = if (little) b0 or (b1 shl 8) or (b2 shl 16) else b2 or (b1 shl 8) or (b0 shl 16)
                ((v shl 8) shr 8) / 8_388_608f // sign-extend 24 bits
            }
        }
        else -> throw IOException("Unsupported PCM encoding: $encoding")
    }
}

/** Mono 16-bit little-endian PCM <-> floats in [-1, 1] (clamped when encoding). */
object Pcm16 {
    fun decode(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 2) { b.short / 32768f }
    }

    fun encode(samples: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) b.putShort((s * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
        return b.array()
    }
}
