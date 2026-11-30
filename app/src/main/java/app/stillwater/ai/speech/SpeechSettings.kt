package app.stillwater.ai.speech

/** Where speech is recognised or spoken. [speaks] is false for a backend that only listens (so far). */
enum class SpeechBackend(val label: String, val listens: Boolean = true, val speaks: Boolean = true) {
    OFF("Off"),
    ANDROID("Android speech services"),
    SERVER("OpenAI-compatible audio"),

    /** whisper.cpp on the phone with the "Speak to the assistant" model; text to speech follows in a later phase. */
    ON_DEVICE("On this device", speaks = false),
}

data class SpeechSettings(
    val input: SpeechBackend = SpeechBackend.OFF,
    val output: SpeechBackend = SpeechBackend.OFF,
    val inputConnectionId: String? = null,
    val outputConnectionId: String? = null,
    val transcriptionModel: String = "whisper-1",
    val speechModel: String = "tts-1",
    val voice: String = "alloy",
)

/** How long the chat waits for [listen][AiSpeech.listen]: on this device it also covers transcribing. */
fun listenTimeoutMs(settings: SpeechSettings): Long = if (settings.input == SpeechBackend.ON_DEVICE) 120_000L else 35_000L
