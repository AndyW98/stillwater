package app.stillwater.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import app.stillwater.score.PcmStream
import app.stillwater.score.ScoreSynth

/**
 * [PcmStream] on a streaming [AudioTrack] fed by its own thread (#87): the metronome and the score's playback are
 * mixed into it, so they share one clock. Needs a device: Robolectric has no audio output, and the latency, the
 * steadiness of the click and the thread's priority under battery management can only be judged on a phone.
 */
class AudioTrackPcmStream : PcmStream {
    private val lock = Any()
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var lastPlayed = 0L

    override fun start(fill: (ShortArray) -> Boolean) {
        stop()
        val min = AudioTrack.getMinBufferSize(ScoreSynth.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(ScoreSynth.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(min, CHUNK * 2 * 2))
            .build()
        lastPlayed = 0
        val worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ShortArray(CHUNK)
            runCatching {
                t.play()
                while (!Thread.currentThread().isInterrupted) {
                    val more = fill(buffer)
                    if (t.write(buffer, 0, buffer.size) < 0) break
                    if (!more) break
                }
            }
            synchronized(lock) {
                if (track === t) { lastPlayed = played(t); track = null; thread = null }
            }
            runCatching { t.stop() }
            t.release()
        }, "stillwater-metronome")
        synchronized(lock) { track = t; thread = worker }
        worker.start()
    }

    override fun stop() {
        val (t, worker) = synchronized(lock) { (track to thread).also { track = null; thread = null } }
        if (t != null) lastPlayed = played(t)
        worker?.interrupt()
        runCatching { t?.pause(); t?.flush() }
    }

    override fun playedFrames(): Long = synchronized(lock) { track?.let(::played) } ?: lastPlayed

    /** The head position counts frames as an unsigned 32-bit number. */
    private fun played(t: AudioTrack): Long = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(lastPlayed)

    private companion object {
        /** About 23 ms a buffer: tempo and switch changes are mixed in at this granularity ahead of the speaker. */
        const val CHUNK = 1024
    }
}
