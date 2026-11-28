package app.stillwater.ai.speech

enum class SpeechBackend(val label: String) {
    OFF("Off"), ANDROID("Android speech services"), SERVER("OpenAI-compatible audio")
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
