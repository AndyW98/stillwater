package app.stillwater.midi

/**
 * Where ticks fall in time, across every tempo change. Exact: tempo changes don't add up rounding errors.
 * Get one from [MidiFile.timeline].
 */
class MidiTimeline internal constructor(private val segments: List<Segment>, private val unitsPerMicro: Long, val endTick: Long) {
    /** From [startTick] on, each tick lasts [unitsPerTick]; [startUnits] is the time already passed. */
    internal class Segment(val startTick: Long, val startUnits: Long, val unitsPerTick: Long)

    val durationMicros: Long = microsAt(endTick)

    /** Microseconds from the start to [tick]. */
    fun microsAt(tick: Long): Long {
        val t = tick.coerceIn(0, MidiParser.MAX_TICK)
        val s = segments[segments.indexOfLastSorted { it.startTick <= t }]
        return (s.startUnits + (t - s.startTick) * s.unitsPerTick) / unitsPerMicro
    }

    /** The last tick reached by [micros]; it can be past [endTick]. */
    fun tickAt(micros: Long): Long {
        val m = micros.coerceIn(0, Long.MAX_VALUE / unitsPerMicro - 1)
        val units = (m + 1) * unitsPerMicro - 1
        val s = segments[segments.indexOfLastSorted { it.startUnits <= units }]
        return s.startTick + (units - s.startUnits) / s.unitsPerTick
    }

    /** The last index matching [test], which holds for the first element and then up to some point. */
    private inline fun <T> List<T>.indexOfLastSorted(test: (T) -> Boolean): Int {
        var low = 0
        var high = lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (test(this[mid])) low = mid else high = mid - 1
        }
        return low
    }
}

const val DEFAULT_MICROS_PER_QUARTER = 500_000

/**
 * The timing of the whole file, or of one [track]. Independent patterns ([MidiFormat.INDEPENDENT]) share no timing, so
 * a file of those needs [track]; in other files a single track still follows the tempo changes of every track.
 */
fun MidiFile.timeline(track: Int? = null): MidiTimeline {
    require(track != null || format != MidiFormat.INDEPENDENT) { "Independent patterns are timed one track at a time" }
    val timed = if (format == MidiFormat.INDEPENDENT) listOf(tracks[track!!]) else tracks
    val end = if (track != null) tracks[track].endTick else tracks.maxOfOrNull { it.endTick } ?: 0
    return when (val d = division) {
        is MidiDivision.Ppq -> {
            val segments = mutableListOf(MidiTimeline.Segment(0, 0, DEFAULT_MICROS_PER_QUARTER.toLong()))
            for (tempo in timed.flatMap { it.events.filterIsInstance<MidiEvent.Tempo>() }.sortedBy { it.tick }) {
                val last = segments.last()
                if (last.startTick == tempo.tick) segments.removeAt(segments.lastIndex)
                segments += MidiTimeline.Segment(
                    tempo.tick, last.startUnits + (tempo.tick - last.startTick) * last.unitsPerTick, tempo.microsPerQuarter.toLong(),
                )
            }
            MidiTimeline(segments, d.ticksPerQuarter.toLong(), end)
        }
        is MidiDivision.Smpte -> {
            // 29 stands for 29.97: 30 frames in 1.001 seconds.
            val (micros, frames) = if (d.framesPerSecond == 29) 1_001_000L to 30 else 1_000_000L to d.framesPerSecond
            MidiTimeline(listOf(MidiTimeline.Segment(0, 0, micros)), frames.toLong() * d.ticksPerFrame, end)
        }
    }
}

/**
 * The track's notes in the order they start. When a key is struck again before its release, the first release ends the
 * first strike. A note that is never released lasts to the end of the track.
 */
fun MidiTrack.notes(): List<MidiNote> {
    val notes = ArrayList<MidiNote>()
    val sounding = HashMap<Int, ArrayDeque<Int>>()
    for (e in events) when (e) {
        is MidiEvent.NoteOn -> {
            sounding.getOrPut(e.channel shl 7 or e.key) { ArrayDeque() }.addLast(notes.size)
            notes += MidiNote(e.channel, e.key, e.velocity, e.tick, endTick)
        }
        is MidiEvent.NoteOff -> sounding[e.channel shl 7 or e.key]?.removeFirstOrNull()?.let { notes[it] = notes[it].copy(endTick = e.tick) }
        else -> Unit
    }
    return notes
}
