package app.stillwater.versions

import org.junit.Assert.assertEquals
import org.junit.Test

class JumpLinksTest {
    private fun link(id: String) = JumpLink(id, JumpKind.REPEAT, JumpSpot(3, 0.5f, 0.8f), JumpSpot(1, 0.1f, 0.2f))
    private fun node(id: String, parent: VersionRef? = null) = VersionNode(id, parent, null, "Phone", 1, available = true, local = true)

    private val a = node("a")
    private val b = node("b", VersionRef.Local("a"))
    private val c = node("c", VersionRef.Local("a"))
    private val all = listOf(a, b, c)

    @Test fun `a version uses its nearest ancestor's links until it has its own`() {
        val sets = mapOf(JumpLinks.ORIGINAL to listOf(link("o")), "b" to listOf(link("b")))
        assertEquals(listOf(link("o")), JumpLinks.of(null, all, sets))
        assertEquals(listOf(link("o")), JumpLinks.of(a, all, sets))
        assertEquals(listOf(link("b")), JumpLinks.of(b, all, sets))
        assertEquals(listOf(link("o")), JumpLinks.of(c, all, sets))
        assertEquals("all removed is not the same as none of its own", emptyList<JumpLink>(), JumpLinks.of(b, all, sets + ("b" to emptyList())))
    }

    @Test fun `changing one branch leaves the others and later versions alone`() {
        val sets = mapOf("a" to listOf(link("x")))
        val onB = sets + JumpLinks.edited(b, all, sets, listOf(link("y")))
        assertEquals(listOf(link("y")), JumpLinks.of(b, all, onB))
        assertEquals(listOf(link("x")), JumpLinks.of(a, all, onB))
        assertEquals(listOf(link("x")), JumpLinks.of(c, all, onB))

        val onA = onB + JumpLinks.edited(a, all, onB, emptyList())
        assertEquals(emptyList<JumpLink>(), JumpLinks.of(a, all, onA))
        assertEquals(listOf(link("y")), JumpLinks.of(b, all, onA))
        assertEquals(listOf(link("x")), JumpLinks.of(c, all, onA))
    }

    @Test fun `an unknown parent or a loop of parents ends the search`() {
        val orphan = node("orphan", VersionRef.Remote("peer", "gone"))
        assertEquals(emptyList<JumpLink>(), JumpLinks.of(orphan, listOf(orphan), mapOf(JumpLinks.ORIGINAL to listOf(link("o")))))
        val p = node("p", VersionRef.Local("q"))
        val q = node("q", VersionRef.Local("p"))
        assertEquals(emptyList<JumpLink>(), JumpLinks.of(p, listOf(p, q), emptyMap()))
    }

    @Test fun `links survive being stored, and bad data is no links`() {
        val links = JumpKind.entries.map { link(it.name).copy(kind = it) }
        assertEquals(links, JumpLinks.decode(JumpLinks.encode(links)))
        assertEquals(emptyList<JumpLink>(), JumpLinks.decode("[{\"kind\":\"SOMETHING_NEW\"}]"))
        assertEquals(emptyList<JumpLink>(), JumpLinks.decode("not json"))
    }
}
