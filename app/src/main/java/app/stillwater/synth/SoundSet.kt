package app.stillwater.synth

/** A note a piece will play, for loading just the sounds it needs. */
data class NoteUse(val bank: Int, val program: Int, val key: Int, val velocity: Int)

/**
 * The instrument sounds the [Synth] plays (#101). The engine only sees this port, so the bundled set can be replaced
 * without touching playback: [SoundFont] reads SF2 and SF3 files, [PlainTones] needs no file at all.
 */
interface SoundSet {
    val name: String

    /**
     * The regions of the instrument at [bank] (128 is percussion) and [program], or of the nearest one the set has.
     * Called on the audio thread, so after [prepare] it must not read files or decode.
     */
    fun regions(bank: Int, program: Int): List<Region>

    /** Loads what [notes] need. Slow: call it off the main and audio threads, before playing. */
    fun prepare(notes: Set<NoteUse>)

    companion object {
        const val PERCUSSION_BANK = 128
    }
}

/** Recorded or generated audio. [pcm] is null until loaded, and a voice with no audio is silent. */
class Sample(
    val name: String, val rate: Int, val rootKey: Int, val correctionCents: Int,
    /** Loop bounds in frames from the start; no loop when they are empty. */
    val loopStart: Int, val loopEnd: Int,
    @Volatile var pcm: ShortArray? = null,
)

/**
 * One sample and how it is played for a range of keys and velocities. [generators] are absolute SoundFont generator
 * values, indexed by [Gen]; [modulators] change them with velocity and controllers.
 */
class Region(
    val keys: IntRange, val velocities: IntRange, val sample: Sample,
    val generators: IntArray, val modulators: List<Modulator> = Modulator.DEFAULTS,
) {
    fun matches(key: Int, velocity: Int) = key in keys && velocity in velocities
}

/** SoundFont 2.04 generator numbers (section 8.1.2) that the engine uses. */
object Gen {
    const val START_OFFSET = 0
    const val END_OFFSET = 1
    const val LOOP_START_OFFSET = 2
    const val LOOP_END_OFFSET = 3
    const val START_COARSE = 4
    const val MOD_LFO_TO_PITCH = 5
    const val VIB_LFO_TO_PITCH = 6
    const val MOD_ENV_TO_PITCH = 7
    const val FILTER_CUTOFF = 8
    const val FILTER_Q = 9
    const val MOD_LFO_TO_FILTER = 10
    const val MOD_ENV_TO_FILTER = 11
    const val END_COARSE = 12
    const val MOD_LFO_TO_VOLUME = 13
    const val PAN = 17
    const val MOD_LFO_DELAY = 21
    const val MOD_LFO_FREQ = 22
    const val VIB_LFO_DELAY = 23
    const val VIB_LFO_FREQ = 24
    const val MOD_ENV_DELAY = 25
    const val MOD_ENV_ATTACK = 26
    const val MOD_ENV_HOLD = 27
    const val MOD_ENV_DECAY = 28
    const val MOD_ENV_SUSTAIN = 29
    const val MOD_ENV_RELEASE = 30
    const val KEY_TO_MOD_HOLD = 31
    const val KEY_TO_MOD_DECAY = 32
    const val VOL_ENV_DELAY = 33
    const val VOL_ENV_ATTACK = 34
    const val VOL_ENV_HOLD = 35
    const val VOL_ENV_DECAY = 36
    const val VOL_ENV_SUSTAIN = 37
    const val VOL_ENV_RELEASE = 38
    const val KEY_TO_VOL_HOLD = 39
    const val KEY_TO_VOL_DECAY = 40
    const val INSTRUMENT = 41
    const val KEY_RANGE = 43
    const val VELOCITY_RANGE = 44
    const val LOOP_START_COARSE = 45
    const val FIXED_KEY = 46
    const val FIXED_VELOCITY = 47
    const val ATTENUATION = 48
    const val LOOP_END_COARSE = 50
    const val COARSE_TUNE = 51
    const val FINE_TUNE = 52
    const val SAMPLE_ID = 53
    const val SAMPLE_MODES = 54
    const val SCALE_TUNING = 56
    const val EXCLUSIVE_CLASS = 57
    const val ROOT_KEY = 58
    const val COUNT = 61

    /** What a generator is worth when a file doesn't set it (section 8.1.3). */
    fun defaults() = IntArray(COUNT).also { g ->
        g[FILTER_CUTOFF] = 13_500
        for (i in listOf(
            MOD_LFO_DELAY, VIB_LFO_DELAY, MOD_ENV_DELAY, MOD_ENV_ATTACK, MOD_ENV_HOLD, MOD_ENV_DECAY, MOD_ENV_RELEASE,
            VOL_ENV_DELAY, VOL_ENV_ATTACK, VOL_ENV_HOLD, VOL_ENV_DECAY, VOL_ENV_RELEASE,
        )) g[i] = -12_000
        g[SCALE_TUNING] = 100
        for (i in listOf(FIXED_KEY, FIXED_VELOCITY, ROOT_KEY)) g[i] = -1
    }

    /** Only allowed on instruments: a preset can't offset them (section 8.5). */
    val INSTRUMENT_ONLY = setOf(
        START_OFFSET, END_OFFSET, LOOP_START_OFFSET, LOOP_END_OFFSET, START_COARSE, END_COARSE, LOOP_START_COARSE,
        LOOP_END_COARSE, FIXED_KEY, FIXED_VELOCITY, SAMPLE_MODES, EXCLUSIVE_CLASS, ROOT_KEY,
    )
}
