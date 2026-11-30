package app.stillwater.audio

import java.io.File

/** Audio decode/encode port. PCM files are little-endian 16-bit mono. */
interface AudioCodec {
    /** Decodes [source] (a `file://` or `content://` URI) to mono PCM16 at [sampleRate] in [out]; returns the sample count. */
    suspend fun decodeMono(source: String, sampleRate: Int, out: File): Long

    suspend fun encodeAac(pcm: File, sampleRate: Int, out: File)
}
