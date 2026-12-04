package app.stillwater.score

import app.stillwater.ai.provider.AiProviderException
import org.w3c.dom.Element

/** How the printed staves in one system are grouped, in page order. */
internal enum class StaffLayoutKind(val wire: String) {
    SINGLE("single"), ALTERNATIVES("alternatives"), GRAND("grand"), ENSEMBLE("ensemble"),
}

internal data class StaffLayout(val kind: StaffLayoutKind, val partStaves: List<Int>) {
    val staffCount = partStaves.sum()

    fun partLabel(index: Int): String = when {
        kind == StaffLayoutKind.GRAND -> "Grand staff"
        kind == StaffLayoutKind.ALTERNATIVES && staffCount == 2 -> if (index == 0) "Top staff" else "Bottom staff"
        else -> "Part ${index + 1}"
    }

    companion object {
        const val FIELD = "stillwater-staff-layout"
        val SINGLE = StaffLayout(StaffLayoutKind.SINGLE, listOf(1))
        private val DECLARATION = Regex("""% SW-LAYOUT ([a-z]+) ([1-8](?:,[1-8]){0,7})""")

        fun fromReply(reply: String, foundStaves: Int): StaffLayout? {
            val matches = reply.lineSequence().map(String::trim).filter { it.startsWith("% SW-LAYOUT") }.toList()
            val match = matches.singleOrNull()?.let(DECLARATION::matchEntire) ?: return null
            val kind = StaffLayoutKind.entries.firstOrNull { it.wire == match.groupValues[1] } ?: return null
            val sizes = match.groupValues[2].split(',').map(String::toInt)
            val count = sizes.sum()
            if (count > 8 || foundStaves == 0 || foundStaves % count != 0) return null
            val valid = when (kind) {
                StaffLayoutKind.SINGLE -> sizes == listOf(1)
                StaffLayoutKind.GRAND -> sizes == listOf(2)
                StaffLayoutKind.ALTERNATIVES -> sizes.size > 1 && sizes.all { it == 1 }
                StaffLayoutKind.ENSEMBLE -> sizes.size > 1
            }
            return StaffLayout(kind, sizes).takeIf { valid }
        }
    }
}

/**
 * Combines independently transcribed staves after bar boundaries match. Each input comes from the ABC converter,
 * so notes have one voice and the same divisions.
 */
internal fun assembleStaffScore(staves: List<AbcConversion>, layout: StaffLayout): AbcConversion {
    val first = staves.first()
    val scores = staves.map { MusicXmlScore.parse(it.musicXml) }
    val referenceTimes = scores.first().measureTimes()
    val aligned = staves.zip(scores).all { (staff, score) ->
        staff.measures > 0 && staff.measures == first.measures && staff.lines == first.lines &&
            score.measureTimes() == referenceTimes
    }
    if (!aligned) throw AiProviderException("The transcribed bars did not align between staves. Check the pages and try again.")

    val root = scores.first().conversionRoot
    val doc = root.ownerDocument
    val oldPart = checkNotNull(root.child("part"))
    val partList = checkNotNull(root.child("part-list"))
    val measures = scores.map { it.conversionRoot.child("part")!!.childElements("measure") }
    root.removeChild(oldPart)
    partList.childElements().forEach(partList::removeChild)

    val identification = checkNotNull(root.child("identification"))
    val field = doc.createElement("miscellaneous-field").apply {
        setAttribute("name", StaffLayout.FIELD)
        textContent = layout.kind.wire
    }
    identification.appendChild(doc.createElement("miscellaneous").apply { appendChild(field) })
    var offset = 0
    val layoutWarnings = linkedSetOf<String>()
    for ((partIndex, staffCount) in layout.partStaves.withIndex()) {
        val id = "P${partIndex + 1}"
        partList.appendChild(doc.createElement("score-part").apply {
            setAttribute("id", id)
            appendChild(doc.createElement("part-name").apply { textContent = layout.partLabel(partIndex) })
        })
        val part = doc.createElement("part").apply { setAttribute("id", id) }
        for (m in 0 until first.measures) {
            val reference = measures.first()[m]
            val top = measures[offset][m]
            val measure = doc.importNode(top, true) as Element
            // Repeats apply to the shared timeline. Use the reference staff and expose mismatches.
            val sourceBars = (offset until offset + staffCount).map { measures[it][m].childElements("barline") }
            val referenceBars = reference.childElements("barline")
            if (sourceBars.any { bars ->
                    bars.map { it.child("repeat")?.getAttribute("direction") } !=
                        referenceBars.map { it.child("repeat")?.getAttribute("direction") }
                }) {
                layoutWarnings += "Repeat or barline markings differ in bar ${m + 1}. Check the draft before playback."
            }
            measure.childElements("barline").forEach(measure::removeChild)
            if (staffCount > 1) {
                val attr = measure.child("attributes") ?: doc.createElement("attributes").also {
                    measure.insertBefore(it, measure.firstChild)
                }
                // MusicXML puts the staff count before clefs, and each clef can be numbered.
                if (m == 0) attr.insertBefore(doc.createElement("staves").apply { textContent = staffCount.toString() }, attr.child("clef"))
                attr.childElements("clef").forEach { it.setAttribute("number", "1") }
                val notes = measure.childElements("note")
                notes.forEach { it.assignStaff(1) }
                val duration = notes.sumOf { it.childText("duration")?.toLongOrNull() ?: 0L }
                attr.childElements("key").forEach { it.setAttribute("number", "1") }
                for (staff in 2..staffCount) {
                    val lower = measures[offset + staff - 1][m]
                    lower.child("attributes")?.child("key")?.let { key ->
                        val afterKeys = attr.childElements().firstOrNull { it.tagName !in setOf("divisions", "key") }
                        attr.insertBefore((doc.importNode(key, true) as Element).apply { setAttribute("number", staff.toString()) }, afterKeys)
                    }
                    lower.child("attributes")?.child("clef")?.let {
                        attr.appendChild((doc.importNode(it, true) as Element).apply { setAttribute("number", staff.toString()) })
                    }
                    measure.appendChild(doc.createElement("backup").apply {
                        appendChild(doc.createElement("duration").apply { textContent = duration.toString() })
                    })
                    lower.childElements("note").forEach {
                        measure.appendChild((doc.importNode(it, true) as Element).also { note -> note.assignStaff(staff) })
                    }
                }
                if (!attr.hasChildNodes()) measure.removeChild(attr)
            }
            referenceBars.forEach { bar ->
                val imported = doc.importNode(bar, true)
                if (bar.getAttribute("location") == "left") measure.insertBefore(imported, measure.firstChild)
                else measure.appendChild(imported)
            }
            part.appendChild(measure)
        }
        root.appendChild(part)
        offset += staffCount
    }
    return first.copy(
        musicXml = scores.first().toXml(), notes = staves.sumOf { it.notes },
        warnings = (staves.flatMap { it.warnings } + layoutWarnings).distinct(),
    )
}

private fun Element.assignStaff(number: Int) {
    child("voice")!!.textContent = number.toString()
    insertBefore(ownerDocument.createElement("staff").apply { textContent = number.toString() }, child("notations"))
}
