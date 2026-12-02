package app.stillwater.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import app.stillwater.score.PcmPlayer
import app.stillwater.score.ScoreSynth

/** [PcmPlayer] on a static-mode [AudioTrack]. Needs a device: Robolectric has no audio output. */
class AudioTrackPcmPlayer : PcmPlayer {
    private var track: AudioTrack? = null

    override fun start(pcm: ShortArray, onDone: () -> Unit) {
        stop()
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(ScoreSynth.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        t.write(pcm, 0, pcm.size)
        t.setNotificationMarkerPosition(pcm.size)
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack) { onDone() }
            override fun onPeriodicNotification(track: AudioTrack) {}
        })
        track = t
        t.play()
    }

    override fun pause() { runCatching { track?.pause() } }
    override fun resume() { runCatching { track?.play() } }

    override fun stop() {
        val t = track ?: return
        track = null
        runCatching { t.stop() }
        t.release()
    }

    override fun positionMs(): Long = track?.let { it.playbackHeadPosition.toLong() * 1000 / ScoreSynth.SAMPLE_RATE } ?: 0L
}
