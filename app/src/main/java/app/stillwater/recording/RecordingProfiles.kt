package app.stillwater.recording

/** How good a take should sound, against how much space it takes. */
enum class RecordingQuality(val label: String, val summary: String) {
    STANDARD("Standard", "Mono, 44.1 kHz, AAC 128 kbps. About 55 MB an hour."),
    HIGH("High", "Stereo, 48 kHz, AAC 256 kbps where the input allows. About 110 MB an hour."),
}

/** The encoder settings of one take. The file is always AAC-LC. */
data class RecordingProfile(val sampleRate: Int, val channels: Int, val bitrate: Int) {
    /** Bytes a minute of this profile takes, near enough for a "will it fit" check. */
    val bytesPerMinute: Long get() = bitrate / 8L * 60
}

/** Everything the recorder needs to start one take. [deviceId] is an `AudioDeviceInfo` id; null lets the system choose. */
data class RecordingConfig(val profile: RecordingProfile, val unprocessed: Boolean, val deviceId: Int?)

/** What the player picked. [inputKey] is [InputDevice.key]; null means "automatic". */
data class RecordingChoice(val quality: RecordingQuality = RecordingQuality.HIGH, val inputKey: String? = null)

object RecordingProfiles {
    val STANDARD = RecordingProfile(44_100, 1, 128_000)

    private val HIGH_ORDER = listOf(
        RecordingProfile(48_000, 2, 256_000),
        RecordingProfile(48_000, 1, 160_000),
        RecordingProfile(44_100, 2, 224_000),
        RecordingProfile(44_100, 1, 128_000),
    )

    private val STANDARD_ORDER = listOf(STANDARD, RecordingProfile(48_000, 1, 128_000))

    /**
     * The profiles to try, best first, for [quality] on [device] (null: the system's default input, whose abilities
     * aren't known up front). Profiles the device says it can't do are left out. Never empty: [STANDARD] is always last.
     */
    fun candidates(quality: RecordingQuality, device: InputDevice?): List<RecordingProfile> {
        val wanted = if (quality == RecordingQuality.HIGH) HIGH_ORDER else STANDARD_ORDER
        return (wanted.filter { device == null || device.supports(it) } + STANDARD).distinct()
    }

    /**
     * Every configuration to try, in order, until the recorder starts: each profile unprocessed first (when the phone
     * has that source), then on the normal microphone source; and as a last resort the same on the system's default
     * input if a specific [device] was asked for and nothing worked.
     */
    fun attempts(quality: RecordingQuality, device: InputDevice?, unprocessedSupported: Boolean): List<RecordingConfig> {
        val sources = if (unprocessedSupported) listOf(true, false) else listOf(false)
        fun plan(deviceId: Int?, d: InputDevice?) =
            candidates(quality, d).flatMap { p -> sources.map { u -> RecordingConfig(p, u, deviceId) } }
        return (plan(device?.id, device) + if (device != null) plan(null, null) else emptyList()).distinct()
    }

    /** True when the phone says it has the unprocessed source (no automatic gain or voice processing). */
    fun unprocessedProperty(value: String?) = value == "true"
}
