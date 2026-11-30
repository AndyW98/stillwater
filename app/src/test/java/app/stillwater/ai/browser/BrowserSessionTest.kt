package app.stillwater.ai.browser

import app.stillwater.ai.data.AiTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSessionTest {
    private class FakeProfiles(var isSupported: Boolean = true, vararg existing: String) : WebProfiles {
        val profiles = existing.toMutableList()
        override fun supported() = isSupported
        override fun create(name: String) { profiles += name }
        var failDelete = false
        override fun delete(name: String) {
            check(!failDelete) { "Profile still shutting down" }
            profiles -= name
        }
        override fun names() = profiles.toList()
    }

    private class FakePage(val profile: String) : BrowserPage {
        var destroyed = false
        override val state: StateFlow<PageState?> = MutableStateFlow(null)
        override var navigationGate: suspend (String) -> AiTier = { AiTier.NEVER }
        override var onStopped: () -> Unit = {}
        override var ownerInControl: () -> Boolean = { false }
        override fun currentHost(): String? = null
        override suspend fun elements() = error("unused")
        override suspend fun open(url: String) = error("unused")
        override suspend fun navigate(direction: String) = error("unused")
        override suspend fun readText(find: String?) = error("unused")
        override suspend fun click(id: Int) = error("unused")
        override suspend fun type(id: Int, text: String, submit: Boolean) = error("unused")
        override suspend fun scroll(up: Boolean) = error("unused")
        override suspend fun screenshot(): ByteArray? = null
        override fun destroy() { destroyed = true }
        val ownerOpened = mutableListOf<String>()
        override fun ownerOpen(url: String) { if (ownerInControl()) ownerOpened += url }
    }

    private val pages = mutableListOf<FakePage>()
    private fun session(profiles: WebProfiles) = BrowserSession(profiles) { FakePage(it).also(pages::add) }

    @Test fun `a session runs in its own fresh profile that is deleted when it ends`() {
        val profiles = FakeProfiles()
        val session = session(profiles)
        val page = session.start()!!
        val name = profiles.profiles.single()
        assertTrue(name.matches(Regex("assistant-[0-9a-f-]{36}")))
        assertEquals(name, pages.single().profile)
        assertSame(page, session.active.value)
        assertSame(page, session.start())  // one session at a time
        assertEquals(1, pages.size)

        session.ownerInControl.value = true
        session.end()
        assertTrue(pages.single().destroyed)
        assertTrue(profiles.profiles.isEmpty())
        assertNull(session.active.value)
        assertFalse(session.ownerInControl.value)
    }

    @Test fun `every session gets a different profile`() {
        val profiles = FakeProfiles()
        val session = session(profiles)
        session.start(); val first = profiles.profiles.single(); session.end()
        session.start(); val second = profiles.profiles.single()
        assertTrue(first != second)
    }

    @Test fun `leftover assistant profiles are swept, others kept`() {
        val profiles = FakeProfiles(true, "assistant-1", "assistant-2", "other", "Default")
        session(profiles).sweepLeftovers()
        assertEquals(listOf("other", "Default"), profiles.profiles)
    }

    @Test fun `sweeping keeps the running session's profile`() {
        val profiles = FakeProfiles(true, "assistant-old")
        val session = session(profiles)
        session.start()
        session.sweepLeftovers()
        assertEquals(1, profiles.profiles.size)
        assertTrue(profiles.profiles.single() != "assistant-old")
    }

    @Test fun `a later session retries deleting a profile left by a failed shutdown`() {
        val profiles = FakeProfiles()
        val session = session(profiles)
        session.start()
        val old = profiles.profiles.single()
        profiles.failDelete = true
        session.end()
        profiles.failDelete = false
        session.start()
        assertEquals(1, profiles.profiles.size)
        assertFalse(old in profiles.profiles)
    }

    @Test fun `without multi-profile support there is no browser`() {
        val profiles = FakeProfiles(false, "assistant-1")
        val session = session(profiles)
        assertNull(session.start())
        assertNull(session.active.value)
        assertTrue(pages.isEmpty())
        assertEquals(listOf("assistant-1"), profiles.profiles)
        session.sweepLeftovers()  // nothing to touch without the feature
        session.end()
        assertEquals(listOf("assistant-1"), profiles.profiles)
    }

    @Test fun `a stale element says how to recover`() {
        assertEquals("That element is gone — call browser_elements again", StaleElementException().message)
    }

    @Test fun `a page that stops ends its session`() {
        val profiles = FakeProfiles()
        val session = session(profiles)
        session.start()
        pages.single().onStopped()
        assertNull(session.active.value)
        assertTrue(pages.single().destroyed)
        assertTrue(profiles.profiles.isEmpty())
    }

    @Test fun `the page always sees whether the owner has taken over`() {
        val session = session(FakeProfiles())
        session.start()
        val page = pages.single()
        assertFalse(page.ownerInControl())
        session.ownerInControl.value = true
        assertTrue(page.ownerInControl())
        session.ownerInControl.value = false
        assertFalse(page.ownerInControl())
    }

    @Test fun `the owner's new session starts at the home page under their control`() {
        val session = session(FakeProfiles())
        val page = session.startForOwner("https://www.google.com/")
        assertSame(pages.single(), page)
        assertTrue(session.ownerInControl.value)
        assertEquals(listOf("https://www.google.com/"), pages.single().ownerOpened)
        session.startForOwner("https://www.google.com/")
        assertEquals("a running session keeps its page", 1, pages.single().ownerOpened.size)
    }
}
