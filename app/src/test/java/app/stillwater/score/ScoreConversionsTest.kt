package app.stillwater.score

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.stillwater.score.ScoreConversions.Companion.jpeg
import app.stillwater.score.ScoreConversions.Companion.toGray
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScoreConversionsTest {
    @Test fun `bitmaps become grayscale and an image encodes as a JPEG at the asked width`() {
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFFFFFFFF.toInt())
            for (x in 0 until 40) setPixel(x, 10, 0xFF000000.toInt())
            setPixel(0, 0, 0x00000000) // transparent counts as white paper
        }
        val gray = bitmap.toGray()
        assertEquals(255, gray[5, 5])
        assertEquals(0, gray[3, 10])
        assertEquals(255, gray[0, 0])
        val jpeg = jpeg(gray, 80)
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals("scaled up to the width", 80, decoded.width)
        assertEquals(60, decoded.height)
        val same = jpeg(gray, 40).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(40, same.width)
        assertTrue(jpeg.size > 100)
    }

    @Test fun `photos are scaled down and turned upright by their EXIF orientation`() {
        val file = java.io.File.createTempFile("photo", ".jpg")
        try {
            Bitmap.createBitmap(4000, 1000, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFFFFFF.toInt()) }
                .compress(Bitmap.CompressFormat.JPEG, 80, file.outputStream())
            android.media.ExifInterface(file.path).apply {
                setAttribute(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val bitmap = ScoreConversions.decodePhoto(file)
            assertEquals(500, bitmap.width) // 2000 × 500, then turned a quarter
            assertEquals(2000, bitmap.height)
        } finally {
            file.delete()
        }
    }

    /** Reads every line as the same bar, or fails. */
    private class FakeProvider(private val fail: Boolean) : app.stillwater.ai.provider.AiProvider {
        override suspend fun listModels() = emptyList<String>()
        override fun chat(request: app.stillwater.ai.provider.AiRequest) = kotlinx.coroutines.flow.flowOf(
            if (fail) app.stillwater.ai.provider.AiEvent.Failed("busy")
            else app.stillwater.ai.provider.AiEvent.Text("L:1/4\nM:4/4\nK:C\nCDEF|"),
            app.stillwater.ai.provider.AiEvent.Done,
        )
    }

    private val connection = app.stillwater.ai.data.AiConnectionEntity(
        id = "c", name = "Cloud", providerType = app.stillwater.ai.data.AiProviderType.OPENAI_COMPATIBLE,
        baseUrl = "https://example.test", model = "vision-1", encryptedKey = null, canSeeImages = true, canUseTools = false,
        isDefault = true, createdAt = 0,
    )

    private fun page() = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
        eraseColor(0xFFFFFFFF.toInt())
        for (x in 100 until 300) for (y in 100 until 140) setPixel(x, y, 0xFF000000.toInt())
    }

    private suspend fun convert(t: app.stillwater.testing.TestLibrary, fail: Boolean): ScoreDraft {
        val settings = app.stillwater.ai.AiSettings(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        settings.setEnabled(true)
        val client = app.stillwater.ai.AiClient(settings) { FakeProvider(fail) }
        return ScoreConversions(client, t.db.ai(), t.library, "3.4.0", clock = { 7 })
            .convertPdf("Etude", listOf(2, 3), connection, { page() }, {}, {}, {})
    }

    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun `a converted PDF records the version, model and pages it was read with`() = kotlinx.coroutines.runBlocking {
        val t = app.stillwater.testing.TestLibrary(tmp.root)
        assertEquals(ScoreProvenance(ScorePipeline.VERSION, "3.4.0", "vision-1", 2, 2, 7), convert(t, fail = false).provenance)
        t.close()
    }

    @Test fun `a failed conversion leaves the score's earlier result and record as they were`() = kotlinx.coroutines.runBlocking {
        val t = app.stillwater.testing.TestLibrary(tmp.root)
        val pdf = t.add(app.stillwater.ingest.IngestRequest.File("content://docs/score.pdf", keepInPlace = false))
        val made = ScoreProvenance(0, "3.3.0", "vision-0", 0, 2, 1)
        t.pipeline.process(t.library.addMusicXml(pdf, "<score-partwise/>", "Score (MusicXML)", null, "first", made))
        val before = t.library.scoreProcessing().first()
        assertTrue(runCatching { convert(t, fail = true) }.exceptionOrNull() is app.stillwater.ai.provider.AiProviderException)
        assertEquals(before, t.library.scoreProcessing().first())
        assertEquals(made, before.getValue(pdf).provenance)
        t.close()
    }
}
