package app.stillwater.midi

import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** The file can't be opened as MIDI; the message is ready to show. */
class MidiFormatException(message: String) : IOException(message)

/** Bounds on what one file may use, so a huge or hostile file can't exhaust memory. */
data class MidiLimits(val maxBytes: Int = 16 shl 20, val maxEvents: Int = 1_000_000, val maxTracks: Int = 1024)

/**
 * Reads Standard MIDI Files, formats 0, 1 and 2 (#99). A file that isn't MIDI, or is over the [MidiLimits], throws
 * [MidiFormatException] and nothing else. Damage inside a track ends that track where it is: what was read before it
 * and the other tracks are kept, and [MidiFile.warnings] says so.
 */
object MidiParser {
    /** The latest position kept (over a year of music); it keeps time arithmetic within a Long. */
    const val MAX_TICK = 1L shl 36
    private const val MAX_WARNINGS = 20

    /** Reads [input] to its end, but never far past [MidiLimits.maxBytes]. The caller closes it. */
    fun read(input: InputStream, limits: MidiLimits = MidiLimits()): MidiFile {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > limits.maxBytes) throw tooLarge()
        }
        return parse(out.toByteArray(), limits)
    }

    fun parse(data: ByteArray, limits: MidiLimits = MidiLimits()): MidiFile {
        if (data.size > limits.maxBytes) throw tooLarge()
        if (data.size < 14 || !data.hasId(0, "MThd") || data.u32(4) < 6) throw MidiFormatException("This isn't a MIDI file")
        val number = data.u16(8)
        val format = MidiFormat.entries.firstOrNull { it.number == number }
            ?: throw MidiFormatException("This MIDI file uses format $number, which isn't supported")
        val declaredTracks = data.u16(10)
        val division = division(data.u16(12)) ?: throw MidiFormatException("This MIDI file has no valid timing")

        val tracks = mutableListOf<MidiTrack>()
        val warnings = mutableListOf<String>()
        var damaged = false
        var eventsLeft = limits.maxEvents
        var pos = 8L + data.u32(4)
        while (pos + 8 <= data.size) {
            val at = pos.toInt()
            val end = pos + 8 + data.u32(at + 4)
            if (data.hasId(at, "MTrk")) {
                if (tracks.size == limits.maxTracks) throw MidiFormatException("This MIDI file has too many tracks to open")
                val reader = TrackReader(data, at + 8, minOf(end, data.size.toLong()).toInt(), eventsLeft)
                tracks += reader.read()
                eventsLeft -= tracks.last().events.size
                // A chunk that runs past the end of the file lost something, unless its events ended properly anyway.
                if (reader.damaged || (end > data.size && !reader.ended)) {
                    damaged = true
                    if (warnings.size < MAX_WARNINGS) warnings += "Track ${tracks.size} is damaged; only its beginning could be read"
                }
            }
            pos = end
        }
        if (tracks.isEmpty()) throw MidiFormatException("This MIDI file has no tracks")
        if (damaged && tracks.all { it.events.isEmpty() }) throw MidiFormatException("This MIDI file is damaged and can't be read")
        if (tracks.size != declaredTracks) {
            val found = if (tracks.size == 1) "1 was" else "${tracks.size} were"
            warnings += "The file says it has $declaredTracks ${if (declaredTracks == 1) "track" else "tracks"}, but $found found"
        }
        return MidiFile(format, division, tracks, warnings)
    }

    private fun tooLarge() = MidiFormatException("This MIDI file is too large to open")

    private fun division(raw: Int): MidiDivision? {
        if (raw and 0x8000 == 0) return if (raw > 0) MidiDivision.Ppq(raw) else null
        val fps = -(raw shr 8).toByte()
        val ticks = raw and 0xFF
        return if (fps in setOf(24, 25, 29, 30) && ticks > 0) MidiDivision.Smpte(fps, ticks) else null
    }

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = u8(i) shl 8 or u8(i + 1)
    private fun ByteArray.u32(i: Int): Long = u16(i).toLong() shl 16 or u16(i + 2).toLong()
    private fun ByteArray.hasId(i: Int, id: String) = id.indices.all { this[i + it] == id[it].code.toByte() }

    /** Internal signal: the track can't be followed past this point. */
    private class Damage : Exception() {
        override fun fillInStackTrace(): Throwable = this
    }

    private class TrackReader(private val data: ByteArray, private var pos: Int, private val end: Int, private val maxEvents: Int) {
        private val events = ArrayList<MidiEvent>()
        private var tick = 0L
        var damaged = false
            private set
        /** The end-of-track event was reached. */
        var ended = false
            private set

        fun read(): MidiTrack {
            var status = 0
            try {
                while (pos < end && !ended) {
                    val next = tick + vlq()
                    if (next > MAX_TICK) throw Damage()
                    val first = byte()
                    val event = when {
                        first == 0xFF -> meta(next)
                        first == 0xF0 || first == 0xF7 -> MidiEvent.SysEx(next, first == 0xF7, block())
                        first >= 0xF0 -> throw Damage()
                        first >= 0x80 -> { status = first; channelMessage(next, status, dataByte()) }
                        // Running status. Writers use it across meta events too, though the standard says not to.
                        status == 0 -> throw Damage()
                        else -> channelMessage(next, status, first)
                    }
                    tick = next
                    if (event != null) {
                        if (events.size == maxEvents) throw MidiFormatException("This MIDI file has too many events to open")
                        events += event
                    }
                }
            } catch (_: Damage) {
                damaged = true
            }
            return MidiTrack(events, tick)
        }

        private fun byte(): Int = if (pos < end) data[pos++].toInt() and 0xFF else throw Damage()

        private fun dataByte(): Int = byte().also { if (it > 0x7F) throw Damage() }

        private fun vlq(): Int {
            var value = 0
            repeat(4) {
                val b = byte()
                value = value shl 7 or (b and 0x7F)
                if (b < 0x80) return value
            }
            throw Damage()
        }

        /** Length-prefixed bytes; the length is checked against the track before anything is copied. */
        private fun block(): ByteArray {
            val length = vlq()
            if (length > end - pos) throw Damage()
            return data.copyOfRange(pos, pos + length).also { pos += length }
        }

        private fun channelMessage(at: Long, status: Int, a: Int): MidiEvent {
            val channel = status and 0x0F
            return when (status and 0xF0) {
                0x80 -> MidiEvent.NoteOff(at, channel, a, dataByte())
                0x90 -> dataByte().let { if (it == 0) MidiEvent.NoteOff(at, channel, a, 0) else MidiEvent.NoteOn(at, channel, a, it) }
                0xA0 -> MidiEvent.KeyPressure(at, channel, a, dataByte())
                0xB0 -> MidiEvent.ControlChange(at, channel, a, dataByte())
                0xC0 -> MidiEvent.ProgramChange(at, channel, a)
                0xD0 -> MidiEvent.ChannelPressure(at, channel, a)
                else -> MidiEvent.PitchBend(at, channel, (dataByte() shl 7 or a) - 8192)
            }
        }

        /** Null at the end of the track. Known events with impossible values stay [MidiEvent.Meta], so nothing uses them. */
        private fun meta(at: Long): MidiEvent? {
            val type = byte()
            val d = block()
            return when {
                type == 0x2F -> { ended = true; null }
                type in 1..15 -> MidiEvent.Text(at, type, text(d))
                type == 0x51 && d.size == 3 && d.any { it.toInt() != 0 } ->
                    MidiEvent.Tempo(at, d.u8(0) shl 16 or d.u16(1))
                type == 0x58 && d.size == 4 && d.u8(0) > 0 && d.u8(1) <= 7 ->
                    MidiEvent.TimeSignature(at, d.u8(0), 1 shl d.u8(1), d.u8(2), d.u8(3))
                type == 0x59 && d.size == 2 && d[0] in -7..7 && d[1] in 0..1 ->
                    MidiEvent.KeySignature(at, d[0].toInt(), d[1].toInt() == 1)
                else -> MidiEvent.Meta(at, type, d)
            }
        }

        /** The standard names no encoding: UTF-8 where it is valid, else Latin-1. */
        private fun text(d: ByteArray): String = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(d)).toString()
        } catch (_: CharacterCodingException) {
            d.toString(Charsets.ISO_8859_1)
        }.trimEnd('\u0000')
    }
}
