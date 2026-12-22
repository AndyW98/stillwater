package app.stillwater.midi

import java.io.ByteArrayOutputStream

/**
 * Writes a [MidiFile] as Standard MIDI File bytes (#97). Events keep their order and must already be sorted by tick;
 * a value the format can't hold is refused ([IllegalArgumentException]) rather than cut short.
 */
object MidiWriter {
    private const val MAX_VARIABLE = 0xFFFFFFFL

    fun write(file: MidiFile): ByteArray {
        require(file.tracks.isNotEmpty() && file.tracks.size <= 0xFFFF) { "A MIDI file needs 1 to 65535 tracks" }
        require(file.format != MidiFormat.SINGLE_TRACK || file.tracks.size == 1) { "Format 0 has exactly one track" }
        val out = ByteArrayOutputStream()
        out.write("MThd".encodeToByteArray())
        out.int32(6)
        out.int16(file.format.number)
        out.int16(file.tracks.size)
        when (val d = file.division) {
            is MidiDivision.Ppq -> out.int16(checked(d.ticksPerQuarter, 1..0x7FFF, "ticks per quarter"))
            is MidiDivision.Smpte -> {
                out.write(-checked(d.framesPerSecond, 24..30, "frame rate"))
                out.write(checked(d.ticksPerFrame, 1..255, "ticks per frame"))
            }
        }
        file.tracks.forEach { track ->
            val body = track(track)
            out.write("MTrk".encodeToByteArray())
            out.int32(body.size)
            out.write(body)
        }
        return out.toByteArray()
    }

    private fun track(track: MidiTrack): ByteArray {
        val out = ByteArrayOutputStream()
        var at = 0L
        fun advance(to: Long) {
            require(to >= at) { "MIDI events must be in time order" }
            out.variable(to - at)
            at = to
        }
        track.events.forEach { event ->
            advance(event.tick)
            out.event(event)
        }
        advance(maxOf(track.endTick, at))
        out.meta(0x2F, ByteArray(0))
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.event(e: MidiEvent) {
        when (e) {
            is MidiEvent.NoteOff -> channel(0x80, e.channel, e.key, e.velocity)
            is MidiEvent.NoteOn -> channel(0x90, e.channel, e.key, checked(e.velocity, 1..127, "velocity"))
            is MidiEvent.KeyPressure -> channel(0xA0, e.channel, e.key, e.pressure)
            is MidiEvent.ControlChange -> channel(0xB0, e.channel, e.controller, e.value)
            is MidiEvent.ProgramChange -> channel(0xC0, e.channel, e.program)
            is MidiEvent.ChannelPressure -> channel(0xD0, e.channel, e.pressure)
            is MidiEvent.PitchBend -> {
                val bend = checked(e.value, -8192..8191, "pitch bend") + 8192
                channel(0xE0, e.channel, bend and 0x7F, bend shr 7)
            }
            is MidiEvent.Tempo -> {
                val t = checked(e.microsPerQuarter, 1..0xFFFFFF, "tempo")
                meta(0x51, byteArrayOf((t shr 16).toByte(), (t shr 8).toByte(), t.toByte()))
            }
            is MidiEvent.TimeSignature -> {
                require(e.denominator > 0 && e.denominator.countOneBits() == 1) { "A MIDI metre needs a power of two below" }
                meta(0x58, byteArrayOf(
                    checked(e.numerator, 1..255, "beats").toByte(), e.denominator.countTrailingZeroBits().toByte(),
                    checked(e.clocksPerClick, 0..255, "clocks").toByte(), checked(e.thirtySecondsPerQuarter, 0..255, "32nds").toByte(),
                ))
            }
            is MidiEvent.KeySignature -> meta(0x59, byteArrayOf(checked(e.fifths, -7..7, "key").toByte(), if (e.minor) 1 else 0))
            is MidiEvent.Text -> meta(checked(e.type, 1..15, "text type"), e.text.encodeToByteArray())
            is MidiEvent.SysEx -> {
                write(if (e.continuation) 0xF7 else 0xF0)
                variable(e.data.size.toLong())
                write(e.data)
            }
            is MidiEvent.Meta -> meta(checked(e.type, 0..127, "meta type"), e.data)
        }
    }

    private fun ByteArrayOutputStream.channel(status: Int, channel: Int, vararg data: Int) {
        write(status or checked(channel, 0..15, "channel"))
        data.forEach { write(checked(it, 0..127, "MIDI value")) }
    }

    private fun ByteArrayOutputStream.meta(type: Int, data: ByteArray) {
        write(0xFF)
        write(type)
        variable(data.size.toLong())
        write(data)
    }

    /** A variable-length quantity: seven bits a byte, most significant first, the high bit set on all but the last. */
    private fun ByteArrayOutputStream.variable(value: Long) {
        require(value in 0..MAX_VARIABLE) { "Too long a gap for a MIDI file" }
        for (shift in 21 downTo 7 step 7) if (value shr shift > 0) write(((value shr shift).toInt() and 0x7F) or 0x80)
        write(value.toInt() and 0x7F)
    }

    private fun ByteArrayOutputStream.int16(value: Int) { write(value shr 8); write(value) }
    private fun ByteArrayOutputStream.int32(value: Int) { int16(value ushr 16); int16(value) }

    private fun checked(value: Int, range: IntRange, what: String): Int {
        require(value in range) { "A MIDI file can't hold $what $value" }
        return value
    }
}
