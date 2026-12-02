package app.stillwater.score

/** The result of converting ABC: the MusicXML document and what didn't convert cleanly. */
data class AbcConversion(
    val musicXml: String, val measures: Int, val notes: Int, val warnings: List<String>,
    /**
     * Per fragment, the measures (0-based) it became: which measures came from which line of music (#75). A measure
     * that runs on from one fragment into the next belongs to the first.
     */
    val lines: List<IntRange> = emptyList(),
)

/**
 * Converts single-voice ABC (v2.1 subset) to MusicXML 4.0 (score-partwise, one part). Several fragments (one per line
 * of music, as the model returns them) continue each other: key, metre and note length carry over unless a
 * fragment sets them again.
 *
 * Supported: pitches with octave marks, accidentals (key signature and in-measure carry), lengths, rests, multi-measure
 * rests, ties, tuplets `(2`–`(9`, broken rhythm `>`/`<`, bar lines, repeats, inline `[K:]`/`[M:]`/`[L:]`, clefs.
 * Skipped with a warning: chords (first note kept), grace notes, unknown symbols. Ignored: slurs, decorations,
 * chord symbols and annotations. Each measure's length is checked against the metre; the first (pickup) and last
 * may be short.
 */
object AbcToMusicXml {
    private const val DIVISIONS = 48 // per quarter note: exact for triplets down to 32nds

    fun convert(fragments: List<String>): AbcConversion {
        val parser = Parser()
        val lines = fragments.map { text ->
            val start = parser.measureCount()
            parser.fragment(text)
            start until parser.measureCount()
        }
        return parser.finish().copy(lines = lines)
    }

    fun convert(abc: String): AbcConversion = convert(listOf(abc))

    /** A positive fraction of a whole note. */
    private data class Frac(val n: Long, val d: Long) : Comparable<Frac> {
        operator fun times(o: Frac) = of(n * o.n, d * o.d)
        operator fun plus(o: Frac) = of(n * o.d + o.n * d, d * o.d)
        operator fun minus(o: Frac) = of(n * o.d - o.n * d, d * o.d)
        override fun compareTo(other: Frac) = (n * other.d).compareTo(other.n * d)
        val isZero get() = n == 0L
        override fun toString() = if (d == 1L) "$n" else "$n/$d"

        companion object {
            fun of(n: Long, d: Long): Frac {
                tailrec fun gcd(a: Long, b: Long): Long = if (b == 0L) a else gcd(b, a % b)
                val g = gcd(kotlin.math.abs(n), kotlin.math.abs(d)).coerceAtLeast(1)
                return Frac(n / g, d / g)
            }
            val ZERO = Frac(0, 1)
        }
    }

    private class Event(
        val rest: Boolean,
        var dur: Frac,
        val step: Char = 'C',
        val octave: Int = 4,
        val alter: Int = 0,
        val shownAccidental: Int? = null,
        val tuplet: Pair<Int, Int>? = null,
    ) {
        var tieStart = false
        var tieStop = false
        var wholeMeasure = false
    }

    private class Measure {
        val events = mutableListOf<Event>()
        var key: Int? = null
        var time: Pair<Int, Int>? = null
        var clef: String? = null
        var forwardRepeat = false
        var backwardRepeat = false
        var finalBar = false
        var expected: Frac? = null
    }

    private class Parser {
        val warnings = linkedSetOf<String>()
        val measures = mutableListOf<Measure>()
        var current = Measure()
        var title: String? = null

        var unit: Frac? = null
        var meter: Pair<Int, Int>? = Pair(4, 4)
        var fifths = 0
        var clef = "treble"
        var emittedFifths: Int? = null
        var emittedMeter: Pair<Int, Int>? = null
        var emittedClef: String? = null

        val measureAccidentals = mutableMapOf<String, Int>()
        var pendingTie = false
        var brokenNext: Frac? = null
        var tupletLeft = 0
        var tupletRatio: Pair<Int, Int>? = null // actual to normal

        val noteLength get() = unit ?: if (meter.let { it == null || it.first.toDouble() / it.second >= 0.75 }) Frac(1, 8) else Frac(1, 16)

        /** Measures so far, counting one still being filled. */
        fun measureCount() = measures.size + if (current.events.isNotEmpty()) 1 else 0

