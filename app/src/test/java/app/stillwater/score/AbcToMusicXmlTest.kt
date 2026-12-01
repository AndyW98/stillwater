package app.stillwater.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

class AbcToMusicXmlTest {
    private fun notes(xml: String): List<Element> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val list = doc.getElementsByTagName("note")
        return (0 until list.length).map { list.item(it) as Element }
    }

    private fun Element.text(tag: String) = getElementsByTagName(tag).item(0)?.textContent

    @Test fun `a simple tune converts to well-formed MusicXML with the key and lengths`() {
        val r = AbcToMusicXml.convert("T:Scale\nL:1/4\nM:4/4\nK:G\n|G A B c|d4|]")
        assertEquals(2, r.measures)
        assertEquals(5, r.notes)
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
        assertTrue(r.musicXml.contains("<fifths>1</fifths>"))
        assertTrue(r.musicXml.contains("<beats>4</beats><beat-type>4</beat-type>"))
        assertTrue(r.musicXml.contains("<work-title>Scale</work-title>"))
        val n = notes(r.musicXml)
        assertEquals("48", n[0].text("duration"))
        assertEquals("quarter", n[0].text("type"))
        assertEquals("5", n[3].text("octave")) // lower-case c is the octave above middle C
        assertEquals("192", n[4].text("duration"))
        assertEquals("whole", n[4].text("type"))
    }

    @Test fun `accidentals carry through the measure and the key applies`() {
        val r = AbcToMusicXml.convert("L:1/8\nM:2/4\nK:F\n^F F B2|F B =B2|")
        val n = notes(r.musicXml)
        assertEquals("1", n[0].text("alter")); assertEquals("sharp", n[0].text("accidental"))
        assertEquals("1", n[1].text("alter")); assertEquals(null, n[1].text("accidental"))
        assertEquals("-1", n[2].text("alter")) // B flat from the key
        assertEquals(null, n[3].text("alter")) // new measure: the sharp is gone
        assertEquals(null, n[5].text("alter")); assertEquals("natural", n[5].text("accidental"))
    }

    @Test fun `triplets, broken rhythm and ties`() {
        val r = AbcToMusicXml.convert("L:1/8\nM:2/4\nK:C\n(3ABc A>B|c2-c2|")
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
        val n = notes(r.musicXml)
        assertEquals("16", n[0].text("duration"))
        assertEquals("eighth", n[0].text("type"))
        assertEquals("3", n[0].text("actual-notes"))
        assertEquals("36", n[3].text("duration")); assertEquals(1, n[3].getElementsByTagName("dot").length)
        assertEquals("12", n[4].text("duration")); assertEquals("16th", n[4].text("type"))
        assertEquals("start", (n[5].getElementsByTagName("tie").item(0) as Element).getAttribute("type"))
        assertEquals("stop", (n[6].getElementsByTagName("tie").item(0) as Element).getAttribute("type"))
    }

    @Test fun `a measure of the wrong length is flagged, but not a pickup or the last measure`() {
        val r = AbcToMusicXml.convert("L:1/4\nM:4/4\nK:C\nC D|E F G|A B c d|C D|")
        assertEquals(1, r.warnings.size)
        assertTrue(r.warnings[0], r.warnings[0].startsWith("Measure 2 adds up to 3 beats instead of 4 beats"))
    }

    @Test fun `lines continue each other with the same key and metre`() {
        val r = AbcToMusicXml.convert(listOf("L:1/4\nM:3/4\nK:D\nF G A|", "F G A|"))
        val n = notes(r.musicXml)
        assertEquals("1", n[3].text("alter")) // F sharp in the second line too
        assertEquals(1, Regex("<key>").findAll(r.musicXml).count())
        assertTrue(r.warnings.isEmpty())
    }

    @Test fun `key and metre changes, clefs, repeats and minor keys`() {
        val r = AbcToMusicXml.convert("L:1/4\nM:2/4\nK:Em clef=bass\n|:E F:|[M:3/4][K:Bb]B c d|]")
        assertTrue(r.musicXml.contains("<sign>F</sign><line>4</line>"))
        assertTrue(r.musicXml.contains("<fifths>1</fifths>")) // E minor
        assertTrue(r.musicXml.contains("<fifths>-2</fifths>"))
        assertTrue(r.musicXml.contains("<beats>3</beats>"))
        assertTrue(r.musicXml.contains("<repeat direction=\"forward\"/>"))
        assertTrue(r.musicXml.contains("<repeat direction=\"backward\"/>"))
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
    }

    @Test fun `rests, multi-measure rests and default note length`() {
        val r = AbcToMusicXml.convert("M:4/4\nK:C\nZ2|z4 c4|")
        assertEquals(3, r.measures)
        assertTrue(r.musicXml.contains("<rest measure=\"yes\"/>"))
        val n = notes(r.musicXml)
        assertEquals("96", n[2].text("duration")) // z4 with the default L:1/8 is a half rest
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
    }

    @Test fun `chords, grace notes and odd symbols are reported, not silently dropped`() {
        val r = AbcToMusicXml.convert("L:1/4\nM:2/4\nK:C\n[CEG]2|{d}c d|")
        assertTrue(r.warnings.any { it.startsWith("Chords") })
        assertTrue(r.warnings.any { it.startsWith("Grace") })
        assertEquals(3, r.notes)
        val empty = AbcToMusicXml.convert("no music here")
        assertFalse(empty.warnings.isEmpty())
    }
}
