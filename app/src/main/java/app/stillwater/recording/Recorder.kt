package app.stillwater.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import java.io.File

interface Recorder {
    fun start(out: File)
    fun stop()

    /** The loudest sample since the last call, as a fraction of full scale; null when not recording. */
    fun peak(): LevelReading?
}

class MediaRecorderRecorder(private val context: Context) : Recorder {
    private var active: MediaRecorder? = null

    @Suppress("DEPRECATION") // API 26–30 use the no-argument constructor.
    override fun start(out: File) {
        check(active == null)
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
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