        fun fragment(text: String) {
            for (raw in text.lines()) {
                val line = raw.substringBefore('%').trimEnd()
                if (line.isBlank()) continue
                val field = Regex("""^([A-Za-z]):(.*)$""").find(line.trim())
                if (field != null && !line.trim().startsWith("|")) {
                    header(field.groupValues[1][0], field.groupValues[2].trim())
                } else body(line)
            }
        }

        fun header(name: Char, value: String) {
            when (name) {
                'T' -> if (title == null) title = value
                'M' -> meter = parseMeter(value)
                'L' -> unit = Regex("""^(\d+)/(\d+)$""").find(value)?.let {
                    Frac.of(it.groupValues[1].toLong(), it.groupValues[2].toLong())
                } ?: run { warnings += "Couldn't read the note length \"L:$value\"; used the default."; unit }
                'K' -> parseKey(value)
                else -> Unit // X, C, Q, R, Z, …: not needed for the notes
            }
        }

        fun parseMeter(value: String): Pair<Int, Int>? = when (val v = value.replace(" ", "")) {
            "C" -> 4 to 4
            "C|" -> 2 to 2
            "none", "" -> null
            else -> Regex("""^(\d+)/(\d+)$""").find(v)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
                ?: run { warnings += "Couldn't read the metre \"M:$value\"; kept ${meter?.let { "${it.first}/${it.second}" } ?: "none"}."; meter }
        }

        fun parseKey(value: String) {
            val words = value.split(Regex("""\s+""")).filter(String::isNotBlank)
            words.forEach { w ->
                val lower = w.lowercase()
                when {
                    lower.startsWith("clef=") -> clef = lower.removePrefix("clef=")
                    lower in CLEFS -> clef = lower
                }
            }
            val tonic = words.firstOrNull { !it.contains('=') && it.lowercase() !in CLEFS } ?: return
            if (tonic.equals("none", ignoreCase = true)) { fifths = 0; return }
            val m = Regex("""^([A-Ga-g])([#b]?)(.*)$""").find(tonic) ?: run {
                warnings += "Couldn't read the key \"K:$value\"; kept the previous key."; return
            }
            val name = m.groupValues[1].uppercase() + m.groupValues[2]
            val mode = (m.groupValues[3] + " " + words.drop(1).firstOrNull { !it.contains('=') && it.lowercase() !in CLEFS }.orEmpty())
                .trim().lowercase()
            val major = MAJOR_FIFTHS[name] ?: run { warnings += "Unusual key \"K:$value\"; used C."; 0 }
            fifths = when {
                mode.startsWith("m") && !mode.startsWith("maj") && !mode.startsWith("mix") -> major - 3
                mode.startsWith("dor") -> major - 2
                mode.startsWith("mix") -> major - 1
                mode.isEmpty() || mode.startsWith("maj") || mode.startsWith("ion") -> major
                else -> { warnings += "The mode in \"K:$value\" isn't supported; read it as major."; major }
            }
        }

        fun keyAlter(step: Char): Int {
            val sharps = "FCGDAEB"
            val flats = "BEADGCF"
            return when {
                fifths > 0 && sharps.indexOf(step) in 0 until fifths -> 1
                fifths < 0 && flats.indexOf(step) in 0 until -fifths -> -1
                else -> 0
            }
        }

