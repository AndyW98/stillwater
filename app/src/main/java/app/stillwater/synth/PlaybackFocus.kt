package app.stillwater.synth

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/** The phone's say in who may play: a call, an alarm or another player can take the sound away (#101). */
interface PlaybackFocus {
    enum class Change { GAINED, LOST_BRIEFLY, LOST }

    /** Asks to play; false when something more important is sounding. [onChange] runs on the main thread. */
    fun request(onChange: (Change) -> Unit): Boolean
    fun abandon()

    /** Always allowed: for tests and outputs that manage focus themselves. */
    object None : PlaybackFocus {
        override fun request(onChange: (Change) -> Unit) = true
        override fun abandon() = Unit
    }
}

/** [PlaybackFocus] from Android's audio focus. Quietening for a notification is left to the system. */
class AndroidPlaybackFocus(context: Context) : PlaybackFocus {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null

    override fun request(onChange: (PlaybackFocus.Change) -> Unit): Boolean {
        abandon()
        val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> onChange(PlaybackFocus.Change.GAINED)
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onChange(PlaybackFocus.Change.LOST_BRIEFLY)
                    AudioManager.AUDIOFOCUS_LOSS -> onChange(PlaybackFocus.Change.LOST)
                }
            }
            .build()
        val granted = audio.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) request = r
        return granted
    }

    override fun abandon() {
        request?.let(audio::abandonAudioFocusRequest)
        request = null
    }
}
