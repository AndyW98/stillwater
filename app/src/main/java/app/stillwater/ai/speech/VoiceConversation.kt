package app.stillwater.ai.speech

import kotlinx.coroutines.delay

/** Owns the order of a foreground audio conversation. Each turn waits for playback to finish. */
internal suspend fun runVoiceConversation(
    listen: suspend () -> String,
    ask: suspend (String) -> String?,
    speak: suspend (String) -> Unit,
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
        val reply = ask(words)
        if (!reply.isNullOrBlank()) {
            showStatus("Speaking…")
            speak(reply)
        }
    }
}
