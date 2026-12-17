package app.stillwater

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

open class StillwaterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        startBackgroundWork()
    }

    /**
     * Everything that runs on its own after start-up. Tests override this (see QuietTestApp) so
     * nothing touches the databases or WorkManager concurrently with the test.
     */
    protected open fun startBackgroundWork() {
        // Copies of peers' PDFs left by a reader that never closed (the process was killed).
        container.appScope.launch(Dispatchers.IO) { runCatching { container.peerViewCache.sweep() } }
        container.peerManager.start()
        // LAN serving + discovery follow the app's foreground lifecycle.
        ProcessLifecycleOwner.get().lifecycle.addObserver(container.peerNetworking)
        container.appScope.launch { container.localLibrary.resumeUnfinished() }
        // Conversions the last run left queued or running: reconcile with WorkManager and keep the queue moving.
        container.conversions.start(container.appScope)
        // A recording the last run never finished (killed, crashed, out of battery): rescue it and say so.
        container.appScope.launch {
            val notices = runCatching { container.scoreRecorder.recoverUnfinished() }.getOrDefault(emptyList())
            if (notices.isNotEmpty()) kotlinx.coroutines.withContext(Dispatchers.Main) {
                notices.forEach { android.widget.Toast.makeText(this@StillwaterApp, it, android.widget.Toast.LENGTH_LONG).show() }
            }
        }
        if (container.sharingPrefs.background.value) runCatching { app.stillwater.peer.SharingService.start(this) }
        runCatching { app.stillwater.subscriptions.SubscriptionWorker.schedule(this, container.downloadSettings.value.value.wifiOnly) }
        runCatching { app.stillwater.watch.WatchFolderWorker.schedule(this) }
        container.appScope.launch { runCatching { container.watchFolders.scanAll() } }
        // Site data a killed session of the retired assistant browser (#88) left behind; once per install.
        container.appScope.launch(Dispatchers.Main) { runCatching { app.stillwater.ai.LegacyBrowserProfiles(this@StillwaterApp).sweepOnce() } }
        // Unpack the yt-dlp runtime early so the first pasted link previews quickly, and keep it current.
        container.ytDlp.warmUp(container.appScope)
    }
}
