package app.stillwater.ai.agent

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.Provenance
import app.stillwater.source.FileCard
import app.stillwater.source.FileDetail
import app.stillwater.source.SourceId
import org.junit.Assert.*
import org.junit.Test

class AiContextTest {
    @Test fun `local video includes duration folder and tags`() {
        val note = AiContext.describe(file(FileKind.VIDEO, SourceId.ThisDevice, duration = 60_000), listOf("Trips"), "This device")
        listOf("Sample", "VIDEO", "60 seconds", "Family", "Trips", "This device").forEach { assertTrue(note, it in note) }
    }

    @Test fun `peer PDF includes page count and catalog device name`() {
        val note = AiContext.describe(file(FileKind.PDF, SourceId.Peer("tablet"), pages = 12), emptyList(), "Tablet")
        listOf("Sample", "PDF", "12 pages", "Family", "Tablet").forEach { assertTrue(note, it in note) }
    }

    @Test fun `untagged other file omits unrelated metadata`() {
        val note = AiContext.describe(file(FileKind.OTHER, SourceId.ThisDevice), emptyList(), "This device")
        assertTrue("OTHER" in note)
        assertFalse("Tags" in note)
        assertFalse("seconds" in note)
        assertFalse("pages" in note)
        assertEquals("", AiContext.describe(null, emptyList(), "This device"))
    }

    @Test fun `instructions are ordered and empty parts are omitted`() {
        val message = AiContext.systemMessage("Built in", "Global", "Per chat")
        assertTrue(message.indexOf("Built in") < message.indexOf("Global"))
        assertTrue(message.indexOf("Global") < message.indexOf("Per chat"))
        assertTrue(message.contains("precedence"))
        assertEquals("Built in", AiContext.systemMessage("Built in", " ", null))
    }

    private fun file(kind: FileKind, source: SourceId, duration: Long? = null, pages: Int? = null): FileDetail {
        val card = FileCard(source, "id", "Sample", kind, duration, null, pageCount = pages)
        return FileDetail(card, Provenance.PEER, 1, "Family", "https://private-source", null, null, null, null)
    }
}
