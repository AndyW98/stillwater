package app.stillwater.ai.speech

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * Owns the order of a foreground audio conversation. The reply is spoken while it streams ([ask] returns it as
 * whole-text emissions); the microphone starts again only once it has been heard.
 */
internal suspend fun runVoiceConversation(
    listen: suspend () -> String,
    ask: suspend (String) -> Flow<String>,
    speak: suspend (Flow<String>, onPlaying: () -> Unit) -> Unit,
    showStatus: (String) -> Unit,
) {
    while (true) {
        showStatus("Listening…")
        val words = listen().trim()
        if (words.isEmpty()) {
            delay(350)
            continue
        }
        showStatus("Waiting for reply…")
        speak(ask(words)) { showStatus("Speaking…") }
    }
}
