package app.stillwater.ai.actions

import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueueDownloadActionTest {
    @get:Rule val temp = TemporaryFolder()

    private fun <T> withLibrary(block: suspend (TestLibrary) -> T): T = runBlocking {
        val fixture = TestLibrary(temp.newFolder())
        try { block(fixture) } finally { fixture.close() }
    }

    private suspend fun TestLibrary.queuedInputs() =
        db.localFiles().all().map { it.file.input }

    @Test fun `queues each new link and reports it`() = withLibrary { lib ->
        val action = QueueDownloadAction(lib.library)
        val out = action.run("""{"urls":["https://example.com/a.mp4","https://example.com/b.pdf"]}""")
        assertEquals(listOf("https://example.com/a.mp4", "https://example.com/b.pdf"), lib.queuedInputs())
        assertTrue(out, out.contains("Queued 2 downloads"))
        assertFalse(action.readOnly)
    }

    @Test fun `skips links already in the library and repeats in one request`() = withLibrary { lib ->
        lib.add(IngestRequest.Link("https://example.com/a.mp4"))
        val action = QueueDownloadAction(lib.library)
        val out = action.run("""{"urls":["https://example.com/a.mp4","https://example.com/c.mp4","https://example.com/c.mp4"]}""")
        assertEquals(listOf("https://example.com/a.mp4", "https://example.com/c.mp4"), lib.queuedInputs())
        assertTrue(out, out.contains("Already in the library: https://example.com/a.mp4"))
        assertTrue(out, out.contains("Queued 1 download"))
    }

    @Test fun `refuses non web links and other devices' files`() = withLibrary { lib ->
        val action = QueueDownloadAction(lib.library)
        val out = action.run(
            """{"urls":["file:///sdcard/x.mp4","ftp://h/x","http://192.168.1.5:41000/api/v1/files/abc/stream","http://192.168.1.5:41000/api/v1/%76ideos/abc/stream","stillwater-peer://dev/abc"]}""",
        )
        assertEquals(emptyList<String>(), lib.queuedInputs())
        assertTrue(out, out.contains("Not a web link: file:///sdcard/x.mp4"))
        assertTrue(out, out.contains("Not a web link: ftp://h/x"))
        assertTrue(out, out.contains("Files on your other devices can only be downloaded by you"))
        assertTrue(out, out.contains("Queued 0 downloads"))
    }

    @Test fun `puts downloads in an existing folder by name`() = withLibrary { lib ->
        val folder = lib.library.createFolder("Trips")
        val action = QueueDownloadAction(lib.library)
        action.run("""{"urls":["https://example.com/a.mp4"],"folder":"trips","quality":"P1080"}""")
        val row = lib.db.localFiles().all().single().file
        assertEquals(folder, row.folderId)
        assertEquals("P1080", row.downloadQuality)
        assertTrue(lib.library.folderOverview().first().folders.any { it.id == folder })
    }

    @Test fun `unknown folder queues nothing and says so`() = withLibrary { lib ->
        val out = QueueDownloadAction(lib.library).run("""{"urls":["https://example.com/a.mp4"],"folder":"Nope"}""")
        assertEquals(emptyList<String>(), lib.queuedInputs())
        assertTrue(out, out.contains("No folder named \"Nope\""))
    }

    @Test fun `caps a request at twenty links`() = withLibrary { lib ->
        val urls = (1..21).joinToString(",") { "\"https://example.com/$it.mp4\"" }
        val out = QueueDownloadAction(lib.library).run("""{"urls":[$urls]}""")
        assertEquals(emptyList<String>(), lib.queuedInputs())
        assertTrue(out, out.contains("at most 20"))
    }
}
