package app.stillwater.ui.midi

import androidx.compose.ui.graphics.Color
import app.stillwater.midi.MIDI_PERCUSSION_CHANNEL
import app.stillwater.midi.MidiFile
import app.stillwater.midi.MidiSummary
import app.stillwater.midi.notes
import app.stillwater.midi.timeline
import app.stillwater.ui.components.formatDuration
import app.stillwater.ui.theme.SwPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sign

/** A note as the piano roll shows it: which [track] of the file it is in, and when it sounds at the file's own tempo. */
data class RollNote(
    val track: Int, val channel: Int, val key: Int, val velocity: Int, val startMicros: Long, val endMicros: Long,
)

/** Every note of a piece in the order they start (#100), quick to search however long the piece is. */
class PianoRoll(notes: List<RollNote>, val durationMicros: Long) {
    val notes: List<RollNote> = notes.sortedBy { it.startMicros }
    val lowestKey: Int = notes.minOfOrNull { it.key } ?: 60
    val highestKey: Int = notes.maxOfOrNull { it.key } ?: 60

    /** When the last note of each block ends, to pass over whole blocks when looking for long notes. */
    private val blockEnds = LongArray((notes.size + BLOCK - 1) / BLOCK) { b ->
        (b * BLOCK until minOf((b + 1) * BLOCK, notes.size)).maxOf { this.notes[it].endMicros }
    }

    /** Index of the first note starting at or after [micros]. */
    private fun firstFrom(micros: Long): Int {
        var low = 0
        var high = notes.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (notes[mid].startMicros < micros) low = mid + 1 else high = mid
        }
        return low
    }

    /** Calls [action] with the index of each note sounding between [from] and [to], in the order they start. */
    inline fun forEachIn(from: Long, to: Long, action: (Int) -> Unit) {
        var i = nextIn(0, from, to)
        while (i >= 0) {
            action(i)
            i = nextIn(i + 1, from, to)
        }
    }

    @PublishedApi internal fun nextIn(index: Int, from: Long, to: Long): Int {
        var i = index
        while (i < notes.size) {
            if (i % BLOCK == 0 && blockEnds[i / BLOCK] < from) {
                i += BLOCK
                continue
            }
            val n = notes[i]
            if (n.startMicros >= to) return -1
            if (n.endMicros >= from) return i
            i++
        }
        return -1
    }

    /**
     * The note touched at [micros] and [key], or the nearest within [reachMicros] and [reachKeys]. Where notes
     * overlap it is the one drawn on top.
     */
    fun noteAt(micros: Long, key: Int, reachMicros: Long, reachKeys: Int, hidden: Set<Int>): Int? {
        var best: Int? = null
        var bestDistance = Double.MAX_VALUE
        forEachIn(micros - reachMicros, micros + reachMicros + 1) { i ->
            val n = notes[i]
            val keys = abs(n.key - key)
            if (keys <= reachKeys && n.track !in hidden) {
                val away = maxOf(n.startMicros - micros, micros - n.endMicros, 0)
                val distance = keys + away.toDouble() / reachMicros.coerceAtLeast(1)
                if (distance <= bestDistance) { best = i; bestDistance = distance }
            }
        }
        return best
    }

    /** The shown note after ([by] 1) or before (-1) note [from]; without one, the nearest that way from [playhead]. */
    fun step(from: Int?, by: Int, playhead: Long, hidden: Set<Int>): Int? {
        var i = when {
            from != null -> from + by.sign
            by > 0 -> firstFrom(playhead)
            else -> firstFrom(playhead + 1) - 1
        }
        while (i in notes.indices) {
            if (notes[i].track !in hidden) return i
            i += by.sign
        }
        return null
    }

    companion object {
        private const val BLOCK = 256

        /** Lays out [file], or only its independent pattern [track]. Slow for a large file: call it off the main thread. */
        fun of(file: MidiFile, track: Int?): PianoRoll {
            val timeline = file.timeline(track)
            val shown = if (track != null) listOf(track) else file.tracks.indices.toList()
            val notes = shown.flatMap { t ->
                file.tracks[t].notes().map {
                    RollNote(t, it.channel, it.key, it.velocity, timeline.microsAt(it.startTick), timeline.microsAt(it.endTick))
                }
            }
            return PianoRoll(notes, timeline.durationMicros)
        }
    }
}

