package app.stillwater.ai.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpeechDeviceTest {
    @Test fun `recorded audio is encoded as mono PCM WAV`() {
        val wav = encodeSpeechWav(shortArrayOf(3, -7, 25), 2)
        val data = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVE", wav.decodeToString(8, 12))
        assertEquals(16000, data.getInt(24))
        assertEquals(4, data.getInt(40))
        assertEquals(3, data.getShort(44).toInt())
        assertEquals(-7, data.getShort(46).toInt())
    }

    @Test fun `speech splits long replies without splitting a Unicode character`() {
        val text = "a".repeat(1999) + "😀" + "b".repeat(21)
        val chunks = speechChunks(text)
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.all { it.length <= 2000 && !it.last().isHighSurrogate() })
    }
}
