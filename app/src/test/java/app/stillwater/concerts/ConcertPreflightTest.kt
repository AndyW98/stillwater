package app.stillwater.concerts

import app.stillwater.recording.RecordingQuality
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConcertPreflightTest {
    @Test fun `device checks flag a low battery offline storage and notifications`() {
        val result = PreflightDevice(
            batteryPercent = 16, pluggedIn = false, freeBytes = 180_000_000,
            doNotDisturb = DoNotDisturb.OFF, keyboardOrPedal = false,
        )
        assertTrue(result.lowBattery)
        assertTrue(result.storageShort(60, RecordingQuality.HIGH))
        assertFalse(result.storageShort(60, RecordingQuality.STANDARD))
        assertFalse(result.copy(pluggedIn = true).lowBattery)
        assertFalse(result.copy(batteryPercent = 20).lowBattery)
        assertEquals(172_800_000L, ConcertPreflight.recordingBytes(60, RecordingQuality.STANDARD))
        assertEquals(345_600_000L, ConcertPreflight.recordingBytes(60, RecordingQuality.HIGH))
    }

    @Test fun `unknown checks and priority interruptions keep the header in warning state`() {
        val score = PreflightScore("Local score", ScoreAvailability.LOCAL)
        val device = PreflightDevice(60, false, 180_000_000, DoNotDisturb.TOTAL_SILENCE, true)
        fun ready(device: PreflightDevice, minutes: Int = 60, pedalResponded: Boolean = false) =
            PreflightReport(device, listOf(score)).ready(minutes, RecordingQuality.STANDARD, pedalResponded)
        assertTrue(ready(device))
        assertFalse(ready(device.copy(doNotDisturb = DoNotDisturb.OFF)))
        assertFalse(ready(device.copy(doNotDisturb = DoNotDisturb.UNKNOWN)))
        assertFalse(ready(device.copy(doNotDisturb = DoNotDisturb.PRIORITY)))
        assertFalse(ready(device.copy(batteryPercent = null)))
        assertFalse(ready(device.copy(freeBytes = null)))
        assertTrue(ready(device.copy(freeBytes = null), minutes = 0))
        assertFalse(ready(device.copy(keyboardOrPedal = false)))
        assertTrue(ready(device.copy(keyboardOrPedal = false), pedalResponded = true))
        assertFalse(PreflightReport(device, emptyList()).ready(0, RecordingQuality.STANDARD, false))
    }

    @Test fun `a linked score is not reported as a confirmed local copy`() {
        assertFalse(PreflightScore("Linked score", ScoreAvailability.LINKED).readyOffline)
        assertFalse(PreflightScore("Gone", ScoreAvailability.UNAVAILABLE).readyOffline)
        assertTrue(PreflightScore("Local score", ScoreAvailability.LOCAL).readyOffline)
    }

    @Test fun `a local branch with remote ink is flagged even while the peer is available`() {
        val parent = version("parent", local = false, createdAt = 1)
        val child = version("child", local = true, createdAt = 2, parent = parent.ref)
        val older = version("old-local", local = true, createdAt = 0)
        val issue = ConcertPreflight.versionWarning(listOf(child, parent, older), needsAncestors = true) { true }
        assertEquals(VersionWarning.PeerRequired("Band tablet"), issue)
        assertNull(ConcertPreflight.versionWarning(listOf(child, parent, older), needsAncestors = false) { true })
    }

    @Test fun `an offline latest version is reported and a missing local layer is detected`() {
        val local = version("local", local = true, createdAt = 1)
        val remote = version("remote", local = false, createdAt = 2).copy(available = false)
        assertEquals(
            VersionWarning.PeerRequired("Band tablet"),
            ConcertPreflight.versionWarning(listOf(local, remote), needsAncestors = true) { true },
        )
        assertEquals(
            VersionWarning.MissingLayer,
            ConcertPreflight.versionWarning(listOf(local), needsAncestors = true) { false },
        )
        assertNull(ConcertPreflight.versionWarning(listOf(local, remote), needsAncestors = false) { true })
        assertEquals(
            VersionWarning.MissingLayer,
            ConcertPreflight.versionWarning(listOf(local, remote), needsAncestors = false) { false },
        )
    }

    @Test fun `no versions or all local layers are available without a peer`() {
        val local = version("local", local = true, createdAt = 1)
        assertNull(ConcertPreflight.versionWarning(emptyList(), needsAncestors = true) { true })
        assertNull(ConcertPreflight.versionWarning(listOf(local), needsAncestors = true) { true })
        val broken = local.copy(parent = VersionRef.Remote("offline-peer", "missing"))
        assertEquals(
            VersionWarning.UnknownAncestor,
            ConcertPreflight.versionWarning(listOf(broken), needsAncestors = true) { true },
        )
    }

    @Test fun `a pedal key press stands in for detection and zero minutes skips the storage rule`() {
        val report = PreflightReport(
            PreflightDevice(80, false, 1_000, DoNotDisturb.ALARMS, keyboardOrPedal = false),
            listOf(PreflightScore("Local score", ScoreAvailability.LOCAL)),
        )
        assertFalse(report.ready(0, RecordingQuality.STANDARD, pedalResponded = false))
        assertTrue(report.ready(0, RecordingQuality.STANDARD, pedalResponded = true))
        assertFalse(report.ready(60, RecordingQuality.STANDARD, pedalResponded = true))
    }

    @Test fun `a linked or unavailable score keeps the check red`() {
        val device = PreflightDevice(80, false, Long.MAX_VALUE / 2, DoNotDisturb.ALARMS, true)
        for (availability in listOf(ScoreAvailability.LINKED, ScoreAvailability.UNAVAILABLE)) {
            assertFalse(PreflightReport(device, listOf(PreflightScore("S", availability))).ready(0, RecordingQuality.STANDARD, false))
        }
    }

    private fun version(id: String, local: Boolean, createdAt: Long, parent: VersionRef? = null) =
        VersionNode(id, parent, id, if (local) "This device" else "Band tablet", createdAt, true, local,
            peerId = if (local) null else "band")
}
