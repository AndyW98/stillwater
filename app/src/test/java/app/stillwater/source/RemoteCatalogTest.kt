package app.stillwater.source

import app.stillwater.core.model.FileKind
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteCatalogTest {
    private fun parse(json: String) = PeerProtocol.json.decodeFromString(LibraryDto.serializer(), json)

    @Test fun `the catalog is read from files`() {
        val dto = parse(
            """
            {"installId":"b","folders":[],
             "files":[{"id":"v1","title":"Beach","kind":"VIDEO","durationMs":1000,"subtitles":["en"]},
                      {"id":"p1","title":"Score","kind":"PDF","pageCount":7},
                      {"id":"o1","title":"Notes","kind":"OTHER"},
                      {"id":"a1","title":"Book","kind":"AUDIOBOOK"}]}
            """.trimIndent(),
        )
        val c = dto.toCatalog("b", now = 1)
        assertEquals(
            listOf("v1" to FileKind.VIDEO, "p1" to FileKind.PDF, "o1" to FileKind.OTHER, "a1" to FileKind.OTHER),
            c.files.map { it.remoteId to it.kind },
        )
        assertEquals(listOf("v1"), c.videoDetails.map { it.remoteId })
        assertEquals("en", c.videoDetails.single().subtitleLangs)
        assertEquals(listOf("p1" to 7), c.pdfDetails.map { it.remoteId to it.pageCount })
    }

    @Test fun `a version catalog preserves both the content hash and the remote parent`() {
        val hash = "a".repeat(64)
        val dto = parse("""{"installId":"b","folders":[],"files":[{
            "id":"score","title":"Score","kind":"PDF","sha256":"$hash","versions":[{
            "id":"child","parentId":"base","parentPeerId":"a","name":"Rehearsal","deviceName":"Tablet",
            "createdAt":7,"kind":"PDF_INK"}]}]}""")
        val encoded = PeerProtocol.json.encodeToString(LibraryDto.serializer(), dto)
        org.junit.Assert.assertTrue(encoded.contains(hash))
        org.junit.Assert.assertTrue(encoded.contains("Rehearsal"))
        val roundTrip = parse(encoded)
        assertEquals(dto, roundTrip)
    }

    @Test fun `Markdown notes and their text versions come through, unknown version kinds don't`() {
        val c = parse("""{"installId":"b","folders":[],"files":[{
            "id":"todo","title":"Todo","kind":"MARKDOWN","versions":[
            {"id":"v1","deviceName":"Tablet","createdAt":7,"kind":"MARKDOWN_TEXT"},
            {"id":"v2","deviceName":"Tablet","createdAt":8,"kind":"SOMETHING_NEW"}]}]}""").toCatalog("b", 0)
        assertEquals(FileKind.MARKDOWN, c.files.single().kind)
        assertEquals(listOf("v1"), c.versions.map { it.versionId })
    }

    @Test fun `MIDI files come through as MIDI`() {
        val c = parse("""{"installId":"b","folders":[],"files":[{"id":"w","title":"Waltz","kind":"MIDI"}]}""").toCatalog("b", 1)
        assertEquals(FileKind.MIDI, c.files.single().kind)
    }

    @Test fun `a peer with an empty catalog reads as empty`() {
        val c = parse("""{"installId":"b","folders":[],"files":[]}""").toCatalog("b", 0)
        assertEquals(emptyList<Any>(), c.files)
    }
}
