package app.stillwater.synth

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Seconds for a SoundFont time in timecents (1200 is an octave: 0 is one second, -12000 about a millisecond). */
internal fun timecents(tc: Int): Double = 2.0.pow(tc / 1200.0)

private fun centsToHz(cents: Double): Double = 8.176 * 2.0.pow(cents / 1200)

/** Delay, attack, hold, decay, sustain, release, moved on by whole blocks of frames. */
internal class Envelope(private val inDecibels: Boolean) {
    private enum class Stage { DELAY, ATTACK, HOLD, DECAY, SUSTAIN, RELEASE, DONE }

    private var stage = Stage.DONE
    private var left = 0.0
    private var attack = 0.0
    private var hold = 0.0
    private var decayStep = 0.0
    private var releaseStep = 0.0
    private var sustain = 0f

    /** 0..1. For a volume envelope this is linear in amplitude while attacking and in decibels afterwards. */
    var level = 0f
        private set
    val done get() = stage == Stage.DONE

    fun start(rate: Int, delay: Double, attack: Double, hold: Double, decay: Double, sustain: Float, release: Double) {
        this.attack = attack * rate
        this.hold = hold * rate
        this.sustain = sustain.coerceIn(0f, 1f)
        decayStep = 1 / (decay * rate).coerceAtLeast(1.0)
        releaseStep = 1 / (release * rate).coerceAtLeast(1.0)
        level = 0f
        stage = Stage.DELAY
        left = delay * rate
    }

    fun release(seconds: Double, rate: Int) { releaseStep = 1 / (seconds * rate).coerceAtLeast(1.0); release() }

    fun release() {
        if (stage == Stage.DONE || stage == Stage.RELEASE) return
        // The attack rises in amplitude and the release falls in decibels: start from the same loudness.
        if (inDecibels && (stage == Stage.ATTACK || stage == Stage.DELAY)) {
            level = if (level <= 0f) 0f else (1 + 20 * kotlin.math.log10(level) / RANGE_DB).coerceIn(0f, 1f)
        }
        stage = Stage.RELEASE
    }

    fun advance(frames: Int) {
        var n = frames.toDouble()
        while (n > 0) when (stage) {
            Stage.DELAY -> { val u = min(n, left); left -= u; n -= u; if (left <= 0) stage = Stage.ATTACK }
            Stage.ATTACK -> {
                val u = min(n, (1 - level) * attack)
                n -= u
                if (attack > 0) level += (u / attack).toFloat()
                if (attack <= 0 || level >= 0.99999f || u <= 0) { level = 1f; left = hold; stage = Stage.HOLD }
            }
            Stage.HOLD -> { val u = min(n, left); left -= u; n -= u; if (left <= 0) stage = Stage.DECAY }
            Stage.DECAY -> {
                level = (level - n * decayStep).toFloat()
                n = 0.0
                if (level <= sustain) { level = sustain; stage = if (sustain <= 0f) Stage.DONE else Stage.SUSTAIN }
            }
            Stage.RELEASE -> {
                level = (level - n * releaseStep).toFloat()
                n = 0.0
                if (level <= 0f) { level = 0f; stage = Stage.DONE }
            }
            Stage.SUSTAIN, Stage.DONE -> n = 0.0
        }
    }

    /** The loudness factor of a volume envelope. */
    fun gain(): Float = when (stage) {
        Stage.DELAY, Stage.DONE -> 0f
        Stage.ATTACK -> level
        else -> if (level <= 0f) 0f else 10.0.pow((level - 1.0) * RANGE_DB / 20).toFloat()
    }

    companion object {
        /** A decay or release time is how long a fall of this much would take. */
        const val RANGE_DB = 100f
    }
}

/** One sounding region. Reused, so that nothing is allocated on the audio thread while notes play. */
internal class Voice(private val rate: Int) {
    var channel = 0; private set
    var key = 0; private set
    /** Which note-on started it: a note-on can start several voices. */
    var strike = 0L; private set
    var exclusiveClass = 0; private set
    var active = false; private set
    /** The key (or the drum pad) is still down. */
    var held = false
    /** Down when the sostenuto pedal went down. */
    var sostenuto = false
    var releasing = false; private set
    /** Fading out within milliseconds, to make room or to end a stopped note without a click. */
    var quenched = false; private set
    var gain = 0f; private set

    private lateinit var region: Region
    private var pcm = EMPTY
    private var position = 0.0
    private var start = 0
    private var end = 0
    private var loopStart = 0
    private var loopEnd = 0
    private var loopMode = 0
    private var basePitch = 0.0
    private var weight = 0f
    private var velocity = 0
    private val g = FloatArray(Gen.COUNT)
    private val volume = Envelope(inDecibels = true)
    private val modulation = Envelope(inDecibels = false)
    private var age = 0L

