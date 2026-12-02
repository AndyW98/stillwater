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
    val tiedToNext: Boolean = false,
    val articulations: Set<Articulation> = emptySet(),
    /** The dynamic written just before it, e.g. "mf". */
    val dynamic: String? = null,
    /** Sounding length in whole notes, from `<duration>` (so dots and tuplets are already in it). */
    val wholes: Double = 0.0,
)

/** One measure's metre and length in whole notes (what the voice-1 notes add up to), for playback timing (#49). */
data class MeasureTime(val beats: Int, val beatType: Int, val wholes: Double)

/** Transposing-instrument presets (MusicXML `<transpose>`: written → sounding). */
enum class Transposition(val label: String, val diatonic: Int, val chromatic: Int, val octave: Int = 0) {
    CONCERT("Concert pitch", 0, 0),
    B_FLAT("B♭ (clarinet, trumpet)", -1, -2),
    A("A (clarinet)", -2, -3),
    E_FLAT_LOW("E♭ (alto sax)", -5, -9),
    E_FLAT_HIGH("E♭ (E♭ clarinet)", 2, 3),
    F("F (horn)", -4, -7),
    B_FLAT_OCTAVE("B♭ an octave lower (tenor sax)", -1, -2, -1),
}

/** Clefs Stillwater can set. */
enum class Clef(val label: String, val sign: String, val line: Int, val octaveChange: Int = 0) {
    TREBLE("Treble", "G", 2), BASS("Bass", "F", 4), ALTO("Alto", "C", 3), TENOR("Tenor", "C", 4),
    TREBLE_8VB("Treble, octave lower", "G", 2, -1),
}

/** What's global about a score (#73). */
data class ScoreSettings(
    val title: String = "",
    val composer: String = "",
    val instrument: String = "",
    val transposition: Transposition = Transposition.CONCERT,
    val fifths: Int = 0,
    val minor: Boolean = false,
    val beats: Int = 4,
    val beatType: Int = 4,
    val clef: Clef = Clef.TREBLE,
    /** Quarter notes per minute; null for none written. */
    val tempo: Int? = null,
)

/** Articulations and the fermata Stillwater can toggle on a note. */
enum class Articulation(val tag: String, val label: String) {
    STACCATO("staccato", "Staccato"), ACCENT("accent", "Accent"), TENUTO("tenuto", "Tenuto"), FERMATA("fermata", "Fermata"),
}

