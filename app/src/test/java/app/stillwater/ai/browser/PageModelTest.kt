package app.stillwater.ai.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageModelTest {
    private fun element(id: Int, role: String = "field", label: String = "x", type: String? = null, autocomplete: String? = null) =
        PageElement(id, role, label, type, autocomplete)

    @Test fun `elements are listed one per line with number, role and label`() {
        val text = PageModel.formatElements(listOf(element(12, "link", "Downloads"), element(4, "field", "  Search\n the  site ")))
        assertEquals("#12 link \"Downloads\"\n#4 field \"Search the site\"", text)
    }

    @Test fun `the element list stops at 150 and says how many are left`() {
        val lines = PageModel.formatElements((1..160).map { element(it, "link", "L$it") }).lines()
        assertEquals(151, lines.size)
        assertEquals("#150 link \"L150\"", lines[149])
        assertEquals("… and 10 more (scroll to see them)", lines[150])
    }

    @Test fun `passwords, payment fields and file inputs need the owner`() {
        assertTrue(PageModel.needsOwner(element(1, type = "password")))
        assertTrue(PageModel.needsOwner(element(1, type = "PASSWORD")))
        assertTrue(PageModel.needsOwner(element(1, type = "text", autocomplete = "cc-number")))
        assertTrue(PageModel.needsOwner(element(1, type = "text", autocomplete = "billing cc-exp")))
        assertTrue(PageModel.needsOwner(element(1, role = "button", type = "file")))
        assertFalse(PageModel.needsOwner(element(1, type = "search", autocomplete = "off")))
        assertFalse(PageModel.needsOwner(element(1, role = "link")))
    }

    @Test fun `robot checks are recognised from frames and titles`() {
        assertTrue(PageModel.isChallenge("Shop", listOf("https://www.google.com/recaptcha/api2/anchor?k=1")))
        assertTrue(PageModel.isChallenge("Shop", listOf("https://www.recaptcha.net/recaptcha/api2/anchor")))
        assertTrue(PageModel.isChallenge("Shop", listOf("https://newassets.hcaptcha.com/captcha/v1/x")))
        assertTrue(PageModel.isChallenge("", listOf("https://challenges.cloudflare.com/cdn-cgi/challenge-platform/x")))
        assertTrue(PageModel.isChallenge("Just a moment...", emptyList()))
        assertTrue(PageModel.isChallenge("Just a moment…", emptyList()))
        assertFalse(PageModel.isChallenge("Downloads", listOf("https://www.youtube.com/embed/x", "about:blank")))
        assertFalse(PageModel.isChallenge("Shop", listOf("https://google.com.evil.example/recaptcha/")))
    }

    @Test fun `page text is capped, or narrowed to the passages around the search`() {
        assertEquals("short", PageModel.excerpt("short", null))
        val long = "a".repeat(13_000)
        assertEquals(12_000 + 1, PageModel.excerpt(long, null).length)
        val text = "x".repeat(1_000) + " the Release notes " + "y".repeat(1_000) + " more release notes " + "z".repeat(1_000)
        val found = PageModel.excerpt(text, "RELEASE")
        assertTrue(found.contains("the Release notes"))
        assertTrue(found.contains("more release notes"))
        assertTrue(found.length < 1_600)
        assertEquals("No match for \"missing\" on this page.", PageModel.excerpt(text, "missing"))
    }
}
