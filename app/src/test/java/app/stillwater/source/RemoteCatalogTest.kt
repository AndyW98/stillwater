package app.stillwater.source

import app.stillwater.core.model.FileKind
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteCatalogTest {
    private fun parse(json: String) = PeerProtocol.json.decodeFromString(LibraryDto.serializer(), json)

    /** What a peer from before the typed catalog serves at /api/v1/library (no `files`). */
    private val v1Library = """
        {"installId":"b","folders":[{"id":1,"name":"Trips"}],"videos":[{"id":"v1","title":"Beach","folderId":1,
        "durationMs":42000,"sizeBytes":500000,"mimeType":"video/mp4","width":1920,"height":1080,
        "addedAt":1700000000000,"hasThumbnail":true,"subtitles":["en","fr"]}]}
    """.trimIndent()

    @Test fun `an older peer's videos become video rows`() {
        val dto = parse(v1Library)
        val c = dto.toCatalog("b", now = 5)
        assertEquals(false, c.typed)
        val f = c.files.single()
        assertEquals(FileKind.VIDEO, f.kind)
        assertEquals("Beach", f.title)
        assertEquals(1L, f.folderId)
        assertEquals(5L, f.syncedAt)
        val v = c.videoDetails.single()
        assertEquals(42_000L, v.durationMs)
        assertEquals("en,fr", v.subtitleLangs)
        assertEquals(emptyList<Any>(), c.pdfDetails)
        assertEquals(listOf("Trips"), c.folders.map { it.name })
    }

    @Test fun `a typed catalog is read from files only, never merged with videos`() {
        val dto = parse(
            """
            {"installId":"b","folders":[],
             "videos":[{"id":"v1","title":"Beach"}],
             "files":[{"id":"v1","title":"Beach","kind":"VIDEO","durationMs":1000,"subtitles":["en"]},
                      {"id":"p1","title":"Score","kind":"PDF","pageCount":7},
                      {"id":"o1","title":"Notes","kind":"OTHER"},
                      {"id":"a1","title":"Book","kind":"AUDIOBOOK"}]}
            """.trimIndent(),
        )
        val c = dto.toCatalog("b", now = 1)
        assertEquals(true, c.typed)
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
        val dto = parse("""{"installId":"b","folders":[],"videos":[],"files":[{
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
        val c = parse("""{"installId":"b","folders":[],"videos":[],"files":[{
            "id":"todo","title":"Todo","kind":"MARKDOWN","versions":[
            {"id":"v1","deviceName":"Tablet","createdAt":7,"kind":"MARKDOWN_TEXT"},
            {"id":"v2","deviceName":"Tablet","createdAt":8,"kind":"SOMETHING_NEW"}]}]}""").toCatalog("b", 0)
        assertEquals(FileKind.MARKDOWN, c.files.single().kind)
        assertEquals(listOf("v1"), c.versions.map { it.versionId })
    }

    @Test fun `a peer with an empty typed catalog reads as empty`() {
        val c = parse("""{"installId":"b","folders":[],"videos":[],"files":[]}""").toCatalog("b", 0)
        assertEquals(emptyList<Any>(), c.files)
    }
}
