package app.stillwater.midi

/**
 * A parsed Standard MIDI File (#99): the shared model for reading, playing and writing MIDI. Pure Kotlin, no Android.
 *
 * Events keep their absolute position in ticks and their order in the file. What a tick means in time is [division]
 * plus the tempo events; use [timeline] rather than working it out again.
 */
data class MidiFile(
    val format: MidiFormat,
    val division: MidiDivision,
    val tracks: List<MidiTrack>,
    /** What the reader had to skip or repair, in plain words; empty for a clean file. */
    val warnings: List<String> = emptyList(),
)

enum class MidiFormat(val number: Int) {
    /** One track holding every channel. */
    SINGLE_TRACK(0),
    /** Tracks that play together, sharing one tempo map. */
    SIMULTANEOUS(1),
    /** Separate patterns, each with its own timing. They are never merged or played together. */
    INDEPENDENT(2),
}

/** What one tick means. */
sealed interface MidiDivision {
    /** Musical time: a quarter note is [ticksPerQuarter] ticks and its length follows the tempo map. */
    data class Ppq(val ticksPerQuarter: Int) : MidiDivision

    /** Clock time: tempo events don't change it. [framesPerSecond] is 24, 25, 29 (29.97 drop-frame) or 30. */
    data class Smpte(val framesPerSecond: Int, val ticksPerFrame: Int) : MidiDivision
}

/** [endTick] is where the track ends, which can be later than its last event. */
data class MidiTrack(val events: List<MidiEvent>, val endTick: Long)

/** [channel] is 0 to 15 throughout (people see 1 to 16); channel 9 is percussion in General MIDI. */
sealed interface MidiEvent {
    /** Absolute position from the start of the track. */
    val tick: Long

    sealed interface Channel : MidiEvent {
        val channel: Int
    }

    /** [velocity] is 1 to 127: a note-on with velocity 0 is read as [NoteOff]. */
    data class NoteOn(override val tick: Long, override val channel: Int, val key: Int, val velocity: Int) : Channel
    data class NoteOff(override val tick: Long, override val channel: Int, val key: Int, val velocity: Int = 0) : Channel
    data class KeyPressure(override val tick: Long, override val channel: Int, val key: Int, val pressure: Int) : Channel
    data class ControlChange(override val tick: Long, override val channel: Int, val controller: Int, val value: Int) : Channel
    /** [program] is 0 to 127 (people see 1 to 128). */
    data class ProgramChange(override val tick: Long, override val channel: Int, val program: Int) : Channel
    data class ChannelPressure(override val tick: Long, override val channel: Int, val pressure: Int) : Channel
    /** [value] is -8192 to 8191; 0 is no bend. */
    data class PitchBend(override val tick: Long, override val channel: Int, val value: Int) : Channel

    data class Tempo(override val tick: Long, val microsPerQuarter: Int) : MidiEvent {
        val bpm: Double get() = 60_000_000.0 / microsPerQuarter
    }

    /** [denominator] is the written one (4, 8…), not the file's power of two. */
    data class TimeSignature(
        override val tick: Long, val numerator: Int, val denominator: Int,
        val clocksPerClick: Int = 24, val thirtySecondsPerQuarter: Int = 8,
    ) : MidiEvent

    /** [fifths] is -7 (flats) to 7 (sharps). */
    data class KeySignature(override val tick: Long, val fifths: Int, val minor: Boolean) : MidiEvent

    /** Meta types 1 to 15: track name, lyrics, markers… */
    data class Text(override val tick: Long, val type: Int, val text: String) : MidiEvent {
        companion object {
            const val TRACK_NAME = 3
            const val INSTRUMENT_NAME = 4
            const val LYRIC = 5
            const val MARKER = 6
        }
    }

    /** [continuation] is the F7 form. [data] is the payload after the length, without the leading F0 or F7. */
    class SysEx(override val tick: Long, val continuation: Boolean, val data: ByteArray) : MidiEvent

    /** Any other meta event, as stored. */
    class Meta(override val tick: Long, val type: Int, val data: ByteArray) : MidiEvent
}

/** A sounding note, paired from its on and off events. */
data class MidiNote(val channel: Int, val key: Int, val velocity: Int, val startTick: Long, val endTick: Long)

const val MIDI_PERCUSSION_CHANNEL = 9
