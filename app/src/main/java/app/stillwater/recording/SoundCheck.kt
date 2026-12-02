package app.stillwater.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A microphone opened only to measure levels; nothing it hears is kept. */
interface LevelInput : AutoCloseable {
    /** Blocks until [buffer] has samples, returns how many (16-bit mono PCM), or a value <= 0 when the input failed. */
    fun read(buffer: ShortArray): Int
}

/** Opens a [LevelInput] on [deviceId] (an `AudioDeviceInfo` id, or null for the system's choice). Throws if it can't. */
fun interface LevelInputFactory {
    fun open(deviceId: Int?): LevelInput
}

/**
 * **Sound check**: listens to the microphone for a while without saving anything, so levels can be set before a
 * take. The meter state is null while it isn't listening. Never runs together with a recording: the microphone is
 * the recording's.
 */
class SoundCheck(
    private val inputs: LevelInputFactory,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val meterState = MutableStateFlow<MeterState?>(null)
    val meter: StateFlow<MeterState?> = meterState.asStateFlow()
    private val messages = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = messages.asStateFlow()
    private var job: Job? = null

    val running: Boolean get() = job?.isActive == true

    fun start(deviceId: Int?, microphoneAllowed: Boolean) {
        if (running) return
        messages.value = null
        if (!microphoneAllowed) {
            messages.value = "Allow the microphone to check the sound"
            return
        }
        meterState.value = MeterState()
        job = scope.launch(dispatcher) {
            val input = try {
                inputs.open(deviceId)
            } catch (_: Exception) {
                messages.value = "Couldn't listen to the microphone"
                meterState.value = null
                return@launch
            }
            try {
                val buffer = ShortArray(BUFFER_SAMPLES)
                while (isActive) {
                    val count = input.read(buffer)
                    if (count <= 0) {
                        messages.value = "The microphone stopped responding"
                        break
                    }
                    val reading = LevelMath.reading(buffer, count)
                    meterState.update { it?.next(reading, clock()) }
                }
            } finally {
                withContext(NonCancellable) { runCatching { input.close() } }
                meterState.value = null
            }
        }
    }

    fun acknowledgeClip() {
        meterState.update { it?.acknowledgeClip() }
    }

    /** Stops listening; the microphone is released once the reading loop returns. */
    fun stop() {
        job?.cancel()
        job = null
        meterState.value = null
    }

    private companion object {
        /** About 50 ms at 48 kHz. */
        const val BUFFER_SAMPLES = 2400
    }
}

/** [AudioRecord]-backed [LevelInput]: mono 16-bit at 48 kHz, on the chosen input device where the phone supports that. */
class AudioRecordLevelInputs(private val context: Context) : LevelInputFactory {
    @SuppressLint("MissingPermission") // checked just below
    override fun open(deviceId: Int?): LevelInput {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "no audio input" }
        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minimum * 2,
        )
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED) { "audio input unavailable" }
            deviceId?.let { id -> AndroidInputDevices.find(context.getSystemService(AudioManager::class.java), id) }
                ?.let { record.preferredDevice = it }
            record.startRecording()
        } catch (e: Exception) {
            record.release()
            throw e
        }
        return object : LevelInput {
            override fun read(buffer: ShortArray): Int = record.read(buffer, 0, buffer.size)
            override fun close() {
                runCatching { record.stop() }
                record.release()
            }
        }
    }

    private companion object {
        const val RATE = 48_000
    }
}
