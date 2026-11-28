package app.stillwater.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.StorageMode
import app.stillwater.data.db.FolderEntity
import app.stillwater.data.db.LocalVideoEntity
import app.stillwater.source.SourceEntry
import app.stillwater.source.SourceId
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.StillwaterTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real app shell with seeded data to PNGs under build/shell-renders/ so the UI can
 * be reviewed without a device. Asserts only that rendering succeeds.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ShellRenderTest {
    @get:Rule val compose = createComposeRule()

    private fun seed() = runBlocking {
        val c = (ApplicationProvider.getApplicationContext<StillwaterApp>()).container
        val db = c.db
        val trips = db.folders().insert(FolderEntity(name = "Trips", createdAt = 0))
        db.folders().insert(FolderEntity(name = "Family", createdAt = 0))
        db.folders().insert(FolderEntity(name = "Concerts", createdAt = 0))
        val colors = listOf(0xFF2B5876 to 0xFF4E4376, 0xFF134E5E to 0xFF71B280, 0xFF614385 to 0xFF516395,
            0xFF8E2DE2 to 0xFF4A00E0, 0xFF3A6073 to 0xFF16222A, 0xFFDA4453 to 0xFF89216B)
        val titles = listOf("Lisbon sunset walk", "Kayaking the bay", "Grandma's 90th", "Night market", "Snow day", "Encore, live")
        titles.forEachIndexed { i, t ->
            val id = "v$i"
            val thumb = c.storage.thumbnailFile(id)
            val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 320f, 180f, colors[i].first.toInt(), colors[i].second.toInt(), Shader.TileMode.CLAMP)
            })
            thumb.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            db.localVideos().insert(
                LocalVideoEntity(
                    id = id, title = t, titleIsExplicit = true, origin = Origin.LOCAL_FILE, storageMode = StorageMode.MANAGED,
                    input = "", sourceUrl = null, location = "library/unsorted/$id.mp4", folderId = if (i < 2) trips else null,
                    durationMs = listOf(83_000L, 1_204_000L, 3_725_000L, 45_000L, 611_000L, 299_000L)[i],
                    sizeBytes = (i + 1) * 48_000_000L, mimeType = "video/mp4", width = 1920, height = 1080,
                    thumbnailPath = c.storage.relativize(thumb), addedAt = 1000L - i,
                    status = if (i == 5) IngestStatus.ACQUIRING else IngestStatus.READY,
                    progress = if (i == 5) 0.42f else null, error = null,
                ),
            )
        }
        c
    }

    private fun render(name: String, width: WindowWidthSizeClass) {
        val c = seed()
        val vm = AppViewModel(c)
        compose.setContent { StillwaterTheme { StillwaterRoot(vm, width) } }
        compose.waitForIdle()
        // Show two allowlisted peers in the rail (one online, one offline) without real networking.
        val local = c.sources.source(SourceId.ThisDevice)!!
        c.sources.setRemote(
            listOf(
                SourceEntry(SourceId.Peer("a"), "Living-room Tablet", true) to local,
                SourceEntry(SourceId.Peer("b"), "Old Pixel", false) to local,
            ),
        )
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        val out = File("build/shell-renders").apply { mkdirs() }
        File(out, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun tabletLandscape() = render("tablet-landscape", WindowWidthSizeClass.Expanded)

    @Config(sdk = [35], qualifiers = "w412dp-h900dp-port-xhdpi")
    @Test fun phonePortrait() = render("phone-portrait", WindowWidthSizeClass.Compact)
}
