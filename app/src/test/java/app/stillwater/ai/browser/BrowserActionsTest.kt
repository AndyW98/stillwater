package app.stillwater.ai.browser

import app.stillwater.ai.data.AiTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserActionsTest {
    private val page = FakePage()
    private val session = BrowserSession(object : WebProfiles {
        override fun supported() = true
        override fun create(name: String) = Unit
        override fun delete(name: String) = Unit
        override fun names() = emptyList<String>()
    }) { page }
    private var revealed = 0
    private var canReveal = true
    private val actions = BrowserActions(session, { host ->
        when (host) {
            "blocked.example" -> AiTier.NEVER
            "ask.example" -> AiTier.ASK
            else -> AiTier.ALLOW
        }
    }, onBrowserUsed = {
        revealed++
        canReveal
    }).actions.associateBy { it.id }

    private fun tool(id: String) = actions.getValue("browser_$id")

    @Test fun `all eight browser tools return untrusted results and reveal the browser`() = runTest {
        session.start()
        val args = mapOf(
            "open" to """{"url":"https://example.com/"}""",
            "navigate" to """{"direction":"back"}""",
            "read" to """{"find":"manual"}""",
            "elements" to "{}",
            "click" to """{"element":1}""",
            "type" to """{"element":1,"text":"rain  today","submit":true}""",
            "scroll" to """{"direction":"down"}""",
            "screenshot" to "{}",
        )
        assertEquals(args.keys.map { "browser_$it" }.toSet(), actions.keys)
        args.forEach { (id, json) ->
            val result = tool(id).runBrowser(json, "example.com")
            assertEquals(PageModel.UNTRUSTED_HEADER, result.text.lineSequence().first())
            if (id == "screenshot") {
                assertArrayEquals(byteArrayOf(1, 2, 3), result.image)
                assertTrue(result.text.endsWith("[screenshot attached]"))
            }
        }
        assertEquals(8, revealed)
        assertEquals("rain  today", page.typed)
    }

    @Test fun `hosts normalize and invalid or malformed open arguments have no host`() {
        assertEquals("example.com", tool("open").hostFor("""{"url":"https://EXAMPLE.com./doc"}""", "other.example"))
        assertEquals("example.com", tool("click").hostFor("""{"element":1}""", "EXAMPLE.com."))
        assertNull(tool("open").hostFor("""{"url":"file:///secret"}""", "example.com"))
        assertNull(tool("open").hostFor("""{"url":[]}""", "example.com"))
        assertNull(tool("read").hostFor("""[]""", "example.com"))
    }

    @Test fun `a gated link reports blocked or awaiting the destination approval`() = runTest {
        session.start()
        page.redirect = "blocked.example"
        val args = """{"element":1}"""
        assertTrue(tool("click").run(args).endsWith("Not allowed on blocked.example"))
        assertEquals("example.com", page.currentHost())
        page.redirect = "ask.example"
        assertTrue(tool("click").run(args).contains("The page wants to go to ask.example — waiting for approval"))
        assertEquals("example.com", page.currentHost())
    }

    @Test fun `owner control robot checks restricted fields and stale numbers refuse interaction`() = runTest {
        session.start()
        val click = tool("click")
        val args = """{"element":1}"""
        session.ownerInControl.value = true
        assertTrue(click.run(args).endsWith("The owner is using the browser."))
        session.ownerInControl.value = false
        page.state.value = page.state.value.copy(challenge = true)
        assertTrue(click.run(args).endsWith(PageModel.ROBOT_CHECK))
        page.state.value = page.state.value.copy(challenge = false, elements = listOf(PageElement(1, "field", "Sign in", "password")))
        assertTrue(tool("type").run("""{"element":1,"text":"secret"}""").endsWith(PageModel.NEEDS_OWNER))
        assertTrue(click.run("""{"element":2}""").endsWith(StaleElementException().message!!))
        assertNull(page.typed)
        assertEquals(0, page.clicks)
    }

    @Test fun `downloads receive the queue hint and hidden pages cannot be driven`() = runTest {
        session.start()
        page.state.value = page.state.value.copy(download = "https://example.com/music.zip")
        assertTrue(tool("click").run("""{"element":1}""").contains("This link is a download: use queue_download"))
        canReveal = false
        assertTrue(tool("open").run("""{"url":"https://other.example/"}""").contains("visible"))
        assertEquals("example.com", page.currentHost())
        assertTrue(tool("open").run("""{"url":"file:///secret"}""").contains("Only http and https"))
    }

    private class FakePage : BrowserPage {
        override val state = MutableStateFlow(PageState("https://example.com/", "Page", listOf(PageElement(1, "field", "Search")), false))
        override var navigationGate: suspend (String) -> AiTier = { AiTier.NEVER }
        override var onStopped: () -> Unit = {}
        override var ownerInControl: () -> Boolean = { false }
        var clicks = 0
        var typed: String? = null
        var redirect: String? = null
        override fun currentHost() = SiteRules.normalizeHost(state.value.url)
        override suspend fun open(url: String) = state.value.copy(url = url).also { state.value = it }
        override suspend fun navigate(direction: String) = state.value
        override suspend fun elements() = state.value
        override suspend fun readText(find: String?) = "Page text including $find"
        override suspend fun click(id: Int): PageState {
            clicks++
            val host = redirect ?: return state.value
            val url = "https://$host/"
            val notice = PageModel.navigationNotice(url, host, navigationGate(host))
            return if (notice == null) open(url) else state.value.copy(notice = notice)
        }
        override suspend fun type(id: Int, text: String, submit: Boolean): PageState {
            typed = text
            return state.value
        }
        override suspend fun scroll(up: Boolean) = state.value
        override suspend fun screenshot() = byteArrayOf(1, 2, 3)
        override fun destroy() = Unit
    }
}
