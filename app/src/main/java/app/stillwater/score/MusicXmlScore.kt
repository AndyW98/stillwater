package app.stillwater.score

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** One editable note or rest, in document order (part 1, voice 1, no chord members or grace notes). */
data class ScoreNote(
    val index: Int,
    /** 0-based measure position in the part. */
    val measure: Int,
    val isRest: Boolean,
    /** C D E F G A B; null for a rest. */
    val step: Char?,
    val octave: Int?,
    /** -2..2 semitones; 0 when none is written. */
    val alter: Int,
    /** MusicXML note type, e.g. "quarter"; null when the file doesn't say. */
    val type: String?,
    val dots: Int,
    /** Where it starts within its measure, in whole notes (0.25 = the second quarter beat in 4/4). */
    val onset: Double = 0.0,
)

/**
 * Edits a MusicXML score in place (#72): the document is kept as a DOM, so anything Stillwater doesn't understand
 * (layout, lyrics, other parts and voices) survives an edit. Every operation keeps `<duration>`, `<type>` and dots
 * consistent through `<divisions>`, and keeps elements in the order the MusicXML schema requires.
 */
class MusicXmlScore private constructor(private val doc: Document) {
    private val part: Element = doc.documentElement.childElements("part").firstOrNull()
        ?: throw IllegalArgumentException("This MusicXML has no part")

    private val measures: List<Element> get() = part.childElements("measure")

    /** The editable notes, in order. */
    fun notes(): List<ScoreNote> {
        val onsets = onsets()
        return editable().mapIndexed { i, (m, e) -> describe(i, m, e).copy(onset = onsets[i]) }
    }

    /**
     * The note in [measure] starting [onset] whole notes into it (how the viewer identifies a tapped note, so the
     * screen and this model can't disagree on numbering); null if none starts there.
     */
    fun indexAt(measure: Int, onset: Double): Int? =
        notes().firstOrNull { it.measure == measure && kotlin.math.abs(it.onset - onset) < 1e-6 }?.index

    /** Each editable note's start within its measure, in whole notes, from the durations before it. */
    private fun onsets(): List<Double> {
        var divisions = 1.0
        val out = ArrayList<Double>()
        measures.forEach { measure ->
            measure.child("attributes")?.childText("divisions")?.toDoubleOrNull()?.let { divisions = it }
            var at = 0.0
            measure.childElements("note").filter(::countsInVoiceOne).forEach { n ->
                out += at / (4 * divisions)
                at += n.childText("duration")?.toDoubleOrNull() ?: 0.0
            }
        }
        return out
    }

    /** Moves the pitch one step of the scale up or down ([by] is ±1), following the key; any written accidental goes. */
    fun stepPitch(index: Int, by: Int) {
        val (m, note) = editable()[index]
        val pitch = note.child("pitch") ?: return
        var stepIndex = STEPS.indexOf(pitch.childText("step")!![0]) + by
        var octave = pitch.childText("octave")!!.toInt()
        while (stepIndex < 0) { stepIndex += 7; octave-- }
        while (stepIndex > 6) { stepIndex -= 7; octave++ }
        val step = STEPS[stepIndex]
        pitch.child("step")!!.textContent = step.toString()
        pitch.child("octave")!!.textContent = octave.toString()
        setAlter(pitch, keyAlter(step, fifthsAt(m)))
        note.child("accidental")?.let(note::removeChild)
    }

    /** Writes an accidental: 1 sharp, -1 flat, 0 natural; null goes back to what the key says, unmarked. */
    fun setAccidental(index: Int, alter: Int?) {
        val (m, note) = editable()[index]
        val pitch = note.child("pitch") ?: return
        val step = pitch.childText("step")!![0]
        setAlter(pitch, alter ?: keyAlter(step, fifthsAt(m)))
        note.child("accidental")?.let(note::removeChild)
        if (alter != null) insertInOrder(note, doc.createElement("accidental").apply { textContent = ACCIDENTALS.getValue(alter) })
    }

    /** Sets the written length, e.g. "eighth" with 1 dot; `<duration>` follows (divisions are raised if needed). */
    fun setLength(index: Int, type: String, dots: Int) {
        require(type in TYPES) { "Unknown note type $type" }
        val (_, note) = editable()[index]
        val wholes = lengthInWholes(type, dots, timeModification(note))
        val duration = durationFor(wholes)
        note.child("duration")!!.textContent = duration.toString()
        (note.child("type") ?: doc.createElement("type").also { insertInOrder(note, it) }).textContent = type
        note.childElements("dot").forEach { note.removeChild(it) }
        repeat(dots) { insertInOrder(note, doc.createElement("dot")) }
    }