/** The stretch of a piece in view: [startMicros] at the left edge, and how wide a second is. */
data class RollView(
    val widthPx: Float, val durationMicros: Long, val pxPerSecond: Float,
    val minPxPerSecond: Float, val maxPxPerSecond: Float, val startMicros: Double = 0.0,
) {
    private val pxPerMicro get() = pxPerSecond / 1e6

    val endMicros: Long get() = microsAt(widthPx)

    fun xOf(micros: Long): Float = ((micros - startMicros) * pxPerMicro).toFloat()
    fun microsAt(x: Float): Long = Math.round(startMicros + x / pxPerMicro)

    fun scrolledBy(px: Float): RollView = startingAt(startMicros + px / pxPerMicro)

    /** Zooms by [factor], keeping the moment at [x] where it is. */
    fun zoomedBy(factor: Float, x: Float): RollView {
        val zoomed = copy(pxPerSecond = (pxPerSecond * factor).coerceIn(minPxPerSecond, maxPxPerSecond))
        return zoomed.startingAt(startMicros + x / pxPerMicro - x / zoomed.pxPerMicro)
    }

    /** Moves on when [micros] is out of view or about to leave it; otherwise stays, so the notes can be read. */
    fun showing(micros: Long): RollView {
        val x = xOf(micros)
        return if (x >= 0 && x <= widthPx * 0.9f) this else startingAt(micros - widthPx * 0.1 / pxPerMicro)
    }

    /** This view in a window [width] wide. */
    fun resized(width: Float): RollView = copy(widthPx = width).startingAt(startMicros)

    private fun startingAt(micros: Double) =
        copy(startMicros = micros.coerceIn(0.0, (durationMicros - widthPx / pxPerMicro).coerceAtLeast(0.0)))
}

/** Mark every how many bars, so that marks are about [minPx] apart or more. */
internal fun barStep(bars: List<Long>, pxPerSecond: Float, minPx: Float): Int {
    if (bars.size < 2) return 1
    val barPx = (bars.last() - bars.first()) / (bars.size - 1) / 1e6 * pxPerSecond
    return generateSequence(1) { it * 10 }.flatMap { sequenceOf(it, it * 2, it * 5) }.first { it * barPx >= minPx || it >= bars.size }
}

/** Mark every how many seconds, for a piece without bars. */
internal fun secondStep(pxPerSecond: Float, minPx: Float): Int =
    listOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1800).firstOrNull { it * pxPerSecond >= minPx } ?: 3600

/** A colour for each track: the theme's accent turned around the colour wheel, readable on its background. */
internal fun trackColor(palette: SwPalette, track: Int): Color {
    val (r, g, b) = palette.accent
    val max = maxOf(r, g, b)
    val range = max - minOf(r, g, b)
    val hue = 60 * when {
        range == 0f -> 0f
        max == r -> (g - b) / range
        max == g -> (b - r) / range + 2
        else -> (r - g) / range + 4
    }
    // The golden angle keeps neighbours far apart however many tracks there are.
    val turned = (hue + track * 137.508f).mod(360f)
    return Color.hsl(turned, 0.7f, if (palette.isDark) 0.68f else 0.32f)
}

internal fun rollTrackNames(summary: MidiSummary): List<String> = summary.tracks.map { it.name ?: "Track ${it.index + 1}" }

/** What a note is, in words. [bars] are where bars start, empty for a piece without them. */
internal fun describe(note: RollNote, trackNames: List<String>, bars: List<Long>): String = listOfNotNull(
    trackNames[note.track],
    if (note.channel == MIDI_PERCUSSION_CHANNEL) drumName(note.key) else noteName(note.key),
    if (bars.isEmpty()) null else "bar ${bars.indexOfLast { it <= note.startMicros }.coerceAtLeast(0) + 1}",
    "%s.%02d, %.2f s".format(
        Locale.ROOT, formatDuration(note.startMicros / 1000) ?: "0:00", note.startMicros / 10_000 % 100,
        (note.endMicros - note.startMicros) / 1e6,
    ),
    "velocity ${note.velocity}",
).joinToString(" · ")

/** The General MIDI percussion key map, keys 35 to 81. */
private val DRUMS = """
    Acoustic Bass Drum|Bass Drum 1|Side Stick|Acoustic Snare|Hand Clap|Electric Snare|Low Floor Tom|Closed Hi-Hat|High Floor Tom
    Pedal Hi-Hat|Low Tom|Open Hi-Hat|Low-Mid Tom|Hi-Mid Tom|Crash Cymbal 1|High Tom|Ride Cymbal 1|Chinese Cymbal|Ride Bell
    Tambourine|Splash Cymbal|Cowbell|Crash Cymbal 2|Vibraslap|Ride Cymbal 2|Hi Bongo|Low Bongo|Mute Hi Conga|Open Hi Conga
    Low Conga|High Timbale|Low Timbale|High Agogo|Low Agogo|Cabasa|Maracas|Short Whistle|Long Whistle|Short Guiro|Long Guiro
    Claves|Hi Wood Block|Low Wood Block|Mute Cuica|Open Cuica|Mute Triangle|Open Triangle
""".trim().lines().flatMap { it.trim().split('|') }

internal fun drumName(key: Int): String = DRUMS.getOrNull(key - 35) ?: "Drum $key"
