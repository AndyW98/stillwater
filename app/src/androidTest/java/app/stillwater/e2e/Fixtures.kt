package app.stillwater.e2e

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Synthetic files written for these tests. No third-party or copyrighted content. */
object Fixtures {
    const val PDF_MIME = "application/pdf"
    const val MUSICXML_MIME = "application/vnd.recordare.musicxml+xml"

    /** A small, valid PDF (correct xref table) with [pages] pages, each reading "<label> page N". */
    fun pdf(label: String, pages: Int = 3): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(n: Int, body: String) {
            offsets.add(out.size())
            w("$n 0 obj\n$body\nendobj\n")
        }
        w("%PDF-1.4\n")
        val kids = (0 until pages).joinToString(" ") { "${4 + it * 2} 0 R" }
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, "<< /Type /Pages /Kids [$kids] /Count $pages >>")
        obj(3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
        for (i in 0 until pages) {
            val content = "BT /F1 48 Tf 72 700 Td ($label page ${i + 1}) Tj ET"
            obj(
                4 + i * 2,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents ${5 + i * 2} 0 R " +
                    "/Resources << /Font << /F1 3 0 R >> >> >>",
            )
            obj(5 + i * 2, "<< /Length ${content.length} >>\nstream\n$content\nendstream")
        }
        val xref = out.size()
        val count = offsets.size + 1
        w("xref\n0 $count\n0000000000 65535 f \n")
        offsets.forEach { w(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        w("trailer\n<< /Size $count /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }

    /** A two-measure C major scale in MusicXML, written for this suite. */
    fun musicXml(title: String): ByteArray {
        fun note(step: String, octave: Int) =
            "<note><pitch><step>$step</step><octave>$octave</octave></pitch><duration>1</duration><type>quarter</type></note>"
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<score-partwise version="4.0">
  <work><work-title>$title</work-title></work>
  <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>
  <part id="P1">
    <measure number="1">
      <attributes><divisions>1</divisions><key><fifths>0</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><clef><sign>G</sign><line>2</line></clef></attributes>
      ${note("C", 4)}${note("D", 4)}${note("E", 4)}${note("F", 4)}
    </measure>
    <measure number="2">
      ${note("G", 4)}${note("A", 4)}${note("B", 4)}${note("C", 5)}
    </measure>
  </part>
</score-partwise>
"""
        return xml.toByteArray(Charsets.UTF_8)
    }
}