    /** Turns a note into a rest of the same length (also how a note is deleted, so the measure still adds up). */
    fun toRest(index: Int) {
        val (_, note) = editable()[index]
        val pitch = note.child("pitch") ?: return
        note.replaceChild(doc.createElement("rest"), pitch)
        note.childElements("accidental").forEach { note.removeChild(it) }
        note.childElements("tie").forEach { note.removeChild(it) }
        note.child("notations")?.let { n -> n.childElements("tied").forEach { n.removeChild(it) } }
    }

    /** Turns a rest into a note at [step]/[octave] (the key's accidental applies). */
    fun toNote(index: Int, step: Char = 'B', octave: Int = 4) {
        val (m, note) = editable()[index]
        val rest = note.child("rest") ?: return
        val pitch = doc.createElement("pitch")
        pitch.appendChild(doc.createElement("step").apply { textContent = step.toString() })
        pitch.appendChild(doc.createElement("octave").apply { textContent = octave.toString() })
        setAlter(pitch, keyAlter(step, fifthsAt(m)))
        note.replaceChild(pitch, rest)
    }

    /** Inserts a copy of note [index] right after it (same pitch and length); returns the new note's index. */
    fun insertAfter(index: Int): Int {
        val (_, note) = editable()[index]
        val copy = note.cloneNode(true) as Element
        copy.childElements("tie").forEach { copy.removeChild(it) }
        copy.child("notations")?.let { n -> n.childElements("tied").forEach { n.removeChild(it) } }
        note.parentNode.insertBefore(copy, note.nextSibling)
        return index + 1
    }

    /** Measures whose notes don't add up to the time signature (the first and last may be short). 1-based numbers. */
    fun measureProblems(): List<String> {
        var divisions = 1L
        var beats = 4L
        var beatType = 4L
        val all = measures
        return all.mapIndexedNotNull { i, m ->
            m.child("attributes")?.let { a ->
                a.childText("divisions")?.toLongOrNull()?.let { divisions = it }
                a.child("time")?.let { t ->
                    t.childText("beats")?.toLongOrNull()?.let { beats = it }
                    t.childText("beat-type")?.toLongOrNull()?.let { beatType = it }
                }
            }
            val expected = divisions * 4 * beats / beatType
            val total = m.childElements("note").filter(::countsInVoiceOne).sumOf { it.childText("duration")?.toLongOrNull() ?: 0 }
            val edge = i == 0 || i == all.lastIndex
            when {
                // In beats of the metre: total × beat-type / (4 × divisions), kept exact.
                total > expected || (total < expected && !edge) -> "Measure ${i + 1} adds up to ${fmt(total * beatType, divisions * 4)} " +
                    "instead of $beats beats"
                else -> null
            }
        }
    }

    /** The document as MusicXML text (keeps the DOCTYPE). */
    fun toXml(): String {
        val t = TransformerFactory.newInstance().newTransformer()
        t.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        t.setOutputProperty(OutputKeys.INDENT, "no")
        doc.doctype?.let { dt ->
            dt.publicId?.let { t.setOutputProperty(OutputKeys.DOCTYPE_PUBLIC, it) }
            dt.systemId?.let { t.setOutputProperty(OutputKeys.DOCTYPE_SYSTEM, it) }
        }
        return StringWriter().also { t.transform(DOMSource(doc), StreamResult(it)) }.toString()
    }

    // ---- internals ----

    private fun editable(): List<Pair<Int, Element>> = measures.flatMapIndexed { m, measure ->
        measure.childElements("note").filter(::countsInVoiceOne).map { m to it }
    }

    private fun countsInVoiceOne(note: Element): Boolean =
        note.child("chord") == null && note.child("grace") == null && (note.childText("voice") ?: "1") == "1"

    private fun describe(index: Int, measure: Int, note: Element): ScoreNote {
        val pitch = note.child("pitch")
        return ScoreNote(
            index = index, measure = measure, isRest = pitch == null,
            step = pitch?.childText("step")?.firstOrNull(), octave = pitch?.childText("octave")?.toIntOrNull(),
            alter = pitch?.childText("alter")?.toDoubleOrNull()?.toInt() ?: 0,
            type = note.childText("type"), dots = note.childElements("dot").size,
        )
    }

    /** Key signature (fifths) in force at measure [m]. */
    private fun fifthsAt(m: Int): Int {
        var fifths = 0
        measures.take(m + 1).forEach { measure ->
            measure.child("attributes")?.child("key")?.childText("fifths")?.toIntOrNull()?.let { fifths = it }
        }
        return fifths
    }

    private fun setAlter(pitch: Element, alter: Int) {
        val existing = pitch.child("alter")
        if (alter == 0) { existing?.let(pitch::removeChild); return }
        val el = existing ?: doc.createElement("alter").also { pitch.insertBefore(it, pitch.child("octave")) }
        el.textContent = alter.toString()
    }

    private fun currentDivisions(): Long =
        measures.firstNotNullOfOrNull { it.child("attributes")?.childText("divisions")?.toLongOrNull() } ?: 1L

