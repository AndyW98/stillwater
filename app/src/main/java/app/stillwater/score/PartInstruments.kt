package app.stillwater.score

import android.content.Context
import org.w3c.dom.Element

/**
 * Instrument presets for playback (#108, #124). [semitones] is how far the instrument SOUNDS from what is written:
 * a B♭ clarinet's written C sounds a whole step lower, so −2. This is never the "written for" direction (+2).
 */
enum class InstrumentPreset(val label: String, val short: String, val semitones: Int) {
    CONCERT_C("Concert C (sounds as written)", "concert", 0),
    B_FLAT("B♭ clarinet / trumpet", "B♭", -2),
    A_CLARINET("A clarinet", "A", -3),
    E_FLAT_ALTO("E♭ alto sax", "E♭ alto", -9),
    E_FLAT_CLARINET("E♭ clarinet", "E♭ clarinet", 3),
    F_HORN("F horn", "F", -7),
    B_FLAT_TENOR("B♭ tenor sax", "B♭ tenor", -14),
    E_FLAT_BARITONE("E♭ baritone sax", "E♭ baritone", -21),
    ;

    companion object {
        fun matching(semitones: Int): InstrumentPreset? = entries.firstOrNull { it.semitones == semitones }
    }
}

/** A signed semitone count with a real minus sign, e.g. "−2" or "+3". */
fun signedSemitones(n: Int): String = when {
    n > 0 -> "+$n"
    n < 0 -> "−${-n}"
    else -> "0"
}

/** The instrument label for an offset, or null when no preset sounds that far from written. */
fun instrumentFor(semitones: Int): String? = InstrumentPreset.matching(semitones)?.short

/** What the part sounds like, for the practice UI: "Sounding −2 (B♭)", "Sounding at concert pitch". */
fun soundingLabel(semitones: Int): String = when (val name = instrumentFor(semitones)) {
    null -> "Sounding ${signedSemitones(semitones)} semitones"
    "concert" -> "Sounding at concert pitch"
    else -> "Sounding ${signedSemitones(semitones)} ($name)"
}

/**
 * One part's instrument data as the MusicXML file states it (#124). Every field is null (or empty) when the file
 * doesn't say: callers show "Not set" and never guess.
 */
data class PartInstrument(
    val index: Int,
    val id: String,
    val name: String?,
    val abbreviation: String?,
    val instrumentId: String?,
    val instrumentName: String?,
    /** MusicXML numbering: channel 1..16, program 1..128. */
    val midiChannel: Int?,
    val midiProgram: Int?,
    val midiUnpitched: Int?,
    val diatonic: Int?,
    val chromatic: Int?,
    val octaveChange: Int?,
    /** The file changes its `<transpose>` part-way; only the first is shown. */
    val transposeChanges: Boolean,
    val staves: Int,
    /** E.g. "G clef, line 2", in staff order. */
    val clefs: List<String>,
    val percussion: Boolean,
) {
    /**
     * The sounding offset the file's `<transpose>` gives its written notes (chromatic + 12 × octave-change), or null
     * when the part has none. With none, the notes are taken as already sounding.
     */
    val metadataSemitones: Int? = if (chromatic == null && octaveChange == null) null else (chromatic ?: 0) + 12 * (octaveChange ?: 0)

    val displayName: String get() = name ?: instrumentName ?: "Part ${index + 1}"
}

/** Reads every part's instrument data without changing the document. */
internal fun readPartInstruments(root: Element): List<PartInstrument> {
    val scoreParts = root.child("part-list")?.childElements("score-part").orEmpty().associateBy { it.getAttribute("id") }
    return root.childElements("part").mapIndexed { index, part ->
        val id = part.getAttribute("id")
        val sp = scoreParts[id]
        val si = sp?.childElements("score-instrument")?.firstOrNull()
        val mi = sp?.childElements("midi-instrument")?.firstOrNull()
        var transpose: Element? = null
        var changes = false
        var staves = 1
        val clefs = sortedMapOf<Int, String>()
        for (measure in part.childElements("measure")) for (attrs in measure.childElements("attributes")) {
            attrs.childText("staves")?.toIntOrNull()?.let { staves = maxOf(staves, it) }
            for (t in attrs.childElements("transpose")) {
                val first = transpose
                if (first == null) transpose = t else if (semitonesOf(first) != semitonesOf(t)) changes = true
            }
            for (clef in attrs.childElements("clef")) {
                val number = clef.getAttribute("number").toIntOrNull() ?: 1
                if (number !in clefs) clefs[number] = clefLabel(clef)
            }
        }
        val unpitched = part.getElementsByTagName("unpitched").length > 0
        val pitched = part.getElementsByTagName("pitch").length > 0
        val unpitchedMidi = mi?.childText("midi-unpitched")?.toIntOrNull()
        val channel = mi?.childText("midi-channel")?.toIntOrNull()
        PartInstrument(
            index = index,
            id = id,
            name = sp?.childText("part-name")?.takeIf { it.isNotBlank() },
            abbreviation = sp?.childText("part-abbreviation")?.takeIf { it.isNotBlank() },
            instrumentId = si?.getAttribute("id")?.takeIf { it.isNotBlank() },
            instrumentName = si?.childText("instrument-name")?.takeIf { it.isNotBlank() },
            midiChannel = channel,
            midiProgram = mi?.childText("midi-program")?.toIntOrNull(),
            midiUnpitched = unpitchedMidi,
            diatonic = transpose?.childText("diatonic")?.toIntOrNull(),
            chromatic = transpose?.childText("chromatic")?.toIntOrNull(),
            octaveChange = transpose?.childText("octave-change")?.toIntOrNull(),
            transposeChanges = changes,
            staves = staves,
            clefs = clefs.values.toList(),
            percussion = unpitchedMidi != null || channel == 10 || (unpitched && !pitched),
        )
    }
}

