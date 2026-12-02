package app.stillwater.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingProfilesTest {
    private fun device(id: Int, key: String, rates: List<Int> = emptyList(), channels: List<Int> = emptyList(), kind: InputKind = InputKind.USB) =
        InputDevice(id, key, "Mic $id", kind, rates, channels)

    @Test fun `high quality prefers 48 kHz stereo and always ends with the safe standard profile`() {
        val c = RecordingProfiles.candidates(RecordingQuality.HIGH, null)
        assertEquals(RecordingProfile(48_000, 2, 256_000), c.first())
        assertEquals(RecordingProfiles.STANDARD, c.last())
        assertEquals(c.size, c.distinct().size)
    }

    @Test fun `standard quality is mono 44 1 kHz first`() {
        assertEquals(RecordingProfiles.STANDARD, RecordingProfiles.candidates(RecordingQuality.STANDARD, null).first())
    }

    @Test fun `a mono 44 1 kHz only device skips the stereo and 48 kHz profiles`() {
        val c = RecordingProfiles.candidates(RecordingQuality.HIGH, device(1, "k", listOf(44_100), listOf(1)))
        assertEquals(listOf(RecordingProfiles.STANDARD), c)
    }

    @Test fun `a stereo usb interface keeps stereo at the rate it supports`() {
        val c = RecordingProfiles.candidates(RecordingQuality.HIGH, device(1, "k", listOf(44_100), listOf(2)))
        assertEquals(RecordingProfile(44_100, 2, 224_000), c.first())
    }

    @Test fun `unprocessed is tried before the normal source and a chosen device before the default input`() {
        val d = device(9, "k")
        val a = RecordingProfiles.attempts(RecordingQuality.HIGH, d, unprocessedSupported = true)
        assertEquals(RecordingConfig(RecordingProfile(48_000, 2, 256_000), true, 9), a[0])
        assertEquals(RecordingConfig(RecordingProfile(48_000, 2, 256_000), false, 9), a[1])
        val firstDefault = a.indexOfFirst { it.deviceId == null }
        assertTrue(firstDefault > 0)
        assertTrue(a.take(firstDefault).all { it.deviceId == 9 })
        assertTrue(a.drop(firstDefault).all { it.deviceId == null })
        assertEquals(a.size, a.distinct().size)
    }

    @Test fun `without a chosen device or unprocessed support only the profiles vary`() {
        val a = RecordingProfiles.attempts(RecordingQuality.STANDARD, null, unprocessedSupported = false)
        assertTrue(a.all { !it.unprocessed && it.deviceId == null })
        assertEquals(RecordingProfiles.STANDARD, a.first().profile)
    }

    @Test fun `unprocessed property is only true for the string true`() {
        assertTrue(RecordingProfiles.unprocessedProperty("true"))
        assertFalse(RecordingProfiles.unprocessedProperty("false"))
        assertFalse(RecordingProfiles.unprocessedProperty(null))
    }

    @Test fun `bytes a minute follow the bitrate`() {
        assertEquals(1_920_000L, RecordingProfile(48_000, 2, 256_000).bytesPerMinute)
    }

    @Test fun `a remembered input resolves only while it is connected`() {
        val usb = device(1, "usb:Scarlett")
        assertEquals(usb, InputSelection.resolve("usb:Scarlett", listOf(device(2, "builtin"), usb)))
        assertNull(InputSelection.resolve("usb:Scarlett", listOf(device(2, "builtin"))))
        assertNull(InputSelection.resolve(null, listOf(usb)))
        assertTrue(InputSelection.missing("usb:Scarlett", emptyList()))
        assertFalse(InputSelection.missing(null, emptyList()))
    }

    @Test fun `losing the input in use is reported, other changes are not`() {
        val usb = device(1, "usb")
        val builtIn = device(2, "builtin", kind = InputKind.BUILT_IN)
        assertEquals(InputChange.None, InputSelection.change("usb", listOf(usb, builtIn)))
        assertEquals(InputChange.Lost, InputSelection.change("usb", listOf(builtIn)))
        assertEquals(InputChange.None, InputSelection.change(null, emptyList()))
    }

    @Test fun `only music-worthy input types are listed`() {
        assertEquals(InputKind.USB, InputKind.of(android.media.AudioDeviceInfo.TYPE_USB_DEVICE))
        assertEquals(InputKind.BUILT_IN, InputKind.of(android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC))
        assertNull(InputKind.of(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
    }
}
