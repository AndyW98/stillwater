package app.stillwater.midi

import android.Manifest
import android.app.NotificationManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.stillwater.StillwaterApp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.ingest.IngestRequest
import app.stillwater.score.MusicXml
import app.stillwater.score.ScoreConversionWorker
import app.stillwater.versions.FileLinkEntity
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The queue's MIDI job (#97) through the real container: AI stays off, and a finished job is recognised as such. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MidiExportWorkerTest {
    private val app get() = ApplicationProvider.getApplicationContext<StillwaterApp>()

    private suspend fun readyScore(body: String): String {
        val file = File(app.cacheDir, "s.musicxml").apply { writeText(body) }
        val id = app.container.pipeline.submit(IngestRequest.File(Uri.fromFile(file).toString(), true, title = "Sonata", expectedKind = FileKind.OTHER))
        val dao = app.container.db.localFiles()
        dao.setStatus(id, IngestStatus.READY, null)
        val row = checkNotNull(dao.get(id)).file
        dao.delete(id)
        dao.insert(row.copy(location = Uri.fromFile(file).toString(), mimeType = MusicXml.MIME))
        return id
    }

    private fun worker(source: String, result: String) = TestListenableWorkerBuilder<MidiExportWorker>(app)
        .setInputData(workDataOf(ScoreConversionWorker.SOURCE to source, MidiExportWorker.RESULT to result)).build()

    private val notes = "<score-partwise version=\"4.0\"><part-list><score-part id=\"P1\"><part-name>Oboe</part-name></score-part></part-list>" +
        "<part id=\"P1\"><measure number=\"1\"><attributes><divisions>1</divisions></attributes>" +
        "<note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration></note></measure></part></score-partwise>"

    @Test fun `it exports with AI off and leads back to the original PDF`() = runBlocking {
        val container = app.container
        assertTrue(!container.aiSettings.enabled.value)
        val source = readyScore(notes)
        val pdf = container.pipeline.submit(IngestRequest.File("content://docs/score.pdf", true, expectedKind = FileKind.PDF))
        container.db.localFiles().setStatus(pdf, IngestStatus.READY, null)
        container.db.versions().link(FileLinkEntity(source, pdf, "musicxml_of"))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val result = UUID.randomUUID().toString()
        // The test WorkManager runs the import that the export schedules.
        val done = worker(source, result).doWork()

        assertTrue(done.toString(), done is ListenableWorker.Result.Success)
        assertEquals(result, done.outputData.getString(ScoreConversionWorker.FILE))
        assertTrue(done.outputData.getStringArray(ScoreConversionWorker.WARNINGS).orEmpty().any { "Oboe" in it })
        val file = checkNotNull(container.localLibrary.get(result))
        assertEquals(FileKind.MIDI, file.kind)
        val stored = MidiParser.parse(checkNotNull(container.localLibrary.mediaFileOrUri(file).first).readBytes())
        assertEquals(2, stored.tracks.size)
        val notification = app.getSystemService(NotificationManager::class.java).activeNotifications.single()
        assertEquals(listOf(pdf), shadowOf(notification.notification.contentIntent).savedIntent.data?.pathSegments)
    }

    @Test fun `a score with no notes fails with the reason`() = runBlocking {
        val source = readyScore(notes.replace("<pitch><step>C</step><octave>4</octave></pitch>", "<rest/>"))
        val done = worker(source, UUID.randomUUID().toString()).doWork()
        assertTrue(done is ListenableWorker.Result.Failure)
        assertEquals("There are no notes to export in this score.", done.outputData.getString(ScoreConversionWorker.MESSAGE))
    }
}
