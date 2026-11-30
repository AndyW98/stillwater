package app.stillwater.isolation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MvsepStemsTest {
    private fun stem(name: String) = MvsepStems.names[checkNotNull(MvsepStems.stemFor(name)) { "no stem for $name" }]

    @Test fun `the model has 53 stems in its own order`() {
        assertEquals(53, MvsepStems.names.size)
        assertEquals(53, MvsepStems.names.toSet().size)
        assertEquals("accordion", MvsepStems.names.first())
        assertEquals(10, MvsepStems.names.indexOf("clarinet"))
        assertEquals(17, MvsepStems.names.indexOf("flute"))
        assertEquals("woodwind", MvsepStems.names.last())
    }

    @Test fun `every stem name maps to itself`() {
        for ((i, name) in MvsepStems.names.withIndex()) assertEquals(name, i, MvsepStems.stemFor(name))
    }

    @Test fun `lookup ignores case, hyphens, underscores, spaces and a plural s`() {
        assertEquals(10, MvsepStems.stemFor("Clarinet"))
        assertEquals(10, MvsepStems.stemFor("  CLARINET "))
        assertEquals(10, MvsepStems.stemFor("clarinets"))
        assertEquals("acoustic-guitar", stem("Acoustic Guitar"))
        assertEquals("acoustic-guitar", stem("acoustic_guitar"))
        assertEquals("bowed_strings", stem("bowed strings"))
        assertEquals("bowed_strings", stem("Bowed-Strings"))
        assertEquals("violin", stem("Violins"))
        assertEquals("drums", stem("drum"))
        assertEquals("bass", stem("Bass"))
        assertEquals("brass", stem("brass"))
    }

    @Test fun `aliases map to the nearest stem`() {
        val expected = mapOf(
            "bass clarinet" to "clarinet", "E-flat clarinet" to "clarinet", "Eb clarinet" to "clarinet",
            "piccolo" to "flute", "Alto flute" to "flute",
            "cor anglais" to "oboe", "English horn" to "oboe",
            "contrabassoon" to "bassoon",
            "soprano sax" to "saxophone", "Alto Sax" to "saxophone", "tenor saxophone" to "saxophone",
            "baritone sax" to "saxophone", "Sax" to "saxophone",
            "horn" to "french-horn", "French horn" to "french-horn", "horns" to "french-horn",
            "voice" to "vocal", "singer" to "vocal", "Vocals" to "vocal",
            "double bass" to "double-bass", "Upright bass" to "double-bass",
            "lead vocals" to "lead-vocal", "backing vocals" to "back-vocal",
            "hi-hat" to "hh", "kick drum" to "kick", "bass drum" to "kick", "keyboards" to "keys",
        )
        for ((name, stemName) in expected) assertEquals(name, stemName, stem(name))
    }

    @Test fun `unknown or empty names have no stem`() {
        assertNull(MvsepStems.stemFor(""))
        assertNull(MvsepStems.stemFor("   "))
        assertNull(MvsepStems.stemFor("theremin"))
        assertNull(MvsepStems.stemFor("glass"))
    }

    @Test fun `suggestions start with winds and all have a stem`() {
        assertEquals("Clarinet", MvsepStems.suggestions.first())
        assertTrue(MvsepStems.suggestions.take(5).containsAll(listOf("Clarinet", "Flute", "Oboe", "Bassoon", "Saxophone")))
        assertEquals(MvsepStems.suggestions.size, MvsepStems.suggestions.toSet().size)
        for (s in MvsepStems.suggestions) assertNotNull(s, MvsepStems.stemFor(s))
    }
}
