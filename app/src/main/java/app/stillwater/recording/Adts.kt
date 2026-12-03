package app.stillwater.recording

import java.io.File
import java.io.RandomAccessFile

/**
 * What a scan of an ADTS stream found: how many whole frames, where the last whole frame ends, and the format.
 *
 * ADTS is a raw AAC stream: every frame carries its own header and there is no index at the end, so a take that a
 * crash cut off is still readable up to the last whole frame. (An MP4/M4A written by MediaRecorder keeps its index at
 * the end and is unreadable if the recorder never finished.)
 */
data class AdtsScan(
    val frames: Int,
    /** Bytes up to the end of the last whole frame. Anything after it is a torn frame or garbage. */
    val validBytes: Long,
    val sampleRate: Int,
    val channels: Int,
) {
    val durationMs: Long get() = if (sampleRate == 0) 0 else frames * SAMPLES_PER_FRAME * 1000L / sampleRate

    companion object {
        const val SAMPLES_PER_FRAME = 1024
    }
}

object Adts {
    private val SAMPLE_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    private const val HEADER = 7

    /** Scans [bytes] from the start; stops at the first torn or invalid frame. */
    fun scan(bytes: ByteArray, length: Int = bytes.size): AdtsScan {
        var offset = 0
        var frames = 0
        var rate = 0
        var channels = 0
        while (offset + HEADER <= length) {
            val header = parseHeader(bytes, offset) ?: break
            if (frames > 0 && (header.sampleRate != rate || header.channels != channels)) break
            if (offset + header.frameLength > length) break
            rate = header.sampleRate
            channels = header.channels
            frames++
            offset += header.frameLength
        }
        return AdtsScan(frames, offset.toLong(), rate, channels)
    }

    /** Scans [file] frame by frame without loading it whole. */
    fun scan(file: File): AdtsScan {
        if (!file.isFile) return AdtsScan(0, 0, 0, 0)
        RandomAccessFile(file, "r").use { f ->
            val total = f.length()
            var offset = 0L
            var frames = 0
            var rate = 0
            var channels = 0
            val head = ByteArray(HEADER)
            while (offset + HEADER <= total) {
                f.seek(offset)
                f.readFully(head)
                val header = parseHeader(head, 0) ?: break
                if (frames > 0 && (header.sampleRate != rate || header.channels != channels)) break
                if (offset + header.frameLength > total) break
                rate = header.sampleRate
                channels = header.channels
                frames++
                offset += header.frameLength
            }
            return AdtsScan(frames, offset, rate, channels)
        }
    }

    /** Cuts [file] back to the end of its last whole frame, so later readers never meet a torn frame. */
    fun trimToWholeFrames(file: File): AdtsScan {
        val scan = scan(file)
        if (scan.frames > 0 && file.length() > scan.validBytes) {
            RandomAccessFile(file, "rw").use { it.setLength(scan.validBytes) }
        }
        return scan
    }

    /** Builds one valid frame with a [payload] of the given size; used by tests and fakes. */
    fun frame(payload: Int, sampleRate: Int = 48000, channels: Int = 2): ByteArray {
        val length = HEADER + payload
        val rateIndex = SAMPLE_RATES.indexOf(sampleRate).also { require(it >= 0) { "unsupported rate $sampleRate" } }
        val out = ByteArray(length)
        out[0] = 0xFF.toByte()
        out[1] = 0xF1.toByte() // MPEG-4, layer 0, no CRC
        out[2] = ((1 shl 6) or (rateIndex shl 2) or (channels shr 2)).toByte() // AAC-LC profile
        out[3] = (((channels and 3) shl 6) or (length shr 11)).toByte()
        out[4] = ((length shr 3) and 0xFF).toByte()
        out[5] = (((length and 7) shl 5) or 0x1F).toByte()
        out[6] = 0xFC.toByte()
        return out
    }

    private class Header(val frameLength: Int, val sampleRate: Int, val channels: Int)

    private fun parseHeader(b: ByteArray, at: Int): Header? {
        val b0 = b[at].toInt() and 0xFF
        val b1 = b[at + 1].toInt() and 0xFF
        val b2 = b[at + 2].toInt() and 0xFF
        val b3 = b[at + 3].toInt() and 0xFF
        val b4 = b[at + 4].toInt() and 0xFF
        val b5 = b[at + 5].toInt() and 0xFF
        if (b0 != 0xFF || (b1 and 0xF6) != 0xF0) return null // 12 sync bits, layer 00
        val rateIndex = (b2 shr 2) and 0x0F
        if (rateIndex >= SAMPLE_RATES.size) return null
        val channels = ((b2 and 1) shl 2) or (b3 shr 6)
        if (channels == 0) return null
        val length = ((b3 and 0x03) shl 11) or (b4 shl 3) or (b5 shr 5)
        val protectionAbsent = (b1 and 1) == 1
        if (length < if (protectionAbsent) HEADER else HEADER + 2) return null
        return Header(length, SAMPLE_RATES[rateIndex], channels)
    }
}
