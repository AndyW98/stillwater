package app.stillwater.ingest

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NormalizerAndMediaTypesTest {
    @Test fun `links normalize to REMOTE_LINK managed with provenance`() {
        val spec = IngestNormalizer.normalize(IngestRequest.Link("  https://h/a/My_Video.mp4  ", folderId = 3))
        assertEquals(Origin.REMOTE_LINK, spec.origin)
        assertEquals(StorageMode.MANAGED, spec.storageMode)
        assertEquals("https://h/a/My_Video.mp4", spec.input)
        assertEquals("https://h/a/My_Video.mp4", spec.sourceUrl)
        assertEquals("My Video", spec.provisionalTitle)
        assertNull(spec.explicitTitle)
        assertEquals(3L, spec.folderId)
    }

    @Test fun `peer downloads keep the stable provenance url and explicit title`() {
        val spec = IngestNormalizer.normalize(
            IngestRequest.Link("http://10.0.0.2:4000/api/v1/videos/x/stream", title = "Beach", provenanceUrl = "stillwater-peer://b/x"),
        )
        assertEquals("stillwater-peer://b/x", spec.sourceUrl)
        assertEquals("Beach", spec.explicitTitle)
    }

    @Test fun `files normalize to LOCAL_FILE, copy or reference`() {
        val copy = IngestNormalizer.normalize(IngestRequest.File("content://d/1", keepInPlace = false, displayName = "trip.mkv"))
        val ref = IngestNormalizer.normalize(IngestRequest.File("content://d/1", keepInPlace = true))
        assertEquals(Origin.LOCAL_FILE, copy.origin)
        assertEquals(StorageMode.MANAGED, copy.storageMode)
        assertEquals(StorageMode.REFERENCE, ref.storageMode)
        assertEquals("trip", copy.provisionalTitle)
        assertNull(copy.sourceUrl)
        assertTrue(runCatching { IngestNormalizer.normalize(IngestRequest.File(" ", false)) }.exceptionOrNull() is InvalidIngestRequestException)
    }

    @Test fun `embedded title filter rejects encoder junk`() {
        assertFalse(TitleHeuristics.isUsableEmbeddedTitle("Lavf60.3.100"))
        assertFalse(TitleHeuristics.isUsableEmbeddedTitle("ISO Media file produced by Google Inc."))
        assertFalse(TitleHeuristics.isUsableEmbeddedTitle("  "))
        assertTrue(TitleHeuristics.isUsableEmbeddedTitle("Summer 2024"))
    }

    @Test fun `media types`() {
        assertEquals("mkv", MediaTypes.extensionFor("video/mp4", "/x/clip.MKV?sig=1"))
        assertEquals("webm", MediaTypes.extensionFor("video/webm", "/stream"))
        assertEquals("pdf", MediaTypes.extensionFor("application/pdf", "/download"))
        assertEquals("pdf", MediaTypes.extensionFor("application/octet-stream", "/a/Score.PDF?sig=1"))
        // Unknown MIME: keep the name's extension, else a neutral one.
        assertEquals("epub", MediaTypes.extensionFor("application/epub+zip", "Book.epub"))
        assertEquals("bin", MediaTypes.extensionFor(null, null))
        assertEquals("md", MediaTypes.extensionFor("text/markdown", "/download"))
        assertEquals("md", MediaTypes.extensionFor("text/plain", "/raw/README.md"))
        assertEquals("md", MediaTypes.extensionFor("application/octet-stream", "/download", FileKind.MARKDOWN))
        assertEquals("text/markdown", MediaTypes.mimeToStore("text/plain", "md"))
        assertTrue(MediaTypes.looksLikeFile(null, "https://example.com/notes/todo.md"))
        for (mime in listOf("audio/midi", "audio/x-midi", "audio/mid")) assertEquals("mid", MediaTypes.extensionFor(mime, "/download"))
        assertEquals("midi", MediaTypes.extensionFor("audio/midi", "/a/Waltz.midi"))
        assertEquals("mid", MediaTypes.extensionFor("application/octet-stream", "/download", FileKind.MIDI))
        assertEquals("audio/midi", MediaTypes.mimeForExtension("mid"))
        assertEquals("audio/midi", MediaTypes.mimeForExtension("midi"))
        assertEquals("audio/midi", MediaTypes.mimeToStore("text/plain", "mid"))
        assertTrue(MediaTypes.looksLikeFile(null, "https://example.com/waltz.mid"))
        assertFalse(MediaTypes.looksLikeVideo("audio/midi", "https://example.com/waltz.mid"))
        assertEquals("bin", MediaTypes.extensionFor("application/x-thing", "/download"))
        assertEquals("mp4", MediaTypes.extensionFor("video/x-unknown", "/stream"))
        assertEquals("mp4", MediaTypes.extensionFor("video/*", "/stream"))
        assertEquals("mp4", MediaTypes.extensionFor("application/mp4", "/stream"))
        // A kind known up front (a peer's video) decides when nothing else does.
        assertEquals("mp4", MediaTypes.extensionFor("application/octet-stream", "/api/v1/videos/v1/stream", FileKind.VIDEO))
        assertEquals("bin", MediaTypes.extensionFor("application/octet-stream", "/api/v1/videos/v1/stream"))
        assertEquals("webm", MediaTypes.extensionFor("video/webm", "/stream", FileKind.VIDEO))
        assertEquals("application/pdf", MediaTypes.mimeForExtension("pdf"))
        assertTrue(MediaTypes.looksLikeFile("video/mp4; codecs=avc1", "https://h/x"))
        assertTrue(MediaTypes.looksLikeFile("application/octet-stream", "https://h/x.mov"))
        // Any non-page response is a file now: PDFs, archives, documents.
        assertTrue(MediaTypes.looksLikeFile("application/pdf", "https://h/download?id=1"))
        assertTrue(MediaTypes.looksLikeFile("application/octet-stream", "https://h/x.zip"))
        assertTrue(MediaTypes.looksLikeFile(null, "https://h/papers/score.pdf"))
        assertFalse(MediaTypes.looksLikeFile(null, "https://h/watch?v=1"))
        assertFalse(MediaTypes.looksLikeFile("text/html", "https://h/x.mp4"))
        assertFalse(MediaTypes.looksLikeFile("application/xhtml+xml; charset=utf-8", "https://h/x"))
        // Streaming playlists list segments; they must go to the extractor, never a plain GET.
        assertFalse(MediaTypes.looksLikeFile("audio/mpegurl", "https://h/x"))
        assertFalse(MediaTypes.looksLikeFile("application/vnd.apple.mpegurl", "https://h/x"))
        assertFalse(MediaTypes.looksLikeFile(null, "https://h/live/master.m3u8"))
        assertFalse(MediaTypes.looksLikeFile("application/octet-stream", "https://h/d/manifest.mpd"))
    }

    @Test fun `image types and extensions map both ways`() {
        assertEquals("image/jpeg", MediaTypes.mimeForExtension("jpg"))
        assertEquals("image/jpeg", MediaTypes.mimeForExtension("JPEG"))
        assertEquals("image/png", MediaTypes.mimeForExtension("png"))
        assertEquals("jpg", MediaTypes.extensionFor("image/jpeg", null))
        assertEquals("webp", MediaTypes.extensionFor("image/webp", "photo"))
    }
}
