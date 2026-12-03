package app.stillwater.concerts

import android.app.NotificationManager
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.StatFs
import android.view.InputDevice
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.MediaLocation
import app.stillwater.data.local.LocalLibrary
import app.stillwater.recording.DeviceStatusSource
import app.stillwater.versions.LocalVersions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Read-only setup check. Peer catalogs can supply metadata, but no peer score or layer is downloaded. */
class AndroidConcertPreflight(
    private val context: Context,
    private val concerts: ConcertLibrary,
    private val library: LocalLibrary,
    private val versions: LocalVersions<*>,
    private val deviceStatus: DeviceStatusSource,
    private val libraryRoot: File,
    private val pageTurnKeys: IntArray,
) {
    suspend fun inspect(concertId: Long): PreflightReport = withContext(Dispatchers.IO) {
        val scores = concerts.piecesNow(concertId).filter { it.ordered }.map { piece -> async { inspect(piece) } }
        val status = deviceStatus.read()
        val libraryBytes = runCatching { StatFs(libraryRoot.path).availableBytes }.getOrNull()
        val freeBytes = libraryBytes?.let { if (status.freeBytes == Long.MAX_VALUE) null else minOf(status.freeBytes, it) }
        val filter = context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
        val input = context.getSystemService(InputManager::class.java)
        PreflightReport(
            PreflightDevice(
                status.batteryPercent, status.pluggedIn, freeBytes, doNotDisturb(filter),
                input?.let { manager -> manager.inputDeviceIds.any { supportsPageTurns(manager.getInputDevice(it)) } } == true,
            ),
            scores.awaitAll(),
        )
    }

    private suspend fun inspect(piece: ConcertPiece): PreflightScore {
        val file = library.get(piece.fileId)
        val availability = when {
            file == null || file.status != IngestStatus.READY -> ScoreAvailability.UNAVAILABLE
            file.location is MediaLocation.Reference -> ScoreAvailability.LINKED
            runCatching { library.mediaFileOrUri(file).first.isReadableFile() }.getOrDefault(false) -> ScoreAvailability.LOCAL
            else -> ScoreAvailability.UNAVAILABLE
        }
        if (availability != ScoreAvailability.LOCAL) return PreflightScore(piece.title, availability)

        val nodes = withTimeoutOrNull(VERSION_CHECK_TIMEOUT_MS) { versions.observe(piece.fileId).first() }
        val warning = if (nodes == null) VersionWarning.CheckIncomplete else {
            ConcertPreflight.versionWarning(nodes, needsAncestors = !piece.isMusicXml) { node ->
                val payload = if (piece.isMusicXml) versions.scores.file(node) else versions.layerFile(node)
                payload.isReadableFile()
            }
        }
        return PreflightScore(piece.title, availability, warning)
    }

    private fun supportsPageTurns(device: InputDevice?): Boolean {
        if (device == null || device.isVirtual) return false
        if (Build.VERSION.SDK_INT >= 29 && !device.isExternal) return false
        return device.hasKeys(*pageTurnKeys).any { it }
    }

    private fun File?.isReadableFile() = this != null && isFile && canRead() && length() > 0

    private companion object {
        const val VERSION_CHECK_TIMEOUT_MS = 8_000L

        fun doNotDisturb(filter: Int?): DoNotDisturb = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> DoNotDisturb.OFF
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> DoNotDisturb.PRIORITY
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> DoNotDisturb.ALARMS
            NotificationManager.INTERRUPTION_FILTER_NONE -> DoNotDisturb.TOTAL_SILENCE
            else -> DoNotDisturb.UNKNOWN
        }
    }
}
