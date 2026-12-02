package app.stillwater.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdtsAndPreflightTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun frames(n: Int, rate: Int = 48000, channels: Int = 2) =
        (1..n).fold(ByteArray(0)) { acc, _ -> acc + Adts.frame(300, rate, channels) }

    @Test fun `whole frames are counted and the format read`() {
        val scan = Adts.scan(frames(100))
        assertEquals(100, scan.frames)
        assertEquals(48000, scan.sampleRate)
        assertEquals(2, scan.channels)
        assertEquals(100 * 307L, scan.validBytes)
        assertEquals(100 * 1024 * 1000L / 48000, scan.durationMs)
    }

    @Test fun `a torn last frame is not counted`() {
        val bytes = frames(10) + Adts.frame(300).copyOf(150)
        val scan = Adts.scan(bytes)
        assertEquals(10, scan.frames)
        assertEquals(10 * 307L, scan.validBytes)
    }

    @Test fun `garbage and empty input have no frames`() {
        assertEquals(0, Adts.scan(ByteArray(0)).frames)
        assertEquals(0, Adts.scan(ByteArray(1000) { 3 }).frames)
        assertEquals(0, Adts.scan(ByteArray(3) { 0xFF.toByte() }).frames)
    }

    @Test fun `scanning stops at garbage in the middle`() {
        val scan = Adts.scan(frames(5) + ByteArray(50) + frames(5))
        assertEquals(5, scan.frames)
    }

    @Test fun `a file is scanned and trimmed to whole frames`() {
        val f = tmp.newFile("take.aac")
        f.writeBytes(frames(20, 44100, 1) + ByteArray(40) { 0x55 })
        val scan = Adts.trimToWholeFrames(f)
        assertEquals(20, scan.frames)
        assertEquals(44100, scan.sampleRate)
        assertEquals(1, scan.channels)
        assertEquals(20 * 307L, f.length())
        assertEquals(20, Adts.scan(f).frames)
    }

    @Test fun `a missing file has no frames`() {
        assertEquals(0, Adts.scan(tmp.root.resolve("nope.aac")).frames)
    }

    private val high = RecordingProfile(48_000, 2, 256_000)

    @Test fun `plenty of storage and battery gives no warnings`() {
        assertTrue(Preflight.check(DeviceStatus(50_000_000_000, 80, false), high).isEmpty())
    }

    @Test fun `low storage warns with the amount needed`() {
        val w = Preflight.check(DeviceStatus(100_000_000, 80, false), high)
        assertEquals(1, w.size)
        assertTrue(w.single().startsWith("Storage is low"))
    }

    @Test fun `low battery warns unless charging or unknown`() {
        val big = 50_000_000_000
        assertEquals(1, Preflight.check(DeviceStatus(big, 12, false), high).size)
        assertTrue(Preflight.check(DeviceStatus(big, 12, true), high).isEmpty())
        assertTrue(Preflight.check(DeviceStatus(big, null, false), high).isEmpty())
        assertTrue(Preflight.check(DeviceStatus(big, 20, false), high).isEmpty())
    }

    @Test fun `standard quality needs less space than high`() {
        val free = 400_000_000L
        assertEquals(1, Preflight.check(DeviceStatus(free, 90, false), high).size)
        assertTrue(Preflight.check(DeviceStatus(free, 90, false), RecordingProfiles.STANDARD).isEmpty())
    }
}
