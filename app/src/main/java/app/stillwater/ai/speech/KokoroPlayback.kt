package app.stillwater.ai.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** About 50 ms of Kokoro audio: the window the playback level is measured over. */
private const val LEVEL_WINDOW = KOKORO_SAMPLE_RATE / 20

/** Plays one sentence and releases its audio immediately when the read is stopped. */
internal suspend fun playKokoroPcm(samples: FloatArray, onLevel: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
    val track = try {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(KOKORO_SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * Float.SIZE_BYTES)
            .build()
    } catch (e: UnsupportedOperationException) {
        throw AiProviderException("Couldn't play speech on this device.")
    }
    try {
        if (track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING) != samples.size) {
            throw AiProviderException("Couldn't play speech on this device.")
        }
        track.play()
        val finishedBy = android.os.SystemClock.elapsedRealtime() + samples.size * 1_000L / KOKORO_SAMPLE_RATE + 2_000
        while (true) {
            val head = track.playbackHeadPosition
            if (head >= samples.size) break
            if (android.os.SystemClock.elapsedRealtime() >= finishedBy) {
                throw AiProviderException("Speech playback didn't finish.")
            }
            onLevel(audioLevel(samples, head, head + LEVEL_WINDOW))
            delay(30)
        }
    } finally {
        onLevel(0f)
        track.release()
    }
}
