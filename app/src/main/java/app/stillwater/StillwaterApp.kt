package app.stillwater

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.launch

open class StillwaterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.peerManager.start()
        // LAN serving + discovery follow the app's foreground lifecycle.
        ProcessLifecycleOwner.get().lifecycle.addObserver(container.peerNetworking)
        container.appScope.launch { container.localLibrary.resumeUnfinished() }
        if (container.sharingPrefs.background.value) runCatching { app.stillwater.peer.SharingService.start(this) }
        runCatching { app.stillwater.subscriptions.SubscriptionWorker.schedule(this, container.downloadSettings.value.value.wifiOnly) }
        runCatching { app.stillwater.watch.WatchFolderWorker.schedule(this) }
        container.appScope.launch { runCatching { container.watchFolders.scanAll() } }
        // Unpack the yt-dlp runtime early so the first pasted link previews quickly.
        if (android.os.Build.FINGERPRINT != "robolectric") {
            (container.linkExtractor as? app.stillwater.extract.YtDlpLinkExtractor)?.warmUp(container.appScope)
        }
    }
}
