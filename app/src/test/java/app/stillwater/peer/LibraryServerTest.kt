package app.stillwater.peer

import app.stillwater.peer.protocol.FileDto
import app.stillwater.peer.protocol.LibraryDto
import app.stillwater.peer.protocol.PeerInfoDto
import app.stillwater.peer.protocol.PeerProtocol
import app.stillwater.peer.protocol.VideoDto
import app.stillwater.peer.server.FileMediaHandle
import app.stillwater.peer.server.MediaHandle
import app.stillwater.peer.server.ServedLibrary
import app.stillwater.peer.server.stillwaterPeerApi
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LibraryServerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(200_000) { (it * 7 % 256).toByte() }

    private fun lib(file: File) = object : ServedLibrary {
        override suspend fun snapshot() = LibraryDto("me", emptyList(), listOf(VideoDto("v1", "Clip", sizeBytes = bytes.size.toLong())))
        override suspend fun openMedia(videoId: String): MediaHandle? = if (videoId == "v1") FileMediaHandle(file, "video/mp4") else null
        override suspend fun thumbnail(videoId: String): File? = null
        override suspend fun subtitle(videoId: String, lang: String): File? =
            if (videoId == "v1" && lang == "en") tmp.newFile("v1.en.srt").apply { writeText("1\n00:00:00,000 --> 00:00:01,000\nHello\n") } else null
    }

    private fun withServer(block: suspend io.ktor.server.testing.ApplicationTestBuilder.() -> Unit) {
        val f = tmp.newFile("v1.mp4").apply { writeBytes(bytes) }
        testApplication {
            application { stillwaterPeerApi(lib(f)) { PeerInfoDto(PeerProtocol.VERSION, "me", "Pixel") } }
            block()
        }
    }

    @Test fun `info and library are served as json`() = withServer {
        val info = PeerProtocol.json.decodeFromString(PeerInfoDto.serializer(), client.get(PeerProtocol.PATH_INFO).bodyAsText())
        assertEquals("me", info.installId)
        val lib = PeerProtocol.json.decodeFromString(LibraryDto.serializer(), client.get(PeerProtocol.PATH_LIBRARY).bodyAsText())
        assertEquals(listOf("v1"), lib.videos.map { it.id })
    }

    @Test fun `full stream advertises range support`() = withServer {
        val r = client.get(PeerProtocol.streamPath("v1"))
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("bytes", r.headers[HttpHeaders.AcceptRanges])
        assertArrayEquals(bytes, r.bodyAsBytes())
    }

    @Test fun `range request returns 206 with exact slice`() = withServer {
        val r = client.get(PeerProtocol.streamPath("v1")) { header(HttpHeaders.Range, "bytes=1000-1999") }
        assertEquals(HttpStatusCode.PartialContent, r.status)
        assertEquals("bytes 1000-1999/${bytes.size}", r.headers[HttpHeaders.ContentRange])
        assertArrayEquals(bytes.copyOfRange(1000, 2000), r.bodyAsBytes())

        val tail = client.get(PeerProtocol.streamPath("v1")) { header(HttpHeaders.Range, "bytes=-10") }
        assertArrayEquals(bytes.copyOfRange(bytes.size - 10, bytes.size), tail.bodyAsBytes())
    }

    @Test fun `subtitles are served as subrip`() = withServer {
        val r = client.get(PeerProtocol.subtitlePath("v1", "en"))
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("application/x-subrip", r.headers[HttpHeaders.ContentType]?.substringBefore(';'))
        assertEquals(true, r.bodyAsText().contains("Hello"))
        assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.subtitlePath("v1", "fr")).status)
    }

    @Test fun `a video with a generic type is streamed as video`() {
        val f = tmp.newFile("g.bin").apply { writeBytes(bytes) }
        val served = object : ServedLibrary by lib(f) {
            override suspend fun openMedia(videoId: String): MediaHandle = FileMediaHandle(f, "application/octet-stream")
        }
        testApplication {
            application { stillwaterPeerApi(served) { PeerInfoDto(PeerProtocol.VERSION, "me", "Pixel") } }
            val r = client.get(PeerProtocol.streamPath("v1"))
            assertEquals("video/*", r.headers[HttpHeaders.ContentType]?.substringBefore(';'))
            val partial = client.get(PeerProtocol.streamPath("v1")) { header(HttpHeaders.Range, "bytes=0-9") }
            assertEquals("video/*", partial.headers[HttpHeaders.ContentType]?.substringBefore(';'))
        }
    }

    /** A video and a PDF: old routes and the `videos` list see only the video. */
    private fun typedLib(video: File, pdf: File) = object : ServedLibrary {
        override suspend fun snapshot() = LibraryDto(
            "me", emptyList(),
            videos = listOf(VideoDto("v1", "Clip")),
            files = listOf(FileDto("v1", "Clip", kind = "VIDEO"), FileDto("p1", "Score", kind = "PDF", pageCount = 3)),
        )
        override suspend fun openMedia(videoId: String): MediaHandle? = if (videoId == "v1") FileMediaHandle(video, "video/mp4") else null
        override suspend fun thumbnail(videoId: String): File? = null
        override suspend fun openFile(id: String): MediaHandle? = when (id) {
            "v1" -> FileMediaHandle(video, "video/mp4")
            "p1" -> FileMediaHandle(pdf, "application/pdf", fileName = "Score.pdf")
            else -> null
        }
    }

    @Test fun `the typed catalog lists every file while videos stays video-only`() {
        val v = tmp.newFile("v.mp4").apply { writeBytes(bytes) }
        val p = tmp.newFile("p.pdf").apply { writeBytes(bytes) }
        testApplication {
            application { stillwaterPeerApi(typedLib(v, p)) { PeerInfoDto(PeerProtocol.VERSION, "me", "Pixel") } }
            val lib = PeerProtocol.json.decodeFromString(LibraryDto.serializer(), client.get(PeerProtocol.PATH_LIBRARY).bodyAsText())
            assertEquals(1, lib.videos.size)
            assertEquals(listOf("v1" to "VIDEO", "p1" to "PDF"), lib.files.map { it.id to it.kind })
            assertEquals(3, lib.files[1].pageCount)

            assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.streamPath("p1")).status)
            val r = client.get(PeerProtocol.fileStreamPath("p1")) { header(HttpHeaders.Range, "bytes=0-9") }
            assertEquals(HttpStatusCode.PartialContent, r.status)
            assertArrayEquals(bytes.copyOfRange(0, 10), r.bodyAsBytes())
            assertEquals("application/pdf", r.headers[HttpHeaders.ContentType]?.substringBefore(';'))
            assertEquals(true, r.headers[HttpHeaders.ContentDisposition]?.contains("Score.pdf"))
            // Videos are on both routes.
            assertEquals(HttpStatusCode.OK, client.get(PeerProtocol.fileStreamPath("v1")).status)
            assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.fileStreamPath("nope")).status)
            assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.fileThumbnailPath("p1")).status)
        }
    }

    @Test fun `a file with a generic type is streamed as octet-stream on the files route`() {
        val f = tmp.newFile("g.bin").apply { writeBytes(bytes) }
        val served = object : ServedLibrary by lib(f) {
            override suspend fun openFile(id: String): MediaHandle = FileMediaHandle(f, null)
        }
        testApplication {
            application { stillwaterPeerApi(served) { PeerInfoDto(PeerProtocol.VERSION, "me", "Pixel") } }
            val r = client.get(PeerProtocol.fileStreamPath("x"))
            assertEquals("application/octet-stream", r.headers[HttpHeaders.ContentType]?.substringBefore(';'))
            assertEquals(null, r.headers[HttpHeaders.ContentDisposition])
        }
    }

    @Test fun `unsatisfiable range and unknown video`() = withServer {
        val r = client.get(PeerProtocol.streamPath("v1")) { header(HttpHeaders.Range, "bytes=999999-") }
        assertEquals(HttpStatusCode.RequestedRangeNotSatisfiable, r.status)
        assertEquals("bytes */${bytes.size}", r.headers[HttpHeaders.ContentRange])
        assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.streamPath("nope")).status)
    }

    @Test fun `a version's ink is served as bytes, unknown versions and files 404`() {
        val ink = tmp.newFile("v-1.ink").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val video = tmp.newFile("v.mp4").apply { writeBytes(bytes) }
        val served = object : ServedLibrary by lib(video) {
            override suspend fun versionInk(fileId: String, versionId: String): File? =
                ink.takeIf { fileId == "p1" && versionId == "v-1" }
        }
        testApplication {
            application { stillwaterPeerApi(served) { PeerInfoDto(PeerProtocol.VERSION, "me", "Pixel") } }
            val r = client.get(PeerProtocol.versionInkPath("p1", "v-1"))
            assertEquals(HttpStatusCode.OK, r.status)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), r.bodyAsBytes())
            assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.versionInkPath("p1", "nope")).status)
            assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.versionInkPath("other", "v-1")).status)
        }
    }
}
