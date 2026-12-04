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
    /** Waits (up to [timeoutMs]) for a saved draft to finish joining the library. False if it isn't ready in time. */
    suspend fun awaitReady(fileId: String, timeoutMs: Long = 60_000): Boolean {
        val ready = withContext(Dispatchers.IO) {
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                library.video(fileId).first { f ->
                    f?.status == app.stillwater.core.model.IngestStatus.READY || f?.status == app.stillwater.core.model.IngestStatus.FAILED
                }
            }
        }
        return ready?.status == app.stillwater.core.model.IngestStatus.READY
    }

    /** The connection to use: the default if it can see images, else the first one that can. Null if none can. */
    suspend fun connection(): AiConnectionEntity? {
        val usable = dao.observeConnections().first()
            .filter { it.canConvertScore() }
        return usable.firstOrNull { it.isDefault } ?: usable.firstOrNull()
    }

    /** Uses only the setup the user approved. Never switches endpoints or models while queued. */
    internal suspend fun approvedConnection(id: String, fingerprint: String): AiConnectionEntity {
        val connection = dao.getConnection(id)?.takeIf { it.canConvertScore() && it.scoreFingerprint() == fingerprint }
        return connection ?: throw AiProviderException("Your AI connection changed. Review the connection and start again.")
    }

    /** Converts an existing library PDF from an independent renderer owned by the background worker. */
    internal suspend fun convertPdf(
        title: String,
        sourcePages: List<Int>,
        connection: AiConnectionEntity,
        render: suspend (Int) -> Bitmap,
        onProgress: (Float) -> Unit,
        beforeSubmit: () -> Unit,
        requestId: (String) -> Unit,
    ): ScoreDraft = client.request {
        val provider = client.provider(connection) ?: throw AiProviderException(OFF)
        val reader = ScoreConverter.reader(provider, connection.model, retryDelaysMs = emptyList(), onRequestId = requestId)
        val converter = ScoreConverter({ images, prompt ->
            beforeSubmit()
            reader.read(images, prompt)
        }, ::jpeg)
        converter.convert(sourcePages.size, title, { index ->
            val bitmap = render(sourcePages[index])
            try { withContext(Dispatchers.Default) { bitmap.toGray() } } finally { bitmap.recycle() }
        }, sourcePages::get, onProgress)
    } ?: throw AiProviderException(OFF)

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
        /** The PDF page each converted page is ([render]'s index → page), so the score map points at the right one. */
        sourcePages: List<Int> = List(pageCount) { it },
    ): SavedScore = run(title, pageCount, sourcePages, { index ->
        val bitmap = render(index)
        try { withContext(Dispatchers.Default) { bitmap.toGray() } } finally { bitmap.recycle() }
    }, onProgress) { draft ->
        library.addMusicXml(sourceId, draft.musicXml, "$title (MusicXML)", folderId)
    }

    /**
     * Converts a photo of sheet music staged in [photo] (see [app.stillwater.storage.LibraryStorage.newCaptureInput]).
     * The page is cleaned and each staff straightened while it's read. After a successful conversion the photo is added to the library
     * too, with the MusicXML linked to it; on failure or cancel it is deleted.
     */
    suspend fun convertPhoto(photo: java.io.File, title: String, folderId: Long?, onProgress: (Float) -> Unit): SavedScore {
        var kept = false
        try {
            return run(title, 1, listOf(0), {
                withContext(Dispatchers.Default) {
                    val bitmap = decodePhoto(photo)
                    try { bitmap.toGray() } finally { bitmap.recycle() }
                }
            }, onProgress) { draft ->
                val photoId = library.ingest(app.stillwater.ingest.IngestRequest.File(
                    photo.toURI().toString(), keepInPlace = false, folderId = folderId, title = title,
                ))
                library.setRole(listOf(photoId), app.stillwater.core.model.ContentRole.SHEET_MUSIC)
                kept = true
                library.addMusicXml(photoId, draft.musicXml, "$title (MusicXML)", folderId)
            }
        } finally {
            if (!kept) photo.delete()
        }
    }

    private suspend fun run(
        title: String,
        pageCount: Int,
        sourcePages: List<Int>,
        loadPage: suspend (Int) -> GrayImage,
        onProgress: (Float) -> Unit,
        save: suspend (ScoreDraft) -> String,
    ): SavedScore = client.request {
        val connection = connection()
            ?: throw AiProviderException("Add an AI connection that can see images in Settings › AI first.")
        val provider = client.provider(connection) ?: throw AiProviderException(OFF)
        val converter = ScoreConverter(ScoreConverter.reader(provider, connection.model)) { image, width -> jpeg(image, width) }
        val draft = converter.convert(pageCount, title, loadPage, { sourcePages.getOrElse(it) { i -> i } }, onProgress)
        SavedScore(save(draft), draft)
    } ?: throw AiProviderException(OFF)

    companion object {
        private const val OFF = "The AI assistant is off."

        /** Photos are read at most this size on the long edge: enough for staff lines, small enough to process. */
        private const val PHOTO_EDGE = 2000

        /** Decodes a photo, scaled to [PHOTO_EDGE] and turned upright by its EXIF orientation. */
        fun decodePhoto(file: java.io.File): Bitmap {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_EDGE) sample *= 2
            var bitmap = android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                ?: throw AiProviderException("That file isn't a photo Stillwater can read.")
            val edge = maxOf(bitmap.width, bitmap.height)
            if (edge > PHOTO_EDGE) {
                val scaled = Bitmap.createScaledBitmap(bitmap, bitmap.width * PHOTO_EDGE / edge, bitmap.height * PHOTO_EDGE / edge, true)
                if (scaled !== bitmap) bitmap.recycle()
                bitmap = scaled
            }
            val degrees = when (runCatching { android.media.ExifInterface(file.path) }.getOrNull()
                ?.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (degrees == 0f) return bitmap
            val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height,
                android.graphics.Matrix().apply { postRotate(degrees) }, true)
            if (turned !== bitmap) bitmap.recycle()
            return turned
        }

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

        /** [image] as a JPEG [width] pixels wide, scaled smoothly up or down. */
        fun jpeg(image: GrayImage, width: Int): ByteArray {
            val pixels = IntArray(image.pixels.size) { i ->
                val v = image.pixels[i]
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            var bitmap = Bitmap.createBitmap(pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
            if (width != image.width) {
                val height = maxOf(1, (image.height.toLong() * width / image.width).toInt())
                val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
                if (scaled !== bitmap) bitmap.recycle()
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

private fun AiConnectionEntity.canConvertScore(): Boolean =
    providerType == AiProviderType.OPENAI_COMPATIBLE && canSeeImages && model.isNotBlank()

/** Avoid storing a configured URL or any credential in WorkManager input. */
internal fun AiConnectionEntity.scoreFingerprint(): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(listOf(id, baseUrl, model).joinToString("\u0000").encodeToByteArray()).joinToString("") { "%02x".format(it) }
