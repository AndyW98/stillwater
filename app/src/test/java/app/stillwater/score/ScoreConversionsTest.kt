package app.stillwater.score

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.stillwater.score.ScoreConversions.Companion.cropJpeg
import app.stillwater.score.ScoreConversions.Companion.toGray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScoreConversionsTest {
    @Test fun `bitmaps become grayscale and a staff crops to a JPEG of its band`() {
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFFFFFFFF.toInt())
            for (x in 0 until 40) setPixel(x, 10, 0xFF000000.toInt())
            setPixel(0, 0, 0x00000000) // transparent counts as white paper
        }
        val gray = bitmap.toGray()
        assertEquals(255, gray[5, 5])
        assertEquals(0, gray[3, 10])
        assertEquals(255, gray[0, 0])
        val jpeg = cropJpeg(gray, Staff(firstLine = 10, lastLine = 10, lineGap = 2, cropTop = 5, cropBottom = 14))
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(40, decoded.width)
        assertEquals(10, decoded.height)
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
}