/** Barline styles at the end of a measure. */
enum class Barline(val style: String?, val label: String) {
    REGULAR(null, "Single"), DOUBLE("light-light", "Double"), FINAL("light-heavy", "Final"),
}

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
        val timing = timing()
        return editable().mapIndexed { i, (m, e) -> describe(i, m, e).copy(onset = timing[i].first, wholes = timing[i].second) }
    }

    /** Each measure's metre and length, for playback; a measure with no notes counts as a full bar. */
    fun measureTimes(): List<MeasureTime> {
        var beats = 4
        var beatType = 4
        var divisions = 1.0
        return measures.map { m ->
            m.child("attributes")?.let { a ->
                a.childText("divisions")?.toDoubleOrNull()?.let { divisions = it }
                a.child("time")?.let { t ->
                    t.childText("beats")?.toIntOrNull()?.let { beats = it }
                    t.childText("beat-type")?.toIntOrNull()?.let { beatType = it }
                }
            }
            val sum = m.childElements("note").filter(::countsInVoiceOne).sumOf { it.childText("duration")?.toDoubleOrNull() ?: 0.0 }
            MeasureTime(beats, beatType, if (sum > 0) sum / (4 * divisions) else beats.toDouble() / beatType)
        }
    }

    /**
     * The note in [measure] starting [onset] whole notes into it (how the viewer identifies a tapped note, so the
     * screen and this model can't disagree on numbering); null if none starts there.
     */
    fun indexAt(measure: Int, onset: Double): Int? =
        notes().firstOrNull { it.measure == measure && kotlin.math.abs(it.onset - onset) < 1e-6 }?.index

    /** Each editable note's start within its measure, in whole notes, from the durations before it. */
    private fun timing(): List<Pair<Double, Double>> {
        var divisions = 1.0
        val out = ArrayList<Pair<Double, Double>>()
        measures.forEach { measure ->
            measure.child("attributes")?.childText("divisions")?.toDoubleOrNull()?.let { divisions = it }
            var at = 0.0
            measure.childElements("note").filter(::countsInVoiceOne).forEach { n ->
                val d = n.childText("duration")?.toDoubleOrNull() ?: 0.0
                out += (at / (4 * divisions)) to (d / (4 * divisions))
                at += d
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


    // ---- note properties (#73) ----

    /** Sets the pitch directly; [alter] null follows the key (no accidental written). */
    fun setPitch(index: Int, step: Char, octave: Int, alter: Int? = null) {
        require(step in STEPS) { "Unknown step $step" }
        val (m, note) = editable()[index]
        if (note.child("pitch") == null) toNote(index, step, octave)
        val pitch = note.child("pitch")!!
        pitch.child("step")!!.textContent = step.toString()
        pitch.child("octave")!!.textContent = octave.toString()
        note.child("accidental")?.let(note::removeChild)
        if (alter == null) setAlter(pitch, keyAlter(step, fifthsAt(m))) else {
            setAlter(pitch, alter)
            insertInOrder(note, doc.createElement("accidental").apply { textContent = ACCIDENTALS.getValue(alter) })
        }
    }

    /** Ties note [index] to the next note (which must be a note), or removes that tie. */
    fun setTie(index: Int, on: Boolean) {
        val list = editable()
        val note = list[index].second
        val next = list.getOrNull(index + 1)?.second
        fun mark(n: Element, type: String, add: Boolean) {
            n.childElements("tie").filter { it.getAttribute("type") == type }.forEach { n.removeChild(it) }
            n.child("notations")?.let { ns -> ns.childElements("tied").filter { it.getAttribute("type") == type }.forEach { ns.removeChild(it) } }
            if (add) {
                insertInOrder(n, doc.createElement("tie").apply { setAttribute("type", type) })
                notations(n).appendChild(doc.createElement("tied").apply { setAttribute("type", type) })
            }
            cleanNotations(n)
        }
        if (on && (note.child("pitch") == null || next?.child("pitch") == null)) return
        mark(note, "start", on)
        next?.let { mark(it, "stop", on) }
    }

    /** Adds or removes an articulation (or the fermata). */
    fun setArticulation(index: Int, articulation: Articulation, on: Boolean) {
        val note = editable()[index].second
        articulationOf(note, articulation)?.let { it.parentNode.removeChild(it) }
        if (on) {
            val ns = notations(note)
            if (articulation == Articulation.FERMATA) ns.appendChild(doc.createElement("fermata"))
            else {
                val arts = ns.child("articulations") ?: doc.createElement("articulations").also { ns.appendChild(it) }
                arts.appendChild(doc.createElement(articulation.tag))
            }
        }
        cleanNotations(note)
    }

    /** Writes a dynamic (pp … ff) just before note [index]; null removes it. */
    fun setDynamic(index: Int, dynamic: String?) {
        require(dynamic == null || dynamic in DYNAMICS) { "Unknown dynamic $dynamic" }
        val note = editable()[index].second
        dynamicDirection(note)?.let { it.parentNode.removeChild(it) }
        if (dynamic == null) return
        val direction = doc.createElement("direction").apply { setAttribute("placement", "below") }
        val type = doc.createElement("direction-type")
        val dyn = doc.createElement("dynamics").apply { appendChild(doc.createElement(dynamic)) }
        type.appendChild(dyn)
        direction.appendChild(type)
        note.parentNode.insertBefore(direction, note)
    }

    /** Inserts a copy of note [index] right before it; returns the new note's index (the same index). */
    fun insertBefore(index: Int): Int {
        val (_, note) = editable()[index]
        val copy = note.cloneNode(true) as Element
        copy.childElements("tie").forEach { copy.removeChild(it) }
        copy.child("notations")?.let { n -> n.childElements("tied").forEach { n.removeChild(it) } }
        note.parentNode.insertBefore(copy, note)
        return index
    }

    // ---- measures (#73) ----

    val measureCount: Int get() = measures.size

    /** Adds an empty measure (a whole-measure rest) before or after measure [at]; returns the new measure's index. */
    fun insertMeasure(at: Int, after: Boolean): Int {
        val ref = measures[at]
        val (beats, beatType, divisions) = timeAt(at)
        val measure = doc.createElement("measure")
        val note = doc.createElement("note")
        note.appendChild(doc.createElement("rest").apply { setAttribute("measure", "yes") })
        note.appendChild(doc.createElement("duration").apply { textContent = (divisions * 4 * beats / beatType).toString() })
        note.appendChild(doc.createElement("voice").apply { textContent = "1" })
        measure.appendChild(note)
        if (after) part.insertBefore(measure, ref.nextSibling) else {
            // The first measure's settings stay at the start of the piece.
            if (at == 0) moveAttributes(ref, measure)
            part.insertBefore(measure, ref)
        }
        renumber()
        return if (after) at + 1 else at
    }

    /** Removes measure [at] (its key/time/clef/divisions carry over to the next one). The last measure stays. */
    fun deleteMeasure(at: Int) {
        val all = measures
        if (all.size <= 1) return
        val gone = all[at]
        all.getOrNull(at + 1)?.let { next -> mergeAttributes(gone, next) }
        part.removeChild(gone)
        renumber()
    }

    /** Changes the key from measure [at] on; notes without a written accidental follow the new key. */
    fun setKeyFrom(at: Int, fifths: Int, minor: Boolean) {
        val attrs = attributesOf(measures[at])
        val key = attrs.child("key") ?: doc.createElement("key").also { insertInOrder(attrs, it, ATTRIBUTE_ORDER) }
        key.childElements().forEach { key.removeChild(it) }
        key.appendChild(doc.createElement("fifths").apply { textContent = fifths.toString() })
        key.appendChild(doc.createElement("mode").apply { textContent = if (minor) "minor" else "major" })
        respell(at)
    }

    fun setTimeFrom(at: Int, beats: Int, beatType: Int) {
        val attrs = attributesOf(measures[at])
        val time = attrs.child("time") ?: doc.createElement("time").also { insertInOrder(attrs, it, ATTRIBUTE_ORDER) }
        time.childElements().forEach { time.removeChild(it) }
        time.appendChild(doc.createElement("beats").apply { textContent = beats.toString() })
        time.appendChild(doc.createElement("beat-type").apply { textContent = beatType.toString() })
    }

    fun setClefFrom(at: Int, clef: Clef) {
        val attrs = attributesOf(measures[at])
        val el = attrs.child("clef") ?: doc.createElement("clef").also { insertInOrder(attrs, it, ATTRIBUTE_ORDER) }
        el.childElements().forEach { el.removeChild(it) }
        el.appendChild(doc.createElement("sign").apply { textContent = clef.sign })
        el.appendChild(doc.createElement("line").apply { textContent = clef.line.toString() })
        if (clef.octaveChange != 0) el.appendChild(doc.createElement("clef-octave-change").apply { textContent = clef.octaveChange.toString() })
    }

    /** The end-of-measure barline style. */
    fun setBarline(at: Int, barline: Barline) {
        val right = barlineOf(measures[at], "right", create = barline != Barline.REGULAR) ?: return
        right.childElements("bar-style").forEach { right.removeChild(it) }
        barline.style?.let { style -> right.insertBefore(doc.createElement("bar-style").apply { textContent = style }, right.firstChild) }
        dropIfEmpty(right)
    }

    /** A repeat sign: [start] at the beginning of measure [at], otherwise at its end. */
    fun setRepeat(at: Int, start: Boolean, on: Boolean) {
        val bar = barlineOf(measures[at], if (start) "left" else "right", create = on) ?: return
        bar.childElements("repeat").forEach { bar.removeChild(it) }
        // A repeat draws its own heavy bar, replacing any other style on that side.
        bar.childElements("bar-style").forEach { bar.removeChild(it) }
        if (on) {
            bar.appendChild(doc.createElement("bar-style").apply { textContent = if (start) "heavy-light" else "light-heavy" })
            bar.appendChild(doc.createElement("repeat").apply { setAttribute("direction", if (start) "forward" else "backward") })
        }
        dropIfEmpty(bar)
    }

    fun repeatsOf(at: Int): Pair<Boolean, Boolean> {
        val m = measures[at]
        fun has(loc: String) = m.childElements("barline").any { b -> b.getAttribute("location") == loc && b.child("repeat") != null }
        return has("left") to has("right")
    }

    fun barlineOfMeasure(at: Int): Barline {
        val style = measures[at].childElements("barline").firstOrNull { it.getAttribute("location") == "right" && it.child("repeat") == null }
            ?.childText("bar-style")
        return Barline.entries.firstOrNull { it.style == style } ?: Barline.REGULAR
    }

    /**
     * What each measure says about the order it is played in (#76): repeat barlines, 1st/2nd endings, segno and coda
     * signs and the jumps (`<sound dacapo / dalsegno / fine / tocoda>`). Read-only; see [PlayOrder].
     */
    fun measureMarks(): List<MeasureMarks> {
        var active: Set<Int>? = null // the ending bracket the walk is inside
        return measures.map { m ->
            var forward = false
            var backward = false
            var times = 2
            var closes = false
            for (b in m.childElements("barline")) {
                b.child("repeat")?.let { r ->
                    if (r.getAttribute("direction") == "forward") forward = true
                    else { backward = true; r.getAttribute("times").toIntOrNull()?.let { t -> times = t.coerceAtLeast(1) } }
                }
                b.child("ending")?.let { e ->
                    when (e.getAttribute("type")) {
                        "start" -> active = parseEndingNumbers(e.getAttribute("number"))
                        "stop", "discontinue" -> closes = true
                    }
                }
            }
            val sounds = m.elementsDeep("sound")
            fun label(attr: String): String? = sounds.firstOrNull { it.hasAttribute(attr) }?.getAttribute(attr)
            val marks = MeasureMarks(
                forward = forward, backward = backward, times = times, endings = active,
                segno = label("segno") ?: "".takeIf { m.elementsDeep("segno").isNotEmpty() },
                coda = label("coda") ?: "".takeIf { m.elementsDeep("coda").isNotEmpty() && label("tocoda") == null },
                daCapo = sounds.any { it.getAttribute("dacapo").equals("yes", true) },
                dalSegno = label("dalsegno"),
                fine = sounds.any { it.hasAttribute("fine") },
                toCoda = label("tocoda"),
            )
            if (closes) active = null
            marks
        }
    }

    private fun parseEndingNumbers(text: String): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (part in text.split(',')) {
            val p = part.trim()
            val range = p.split('-').map { it.trim().toIntOrNull() }
            when {
                range.size == 2 && range[0] != null && range[1] != null -> for (n in range[0]!!..range[1]!!) out += n
                p.toIntOrNull() != null -> out += p.toInt()
            }
        }
        return out
    }

    // ---- score settings (#73) ----

    fun settings(): ScoreSettings {
        val root = doc.documentElement
        val first = measures.firstOrNull()?.child("attributes")
        val key = first?.child("key")
        val time = first?.child("time")
        val clef = first?.child("clef")
        val transpose = first?.child("transpose")
        return ScoreSettings(
            title = root.child("work")?.childText("work-title") ?: root.childText("movement-title") ?: "",
            composer = root.child("identification")?.childElements("creator")?.firstOrNull { it.getAttribute("type") == "composer" }
                ?.textContent?.trim() ?: "",
            instrument = scorePart()?.childText("part-name") ?: "",
            transposition = transpose?.let { t ->
                val d = t.childText("diatonic")?.toIntOrNull() ?: 0
                val c = t.childText("chromatic")?.toIntOrNull() ?: 0
                val o = t.childText("octave-change")?.toIntOrNull() ?: 0
                Transposition.entries.firstOrNull { it.diatonic == d && it.chromatic == c && it.octave == o }
            } ?: Transposition.CONCERT,
            fifths = key?.childText("fifths")?.toIntOrNull() ?: 0,
            minor = key?.childText("mode") == "minor",
            beats = time?.childText("beats")?.toIntOrNull() ?: 4,
            beatType = time?.childText("beat-type")?.toIntOrNull() ?: 4,
            clef = clef?.let { c ->
                val sign = c.childText("sign"); val line = c.childText("line")?.toIntOrNull(); val oct = c.childText("clef-octave-change")?.toIntOrNull() ?: 0
                Clef.entries.firstOrNull { it.sign == sign && it.line == line && it.octaveChange == oct }
            } ?: Clef.TREBLE,
            tempo = tempoDirection()?.let { d ->
                d.elementsDeep("sound").firstNotNullOfOrNull { it.getAttribute("tempo").toDoubleOrNull()?.toInt() }
                    ?: d.elementsDeep("per-minute").firstOrNull()?.textContent?.trim()?.toDoubleOrNull()?.toInt()
            },
        )
    }

    /** Applies [new] to the start of the score: title, composer, instrument, transposition, key, time, clef, tempo. */
    fun setSettings(new: ScoreSettings) {
        val old = settings()
        val root = doc.documentElement
        if (new.title != old.title) {
            val work = root.child("work") ?: doc.createElement("work").also { insertInOrder(root, it, SCORE_ORDER) }
            (work.child("work-title") ?: doc.createElement("work-title").also { work.appendChild(it) }).textContent = new.title
            root.child("movement-title")?.textContent = new.title
        }
        if (new.composer != old.composer) {
            val id = root.child("identification") ?: doc.createElement("identification").also { insertInOrder(root, it, SCORE_ORDER) }
            val creator = id.childElements("creator").firstOrNull { it.getAttribute("type") == "composer" }
                ?: doc.createElement("creator").apply { setAttribute("type", "composer") }.also { id.insertBefore(it, id.firstChild) }
            if (new.composer.isBlank()) id.removeChild(creator) else creator.textContent = new.composer
        }
        if (new.instrument != old.instrument) scorePart()?.let { sp ->
            (sp.child("part-name") ?: doc.createElement("part-name").also { sp.insertBefore(it, sp.firstChild) }).textContent = new.instrument
        }
        val attrs = attributesOf(measures.first())
        if (new.transposition != old.transposition) {
            attrs.child("transpose")?.let(attrs::removeChild)
            if (new.transposition != Transposition.CONCERT) {
                val t = doc.createElement("transpose")
                t.appendChild(doc.createElement("diatonic").apply { textContent = new.transposition.diatonic.toString() })
                t.appendChild(doc.createElement("chromatic").apply { textContent = new.transposition.chromatic.toString() })
                if (new.transposition.octave != 0) t.appendChild(doc.createElement("octave-change").apply { textContent = new.transposition.octave.toString() })
                insertInOrder(attrs, t, ATTRIBUTE_ORDER)
            }
        }
        if (new.fifths != old.fifths || new.minor != old.minor) setKeyFrom(0, new.fifths, new.minor)
        if (new.beats != old.beats || new.beatType != old.beatType) setTimeFrom(0, new.beats, new.beatType)
        if (new.clef != old.clef) setClefFrom(0, new.clef)
        if (new.tempo != old.tempo) {
            tempoDirection()?.let { it.parentNode.removeChild(it) }
            new.tempo?.let { bpm ->
                val d = doc.createElement("direction").apply { setAttribute("placement", "above") }
                val type = doc.createElement("direction-type")
                val metronome = doc.createElement("metronome")
                metronome.appendChild(doc.createElement("beat-unit").apply { textContent = "quarter" })
                metronome.appendChild(doc.createElement("per-minute").apply { textContent = bpm.toString() })
                type.appendChild(metronome)
                d.appendChild(type)
                d.appendChild(doc.createElement("sound").apply { setAttribute("tempo", bpm.toString()) })
                val m1 = measures.first()
                m1.insertBefore(d, m1.child("attributes")?.nextSibling ?: m1.firstChild)
            }
        }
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
            tiedToNext = note.childElements("tie").any { it.getAttribute("type") == "start" },
            articulations = Articulation.entries.filter { articulationOf(note, it) != null }.toSet(),
            dynamic = dynamicDirection(note)?.let(::dynamicName),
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

    private fun notations(note: Element): Element =
        note.child("notations") ?: doc.createElement("notations").also { insertInOrder(note, it) }

    private fun cleanNotations(note: Element) {
        note.child("notations")?.let { ns ->
            ns.child("articulations")?.takeIf { it.childElements().isEmpty() }?.let(ns::removeChild)
            if (ns.childElements().isEmpty()) note.removeChild(ns)
        }
    }

    private fun articulationOf(note: Element, a: Articulation): Element? {
        val ns = note.child("notations") ?: return null
        return if (a == Articulation.FERMATA) ns.child("fermata") else ns.child("articulations")?.child(a.tag)
    }

    /** The `<direction>` with dynamics right before [note] (only directions between it and the previous note count). */
    private fun dynamicDirection(note: Element): Element? {
        var n = note.previousSibling
        while (n != null) {
            if (n is Element) {
                if (n.tagName == "note" || n.tagName == "backup" || n.tagName == "forward") return null
                if (n.tagName == "direction" && n.elementsDeep("dynamics").isNotEmpty()) return n
            }
            n = n.previousSibling
        }
        return null
    }

    private fun dynamicName(direction: Element): String? =
        direction.elementsDeep("dynamics").firstOrNull()?.childElements()?.firstOrNull()?.tagName

    private fun scorePart(): Element? {
        val id = part.getAttribute("id")
        return doc.documentElement.child("part-list")?.childElements("score-part")?.firstOrNull { it.getAttribute("id") == id }
    }

    private fun tempoDirection(): Element? = measures.firstOrNull()?.childElements("direction")
        ?.firstOrNull { it.elementsDeep("metronome").isNotEmpty() || it.elementsDeep("sound").any { s -> s.hasAttribute("tempo") } }

    private fun attributesOf(measure: Element): Element =
        measure.child("attributes") ?: doc.createElement("attributes").also { measure.insertBefore(it, measure.firstChild) }

    /** beats, beat type and divisions in force at measure [at]. */
    private fun timeAt(at: Int): Triple<Long, Long, Long> {
        var beats = 4L; var beatType = 4L; var divisions = 1L
        measures.take(at + 1).forEach { m ->
            m.child("attributes")?.let { a ->
                a.childText("divisions")?.toLongOrNull()?.let { divisions = it }
                a.child("time")?.let { t ->
                    t.childText("beats")?.toLongOrNull()?.let { beats = it }
                    t.childText("beat-type")?.toLongOrNull()?.let { beatType = it }
                }
            }
        }
        return Triple(beats, beatType, divisions)
    }

    /** Moves [from]'s `<attributes>` into [to] (used when a measure is inserted before the first). */
    private fun moveAttributes(from: Element, to: Element) {
        val attrs = from.child("attributes") ?: return
        from.removeChild(attrs)
        to.insertBefore(attrs, to.firstChild)
    }

    /** [gone]'s attributes carry into [next] where [next] doesn't set its own. */
    private fun mergeAttributes(gone: Element, next: Element) {
        val src = gone.child("attributes") ?: return
        val dst = attributesOf(next)
        src.childElements().forEach { el ->
            if (dst.child(el.tagName) == null) insertInOrder(dst, el.cloneNode(true) as Element, ATTRIBUTE_ORDER)
        }
    }

    private fun renumber() = measures.forEachIndexed { i, m -> m.setAttribute("number", (i + 1).toString()) }

    /** Notes without a written accidental follow the key in force, from measure [from] until the next key change. */
    private fun respell(from: Int) {
        val all = measures
        for (i in from until all.size) {
            if (i > from && all[i].child("attributes")?.child("key") != null) break
            val fifths = fifthsAt(i)
            all[i].childElements("note").forEach { n ->
                if (n.child("accidental") == null) n.child("pitch")?.let { p -> setAlter(p, keyAlter(p.childText("step")!![0], fifths)) }
            }
        }
    }

    private fun barlineOf(measure: Element, location: String, create: Boolean): Element? {
        measure.childElements("barline").firstOrNull { it.getAttribute("location").ifEmpty { "right" } == location }?.let { return it }
        if (!create) return null
        val bar = doc.createElement("barline").apply { setAttribute("location", location) }
        if (location == "left") measure.insertBefore(bar, measure.childElements().firstOrNull { it.tagName != "attributes" })
        else measure.appendChild(bar)
        return bar
    }

    private fun dropIfEmpty(bar: Element) { if (bar.childElements().isEmpty()) bar.parentNode.removeChild(bar) }

    private fun insertInOrder(parent: Element, child: Element, order: List<String>) {
        val rank = order.indexOf(child.tagName)
        val after = parent.childElements().firstOrNull { order.indexOf(it.tagName).let { r -> r == -1 || r > rank } }
        parent.insertBefore(child, after)
    }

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
        val DYNAMICS = listOf("pp", "p", "mp", "mf", "f", "ff")

        /** Child order inside `<attributes>` (MusicXML 4.0). */
        private val ATTRIBUTE_ORDER = listOf(
            "footnote", "level", "divisions", "key", "time", "staves", "part-symbol", "instruments", "clef", "staff-details",
            "transpose", "for-part", "directive", "measure-style",
        )

        /** Child order inside `<score-partwise>` before the parts. */
        private val SCORE_ORDER = listOf("work", "movement-number", "movement-title", "identification", "defaults", "credit", "part-list", "part")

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
