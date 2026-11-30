package app.stillwater.ai.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * How loud the microphone ([input]) and the spoken reply ([output]) are right now, from 0 (silent) to 1 (full
 * scale). The recorder and players publish them; the waveform reads them. Both return to 0 when audio stops.
 */
class SpeechLevels {
    private val _input = MutableStateFlow(0f)
    private val _output = MutableStateFlow(0f)
    val input: StateFlow<Float> = _input.asStateFlow()
    val output: StateFlow<Float> = _output.asStateFlow()

    fun input(level: Float) { _input.value = level.coerceIn(0f, 1f) }
    fun output(level: Float) { _output.value = level.coerceIn(0f, 1f) }
}

/** Levels below this many dBFS show as silence; 0 dBFS is a full bar. */
internal const val LEVEL_FLOOR_DB = -50f

/** The loudness of 16-bit PCM [samples] in `[from, to)` as 0..1: RMS in dBFS mapped linearly from [LEVEL_FLOOR_DB]. */
fun audioLevel(samples: ShortArray, from: Int = 0, to: Int = samples.size): Float {
    val end = to.coerceAtMost(samples.size)
    if (end <= from) return 0f
    var sum = 0.0
    for (index in from until end) {
        val value = samples[index] / 32768.0
        sum += value * value
    }
    return levelFromRms(sqrt(sum / (end - from)))
}

/** The loudness of float PCM [samples] (-1..1) in `[from, to)` as 0..1, like the 16-bit overload. */
fun audioLevel(samples: FloatArray, from: Int = 0, to: Int = samples.size): Float {
    val start = from.coerceAtLeast(0)
    val end = to.coerceAtMost(samples.size)
    if (end <= start) return 0f
    var sum = 0.0
    for (index in start until end) {
        val value = samples[index].toDouble()
        sum += value * value
    }
    return levelFromRms(sqrt(sum / (end - start)))
}

/** Little-endian 16-bit PCM bytes (Android's text-to-speech audio) as a 0..1 level. */
fun audioLevelOfPcm16(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Float {
    val end = to.coerceAtMost(bytes.size)
    val count = (end - from) / 2
    if (count <= 0) return 0f
    var sum = 0.0
    for (sample in 0 until count) {
        val index = from + sample * 2
        val value = ((bytes[index].toInt() and 0xFF) or (bytes[index + 1].toInt() shl 8)).toShort() / 32768.0
        sum += value * value
    }
    return levelFromRms(sqrt(sum / count))
}

/** Unsigned 8-bit waveform bytes (as `android.media.audiofx.Visualizer` captures them) as a 0..1 level. */
fun audioLevelOfUnsigned8(bytes: ByteArray): Float {
    if (bytes.isEmpty()) return 0f
    var sum = 0.0
    for (byte in bytes) {
        val value = ((byte.toInt() and 0xFF) - 128) / 128.0
        sum += value * value
    }
    return levelFromRms(sqrt(sum / bytes.size))
}

/** Android's `RecognitionListener.onRmsChanged` value (about -2 to 10 dB) as a 0..1 level. */
fun recognizerLevel(rmsDb: Float): Float = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)

private fun levelFromRms(rms: Double): Float {
    if (rms <= 0.0) return 0f
    val db = 20 * log10(rms)
    return ((db - LEVEL_FLOOR_DB) / -LEVEL_FLOOR_DB).toFloat().coerceIn(0f, 1f)
}
