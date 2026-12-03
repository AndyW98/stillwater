package app.stillwater.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import java.io.File

interface Recorder {
    /** Starts a take into [out]; throws if this [config] can't be used, leaving nothing running. */
    fun start(out: File, config: RecordingConfig)
    fun stop()

    /** The loudest sample since the last call, as a fraction of full scale; null when not recording. */
    fun peak(): LevelReading?
}

class MediaRecorderRecorder(private val context: Context) : Recorder {
    private var active: MediaRecorder? = null

    @Suppress("DEPRECATION") // API 26–30 use the no-argument constructor.
    override fun start(out: File, config: RecordingConfig) {
        check(active == null)
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        try {
            recorder.setAudioSource(
                if (config.unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC,
            )
            if (config.deviceId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val audio = context.getSystemService(AudioManager::class.java)
                AndroidInputDevices.find(audio, config.deviceId)?.let { recorder.setPreferredDevice(it) }
            }
            recorder.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(config.profile.sampleRate)
            recorder.setAudioChannels(config.profile.channels)
            recorder.setAudioEncodingBitRate(config.profile.bitrate)
            recorder.setOutputFile(out.absolutePath)
            recorder.prepare()
            recorder.start()
            active = recorder
        } catch (e: Exception) {
            recorder.release()
            throw e
        }
    }

    override fun peak(): LevelReading? =
        runCatching { active?.maxAmplitude?.let(LevelMath::fromMaxAmplitude) }.getOrNull()

    override fun stop() {
        val recorder = active ?: return
        active = null
        try {
            recorder.stop()
        } finally {
            recorder.release()
        }
    }
}

/** True when this phone offers the unprocessed microphone source (no automatic gain control or voice processing). */
fun unprocessedSupported(context: Context): Boolean = runCatching {
    RecordingProfiles.unprocessedProperty(
        context.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED),
    )
}.getOrDefault(false)