private fun semitonesOf(transpose: Element): Int =
    (transpose.childText("chromatic")?.toIntOrNull() ?: 0) + 12 * (transpose.childText("octave-change")?.toIntOrNull() ?: 0)

private fun clefLabel(clef: Element): String {
    val sign = clef.childText("sign") ?: return "Not set"
    val line = clef.childText("line")
    return if (sign == "percussion") "Percussion clef" else if (sign == "TAB") "Tab" else "$sign clef" + (line?.let { ", line $it" } ?: "")
}

/** A part's explicit choice, stored apart from the file (#124). Null fields keep what the file says. */
data class PartOverride(
    /** How far this part sounds from its written notes, replacing the file's `<transpose>`. */
    val soundingSemitones: Int? = null,
    /** MIDI program 1..128 (MusicXML numbering), replacing the file's. */
    val midiProgram: Int? = null,
) {
    val isEmpty: Boolean get() = soundingSemitones == null && midiProgram == null
}

/**
 * The listener's playback transposition for one score (#108, #124): audio only; the notation and the file never
 * change. A part's [PartOverride] REPLACES the file's `<transpose>` (so picking the instrument the file already says
 * does not transpose twice), and [adjustment] is then added to every pitched part. Percussion is left alone.
 */
data class ScoreTransposition(val adjustment: Int = 0, val parts: Map<Int, PartOverride> = emptyMap()) {
    val isOriginal: Boolean get() = adjustment == 0 && parts.isEmpty()

    /** The part's offset before [adjustment]: its override, else what the file says ([metadata], 0 for none). */
    fun base(part: Int, metadata: Int): Int = parts[part]?.soundingSemitones ?: metadata

    /** How far the part's written pitches move when played; 0 for percussion. */
    fun sounding(part: Int, metadata: Int, percussion: Boolean = false): Int =
        if (percussion) 0 else base(part, metadata) + adjustment

    fun program(part: Int, imported: Int?): Int? = parts[part]?.midiProgram ?: imported

    fun withAdjustment(value: Int) = copy(adjustment = value.coerceIn(-MAX_ADJUSTMENT, MAX_ADJUSTMENT))

    fun withPart(part: Int, override: PartOverride): ScoreTransposition {
        val clean = PartOverride(
            override.soundingSemitones?.coerceIn(-MAX_SOUNDING, MAX_SOUNDING),
            override.midiProgram?.coerceIn(1, 128),
        )
        return copy(parts = if (clean.isEmpty) parts - part else parts + (part to clean))
    }

    fun withoutPart(part: Int) = copy(parts = parts - part)

    /** The part's offset in this transposition, for display. */
    fun effectiveFor(instrument: PartInstrument?, part: Int): Int =
        sounding(part, instrument?.metadataSemitones ?: 0, instrument?.percussion == true)

    fun encode(): String =
        "1|$adjustment|" + parts.entries.sortedBy { it.key }.joinToString(",") { (k, v) ->
            "$k:${v.soundingSemitones ?: ""}:${v.midiProgram ?: ""}"
        }

    companion object {
        const val MAX_ADJUSTMENT = 24
        const val MAX_SOUNDING = 36

        /** Reads [encode]'s text; anything unreadable gives the original (no transposition). */
        fun decode(text: String?): ScoreTransposition = runCatching {
            val fields = text!!.split("|")
            check(fields[0] == "1")
            var result = ScoreTransposition().withAdjustment(fields[1].toInt())
            fields.getOrNull(2).orEmpty().split(",").filter { it.isNotBlank() }.forEach { entry ->
                val (part, sem, prog) = entry.split(":")
                result = result.withPart(part.toInt(), PartOverride(sem.toIntOrNull(), prog.toIntOrNull()))
            }
            result
        }.getOrDefault(ScoreTransposition())
    }
}

/** Where a score's transposition is kept: per score, apart from the file. A port so tests need no Android. */
interface TranspositionStore {
    fun load(scoreKey: String): ScoreTransposition
    fun save(scoreKey: String, transposition: ScoreTransposition)
}

/** Remembers each score's transposition on this device in small preferences, keyed by the score's file id. */
class PrefsTranspositionStore(context: Context) : TranspositionStore {
    private val prefs = context.getSharedPreferences("score_transposition", Context.MODE_PRIVATE)

    override fun load(scoreKey: String) = ScoreTransposition.decode(prefs.getString(scoreKey, null))

    override fun save(scoreKey: String, transposition: ScoreTransposition) {
        prefs.edit().apply {
            if (transposition.isOriginal) remove(scoreKey) else putString(scoreKey, transposition.encode())
        }.apply()
    }
}

/** The file's own `<transpose>`, spelled out, or "Not set". This is the WRITTEN-notation transposition. */
fun PartInstrument.writtenTransposeText(): String {
    val sounds = metadataSemitones ?: return "Not set"
    return "chromatic ${chromatic ?: 0}, diatonic ${diatonic?.toString() ?: "Not set"}, octave change ${octaveChange ?: 0} " +
        "(written notes sound ${signedSemitones(sounds)})" + if (transposeChanges) "; changes later in the score" else ""
}
