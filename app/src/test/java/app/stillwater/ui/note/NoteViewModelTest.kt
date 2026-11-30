package app.stillwater.ui.note

import app.stillwater.versions.NoteVersions
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class NoteViewModelTest {
    private class FakeNotes(override val writable: Boolean = true) : NoteVersions {
        val texts = LinkedHashMap<String, String>()
        val nodes = MutableStateFlow<List<VersionNode>>(emptyList())
        val parents = HashMap<String, VersionRef?>()
        private var clock = 10L
        override fun observe(fileId: String) = nodes.map { it }
        override suspend fun read(node: VersionNode) = texts.getValue(node.id)
        override fun file(node: VersionNode): File? = null
        override suspend fun save(fileId: String, parent: VersionRef?, text: String, name: String?): String {
            val id = "v${texts.size + 1}"
            texts[id] = text
            parents[id] = parent
            nodes.value = nodes.value + node(id, clock++, name, parent)
            return id
        }
        fun node(id: String, at: Long, name: String? = null, parent: VersionRef? = null, available: Boolean = true) =
            VersionNode(id, parent, name, "Phone", at, available = available, local = true)
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(notes: FakeNotes, original: String = "# Original", truncated: Boolean = false) =
        NoteViewModel("note", notes) { NoteText(original, truncated) }

    @Test fun `opens the newest version by default and the original on request`() = runTest {
        val notes = FakeNotes()
        notes.texts["old"] = "old text"; notes.texts["new"] = "new text"
        notes.nodes.value = listOf(notes.node("old", 1), notes.node("new", 2))
        val vm = vm(notes)
        assertEquals("new", vm.selected.value?.id)
        assertEquals(NoteState.Ready("new text", truncated = false), vm.state.value)
        vm.select(null)
        assertNull(vm.selected.value)
        assertEquals(NoteState.Ready("# Original", truncated = false), vm.state.value)
    }

    @Test fun `saving an edit makes a new version on top of the one shown, leaving it unchanged`() = runTest {
        val notes = FakeNotes()
        val vm = vm(notes)
        assertTrue(vm.canEdit.value)
        vm.startEditing()
        assertEquals("# Original", vm.draft.value)
        vm.updateDraft("# Original\n- more")
        assertTrue(vm.hasChanges.value)
        vm.save("Draft one")
        assertFalse(vm.editing.value)
        assertEquals("v1", vm.selected.value?.id)
        assertNull(notes.parents["v1"])
        assertEquals("# Original\n- more", notes.texts["v1"])

        vm.startEditing(); vm.updateDraft("second"); vm.save(null)
        assertEquals(VersionRef.Local("v1"), notes.parents["v2"])
        assertEquals("v2", vm.selected.value?.id)
        assertEquals(NoteState.Ready("second", truncated = false), vm.state.value)
    }

    @Test fun `an unchanged edit saves nothing and discard drops the draft`() = runTest {
        val notes = FakeNotes()
        val vm = vm(notes)
        vm.startEditing()
        assertFalse(vm.hasChanges.value)
        vm.save(null)
        assertTrue(notes.texts.isEmpty())
        vm.startEditing(); vm.updateDraft("changed"); vm.discard()
        assertFalse(vm.editing.value)
        assertEquals(NoteState.Ready("# Original", truncated = false), vm.state.value)
    }

    @Test fun `another device's note and a cut-off large file can't be edited`() = runTest {
        assertFalse(vm(FakeNotes(writable = false)).canEdit.value)
        assertFalse(vm(FakeNotes(), truncated = true).canEdit.value)
    }

    @Test fun `an unavailable newest version isn't chosen`() = runTest {
        val notes = FakeNotes()
        notes.texts["here"] = "here"
        notes.nodes.value = listOf(notes.node("here", 1), notes.node("offline", 5, available = false))
        assertEquals("here", vm(notes).selected.value?.id)
    }

    @Test fun `reading stops at the size limit and says so`() {
        val small = NoteText.read(ByteArrayInputStream("héllo".toByteArray()), limit = 64)
        assertEquals(NoteText("héllo", truncated = false), small)
        val big = NoteText.read(ByteArrayInputStream(ByteArray(100) { 'a'.code.toByte() }), limit = 10)
        assertEquals(NoteText("a".repeat(10), truncated = true), big)
    }
}
