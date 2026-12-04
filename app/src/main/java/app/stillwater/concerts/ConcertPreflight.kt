package app.stillwater.concerts

import app.stillwater.recording.Preflight
import app.stillwater.recording.RecordingProfiles
import app.stillwater.recording.RecordingQuality
import app.stillwater.versions.VersionNode
import app.stillwater.versions.VersionTree

enum class ScoreAvailability { LOCAL, LINKED, UNAVAILABLE }

sealed interface VersionWarning {
    data class PeerRequired(val name: String) : VersionWarning
    data object MissingLayer : VersionWarning
    data object UnknownAncestor : VersionWarning
    data object CheckIncomplete : VersionWarning
}

data class PreflightScore(val title: String, val availability: ScoreAvailability, val version: VersionWarning? = null) {
    val readyOffline: Boolean get() = availability == ScoreAvailability.LOCAL && version == null
}

enum class DoNotDisturb { OFF, PRIORITY, ALARMS, TOTAL_SILENCE, UNKNOWN }

data class PreflightDevice(
    val batteryPercent: Int?,
    val pluggedIn: Boolean,
    val freeBytes: Long?,
    val doNotDisturb: DoNotDisturb,
    val keyboardOrPedal: Boolean,
) {
    val lowBattery: Boolean get() = batteryPercent != null && batteryPercent < Preflight.LOW_BATTERY_PERCENT && !pluggedIn

    fun storageShort(minutes: Int, quality: RecordingQuality): Boolean =
        freeBytes?.let { it < ConcertPreflight.recordingBytes(minutes, quality) } == true
}

data class PreflightReport(val device: PreflightDevice, val scores: List<PreflightScore>) {
    fun ready(minutes: Int, quality: RecordingQuality, pedalResponded: Boolean): Boolean =
        scores.isNotEmpty() && scores.all { it.readyOffline } && device.batteryPercent != null && !device.lowBattery &&
            (minutes == 0 || (device.freeBytes != null && !device.storageShort(minutes, quality))) &&
            device.doNotDisturb in setOf(DoNotDisturb.ALARMS, DoNotDisturb.TOTAL_SILENCE) &&
            (device.keyboardOrPedal || pedalResponded)
}

object ConcertPreflight {
    /** Use the largest profile for this quality in case the recorder falls back to the system input. */
    fun recordingBytes(minutes: Int, quality: RecordingQuality): Long =
        Preflight.neededBytes(RecordingProfiles.candidates(quality, null).maxBy { it.bitrate }, minutes)

    /** PDFs use the newest available version and all its ink ancestors. MusicXML uses a full local snapshot. */
    fun versionWarning(
        nodes: List<VersionNode>,
        needsAncestors: Boolean,
        layerPresent: (VersionNode) -> Boolean,
    ): VersionWarning? {
        if (!needsAncestors) {
            val selected = VersionTree.newestLocalSnapshot(nodes) ?: return null
            return if (layerPresent(selected)) null else VersionWarning.MissingLayer
        }
        val selected = VersionTree.newest(nodes)
        if (selected != null) {
            val chain = VersionTree.chain(selected, nodes, includeUnavailable = true) ?: return VersionWarning.UnknownAncestor
            chain.firstOrNull { !it.local }?.let { return VersionWarning.PeerRequired(it.device) }
            if (chain.any { !layerPresent(it) }) return VersionWarning.MissingLayer
        }
        val latest = VersionTree.newest(nodes, includeUnavailable = true)
        return latest?.takeUnless { it.local }?.let { VersionWarning.PeerRequired(it.device) }
    }

}
