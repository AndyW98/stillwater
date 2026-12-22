package app.stillwater.synth

import app.stillwater.score.ScoreSynth
import kotlin.math.abs
import kotlin.math.tanh

/**
 * A 16-channel General MIDI synthesizer (#101): channel messages in, mono audio out, with the sounds of any
 * [SoundSet]. Pure Kotlin, so the JVM tests hear exactly what a phone does. Not thread-safe: one owner at a time.
 *
 * It does polyphony with voice stealing, programs and banks, percussion on channel 10, velocity, sustain and
 * sostenuto pedals, volume, expression, modulation, channel and key pressure, pitch bend with its range, and tuning.
 * Pan, reverb and chorus are left out because the app's playback output is mono and dry.
 */
class Synth(private val sounds: SoundSet, private val rate: Int = ScoreSynth.SAMPLE_RATE, private val polyphony: Int = 96) {
    private inner class Channel(val index: Int) : ModulatorInputs {
        val controllers = IntArray(128)
        val pressures = IntArray(128)
        var pressure = 0
        var bend = 0
        var program = 0
        var bank = 0
        /** The registered parameter that data entry sets, or -1. */
        var parameter = -1
        var bendRangeCents = 200
        var tuningCents = 0.0
        val pitchCents get() = bend / 8192.0 * bendRangeCents + tuningCents
        var key = 0
        var velocity = 0

        init { reset() }

        fun reset() {
            controllers.fill(0)
            controllers[VOLUME] = 100; controllers[PAN] = 64
            program = 0
            bank = if (index == PERCUSSION) SoundSet.PERCUSSION_BANK else 0
            bendRangeCents = 200; tuningCents = 0.0
            resetControllers()
        }

        /** What "reset all controllers" covers: volume, pan, program and tuning stay. */
        fun resetControllers() {
            for (c in intArrayOf(MODULATION, SUSTAIN, 65, SOSTENUTO, 67)) controllers[c] = 0
            controllers[EXPRESSION] = 127
            pressures.fill(0)
            pressure = 0; bend = 0; parameter = -1
        }

        override fun value(index: Int, controller: Boolean): Float = when {
            controller -> controllers[index].toFloat()
            index == 0 -> 127f
            index == 2 -> velocity.toFloat()
            index == 3 -> key.toFloat()
            index == 10 -> pressures[key].toFloat()
            index == 13 -> pressure.toFloat()
            index == 14 -> (bend + 8192) / 129f
            index == 16 -> bendRangeCents / 100f
            else -> 0f
        }
    }

    private val channels = Array(16) { Channel(it) }
    /** Voices beyond [polyphony] are only for stolen ones that are still fading out. */
    private val voices = Array(polyphony + 32) { Voice(rate) }
    private var strikes = 0L

    /** While catching up with controllers from earlier in a piece, sounding voices are left alone. */
    internal var chasing = false

    /** How many voices sound now, not counting stolen ones on their way out. */
    val activeVoices: Int get() = voices.count { it.active && !it.quenched }

    val silent: Boolean get() = voices.none { it.active }

    fun noteOn(channel: Int, key: Int, velocity: Int) {
        if (velocity <= 0) return noteOff(channel, key)
        val c = channels[channel]
        val strike = ++strikes
        c.key = key; c.velocity = velocity
        val regions = sounds.regions(c.bank, c.program)
        for (i in regions.indices) {
            val region = regions[i]
            if (!region.matches(key, velocity)) continue
            val group = region.generators[Gen.EXCLUSIVE_CLASS]
            if (group != 0) for (v in voices) {
                if (v.active && v.channel == channel && v.exclusiveClass == group && v.strike != strike) v.quench()
            }
            free().start(region, channel, key, velocity, strike, c)
        }
    }

    /** Ends the oldest strike of [key] still held, so a repeated key keeps sounding until each strike is released. */
    fun noteOff(channel: Int, key: Int) {
        var oldest = Long.MAX_VALUE
        for (v in voices) if (v.active && v.held && v.channel == channel && v.key == key && v.strike < oldest) oldest = v.strike
        if (oldest == Long.MAX_VALUE) return
        for (v in voices) if (v.active && v.held && v.strike == oldest) { v.held = false; settle(v) }
    }

    fun program(channel: Int, program: Int) {
        val c = channels[channel]
        c.program = program
        // The bank counts from the next program change. Channel 10 is always percussion.
        if (channel != PERCUSSION) c.bank = c.controllers[BANK]
    }

    /** [value] is -8192..8191. */
    fun pitchBend(channel: Int, value: Int) { channels[channel].bend = value.coerceIn(-8192, 8191); remodulate(channel) }

    fun channelPressure(channel: Int, value: Int) { channels[channel].pressure = value; remodulate(channel) }

    fun keyPressure(channel: Int, key: Int, value: Int) { channels[channel].pressures[key] = value; remodulate(channel) }

