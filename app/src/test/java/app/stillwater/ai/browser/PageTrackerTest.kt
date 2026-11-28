package app.stillwater.ai.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTrackerTest {
    private val home = PageElement(1, "link", "Home")
    private fun seen(url: String) = PageState(url, "Title", listOf(home), challenge = false)

    @Test fun `a new navigation leaves nothing to act on until the page is read again`() {
        val tracker = PageTracker()
        tracker.committed("https://h.example/")
        tracker.accept(tracker.token(), seen("https://h.example/"))
        assertTrue(tracker.state.value!!.ready)

        // The owner taps through to another host and hands back before it finished loading.
        tracker.started("https://n.example/")
        val pending = tracker.state.value!!
        assertEquals("https://n.example/", pending.url)
        assertTrue(pending.elements.isEmpty())
        assertFalse(pending.ready)
        assertEquals("That element is gone — call browser_elements again",
            runCatching { PageModel.actionTarget(pending.elements, 1) }.exceptionOrNull()?.message)
        assertEquals("The page changed — call browser_elements again", runCatching { tracker.requireReady() }.exceptionOrNull()?.message)
    }

    @Test fun `the current host is the committed page's`() {
        val tracker = PageTracker()
        assertNull(tracker.currentHost)
        tracker.committed("https://H.example/a")
        assertEquals("h.example", tracker.currentHost)
        tracker.started("https://n.example/")  // not committed yet
        assertEquals("h.example", tracker.currentHost)
        tracker.committed("https://n.example/")
        assertEquals("n.example", tracker.currentHost)
    }

    @Test fun `a read that straddles a commit is thrown away`() {
        val tracker = PageTracker()
        tracker.committed("https://h.example/")
        val token = tracker.token()
        tracker.committed("https://n.example/")
        val result = tracker.accept(token, seen("https://h.example/"))
        assertFalse(result!!.ready)
        assertEquals("https://n.example/", result.url)
        assertSame(result, tracker.state.value)
        assertEquals(PageModel.PAGE_CHANGED, runCatching { tracker.requireReady() }.exceptionOrNull()?.message)

        val fresh = tracker.accept(tracker.token(), seen("https://n.example/"))
        assertTrue(fresh!!.ready)
        assertSame(fresh, tracker.requireReady())
    }

    @Test fun `reused element numbers have a different identity in a new document even on the same host`() {
        val tracker = PageTracker()
        tracker.committed("https://h.example/first")
        val first = tracker.documentKey
        tracker.accept(tracker.token(), seen("https://h.example/first"))
        assertEquals(first, tracker.documentKey)
        tracker.committed("https://h.example/second")
        assertNotEquals(first, tracker.documentKey)
        assertFalse(tracker.state.value!!.ready)
    }

    @Test fun `nothing is open before the first page`() {
        assertEquals(PageModel.PAGE_CHANGED, runCatching { PageTracker().requireReady() }.exceptionOrNull()?.message)
    }

    @Test fun `after the renderer dies nothing brings the old page back`() {
        val tracker = PageTracker()
        tracker.committed("https://h.example/")
        val token = tracker.token()
        tracker.stop()
        assertNull(tracker.state.value)
        assertNull(tracker.accept(token, seen("https://h.example/")))
        tracker.started("https://n.example/")
        tracker.committed("https://n.example/")
        assertNull(tracker.state.value)
    }

    @Test fun `a navigation the owner started stays theirs until it finishes`() {
        val tracker = PageTracker()
        assertFalse(tracker.ownerDriving(ownerInControl = false))
        // The owner submits a login form, then hands back while the post is in flight.
        assertTrue(tracker.ownerDriving(ownerInControl = true))
        tracker.started("https://login.example/", owner = true)
        assertTrue(tracker.ownerDriving(ownerInControl = false))
        tracker.navigationFinished()
        assertFalse(tracker.ownerDriving(ownerInControl = false))
    }

    @Test fun `the assistant acting ends the owner's claim on a navigation`() {
        val tracker = PageTracker()
        tracker.started("https://login.example/", owner = true)
        tracker.assistantActing()
        assertFalse(tracker.ownerDriving(ownerInControl = false))
    }
    @Test fun `an owner attempt that never starts does not exempt later hops`() {
        val tracker = PageTracker()
        assertTrue(tracker.ownerDriving(ownerInControl = true))
        assertFalse(tracker.ownerDriving(ownerInControl = false))
    }

    @Test fun `a background snapshot never authorizes a reused element number`() {
        val tracker = PageTracker()
        tracker.committed("https://h.example/")
        tracker.accept(tracker.token(), seen("https://h.example/"))
        tracker.started("https://n.example/")
        tracker.committed("https://n.example/")
        tracker.accept(tracker.token(), seen("https://n.example/"), seenByAssistant = false)
        assertFalse(tracker.state.value!!.ready)
        assertTrue(tracker.state.value!!.elements.isEmpty())
        assertTrue(tracker.accept(tracker.token(), seen("https://n.example/"))!!.ready)
    }
}
