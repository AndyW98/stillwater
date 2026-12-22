package app.stillwater.synth

import kotlin.math.log10

/** Adds [amount] × [source] × [amountSource] to generator [target] (SoundFont 2.04, section 8.2). */
data class Modulator(val source: Int, val target: Int, val amount: Int, val amountSource: Int = 0, val absolute: Boolean = false) {
    /** Two modulators with the same identity replace each other instead of adding up. */
    fun sameAs(o: Modulator) = source == o.source && target == o.target && amountSource == o.amountSource && absolute == o.absolute

    internal fun value(inputs: ModulatorInputs): Float {
        val v = amount * curve(source, inputs) * if (amountSource == 0) 1f else curve(amountSource, inputs)
        return if (absolute) kotlin.math.abs(v) else v
    }

    companion object {
        private const val VELOCITY = 2
        private const val CONTROLLER = 0x80
        private const val NEGATIVE = 0x100
        private const val BIPOLAR = 0x200
        private const val CONCAVE = 0x400
        private const val SWITCH = 0xC00

        /**
         * The standard's own modulators (section 8.4). Pitch bend is built into the [Synth]; pan, reverb and chorus
         * have no place in a mono output.
         */
        val DEFAULTS = listOf(
            Modulator(VELOCITY or NEGATIVE or CONCAVE, Gen.ATTENUATION, 960),
            // Only for soft notes, as in version 2.01: what FluidSynth does, and what common sets are balanced for.
            Modulator(VELOCITY or NEGATIVE, Gen.FILTER_CUTOFF, -2400, VELOCITY or NEGATIVE or SWITCH),
            Modulator(13, Gen.VIB_LFO_TO_PITCH, 50),
            Modulator(1 or CONTROLLER, Gen.VIB_LFO_TO_PITCH, 50),
            Modulator(7 or CONTROLLER or NEGATIVE or CONCAVE, Gen.ATTENUATION, 960),
            Modulator(11 or CONTROLLER or NEGATIVE or CONCAVE, Gen.ATTENUATION, 960),
        )

        private val CONCAVE_CURVE = FloatArray(128) { i ->
            if (i == 127) 1f else (-400.0 / 960 * log10((127 - i) / 127.0)).coerceAtMost(1.0).toFloat()
        }

        /** The 0..1 (or -1..1) value of a modulator source, from its packed description. */
        private fun curve(source: Int, inputs: ModulatorInputs): Float {
            val raw = inputs.value(source and 0x7F, source and CONTROLLER != 0) // 0f..127f
            val x = if (source and NEGATIVE != 0) 127f - raw else raw
            val bipolar = source and BIPOLAR != 0
            return when (source ushr 10) {
                1 -> if (!bipolar) concave(x) else mirrored(x) { concave(it) }
                2 -> if (!bipolar) 1f - concave(127f - x) else mirrored(x) { 1f - concave(127f - it) }
                3 -> if (x >= 64f) 1f else if (bipolar) -1f else 0f
                else -> if (bipolar) (x - 64f) / 64f else x / 127f
            }
        }

        private fun concave(x: Float) = CONCAVE_CURVE[x.toInt().coerceIn(0, 127)]

        private inline fun mirrored(x: Float, f: (Float) -> Float): Float {
            val d = ((x - 64f) * 2f).coerceIn(-127f, 127f)
            return if (d >= 0) f(d) else -f(-d)
        }
    }
}

/** What a modulator can read, each as 0..127. */
internal interface ModulatorInputs {
    fun value(index: Int, controller: Boolean): Float
}
