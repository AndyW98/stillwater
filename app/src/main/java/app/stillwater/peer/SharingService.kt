package app.stillwater.peer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.stillwater.MainActivity
import app.stillwater.StillwaterApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether to keep sharing the library on the LAN after leaving the app. */
class SharingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("sharing", Context.MODE_PRIVATE)
    private val _background = MutableStateFlow(prefs.getBoolean("background", false))
    val background: StateFlow<Boolean> = _background.asStateFlow()
    fun setBackground(on: Boolean) { prefs.edit().putBoolean("background", on).apply(); _background.value = on }
}

/**
 * Opt-in foreground service that keeps this library reachable by your other devices while the app
 * isn't open. Holds a Wi-Fi lock and a partial wake lock so the server answers with the screen off;
 * that costs battery, which the setting explains.
 */
class SharingService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val c = (application as StillwaterApp).container
        if (intent?.action == ACTION_STOP) {
            c.sharingPrefs.setBackground(false)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        acquireLocks()
        running.value = true
        c.peerNetworking.start()
        return START_STICKY
    }

    override fun onDestroy() {
        running.value = false
        wifiLock?.takeIf { it.isHeld }?.release()
        wakeLock?.takeIf { it.isHeld }?.release()
        // If the app isn't in the foreground any more, stop serving now.
        (application as StillwaterApp).container.peerNetworking.stopIfBackground()
        super.onDestroy()
    }

    @SuppressLint("WakelockTimeout") // held for as long as the user keeps sharing on
    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm?.createWifiLock(mode, "stillwater:sharing")?.apply { setReferenceCounted(false); acquire() }
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stillwater:sharing")?.apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Library sharing", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SharingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Sharing your library")
            .setContentText("Your other devices can stream from this one on Wi-Fi.")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop sharing", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "sharing"
        private const val NOTIFICATION_ID = 950
        private const val ACTION_STOP = "app.stillwater.STOP_SHARING"
        val running = MutableStateFlow(false)

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, SharingService::class.java))
        fun stop(context: Context) { context.stopService(Intent(context, SharingService::class.java)) }
    }
}
