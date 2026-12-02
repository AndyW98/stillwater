package app.stillwater.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSpeechTextTest {
    @Test fun `joins hyphenated line breaks and runs lines into one paragraph`() {
        val text = PdfSpeechText.clean("The quick brown fox jumped over the lazy\ndog and then ran into the for-\nest without stopping.")
        assertEquals("The quick brown fox jumped over the lazy dog and then ran into the forest without stopping.", text)
    }

    @Test fun `keeps the hyphen when the next line starts with a capital or a digit`() {
        assertEquals("Anglo- American", PdfSpeechText.clean("Anglo-\nAmerican"))
        assertEquals("Chapter 4- 5 follow.", PdfSpeechText.clean("Chapter 4-\n5 follow."))
    }

    @Test fun `collapses whitespace and keeps paragraphs apart`() {
        val text = PdfSpeechText.clean("First   paragraph here.\n\n\n  Second\tparagraph.  ")
        assertEquals("First paragraph here.\n\nSecond paragraph.", text)
    }

    @Test fun `drops lines that are only a page number`() {
        val text = PdfSpeechText.clean("Some words here.\n42\n- 43 -\nPage 44 of 300\nMore words.")
        assertEquals("Some words here. More words.", text)
    }

    @Test fun `keeps words that merely look like numerals`() {
        assertEquals("civil", PdfSpeechText.clean("civil"))
    }

    @Test fun `drops a header repeated across pages but not the same words in the body`() {
        val animals = listOf("ant", "bee", "cat", "dog", "eel", "fox")
        val pages = (1..6).map { "MOBY DICK  $it\nThe ${animals[it - 1]} ran.\nThe ${animals[it - 1]} sat.\nThe ${animals[it - 1]} slept.\nThe ${animals[it - 1]} woke.\n$it" }
        val repeated = PdfSpeechText.repeatedLines(pages)
        assertEquals("The cat ran. The cat sat. The cat slept. The cat woke.", PdfSpeechText.clean(pages[2], repeated))
        // The same words in the middle of a page are text, not a header.
        val middle = "Intro one.\nIntro two.\nIntro three.\nMOBY DICK 9\nOutro one.\nOutro two.\nOutro three."
        assertTrue(PdfSpeechText.clean(middle, repeated).contains("MOBY DICK 9"))
    }

    @Test fun `needs a few pages before calling anything a header`() {
        assertTrue(PdfSpeechText.repeatedLines(listOf("Title\nbody", "Title\nbody")).isEmpty())
        assertTrue(PdfSpeechText.repeatedLines(emptyList()).isEmpty())
    }

    @Test fun `a page with nothing speakable is empty`() {
        assertEquals("", PdfSpeechText.clean(""))
        assertEquals("", PdfSpeechText.clean("  \n12\n• •\n"))
    }
}