        fun body(line: String) {
            var i = 0
            fun peek(o: Int = 0) = line.getOrNull(i + o)
            while (i < line.length) {
                val c = line[i]
                when {
                    c.isWhitespace() || c == '\\' || c == ')' || c == '`' -> i++
                    c == '"' -> { i = line.indexOf('"', i + 1).let { if (it < 0) line.length else it + 1 } }
                    c == '!' || c == '+' -> {
                        val end = line.indexOf(c, i + 1)
                        i = if (end < 0) i + 1 else end + 1
                    }
                    c == '{' -> {
                        warnings += "Grace notes aren't supported; they were left out."
                        i = line.indexOf('}', i).let { if (it < 0) line.length else it + 1 }
                    }
                    c == '[' && peek(1)?.isLetter() == true && peek(2) == ':' -> {
                        val end = line.indexOf(']', i).let { if (it < 0) line.length else it }
                        header(line[i + 1], line.substring(i + 3, end).trim())
                        i = end + 1
                    }
                    c == '[' && (peek(1)?.isDigit() == true) -> i += 2 // [1 ending
                    c == '[' && peek(1) != '|' -> {
                        warnings += "Chords aren't supported; the first note of each chord was kept."
                        val end = line.indexOf(']', i).let { if (it < 0) line.length else it }
                        val inner = line.substring(i + 1, end)
                        val firstNote = Regex("""^[\^_=]*[A-Ga-g][',]*""").find(inner)?.value.orEmpty()
                        // The chord's length follows the closing bracket.
                        var j = end + 1
                        val lenStart = j
                        while (j < line.length && (line[j].isDigit() || line[j] == '/')) j++
                        if (firstNote.isNotEmpty()) body(firstNote + line.substring(lenStart, j))
                        i = j
                    }
                    c == '|' || c == ':' || (c == '[' && peek(1) == '|') || c == ']' -> {
                        val start = i
                        while (i < line.length && (line[i] in "|:]" || (line[i] == '[' && peek(1) == '|'))) i++
                        val token = line.substring(start, i)
                        while (i < line.length && (line[i].isDigit() || line[i] == ',' || line[i] == '-')) i++ // endings
                        bar(token)
                    }
                    c == '(' -> {
                        val digit = peek(1)
                        if (digit != null && digit.isDigit()) {
                            val p = digit.digitToInt()
                            val q = when (p) { 2, 4, 8 -> 3; 3, 6 -> 2; else -> if (meterIsCompound()) 3 else 2 }
                            if (peek(2) == ':') warnings += "Complex tuplets like \"(p:q:r\" aren't fully supported."
                            tupletRatio = p to q
                            tupletLeft = p
                            i += 2
                            while (i < line.length && (line[i] == ':' || line[i].isDigit())) i++
                        } else i++ // slur
                    }
                    c == '-' -> { current.events.lastOrNull { !it.rest }?.tieStart = true; pendingTie = true; i++ }
                    c == '>' || c == '<' -> {
                        var n = 0
                        while (i < line.length && line[i] == c) { n++; i++ }
                        val shortFactor = Frac(1, 1L shl n)
                        val longFactor = Frac(2, 1) - shortFactor
                        val last = current.events.lastOrNull() ?: measures.lastOrNull()?.events?.lastOrNull()
                        if (c == '>') { last?.let { it.dur = it.dur * longFactor }; brokenNext = shortFactor }
                        else { last?.let { it.dur = it.dur * shortFactor }; brokenNext = longFactor }
                    }
                    c in "^_=" || c in 'A'..'G' || c in 'a'..'g' || c == 'z' || c == 'x' || c == 'Z' -> i = note(line, i)
                    c == '.' || c == '~' || c in "HLMOPSTuv" -> i++ // decorations
                    else -> { warnings += "Skipped the unexpected symbol \"$c\"."; i++ }
                }
            }
        }

        fun meterIsCompound() = meter?.let { it.first % 3 == 0 && it.first > 3 } == true

        fun note(line: String, start: Int): Int {
            var i = start
            var accidental: Int? = null
            while (i < line.length && line[i] in "^_=") {
                accidental = (accidental ?: 0) + when (line[i]) { '^' -> 1; '_' -> -1; else -> 0 }
                if (line[i] == '=') accidental = 0
                i++
            }
            val letter = line.getOrNull(i) ?: return i
            i++
            var octave = if (letter.isLowerCase()) 5 else 4
            while (i < line.length && line[i] in "',") { octave += if (line[i] == '\'') 1 else -1; i++ }
            // Length: digits, then slashes with optional digits.
            var num = 1L
            var den = 1L
            val digits = StringBuilder()
            while (i < line.length && line[i].isDigit()) digits.append(line[i++])
            if (digits.isNotEmpty()) num = digits.toString().toLong()
            while (i < line.length && line[i] == '/') {
                i++
                val d = StringBuilder()
                while (i < line.length && line[i].isDigit()) d.append(line[i++])
                den *= if (d.isEmpty()) 2 else d.toString().toLong()
            }
            if (letter == 'Z') { // multi-measure rest: num whole measures
                repeat(num.toInt()) {
                    stampAttributes()
                    current.events += Event(rest = true, dur = meterLength() ?: Frac(1, 1)).apply { wholeMeasure = true }
                    bar("|")
                }
                return i
            }
            var dur = noteLength * Frac.of(num, den)
            brokenNext?.let { dur = dur * it; brokenNext = null }
            val tuplet = tupletRatio?.takeIf { tupletLeft > 0 }
            if (tuplet != null) {
                dur = dur * Frac.of(tuplet.second.toLong(), tuplet.first.toLong())
                if (--tupletLeft == 0) tupletRatio = null
            }
            val event = if (letter == 'z' || letter == 'x') {
                Event(rest = true, dur = dur, tuplet = tuplet)
            } else {
                val step = letter.uppercaseChar()
                val keyFor = "$step$octave"
                val alter = accidental ?: measureAccidentals[keyFor] ?: keyAlter(step)
                if (accidental != null) measureAccidentals[keyFor] = accidental
                Event(rest = false, dur = dur, step = step, octave = octave, alter = alter, shownAccidental = accidental, tuplet = tuplet)
            }
            if (pendingTie && !event.rest) {
                event.tieStop = true
                pendingTie = false
            }
            stampAttributes()
            current.events += event
            return i
        }