    private var filtering = false
    private var cutoff = -1.0
    private var b0 = 0f; private var b1 = 0f; private var a1 = 0f; private var a2 = 0f
    private var z1 = 0f; private var z2 = 0f

    /** False when there is nothing to sound: a sample that isn't loaded, or an empty one. */
    fun start(region: Region, channel: Int, key: Int, velocity: Int, strike: Long, inputs: ModulatorInputs): Boolean {
        val s = region.sample
        val audio = s.pcm ?: return false
        val v = region.generators
        fun offset(fine: Int, coarse: Int) = v[fine] + v[coarse] * 32_768
        start = offset(Gen.START_OFFSET, Gen.START_COARSE).coerceIn(0, audio.size)
        end = (audio.size + offset(Gen.END_OFFSET, Gen.END_COARSE)).coerceIn(0, audio.size)
        if (end - start < 2) return false
        loopStart = s.loopStart + offset(Gen.LOOP_START_OFFSET, Gen.LOOP_START_COARSE)
        loopEnd = s.loopEnd + offset(Gen.LOOP_END_OFFSET, Gen.LOOP_END_COARSE)
        loopMode = if (loopStart >= start && loopEnd <= end && loopEnd - loopStart >= 2) v[Gen.SAMPLE_MODES] and 3 else 0

        this.region = region
        this.channel = channel
        this.key = key
        this.strike = strike
        this.velocity = v[Gen.FIXED_VELOCITY].let { if (it in 1..127) it else velocity }
        pcm = audio
        position = start.toDouble()
        exclusiveClass = v[Gen.EXCLUSIVE_CLASS]
        active = true; held = true; sostenuto = false; releasing = false; quenched = false
        age = 0; gain = 0f; cutoff = -1.0; z1 = 0f; z2 = 0f

        val sounding = v[Gen.FIXED_KEY].let { if (it in 0..127) it else key }
        val root = v[Gen.ROOT_KEY].let { if (it in 0..127) it else s.rootKey }
        basePitch = (sounding - root) * v[Gen.SCALE_TUNING].toDouble() + s.correctionCents
        // Folding to mono: the two halves of a stereo pair are each half of the sum, a centred mono sample is all of it.
        val pan = (v[Gen.PAN].coerceIn(-500, 500) + 500) / 1000.0 * PI / 2
        weight = ((sin(pan) + cos(pan)) / 2).toFloat()

        fun time(gen: Int, max: Double = 100.0) = timecents(v[gen]).coerceAtMost(max)
        fun scaled(gen: Int, byKey: Int) = timecents(v[gen] + (60 - sounding) * v[byKey]).coerceAtMost(100.0)
        volume.start(
            rate, time(Gen.VOL_ENV_DELAY, 20.0), time(Gen.VOL_ENV_ATTACK), scaled(Gen.VOL_ENV_HOLD, Gen.KEY_TO_VOL_HOLD),
            scaled(Gen.VOL_ENV_DECAY, Gen.KEY_TO_VOL_DECAY), 1 - v[Gen.VOL_ENV_SUSTAIN] / (Envelope.RANGE_DB * 10),
            time(Gen.VOL_ENV_RELEASE).coerceAtLeast(MIN_RELEASE),
        )
        modulation.start(
            rate, time(Gen.MOD_ENV_DELAY, 20.0), time(Gen.MOD_ENV_ATTACK), scaled(Gen.MOD_ENV_HOLD, Gen.KEY_TO_MOD_HOLD),
            scaled(Gen.MOD_ENV_DECAY, Gen.KEY_TO_MOD_DECAY), 1 - v[Gen.MOD_ENV_SUSTAIN] / 1000f, time(Gen.MOD_ENV_RELEASE),
        )
        modulate(inputs)
        return true
    }

    val noteVelocity get() = velocity

    /** Works out the generators again after a controller moved. */
    fun modulate(inputs: ModulatorInputs) {
        val v = region.generators
        for (i in g.indices) g[i] = v[i].toFloat()
        // The hardware SoundFonts were made for applied only 0.4 of this one, and sets are balanced for that.
        g[Gen.ATTENUATION] = v[Gen.ATTENUATION] * 0.4f
        val mods = region.modulators
        for (i in mods.indices) g[mods[i].target] += mods[i].value(inputs)
    }

    fun release() {
        if (releasing) return
        releasing = true
        volume.release()
        modulation.release()
    }

    fun quench() {
        if (quenched) return
        quenched = true; releasing = true; held = false; sostenuto = false
        volume.release(); volume.release(QUENCH_SECONDS * Envelope.RANGE_DB / 60, rate)
    }

    fun kill() { active = false }

