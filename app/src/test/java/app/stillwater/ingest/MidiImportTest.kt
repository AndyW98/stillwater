package app.stillwater.ingest

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.core.model.Origin
import app.stillwater.data.local.RoomIngestIndex
import app.stillwater.testing.MidiBytes
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A .mid file through the real acquirer, pipeline, prober and database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MidiImportTest {
    @get:Rule val tmp = TemporaryFolder()
    private val resolver get() = ApplicationProvider.getApplicationContext<Context>().contentResolver
    private val t by lazy { TestLibrary(tmp.newFolder("lib")) }
    private val pipeline by lazy {
        val acquirer = ContentUriAcquirer(resolver, t.storage)
        IngestPipeline(
            RoomIngestIndex(t.db), t.storage, Origin.entries.associateWith { acquirer },
            t.probers + (FileKind.MIDI to MidiProber(resolver, t.storage)),
        )
    }

    @After fun tearDown() = t.close()

    private suspend fun import(name: String, data: ByteArray, keepInPlace: Boolean = false): Pair<File, String> {
        val file = File(tmp.newFolder(), name).apply { writeBytes(data) }
        val id = pipeline.submit(IngestRequest.File(Uri.fromFile(file).toString(), keepInPlace, displayName = name))
        pipeline.process(id)
        return file to id
    }

    @Test fun `an imported MIDI file keeps its bytes and its type`() = runTest {
        val data = MidiBytes.trio()
        val (source, id) = import("Little Waltz.mid", data)
        val row = t.library.get(id)!!
        assertEquals(IngestStatus.READY, row.status)
        assertEquals(FileKind.MIDI, row.kind)
        assertEquals("Little Waltz", row.title)
        assertEquals("audio/midi", row.mimeType)
        assertEquals(data.size.toLong(), row.sizeBytes)
        val stored = t.storage.resolve((row.location as MediaLocation.Managed).relativePath)
        assertEquals("mid", stored.extension)
        assertArrayEquals(data, stored.readBytes())
        assertArrayEquals(data, source.readBytes())
    }

    @Test fun `a corrupt file fails with a reason, leaves nothing behind and never touches the original`() = runTest {
        val junk = "not music at all".toByteArray()
        for (keepInPlace in listOf(false, true)) {
            val (source, id) = import("broken.mid", junk, keepInPlace)
            val row = t.library.get(id)!!
            assertEquals(IngestStatus.FAILED, row.status)
            assertEquals("This isn't a MIDI file", row.error)
            assertArrayEquals(junk, source.readBytes())
        }
        assertTrue(t.storage.resolve("library").walk().none { it.isFile })
    }

    @Test fun `a cut-off file with readable music still imports`() = runTest {
        val (_, id) = import("cut.mid", MidiBytes.trio().let { it.copyOf(it.size - 12) })
        assertEquals(IngestStatus.READY, t.library.get(id)!!.status)
    }

    @Test fun `the prober reports the length and the piece's own name`() = runTest {
        val file = tmp.newFile("a.mid").apply { writeBytes(MidiBytes.trio()) }
        val r = MidiProber(resolver, t.storage).probe(MediaLocation.Reference(Uri.fromFile(file).toString()), File(tmp.root, "thumb"))
        assertEquals(4_500L, r.durationMs)
        assertEquals("Little Waltz", r.embeddedTitle)
        assertEquals(FileKind.MIDI, r.kind)
    }
}
