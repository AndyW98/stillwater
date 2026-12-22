package app.stillwater.synth

import app.stillwater.score.Meter

/** A beat of a piece: number [index] in a bar of [meter] (0 is the downbeat), at [micros] in the piece's own tempo. */
data class PerformanceBeat(val micros: Long, val index: Int, val meter: Meter)

/**
 * A piece as the [Synth] plays it (#101): channel messages in the order they happen, and its beats, both timed in
 * microseconds with every tempo change already applied. Playing slower or faster is up to [PerformancePlayer].
 */
class Performance private constructor(
    private val times: LongArray, private val messages: IntArray,
    val beats: List<PerformanceBeat>, val durationMicros: Long,
) {
    val size: Int get() = times.size

    fun micros(index: Int): Long = times[index]

    /** The first message at or after [micros]. */
    fun indexAt(micros: Long): Int {
        var low = 0
        var high = times.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (times[mid] < micros) low = mid + 1 else high = mid
        }
        return low
    }

    internal fun isNote(index: Int) = kind(index) <= NOTE_ON
    internal fun isNoteOn(index: Int) = kind(index) == NOTE_ON
    internal fun channel(index: Int) = messages[index] ushr 24 and 0xF
    internal fun key(index: Int) = messages[index] ushr 16 and 0x7F
    internal fun value(index: Int) = messages[index] and 0xFFFF
    private fun kind(index: Int) = messages[index] ushr 28

    internal fun send(index: Int, synth: Synth) {
        val channel = channel(index)
        val a = key(index)
        val b = value(index)
        when (kind(index)) {
            NOTE_OFF -> synth.noteOff(channel, a)
            NOTE_ON -> synth.noteOn(channel, a, b)
            KEY_PRESSURE -> synth.keyPressure(channel, a, b)
            CONTROL -> synth.control(channel, a, b)
            PROGRAM -> synth.program(channel, a)
            CHANNEL_PRESSURE -> synth.channelPressure(channel, a)
            BEND -> synth.pitchBend(channel, b - 8192)
        }
    }

    /** Every different note with the instrument it plays on, for [SoundSet.prepare]. */
    fun notes(): Set<NoteUse> {
        val selected = IntArray(16)
        val bank = IntArray(16) { if (it == Synth.PERCUSSION) SoundSet.PERCUSSION_BANK else 0 }
        val program = IntArray(16)
        val result = HashSet<NoteUse>()
        for (i in 0 until size) {
            val c = channel(i)
            when (kind(i)) {
                NOTE_ON -> result += NoteUse(bank[c], program[c], key(i), value(i))
                CONTROL -> if (key(i) == 0) selected[c] = value(i)
                PROGRAM -> { program[c] = key(i); if (c != Synth.PERCUSSION) bank[c] = selected[c] }
            }
        }
        return result
    }

    /** Collects a piece. Messages at the same moment keep the order they were added in. */
    class Builder {
        private class Message(val micros: Long, val packed: Int)
        private val messages = ArrayList<Message>()
        private val beats = ArrayList<PerformanceBeat>()

        private fun add(micros: Long, kind: Int, channel: Int, a: Int, b: Int = 0) = apply {
            require(micros >= 0) { "A message can't be before the start" }
            require(channel in 0..15 && a in 0..127 && b in 0..16_383) { "Not a MIDI message: $kind on $channel ($a, $b)" }
            messages += Message(micros, kind shl 28 or (channel shl 24) or (a shl 16) or b)
        }

        /** Velocity 0 means the same as [noteOff]. */
        fun noteOn(micros: Long, channel: Int, key: Int, velocity: Int) =
            if (velocity == 0) noteOff(micros, channel, key) else add(micros, NOTE_ON, channel, key, velocity.also { require(it in 1..127) })
        fun noteOff(micros: Long, channel: Int, key: Int) = add(micros, NOTE_OFF, channel, key)
        fun keyPressure(micros: Long, channel: Int, key: Int, pressure: Int) = add(micros, KEY_PRESSURE, channel, key, pressure)
        fun control(micros: Long, channel: Int, controller: Int, value: Int) = add(micros, CONTROL, channel, controller, value)
        fun program(micros: Long, channel: Int, program: Int) = add(micros, PROGRAM, channel, program)
        fun channelPressure(micros: Long, channel: Int, pressure: Int) = add(micros, CHANNEL_PRESSURE, channel, pressure)
        /** [value] is -8192..8191. */
        fun pitchBend(micros: Long, channel: Int, value: Int) = add(micros, BEND, channel, 0, value + 8192)
        fun note(channel: Int, key: Int, velocity: Int, from: Long, to: Long) = noteOn(from, channel, key, velocity).noteOff(to, channel, key)

        fun beat(micros: Long, index: Int, meter: Meter) = apply { beats += PerformanceBeat(micros, index, meter) }

        /** Notes and pedals still down at the end are let go there, so a piece always falls silent. */
        fun build(durationMicros: Long = 0): Performance {
            val end = maxOf(durationMicros, messages.maxOfOrNull { it.micros } ?: 0)
            for (c in messages.map { it.packed ushr 24 and 0xF }.distinct()) {
                control(end, c, 64, 0).control(end, c, 66, 0).control(end, c, 123, 0)
            }
            val sorted = messages.sortedBy { it.micros }
            return Performance(
                LongArray(sorted.size) { sorted[it].micros }, IntArray(sorted.size) { sorted[it].packed },
                beats.filter { it.micros < end }.sortedBy { it.micros }, end,
            )
        }
    }

    private companion object {
        const val NOTE_OFF = 0
        const val NOTE_ON = 1
        const val KEY_PRESSURE = 2
        const val CONTROL = 3
        const val PROGRAM = 4
        const val CHANNEL_PRESSURE = 5
        const val BEND = 6
    }
}
