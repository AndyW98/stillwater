package app.stillwater.ui.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import app.stillwater.ui.ai.VideoFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal suspend fun PlayerView.captureAiFrame(): VideoFrame? = withContext(Dispatchers.Main.immediate) {
    val view = videoSurfaceView ?: return@withContext null
    val current = player ?: return@withContext null
    val position = current.currentPosition
    val width = view.width
    val height = view.height
    if (width < 1 || height < 1 || current.videoSize.width == 0) return@withContext null
    val scale = minOf(1.0, 768.0 / maxOf(width, height))
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    val bitmap = when (view) {
        is TextureView -> view.getBitmap(w, h)
        is SurfaceView -> if (view.holder.surface.isValid) copySurface(view, w, h) else null
        else -> null
    } ?: return@withContext null
    try {
        withContext(Dispatchers.Default) {
            val output = ByteArrayOutputStream()
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, 80, output)) VideoFrame(position, output.toByteArray()) else null
        }
    } finally {
        bitmap.recycle()
    }
}

private suspend fun copySurface(view: SurfaceView, width: Int, height: Int): Bitmap? =
    suspendCancellableCoroutine { result ->
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(view, bitmap, { status ->
                if (status == PixelCopy.SUCCESS) {
                    result.resume(bitmap) { _, unused, _ -> unused?.recycle() }
                } else {
                    bitmap.recycle()
                    result.resume(null)
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            bitmap.recycle()
            result.resume(null)
        }
    }
