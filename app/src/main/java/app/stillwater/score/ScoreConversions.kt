package app.stillwater.score

import android.graphics.Bitmap
import app.stillwater.ai.AiClient
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiDao
import app.stillwater.ai.data.AiProviderType
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.data.local.LocalLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** A saved conversion: the new library file and what to check in it. */
data class SavedScore(val fileId: String, val draft: ScoreDraft)

/**
 * Converts sheet music to a MusicXML draft through the person's vision AI connection and saves it to the library
 * (#71). Everything goes through [AiClient.request], so turning AI off stops a conversion.
 */
class ScoreConversions(
    private val client: AiClient,
    private val dao: AiDao,
    private val library: LocalLibrary,
) {
    /** The connection to use: the default if it can see images, else the first one that can. Null if none can. */
    suspend fun connection(): AiConnectionEntity? {
        val usable = dao.observeConnections().first()
            .filter { it.providerType == AiProviderType.OPENAI_COMPATIBLE && it.canSeeImages && it.model.isNotBlank() }
        return usable.firstOrNull { it.isDefault } ?: usable.firstOrNull()
    }

    /**
     * Converts [pageCount] pages ([render] returns each page as a bitmap the caller no longer needs) and saves the
     * MusicXML next to [sourceId] in [folderId].
     */
    suspend fun convertAndSave(
        title: String,
        sourceId: String?,
        folderId: Long?,
        pageCount: Int,
        render: suspend (index: Int) -> Bitmap,
        onProgress: (Float) -> Unit,
    ): SavedScore = client.request {
        val connection = connection()
            ?: throw AiProviderException("Add an AI connection that can see images in Settings › AI first.")
        val provider = client.provider(connection) ?: throw AiProviderException(OFF)
        val converter = ScoreConverter(ScoreConverter.reader(provider, connection.model)) { page, staff -> cropJpeg(page, staff) }
        val draft = converter.convert(pageCount, title, { index ->
            val bitmap = render(index)
            try { withContext(Dispatchers.Default) { bitmap.toGray() } } finally { bitmap.recycle() }
        }, onProgress)
        val id = library.addMusicXml(sourceId, draft.musicXml, "$title (MusicXML)", folderId)
        SavedScore(id, draft)
    } ?: throw AiProviderException(OFF)

    companion object {
        private const val OFF = "The AI assistant is off."
        /** Crops wider than this are scaled down: plenty for a model to read notes, and smaller to send. */
        private const val MAX_CROP_WIDTH = 1600

        /** Luminance of each pixel (white background assumed for transparent pixels). */
        fun Bitmap.toGray(): GrayImage {
            val argb = IntArray(width * height)
            getPixels(argb, 0, width, 0, 0, width, height)
            for (i in argb.indices) {
                val c = argb[i]
                val a = c ushr 24
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = (r * 299 + g * 587 + b * 114) / 1000
                argb[i] = (y * a + 255 * (255 - a)) / 255
            }
            return GrayImage(width, height, argb)
        }

        /** The staff's band of [page] as a JPEG. */
        fun cropJpeg(page: GrayImage, staff: Staff): ByteArray {
            val top = staff.cropTop.coerceIn(0, page.height - 1)
            val height = (staff.cropBottom.coerceIn(top, page.height - 1) - top + 1)
            val pixels = IntArray(page.width * height) { i ->
                val v = page.pixels[top * page.width + i]
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            var bitmap = Bitmap.createBitmap(pixels, page.width, height, Bitmap.Config.ARGB_8888)
            if (bitmap.width > MAX_CROP_WIDTH) {
                val scaled = Bitmap.createScaledBitmap(bitmap, MAX_CROP_WIDTH, height * MAX_CROP_WIDTH / page.width, true)
                bitmap.recycle()
                bitmap = scaled
            }
            return try {
                ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
            } finally {
                bitmap.recycle()
            }
        }
    }
}