    /** `<duration>` for [wholes] of a whole note; raises `<divisions>` (and every duration) when it isn't whole. */
    private fun durationFor(wholes: Pair<Long, Long>): Long {
        var divisions = currentDivisions()
        val (n, d) = wholes
        // duration = n/d whole notes × (4 × divisions) per whole
        var num = n * 4 * divisions
        if (num % d != 0L) {
            val factor = d / gcd(num, d)
            rescale(factor)
            divisions *= factor
            num = n * 4 * divisions
        }
        return num / d
    }

    /** Multiplies `<divisions>` and every `<duration>`/backup/forward by [factor] (keeps all lengths the same). */
    private fun rescale(factor: Long) {
        measures.forEach { measure ->
            measure.child("attributes")?.child("divisions")?.let { it.textContent = (it.textContent.trim().toLong() * factor).toString() }
            measure.elementsDeep("duration").forEach { it.textContent = (it.textContent.trim().toLong() * factor).toString() }
        }
    }

    private fun timeModification(note: Element): Pair<Long, Long>? = note.child("time-modification")?.let { tm ->
        val actual = tm.childText("actual-notes")?.toLongOrNull() ?: return@let null
        val normal = tm.childText("normal-notes")?.toLongOrNull() ?: return@let null
        actual to normal
    }

    /** Puts [child] where the MusicXML schema wants it inside [note]. */
    private fun insertInOrder(note: Element, child: Element) {
        val rank = NOTE_ORDER.indexOf(child.tagName)
        val after = note.childElements().firstOrNull { NOTE_ORDER.indexOf(it.tagName).let { r -> r == -1 || r > rank } }
        note.insertBefore(child, after)
    }

    companion object {
        private const val STEPS = "CDEFGAB"
        private val ACCIDENTALS = mapOf(2 to "double-sharp", 1 to "sharp", 0 to "natural", -1 to "flat", -2 to "flat-flat")

        /** Whole-note fractions of each note type, as numerator/denominator. */
        private val TYPE_LENGTH = linkedMapOf(
            "breve" to (2L to 1L), "whole" to (1L to 1L), "half" to (1L to 2L), "quarter" to (1L to 4L),
            "eighth" to (1L to 8L), "16th" to (1L to 16L), "32nd" to (1L to 32L), "64th" to (1L to 64L),
        )
        val TYPES: Set<String> = TYPE_LENGTH.keys

        /** Child order inside `<note>` (MusicXML 4.0), for the elements Stillwater writes. */
        private val NOTE_ORDER = listOf(
            "grace", "cue", "chord", "pitch", "unpitched", "rest", "duration", "tie", "instrument", "voice", "type", "dot",
            "accidental", "time-modification", "stem", "notehead", "notehead-text", "staff", "beam", "notations", "lyric", "play", "listen",
        )

        fun parse(xml: String): MusicXmlScore {
            val factory = DocumentBuilderFactory.newInstance()
            // Never fetch the DTD from the network (and work offline).
            runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { factory.isValidating = false }
            val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
            require(doc.documentElement.tagName == "score-partwise") { "Only score-partwise MusicXML can be edited" }
            return MusicXmlScore(doc)
        }

        fun keyAlter(step: Char, fifths: Int): Int = when {
            fifths > 0 && "FCGDAEB".indexOf(step) in 0 until fifths -> 1
            fifths < 0 && "BEADGCF".indexOf(step) in 0 until -fifths -> -1
            else -> 0
        }

        private fun lengthInWholes(type: String, dots: Int, tuplet: Pair<Long, Long>?): Pair<Long, Long> {
            var (n, d) = TYPE_LENGTH.getValue(type)
            // Dots: × (2 − 1/2^dots)
            n *= (1L shl (dots + 1)) - 1
            d *= 1L shl dots
            tuplet?.let { (actual, normal) -> n *= normal; d *= actual }
            val g = gcd(n, d)
            return n / g to d / g
        }

        private tailrec fun gcd(a: Long, b: Long): Long = if (b == 0L) kotlin.math.abs(a) else gcd(b, a % b)

        private fun fmt(num: Long, den: Long): String {
            val g = gcd(num, den).coerceAtLeast(1)
            val n = num / g
            val d = den / g
            return if (d == 1L) "$n beats" else "$n/$d beats"
        }
    }
}

private fun Node.childElements(name: String? = null): List<Element> {
    val out = ArrayList<Element>()
    var c = firstChild
    while (c != null) {
        if (c is Element && (name == null || c.tagName == name)) out += c
        c = c.nextSibling
    }
    return out
}

private fun Element.child(name: String): Element? = childElements(name).firstOrNull()
private fun Element.childText(name: String): String? = child(name)?.textContent?.trim()
private fun Element.elementsDeep(name: String): List<Element> {
    val list = getElementsByTagName(name)
    return (0 until list.length).map { list.item(it) as Element }
}
