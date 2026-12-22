package app.stillwater.testing

import java.io.ByteArrayOutputStream

/** Builds Standard MIDI Files byte by byte, so tests don't depend on the code they check. */
object MidiBytes {
    fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    fun vlq(value: Int): ByteArray {
        var out = byteArrayOf((value and 0x7F).toByte())
        var rest = value ushr 7
        while (rest > 0) {
            out = byteArrayOf((rest and 0x7F or 0x80).toByte()) + out
            rest = rest ushr 7
        }
        return out
    }

    fun chunk(id: String, data: ByteArray, length: Int = data.size) =
        id.toByteArray(Charsets.ISO_8859_1) + bytes(length ushr 24, length ushr 16, length ushr 8, length) + data

    fun header(format: Int, tracks: Int, division: Int = 480) =
        chunk("MThd", bytes(format shr 8, format, tracks shr 8, tracks, division shr 8, division))

    fun file(format: Int, vararg tracks: ByteArray, division: Int = 480): ByteArray =
        tracks.fold(header(format, tracks.size, division)) { all, t -> all + chunk("MTrk", t) }

    /** A track body from events, ended properly unless [end] is off. */
    fun track(end: Boolean = true, build: Track.() -> Unit): ByteArray = Track().apply(build).run {
        if (end) meta(0, 0x2F)
        out.toByteArray()
    }

    class Track {
        val out = ByteArrayOutputStream()
        fun raw(delta: Int, vararg v: Int) { out.write(vlq(delta)); out.write(bytes(*v)) }
        fun on(delta: Int, key: Int, velocity: Int = 80, channel: Int = 0) = raw(delta, 0x90 or channel, key, velocity)
        fun off(delta: Int, key: Int, channel: Int = 0) = raw(delta, 0x80 or channel, key, 64)
        fun program(delta: Int, program: Int, channel: Int = 0) = raw(delta, 0xC0 or channel, program)
        fun meta(delta: Int, type: Int, data: ByteArray = ByteArray(0)) {
            raw(delta, 0xFF, type); out.write(vlq(data.size)); out.write(data)
        }
        fun name(text: String) = meta(0, 3, text.toByteArray())
        fun tempo(delta: Int, microsPerQuarter: Int) =
            meta(delta, 0x51, bytes(microsPerQuarter shr 16, microsPerQuarter shr 8, microsPerQuarter))
        fun meter(delta: Int, numerator: Int, power: Int) = meta(delta, 0x58, bytes(numerator, power, 24, 8))
        fun key(delta: Int, fifths: Int, minor: Boolean) = meta(delta, 0x59, bytes(fifths, if (minor) 1 else 0))
    }

    /** Format 1: a conductor track (3/4, D major, 120 then 60 bpm), a flute line and a drum part. */
    fun trio(): ByteArray = file(
        1,
        track { name("Little Waltz"); meter(0, 3, 2); key(0, 2, false); tempo(0, 500_000); tempo(1440, 1_000_000) },
        track { name("Flute"); program(0, 73); on(0, 74); off(1440, 74); on(0, 78); off(1440, 78) },
        track { name("Kit"); on(0, 36, channel = 9); off(240, 36, channel = 9); on(0, 42, channel = 9); off(240, 42, channel = 9) },
    )

    /** Sixteen bars in 3/4 for a flute, a clarinet, a cello and drums, for screenshots. */
    fun waltz(): ByteArray {
        val melody = listOf(74 to 3, 78 to 1, 81 to 1, 78 to 1, 79 to 2, 76 to 1, 73 to 3, 76 to 1, 79 to 1, 76 to 1, 78 to 2, 74 to 1, 74 to 3, 69 to 3)
        val roots = listOf(50, 50, 52, 45, 45, 50, 50, 45)
        fun line(name: String, program: Int, channel: Int, notes: List<Pair<Int, Int>>) = track {
            name(name); program(0, program, channel)
            repeat(2) { notes.forEach { (key, beats) -> on(0, key, 80, channel); off(beats * 480, key, channel) } }
        }
        return file(
            1,
            track { name("Little Waltz"); meter(0, 3, 2); key(0, 2, false); tempo(0, 500_000); raw(48 * 480 - 1, 0xB0, 7, 100) },
            line("Flute", 73, 0, melody),
            track {
                name("Clarinet"); program(0, 71, 1)
                repeat(2) { roots.forEach { r ->
                    var rest = 480
                    repeat(2) { on(rest, r + 12, 60, 1); on(0, r + 16, 60, 1); off(360, r + 12, 1); off(0, r + 16, 1); rest = 120 }
                    raw(120, 0xB1, 7, 100)
                } }
            },
            line("Cello", 42, 2, roots.map { it - 12 to 3 }),
            track {
                name("Kit")
                repeat(16) { listOf(36, 42, 42).forEach { on(0, it, 70, 9); off(240, it, 9); raw(240, 0xB9, 7, 100) } }
            },
        )
    }
}
