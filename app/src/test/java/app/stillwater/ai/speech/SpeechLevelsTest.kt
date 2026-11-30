package app.stillwater.ai.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpeechLevelsTest {
    @Test fun `silence is zero and a full-scale square wave is one`() {
        assertEquals(0f, audioLevel(ShortArray(320)), 0f)
        assertEquals(1f, audioLevel(ShortArray(320) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }), 0.001f)
        assertEquals(0f, audioLevel(FloatArray(100)), 0f)
        assertEquals(1f, audioLevel(FloatArray(100) { if (it % 2 == 0) 1f else -1f }), 0.001f)
    }

    @Test fun `the level is RMS in dBFS mapped from -50 dB`() {
        // A sine at amplitude 0.1 has RMS 0.0707: -23 dBFS, so (50 - 23) / 50.
        val sine = FloatArray(2_400) { (0.1 * sin(2 * PI * it / 48)).toFloat() }
        assertEquals(0.54f, audioLevel(sine), 0.01f)
        // Quieter than -50 dBFS shows as silence.
        assertEquals(0f, audioLevel(FloatArray(100) { 0.002f }), 0f)
    }

    @Test fun `louder audio gives a higher level and only the window counts`() {
        val samples = ShortArray(640) { if (it < 320) 300 else 8_000 }
        val quiet = audioLevel(samples, 0, 320)
        val loud = audioLevel(samples, 320, 640)
        assertTrue("$quiet < $loud", quiet < loud)
        assertEquals(0f, audioLevel(samples, 600, 600), 0f)
        assertEquals(loud, audioLevel(samples, 320, 10_000), 0.0001f)
    }

    @Test fun `byte formats match the sample level`() {
        val samples = ShortArray(160) { (if (it % 2 == 0) 4_000 else -4_000).toShort() }
        val pcm = ByteArray(samples.size * 2).also { bytes ->
            samples.forEachIndexed { index, value ->
                bytes[index * 2] = (value.toInt() and 0xFF).toByte()
                bytes[index * 2 + 1] = (value.toInt() shr 8).toByte()
            }
        }
        assertEquals(audioLevel(samples), audioLevelOfPcm16(pcm), 0.0001f)
        assertEquals(0f, audioLevelOfUnsigned8(ByteArray(64) { 128.toByte() }), 0f)
        assertTrue(audioLevelOfUnsigned8(ByteArray(64) { if (it % 2 == 0) 0 else 255.toByte() }) > 0.95f)
    }

    @Test fun `recognizer decibels and published levels stay within 0 to 1`() {
        assertEquals(0f, recognizerLevel(-10f), 0f)
        assertEquals(0.5f, recognizerLevel(4f), 0.001f)
        assertEquals(1f, recognizerLevel(20f), 0f)
        val levels = SpeechLevels()
        levels.input(2f)
        levels.output(-1f)
        assertEquals(1f, levels.input.value, 0f)
        assertEquals(0f, levels.output.value, 0f)
    }
}