    /** Adds [count] frames to [out] from [at]. [bendCents] is the channel's pitch bend and tuning. */
    fun render(out: FloatArray, at: Int, count: Int, bendCents: Double) {
        val before = gain
        volume.advance(count)
        modulation.advance(count)
        val t = age / rate.toDouble()
        age += count
        val lfo = lfo(t, Gen.MOD_LFO_DELAY, Gen.MOD_LFO_FREQ)
        val vibrato = lfo(t, Gen.VIB_LFO_DELAY, Gen.VIB_LFO_FREQ)
        val envelope = modulation.level

        val attenuation = (g[Gen.ATTENUATION].coerceIn(0f, 1440f) + lfo * g[Gen.MOD_LFO_TO_VOLUME]) / 200.0
        gain = volume.gain() * weight * 10.0.pow(-attenuation).toFloat()

        val cents = basePitch + bendCents + g[Gen.COARSE_TUNE] * 100 + g[Gen.FINE_TUNE] +
            lfo * g[Gen.MOD_LFO_TO_PITCH] + vibrato * g[Gen.VIB_LFO_TO_PITCH] + envelope * g[Gen.MOD_ENV_TO_PITCH]
        val step = (2.0.pow(cents / 1200) * region.sample.rate / rate).coerceIn(1e-4, 256.0)
        filter((g[Gen.FILTER_CUTOFF] + lfo * g[Gen.MOD_LFO_TO_FILTER] + envelope * g[Gen.MOD_ENV_TO_FILTER]).toDouble())

        val ramp = (gain - before) / count
        var level = before
        val looping = loopMode == 1 || (loopMode == 3 && !releasing)
        val length = loopEnd - loopStart
        val limit = if (looping) loopEnd else end
        var p = position
        for (i in at until at + count) {
            if (p >= limit) {
                if (!looping) { active = false; break }
                p = loopStart + (p - loopStart) % length
            }
            val k = p.toInt()
            val f = (p - k).toFloat()
            val y0: Float; val y1: Float; val y2: Float; val y3: Float
            if (k > start && k + 2 < limit) {
                y0 = pcm[k - 1].toFloat(); y1 = pcm[k].toFloat(); y2 = pcm[k + 1].toFloat(); y3 = pcm[k + 2].toFloat()
            } else {
                y0 = frame(k - 1, looping, length); y1 = frame(k, looping, length)
                y2 = frame(k + 1, looping, length); y3 = frame(k + 2, looping, length)
            }
            // Four-point Hermite interpolation: high notes stay clean where a straight line would sound dull or harsh.
            val c1 = 0.5f * (y2 - y0)
            val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
            val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
            var x = ((c3 * f + c2) * f + c1) * f + y1
            if (filtering) {
                val y = b0 * x + z1
                z1 = b1 * x - a1 * y + z2
                z2 = b0 * x - a2 * y
                x = y
            }
            level += ramp
            out[i] += x * level * (1f / 32_768)
            p += step
        }
        position = p
        if (volume.done) active = false
    }

    private fun frame(i: Int, looping: Boolean, length: Int): Float {
        val k = if (looping && i >= loopEnd) loopStart + (i - loopEnd) % length else i
        return if (k < start || k >= end) 0f else pcm[k].toFloat()
    }

    private fun lfo(seconds: Double, delay: Int, frequency: Int): Float {
        val t = seconds - timecents(region.generators[delay])
        if (t <= 0) return 0f
        val phase = (t * centsToHz(g[frequency].toDouble())) % 1.0
        return (if (phase < 0.25) 4 * phase else if (phase < 0.75) 2 - 4 * phase else 4 * phase - 4).toFloat()
    }

    private fun filter(cents: Double) {
        val q = g[Gen.FILTER_Q].coerceIn(0f, 960f)
        val c = cents.coerceIn(1500.0, 13_500.0)
        if (c >= 13_500.0 && q <= 0f) { filtering = false; return }
        filtering = true
        if (c == cutoff) return
        cutoff = c
        val w = 2 * PI * min(centsToHz(c), rate * 0.45) / rate
        val resonance = 10.0.pow((q / 10 - 3.01) / 20)
        val alpha = sin(w) / (2 * resonance)
        val a0 = 1 + alpha
        val unity = 1 / sqrt(10.0.pow(q / 200.0))
        b0 = ((1 - cos(w)) / 2 / a0 * unity).toFloat()
        b1 = 2 * b0
        a1 = (-2 * cos(w) / a0).toFloat()
        a2 = ((1 - alpha) / a0).toFloat()
    }

    private companion object {
        val EMPTY = ShortArray(0)
        /** Shorter releases click. */
        const val MIN_RELEASE = 0.016
        /** How long a quenched voice takes to fall by 60 dB. */
        const val QUENCH_SECONDS = 0.008
    }
}
