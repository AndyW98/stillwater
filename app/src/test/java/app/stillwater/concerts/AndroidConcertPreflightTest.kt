package app.stillwater.concerts

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ingest.IngestRequest
import app.stillwater.recording.DeviceStatus
import app.stillwater.testing.TestLibrary
import app.stillwater.ui.reader.PageTurnKeys
import app.stillwater.versions.InkLayer
import app.stillwater.versions.InkStore
import app.stillwater.versions.LocalVersions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidConcertPreflightTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `checks current performance order and readable managed copies`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notifications = context.getSystemService(NotificationManager::class.java)
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        val t = TestLibrary(tmp.newFolder("library"))
        try {
            val local = t.add(IngestRequest.Link("https://example.org/local.pdf", title = "Local"))
            val missing = t.add(IngestRequest.Link("https://example.org/missing.pdf", title = "Missing"))
            val linked = t.add(IngestRequest.File("content://fake.provider/linked.pdf", keepInPlace = true, title = "Linked"))
            val midi = t.add(IngestRequest.Link("https://example.org/click.mid", title = "Click"))
            val unordered = t.add(IngestRequest.Link("https://example.org/unordered.pdf", title = "Unordered"))
            val missingFile = t.library.mediaFileOrUri(t.library.get(missing)!!).first!!
            assertTrue(missingFile.delete())
            val concerts = ConcertLibrary(t.db.concerts())
            val id = concerts.create("Recital")!!
            concerts.add(id, listOf(linked, midi, missing, local), ordered = true)
            concerts.add(id, listOf(unordered), ordered = false)
            val ink = object : InkStore<String> {
                override fun save(path: File, layer: InkLayer<String>) { path.writeText("ink") }
                override fun load(path: File) = InkLayer<String>()
            }
            val versions = LocalVersions(t.db.versions(), t.storage, ink, { null }, { "This device" }, { 1L })
            val version = versions.save(local, null, InkLayer(), null)
            val check = AndroidConcertPreflight(
                context, concerts, t.library, versions, { DeviceStatus(1_000_000, 18, charging = false) },
                t.storage.root, PageTurnKeys.supportedKeys(),
            )

            val report = check.inspect(id)
            assertEquals(
                listOf(
                    PreflightScore("Linked", ScoreAvailability.LINKED),
                    PreflightScore("Click", ScoreAvailability.LOCAL),
                    PreflightScore("Missing", ScoreAvailability.UNAVAILABLE),
                    PreflightScore("Local", ScoreAvailability.LOCAL),
                ),
                report.scores,
            )
            assertTrue(report.device.lowBattery)
            assertEquals(DoNotDisturb.PRIORITY, report.device.doNotDisturb)
            assertTrue(t.storage.resolve(LocalVersions.payloadPath(version)).delete())
            assertEquals(VersionWarning.MissingLayer, check.inspect(id).scores.last().version)
        } finally {
            t.close()
        }
    }
}
