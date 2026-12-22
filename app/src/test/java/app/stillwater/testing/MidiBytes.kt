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
}