    fun control(channel: Int, controller: Int, value: Int) {
        val c = channels[channel]
        val wasSostenuto = c.controllers[SOSTENUTO] >= 64
        c.controllers[controller] = value
        when (controller) {
            SUSTAIN -> if (value < 64) settle(channel)
            SOSTENUTO -> if (value >= 64) {
                if (!wasSostenuto) for (v in voices) if (v.active && v.channel == channel && v.held) v.sostenuto = true
            } else {
                for (v in voices) if (v.channel == channel) v.sostenuto = false
                settle(channel)
            }
            100, 101 -> c.parameter = (c.controllers[101] shl 7 or c.controllers[100]).let { if (it == 0x3FFF) -1 else it }
            98, 99 -> c.parameter = -1 // a maker's own parameter: its data entry must not change the tuning
            DATA_MSB, DATA_LSB -> parameter(c)
            120 -> for (v in voices) if (v.active && v.channel == channel) v.quench()
            121 -> { c.resetControllers(); for (v in voices) if (v.channel == channel) v.sostenuto = false; settle(channel) }
            in 123..127 -> for (v in voices) if (v.active && v.channel == channel && v.held) { v.held = false; settle(v) }
        }
        remodulate(channel)
    }

    private fun parameter(c: Channel) {
        val msb = c.controllers[DATA_MSB]
        val lsb = c.controllers[DATA_LSB]
        when (c.parameter) {
            0 -> c.bendRangeCents = msb * 100 + lsb.coerceAtMost(99)
            1 -> c.tuningCents = Math.floor(c.tuningCents / 100 + 0.5) * 100 + ((msb shl 7 or lsb) - 8192) * 100 / 8192.0
            2 -> c.tuningCents = (msb - 64) * 100.0
        }
    }

    /** Releases [v] once neither its key nor a pedal holds it. */
    private fun settle(v: Voice) {
        if (!v.held && !v.sostenuto && channels[v.channel].controllers[SUSTAIN] < 64) v.release()
    }

    private fun settle(channel: Int) { if (!chasing) for (v in voices) if (v.active && v.channel == channel) settle(v) }

    private fun remodulate(channel: Int) {
        if (chasing) return
        val c = channels[channel]
        for (v in voices) if (v.active && v.channel == channel) { c.key = v.key; c.velocity = v.noteVelocity; v.modulate(c) }
    }

    /** A voice to use: an idle one, after making room by fading out the least noticeable one. */
    private fun free(): Voice {
        if (activeVoices >= polyphony) {
            var victim: Voice? = null
            for (v in voices) if (v.active && !v.quenched && (victim == null || lessNoticeable(v, victim))) victim = v
            victim?.quench()
        }
        for (v in voices) if (!v.active) return v
        // Everything is still fading: cut the quietest of those.
        var quietest = voices[0]
        for (v in voices) if (v.quenched && (!quietest.quenched || v.gain < quietest.gain)) quietest = v
        return quietest.also { it.kill() }
    }

    /** Released notes go first, then notes whose key is up, then the oldest. */
    private fun lessNoticeable(a: Voice, b: Voice): Boolean = when {
        a.releasing != b.releasing -> a.releasing
        a.releasing -> a.gain < b.gain
        a.held != b.held -> !a.held
        else -> a.strike < b.strike
    }

    /** Fades every note out within milliseconds: a stop or a jump without a click. */
    fun quenchAll() { for (v in voices) if (v.active) v.quench() }

    /** Puts all channels back to how a piece starts. Notes keep sounding; see [quenchAll]. */
    fun resetChannels() { for (c in channels) c.reset() }

    /** Writes the next [count] frames to [out] from [at], replacing what was there. */
    fun render(out: FloatArray, at: Int, count: Int) {
        out.fill(0f, at, at + count)
        var done = 0
        while (done < count) {
            val n = minOf(BLOCK, count - done)
            for (v in voices) if (v.active) v.render(out, at + done, n, channels[v.channel].pitchCents)
            done += n
        }
        for (i in at until at + count) out[i] = limit(out[i] * LEVEL)
    }

    /** Leaves normal levels alone and bends peaks towards full scale, so a loud chord doesn't crackle. */
    private fun limit(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        val y = KNEE + (1 - KNEE) * tanh((a - KNEE) / (1 - KNEE))
        return if (x < 0) -y else y
    }

    companion object {
        const val PERCUSSION = 9
        private const val BANK = 0
        private const val MODULATION = 1
        private const val DATA_MSB = 6
        private const val VOLUME = 7
        private const val PAN = 10
        private const val EXPRESSION = 11
        private const val DATA_LSB = 38
        private const val SUSTAIN = 64
        private const val SOSTENUTO = 66
        /** Envelopes, LFOs and filters move once a block: 1.5 ms. Notes start on their exact frame. */
        private const val BLOCK = 64
        private const val LEVEL = 0.4f
        private const val KNEE = 0.7f
    }
}
