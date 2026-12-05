package app.stillwater.peer

import androidx.test.core.app.ApplicationProvider
import app.stillwater.ingest.IngestRequest
import app.stillwater.peer.protocol.PeerInfoDto
import app.stillwater.peer.protocol.PeerProtocol
import app.stillwater.peer.server.LocalServedLibrary
import app.stillwater.peer.server.stillwaterPeerApi
import app.stillwater.testing.TestLibrary
import app.stillwater.versions.FileVersionEntity
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the real LAN endpoint will and will not hand out, over HTTP, against a real library (#53, #90). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PeerServingRulesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val payload = ByteArray(2048) { (it % 89).toByte() }
    private lateinit var t: TestLibrary
    private lateinit var readyId: String
    private lateinit var pendingId: String
    private val canary = "TOP-SECRET-CANARY"

    @Before fun setUp() = runBlocking {
        t = TestLibrary(tmp.newFolder("lib"), payload)
        readyId = t.add(IngestRequest.Link("https://h/ready.mp4"))
        pendingId = t.library.ingest(IngestRequest.Link("https://h/pending.mp4")) // queued, never processed
        tmp.root.resolve("lib").parentFile!!.resolve("secret.txt").writeText(canary)
        tmp.root.resolve("lib/secret.txt").writeText(canary)
    }

    @After fun tearDown() = t.close()

    private fun served() = LocalServedLibrary(
        t.library, ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver, "me",
        versions = t.db.versions(), storage = t.storage,
    )

    private fun serve(block: suspend io.ktor.server.testing.ApplicationTestBuilder.() -> Unit) = testApplication {
        application { stillwaterPeerApi(served()) { PeerInfoDto(PeerProtocol.VERSION, "me", "Pixel") } }
        block()
    }

    @Test fun `the endpoint is read-only whatever the method`() = serve {
        val routes = listOf(PeerProtocol.PATH_LIBRARY, PeerProtocol.fileStreamPath(readyId), PeerProtocol.fileThumbnailPath(readyId))
        for (route in routes) {
            val attempts: List<HttpResponse> = listOf(client.post(route), client.put(route), client.delete(route), client.patch(route))
            attempts.forEach { assertTrue("$route -> ${it.status}", it.status == HttpStatusCode.NotFound || it.status == HttpStatusCode.MethodNotAllowed) }
        }
        assertEquals(2, t.db.localFiles().all().size) // nothing was added, removed or changed
        assertArrayEquals(payload, client.get(PeerProtocol.fileStreamPath(readyId)).bodyAsBytes())
    }

    @Test fun `only ready files are listed or streamed, never one still being added`() = serve {
        val library = client.get(PeerProtocol.PATH_LIBRARY).bodyAsText()
        assertTrue(library.contains(readyId))
        assertFalse(library.contains(pendingId))
        assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.fileStreamPath(pendingId)).status)
        assertEquals(HttpStatusCode.NotFound, client.get(PeerProtocol.fileThumbnailPath(pendingId)).status)
    }

    @Test fun `ids shaped like paths never reach the disk`() = serve {
        val ids = listOf("..%2Fsecret.txt", "..%2F..%2Fsecret.txt", "%2e%2e%2fsecret.txt", "$readyId%2F..%2F..%2Fsecret.txt", "secret.txt")
        for (id in ids) {
            for (route in listOf("/api/v1/files/$id/stream", "/api/v1/files/$id/thumbnail", "/api/v1/files/$readyId/subtitles/$id")) {
                val r = client.get(route)
                assertFalse("$route -> ${r.status}", r.status == HttpStatusCode.OK)
                assertFalse(route, r.bodyAsText().contains(canary))
            }
        }
    }

    @Test fun `a stored version path that escapes the library is not served`() = serve {
        t.db.versions().insertVersion(FileVersionEntity("evil", readyId, null, null, null, "PDF_INK", null, "Pixel", 1, "../secret.txt"))
        t.db.versions().insertVersion(FileVersionEntity("evil2", readyId, null, null, null, "PDF_INK", null, "Pixel", 1, "secret.txt"))
        val r = runCatching { client.get(PeerProtocol.versionInkPath(readyId, "evil")) }.getOrNull()
        assertFalse(r?.bodyAsText().orEmpty().contains(canary))
        assertFalse(r?.status == HttpStatusCode.OK)
        // The same row pointing inside the library is the normal case and does serve.
        val ok = client.get(PeerProtocol.versionInkPath(readyId, "evil2"))
        assertEquals(HttpStatusCode.OK, ok.status)
    }
}
