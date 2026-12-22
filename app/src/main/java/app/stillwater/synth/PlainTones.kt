package app.stillwater.synth

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Generated tones, so MIDI sounds with no sound set installed. Instruments differ only in whether they ring out or
 * hold; drums are a low thud or a burst of noise.
 */
object PlainTones : SoundSet {
    override val name = "Plain tones"

    private const val CYCLE = 256
    private const val RATE = 44_100

    /** Eight cycles of a soft triangle-like wave. One cycle in [CYCLE] frames is 172.27 Hz: key 53 less 23 cents. */
    private val tone = Sample("Tone", RATE, 53, 23, CYCLE, CYCLE * 7, ShortArray(CYCLE * 8) { i ->
        val t = 2 * PI * i / CYCLE
        ((sin(t) + sin(3 * t) / 9 + sin(5 * t) / 25) * 24_000).toInt().toShort()
    })
    private val noise = Random(101).let { r ->
        Sample("Noise", RATE, 60, 0, 0, RATE, ShortArray(RATE) { r.nextInt(-16_000, 16_000).toShort() })
    }

    private fun region(keys: IntRange, sample: Sample, vararg set: Pair<Int, Int>) =
        Region(keys, 0..127, sample, Gen.defaults().also { g -> g[Gen.SAMPLE_MODES] = 1; for ((k, v) in set) g[k] = v })

    private val held = listOf(region(0..127, tone, Gen.VOL_ENV_ATTACK to -7000, Gen.VOL_ENV_SUSTAIN to 60, Gen.VOL_ENV_DECAY to 0, Gen.VOL_ENV_RELEASE to -4500))
    private val ringing = listOf(region(0..127, tone, Gen.VOL_ENV_SUSTAIN to 1000, Gen.VOL_ENV_DECAY to 3000, Gen.VOL_ENV_RELEASE to -3000))

    private val drums = (0..127).map { key ->
        val low = key in setOf(35, 36, 41, 43, 45, 47, 48, 50)
        val long = key in setOf(46, 49, 51, 52, 55, 57, 59)
        val decay = if (long) 1200 else -1200
        if (low) region(key..key, tone, Gen.VOL_ENV_SUSTAIN to 1000, Gen.VOL_ENV_DECAY to -600, Gen.VOL_ENV_RELEASE to -600)
        else region(
            key..key, noise, Gen.VOL_ENV_SUSTAIN to 1000, Gen.VOL_ENV_DECAY to decay, Gen.VOL_ENV_RELEASE to decay,
            Gen.SCALE_TUNING to 0, Gen.ATTENUATION to 150,
            // The open hi-hat stops when the pedal or closed one sounds.
            Gen.EXCLUSIVE_CLASS to if (key in setOf(42, 44, 46)) 1 else 0,
        )
    }

    /** Keyboards and mallets, guitars and basses, plucked strings, and struck or plucked world instruments. */
    private val decaying = (0..15) + (24..39) + (45..47) + (104..108) + (112..119)

    override fun regions(bank: Int, program: Int): List<Region> = when {
        bank == SoundSet.PERCUSSION_BANK -> drums
        program in decaying -> ringing
        else -> held
    }

    override fun prepare(notes: Set<NoteUse>) = Unit
}
