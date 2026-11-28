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

    @Test fun `navigation stays on the allowed host, gates any other host, and blocks other schemes`() {
        assertEquals(Navigation.Allow, PageModel.navigation("https://Example.com/a?b", "example.com"))
        assertEquals(Navigation.Gate("bank.example"), PageModel.navigation("https://bank.example/login", "example.com"))
        // A form post to a second host is a main-frame request like any other: it is gated, not sent.
        assertEquals(Navigation.Gate("never.example"), PageModel.navigation("http://never.example:8080/submit", "example.com"))
        assertEquals(Navigation.Gate("example.com"), PageModel.navigation("https://example.com/", null))
        assertEquals(Navigation.Block, PageModel.navigation("javascript:alert(1)", "example.com"))
        assertEquals(Navigation.Block, PageModel.navigation("file:///sdcard/x", "example.com"))
        assertEquals(Navigation.Block, PageModel.navigation("intent://x#Intent;end", "example.com"))
        assertEquals(Navigation.Block, PageModel.navigation("about:blank", "example.com"))
    }

    @Test fun `page state takes url and title from the view, not the page`() {
        val state = PageModel.pageState("https://evil.example/", "Shop", emptyList(), listOf(element(1)), "https://evil.example/f.zip")
        assertEquals("https://evil.example/", state.url)
        assertEquals("Shop", state.title)
        assertFalse(state.challenge)
        assertEquals("https://evil.example/f.zip", state.download)
        // A page that hides its challenge frames is still caught by the WebView's own url or title.
        assertTrue(PageModel.pageState("https://challenges.cloudflare.com/x", "", emptyList(), emptyList(), null).challenge)
        assertTrue(PageModel.pageState("https://example.com/", "Just a moment...", emptyList(), emptyList(), null).challenge)
    }

    @Test fun `while the owner drives, every http page goes through untouched`() {
        // A login on www.example.com posting to login.example.com, or a bank's 3-D Secure page.
        assertEquals(Navigation.Allow, PageModel.navigation("https://login.example.com/session", "www.example.com", ownerInControl = true))
        assertEquals(Navigation.Allow, PageModel.navigation("https://3ds.bank.example/acs", "shop.example", ownerInControl = true))
        assertEquals(Navigation.Block, PageModel.navigation("javascript:alert(1)", "shop.example", ownerInControl = true))
        assertEquals(Navigation.Gate("login.example.com"), PageModel.navigation("https://login.example.com/session", "www.example.com", ownerInControl = false))
    }

    @Test fun `assistant form posts stop before loading even on the current host`() {
        val form = "https://login.example.com/session"
        assertEquals(Navigation.OwnerRequired, PageModel.navigation(form, "shop.example.com", method = "POST"))
        // A same-host POST can redirect without changing its method, skipping WebView's URL callback.
        assertEquals(Navigation.OwnerRequired, PageModel.navigation(form, "login.example.com", method = "POST"))
        assertEquals(Navigation.Allow, PageModel.navigation(form, "shop.example.com", ownerInControl = true, method = "POST"))
    }

    @Test fun `acting needs a current element the assistant may use`() {
        val elements = listOf(element(1, "link", "Home"), element(2, type = "password"), element(3, autocomplete = "cc-csc"))
        assertEquals(1, PageModel.actionTarget(elements, 1).id)
        assertEquals("That element is gone — call browser_elements again",
            runCatching { PageModel.actionTarget(elements, 9) }.exceptionOrNull()?.message)
        for (id in listOf(2, 3)) {
            assertEquals(PageModel.NEEDS_OWNER, runCatching { PageModel.actionTarget(elements, id) }.exceptionOrNull()?.message)
        }
        assertEquals("This needs you — tap Take over.", PageModel.NEEDS_OWNER)
    }
}