        fun meterLength() = meter?.let { Frac.of(it.first.toLong(), it.second.toLong()) }

        /** Puts key/metre/clef changes on the measure where they take effect. */
        fun stampAttributes() {
            if (emittedFifths != fifths) { current.key = fifths; emittedFifths = fifths }
            if (emittedMeter != meter && meter != null) { current.time = meter; emittedMeter = meter }
            if (emittedClef != clef) { current.clef = clef; emittedClef = clef }
            current.expected = meterLength()
        }

        fun bar(token: String) {
            val backward = token.startsWith(":")
            val forward = token.endsWith(":") && token != ":"
            if (backward) current.backwardRepeat = true
            if (token.contains("]") || token == "||") current.finalBar = true
            if (current.events.isNotEmpty()) {
                measures += current
                current = Measure()
                measureAccidentals.clear()
            }
            if (forward) current.forwardRepeat = true
        }

        fun finish(): AbcConversion {
            if (current.events.isNotEmpty()) measures += current
            if (measures.isEmpty()) warnings += "No notes were found."
            measures.forEachIndexed { index, m ->
                val expected = m.expected ?: return@forEachIndexed
                val total = m.events.fold(Frac.ZERO) { sum, e -> sum + e.dur }
                val edge = index == 0 || index == measures.lastIndex
                if (total > expected || (total < expected && !edge)) {
                    warnings += "Measure ${index + 1} adds up to ${beats(total)} instead of ${beats(expected)}: check it."
                }
            }
            return AbcConversion(xml(), measures.size, measures.sumOf { m -> m.events.count { !it.rest } }, warnings.toList())
        }

        /** [f] in beats of the current metre, e.g. "3 beats" or "7/2 beats". */
        fun beats(f: Frac): String {
            val b = Frac.of(f.n * (emittedMeter?.second?.toLong() ?: 4), f.d)
            return if (b.d == 1L) "${b.n} beats" else "${b.n}/${b.d} beats"
        }

