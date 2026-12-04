package app.stillwater.recording

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.StatFs
import java.io.File

/** What the phone has left, read just before a take. [batteryPercent] is null when unknown. */
data class DeviceStatus(val freeBytes: Long, val batteryPercent: Int?, val charging: Boolean, val pluggedIn: Boolean = charging)

fun interface DeviceStatusSource {
    fun read(): DeviceStatus
}

class AndroidDeviceStatus(private val context: Context, private val dir: File) : DeviceStatusSource {
    override fun read(): DeviceStatus {
        val free = runCatching { StatFs(dir.apply { mkdirs() }.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return DeviceStatus(
            freeBytes = free,
            batteryPercent = if (scale > 0 && level in 0..scale) level * 100 / scale else null,
            charging = charging,
            pluggedIn = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1)
                .let { if (it >= 0) it != 0 else charging },
        )
    }
}

/** Warnings shown before a take starts. They never block it. */
object Preflight {
    /** A concert-length take. */
    const val PLANNED_MINUTES = 90

    /** The take exists three times at the peak: the raw stream, the M4A made from it, and the library copy. */
    private const val COPIES = 3

    const val LOW_BATTERY_PERCENT = 20

    fun neededBytes(profile: RecordingProfile, minutes: Int): Long = profile.bytesPerMinute * minutes * COPIES

    fun check(status: DeviceStatus, profile: RecordingProfile, minutes: Int = PLANNED_MINUTES): List<String> {
        val warnings = mutableListOf<String>()
        val needed = neededBytes(profile, minutes)
        if (status.freeBytes < needed) {
            warnings += "Storage is low: about ${mb(needed)} MB are needed for a ${minutes}-minute take and ${mb(status.freeBytes)} MB are free."
        }
        val battery = status.batteryPercent
        if (battery != null && battery < LOW_BATTERY_PERCENT && !status.charging) {
            warnings += "Battery is at $battery%. Plug in before a long take."
        }
        return warnings
    }

    private fun mb(bytes: Long) = bytes / 1_000_000
}
