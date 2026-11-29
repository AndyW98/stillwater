package app.stillwater.versions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VersionTreeTest {
    private fun node(id: String, parent: VersionRef? = null, at: Long = 0, available: Boolean = true, local: Boolean = true) =
        VersionNode(id, parent, null, "Phone", at, available, local)

    @Test fun `newest picks the latest createdAt`() {
        val nodes = listOf(node("a", at = 1), node("b", at = 3), node("c", at = 2))
        assertEquals("b", VersionTree.newest(nodes)?.id)
    }

    @Test fun `newest breaks a tie by the larger id`() {
        val nodes = listOf(node("a", at = 5), node("c", at = 5), node("b", at = 5))
        assertEquals("c", VersionTree.newest(nodes)?.id)
    }

    @Test fun `newest of nothing is null`() = assertNull(VersionTree.newest(emptyList()))

    @Test fun `newest skips cached versions from devices that are offline`() {
        val local = node("local", at = 1)
        val online = node("online", at = 2, local = false)
        val offline = node("offline", at = 3, available = false, local = false)
        assertEquals("online", VersionTree.newest(listOf(local, online, offline))?.id)
        assertNull(VersionTree.newest(listOf(offline)))
    }

    @Test fun `chain returns ancestors root first`() {
        val a = node("a")
        val b = node("b", VersionRef.Local("a"))
        val c = node("c", VersionRef.Local("b"))
        assertEquals(listOf("a", "b", "c"), VersionTree.chain(c, listOf(c, a, b))?.map { it.id })
        assertEquals(listOf("a"), VersionTree.chain(a, listOf(a))?.map { it.id })
    }

    @Test fun `chain is null when an ancestor is unavailable`() {
        val a = node("a", available = false, local = false)
        val b = node("b", VersionRef.Remote("peer", "a"), local = false)
        val c = node("c", VersionRef.Remote("peer", "b"), local = false)
        assertNull(VersionTree.chain(c, listOf(a, b, c)))
    }

    @Test fun `chain is null when an ancestor is missing`() {
        val c = node("c", VersionRef.Local("gone"))
        assertNull(VersionTree.chain(c, listOf(c)))
    }

    @Test fun `chain follows a remote parent`() {
        val a = node("a", local = false)
        val b = node("b", VersionRef.Remote("peer", "a"))
        assertEquals(listOf("a", "b"), VersionTree.chain(b, listOf(a, b))?.map { it.id })
    }

    @Test fun `chain stops on a cycle`() {
        val a = node("a", VersionRef.Local("b"))
        val b = node("b", VersionRef.Local("a"))
        assertNull(VersionTree.chain(a, listOf(a, b)))
    }

    @Test fun `indented lists parents before children with depth`() {
        val a = node("a", at = 1)
        val b = node("b", VersionRef.Local("a"), at = 2)
        val c = node("c", VersionRef.Local("b"), at = 3)
        val d = node("d", VersionRef.Local("a"), at = 4)
        val e = node("e", at = 5)
        val out = VersionTree.indented(listOf(e, d, c, b, a)).map { it.first.id to it.second }
        assertEquals(listOf("a" to 0, "b" to 1, "c" to 2, "d" to 1, "e" to 0), out)
    }

    @Test fun `indented keeps a version whose parent is unknown at the top`() {
        val x = node("x", VersionRef.Local("gone"))
        assertEquals(listOf("x" to 0), VersionTree.indented(listOf(x)).map { it.first.id to it.second })
    }

    @Test fun `blocker is the first unavailable version up the chain`() {
        val a = node("a", available = false, local = false)
        val b = node("b", VersionRef.Remote("p", "a"))
        val c = node("c", VersionRef.Local("b"))
        assertEquals("a", VersionTree.blocker(c, listOf(a, b, c))?.id)
        assertNull(VersionTree.blocker(b, listOf(b))) // the missing base isn't known here
        assertNull(VersionTree.blocker(node("x"), listOf(node("x"))))
    }

    @Test fun `a node refers to itself locally or on its device`() {
        assertEquals(VersionRef.Local("a"), node("a").ref)
        assertEquals(VersionRef.Remote("peer", "a"), node("a").copy(peerId = "peer").ref)
    }
}