        fun xml(): String = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="no"?>""").append('\n')
            append("""<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">""").append('\n')
            append("""<score-partwise version="4.0">""").append('\n')
            title?.let { append("  <work><work-title>").append(escape(it)).append("</work-title></work>\n") }
            append("  <identification><encoding><software>Stillwater</software></encoding></identification>\n")
            append("  <part-list><score-part id=\"P1\"><part-name>").append(escape(title ?: "Music")).append("</part-name></score-part></part-list>\n")
            append("  <part id=\"P1\">\n")
            measures.forEachIndexed { index, m ->
                append("    <measure number=\"").append(index + 1).append("\">\n")
                if (m.forwardRepeat) append("      <barline location=\"left\"><bar-style>heavy-light</bar-style><repeat direction=\"forward\"/></barline>\n")
                if (index == 0 || m.key != null || m.time != null || m.clef != null) {
                    append("      <attributes>\n")
                    if (index == 0) append("        <divisions>").append(DIVISIONS).append("</divisions>\n")
                    m.key?.let { append("        <key><fifths>").append(it).append("</fifths></key>\n") }
                    m.time?.let { append("        <time><beats>").append(it.first).append("</beats><beat-type>").append(it.second).append("</beat-type></time>\n") }
                    m.clef?.let { c ->
                        val (sign, lineNo) = CLEF_SIGNS[c] ?: ("G" to 2)
                        append("        <clef><sign>").append(sign).append("</sign><line>").append(lineNo).append("</line>")
                        if (c == "treble-8" || c == "treble8") append("<clef-octave-change>-1</clef-octave-change>")
                        append("</clef>\n")
                    }
                    append("      </attributes>\n")
                }
                m.events.forEach { note(it) }
                when {
                    m.backwardRepeat -> append("      <barline location=\"right\"><bar-style>light-heavy</bar-style><repeat direction=\"backward\"/></barline>\n")
                    m.finalBar -> append("      <barline location=\"right\"><bar-style>light-heavy</bar-style></barline>\n")
                }
                append("    </measure>\n")
            }
            append("  </part>\n</score-partwise>\n")
        }

        fun StringBuilder.note(e: Event) {
            val wholeDivisions = DIVISIONS * 4L
            val exact = e.dur.n * wholeDivisions
            if (exact % e.dur.d != 0L) warnings += "A note length (${e.dur} of a whole note) couldn't be written exactly; it was rounded."
            val duration = Math.round(exact.toDouble() / e.dur.d).coerceAtLeast(1)
            append("      <note>")
            if (e.rest) {
                append(if (e.wholeMeasure) "<rest measure=\"yes\"/>" else "<rest/>")
            } else {
                append("<pitch><step>").append(e.step).append("</step>")
                if (e.alter != 0) append("<alter>").append(e.alter).append("</alter>")
                append("<octave>").append(e.octave).append("</octave></pitch>")
            }
            append("<duration>").append(duration).append("</duration>")
            if (e.tieStop) append("<tie type=\"stop\"/>")
            if (e.tieStart) append("<tie type=\"start\"/>")
            append("<voice>1</voice>")
            if (!e.wholeMeasure) {
                val shown = e.tuplet?.let { e.dur * Frac.of(it.first.toLong(), it.second.toLong()) } ?: e.dur
                typeOf(shown)?.let { (type, dots) ->
                    append("<type>").append(type).append("</type>")
                    repeat(dots) { append("<dot/>") }
                } ?: run { warnings += "A note of ${e.dur} of a whole note has no standard symbol." }
            }
            e.shownAccidental?.let { append("<accidental>").append(ACCIDENTALS[it] ?: "natural").append("</accidental>") }
            e.tuplet?.let {
                append("<time-modification><actual-notes>").append(it.first).append("</actual-notes><normal-notes>")
                    .append(it.second).append("</normal-notes></time-modification>")
            }
            if (e.tieStart || e.tieStop) {
                append("<notations>")
                if (e.tieStop) append("<tied type=\"stop\"/>")
                if (e.tieStart) append("<tied type=\"start\"/>")
                append("</notations>")
            }
            append("</note>\n")
        }

        fun typeOf(f: Frac): Pair<String, Int>? {
            for ((name, base) in TYPES) {
                for (dots in 0..2) {
                    // base × (2 − 1/2^dots)
                    val value = base * Frac.of((1L shl (dots + 1)) - 1, 1L shl dots)
                    if (value == f) return name to dots
                }
            }
            return null
        }
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val CLEFS = setOf("treble", "bass", "alto", "tenor", "treble-8", "treble8", "bass3", "alto1", "alto2", "perc", "none")
    private val CLEF_SIGNS = mapOf(
        "treble" to ("G" to 2), "treble-8" to ("G" to 2), "treble8" to ("G" to 2),
        "bass" to ("F" to 4), "bass3" to ("F" to 3), "alto" to ("C" to 3), "tenor" to ("C" to 4),
        "alto1" to ("C" to 1), "alto2" to ("C" to 2),
    )
    private val MAJOR_FIFTHS = mapOf(
        "C" to 0, "G" to 1, "D" to 2, "A" to 3, "E" to 4, "B" to 5, "F#" to 6, "C#" to 7,
        "F" to -1, "Bb" to -2, "Eb" to -3, "Ab" to -4, "Db" to -5, "Gb" to -6, "Cb" to -7,
        "G#" to 8, "D#" to 9, "A#" to 10, "E#" to 11, "Fb" to -8,
    )
    private val ACCIDENTALS = mapOf(2 to "double-sharp", 1 to "sharp", 0 to "natural", -1 to "flat", -2 to "flat-flat")
    private val TYPES = listOf(
        "breve" to Frac(2, 1), "whole" to Frac(1, 1), "half" to Frac(1, 2), "quarter" to Frac(1, 4),
        "eighth" to Frac(1, 8), "16th" to Frac(1, 16), "32nd" to Frac(1, 32), "64th" to Frac(1, 64),
    )
}
