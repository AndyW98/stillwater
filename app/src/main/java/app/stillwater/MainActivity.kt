package app.stillwater

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.ui.AppViewModel
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.StillwaterTheme

/** FragmentActivity (a ComponentActivity) because the biometric prompt needs one. */
class MainActivity : FragmentActivity() {
    private val container get() = (application as StillwaterApp).container

    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) container.peerNetworking.restart()
    }

    /** Text shared into the app, buffered until the UI is ready. */
    private val pip = app.stillwater.ui.player.PipController()

    private fun pipParams(): android.app.PictureInPictureParams =
        android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational(16, 9))
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(pip.wantsPip) }
            .build()

    /** Pre-Android 12: enter picture-in-picture when the user leaves mid-video. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pip.wantsPip && Build.VERSION.SDK_INT < 31) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip.inPip = isInPictureInPictureMode
    }

    /** "Save a copy…": the picker needs the file's name and type, so the pending request waits here. */
    private var pendingSaveCopy: app.stillwater.ui.UiEvent.SaveCopy? = null
    private var saveCopyVm: AppViewModel? = null
    private val saveCopyPicker = registerForActivityResult(app.stillwater.ui.CreateDocumentOfType()) { dest ->
        val event = pendingSaveCopy.also { pendingSaveCopy = null }
        if (dest != null && event != null) saveCopyVm?.saveCopyTo(event, dest.toString(), resolverIo)
    }

    private val resolverIo = object : app.stillwater.ui.ContentIo {
        override fun openInput(uri: String) = contentResolver.openInputStream(android.net.Uri.parse(uri))
        override fun openOutput(uri: String) = contentResolver.openOutputStream(android.net.Uri.parse(uri), "wt")
    }

    /** What other apps shared or opened with us, buffered until the UI is ready. */
    private val shareIntents = kotlinx.coroutines.channels.Channel<app.stillwater.ui.IncomingShare>(kotlinx.coroutines.channels.Channel.BUFFERED)
    private val convertedScores = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.BUFFERED)

    private fun handleIntent(intent: android.content.Intent?) {
        if (intent?.action == app.stillwater.score.ScoreConversionWorker.OPEN_SCORE) {
            intent.data?.takeIf { it.scheme == "stillwater" && it.authority == "score-conversion" }
                ?.pathSegments?.singleOrNull()?.takeIf(app.stillwater.storage.SafeIds::isSafe)?.let { convertedScores.trySend(it) }
            intent.action = null
            return
        }
        val share = app.stillwater.ui.IncomingShare.parse(intent) ?: return
        shareIntents.trySend(share)
        intent?.action = null // don't re-handle on recreation
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        container.appLock.onForeground()
    }

    override fun onStop() {
        super.onStop()
        // Not while in picture-in-picture: the video is still on screen.
        if (!isInPictureInPictureMode) container.appLock.onBackground()
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        requestLocalNetworkIfNeeded()
        setContent {
            val palette by container.themeStore.palette.collectAsStateWithLifecycle()
            // System bar icons follow the chosen theme, not the system's dark mode.
            LaunchedEffect(palette.isDark) {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !palette.isDark
                    isAppearanceLightNavigationBars = !palette.isDark
                }
            }
            val lockPrefs by container.appLock.settings.collectAsStateWithLifecycle()
            val locked by container.appLock.locked.collectAsStateWithLifecycle()
            LaunchedEffect(lockPrefs.hideInRecents) {
                if (lockPrefs.hideInRecents) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            // Android 12+: keep the auto-enter flag in sync with whether a video is playing.
            LaunchedEffect(pip.wantsPip) { runCatching { setPictureInPictureParams(pipParams()) } }
            androidx.compose.runtime.CompositionLocalProvider(app.stillwater.ui.player.LocalPip provides pip) {
            StillwaterTheme(palette) {
                val vm: AppViewModel = viewModel { AppViewModel(container) }
                LaunchedEffect(vm) {
                    // Share intents arrive at launch or (singleTask) via onNewIntent.
                    for (share in shareIntents) when (share) {
                        is app.stillwater.ui.IncomingShare.Text -> vm.handleSharedText(share.text)
                        // Imported as copies: the grant on these URIs is temporary. Never opened in another app.
                        // Copied into staging now, while the sender's grant is valid, then imported from the copy.
                        is app.stillwater.ui.IncomingShare.Files -> {
                            val staged = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val picked = app.stillwater.ui.IncomingShare.pick(contentResolver, share.uris)
                                app.stillwater.ui.IncomingShare.stage(contentResolver, picked, container.storage::newSharedInput)
                            }
                            vm.addSharedFiles(staged)
                        }
                    }
                }
                LaunchedEffect(vm, locked) {
                    if (!locked) for (fileId in convertedScores) vm.openConvertedScore(fileId)
                }
                LaunchedEffect(vm) {
                    repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                        vm.events.collect { e ->
                            when (e) {
                                is app.stillwater.ui.UiEvent.OpenWith -> openWith(e.target, vm)
                                is app.stillwater.ui.UiEvent.Share ->
                                    if (!app.stillwater.ui.ShareFiles.start(this@MainActivity, e.files)) vm.showMessage("No app on this device can take these files")
                                is app.stillwater.ui.UiEvent.SaveCopy -> {
                                    pendingSaveCopy = e
                                    saveCopyVm = vm
                                    saveCopyPicker.launch(e)
                                }
                            }
                        }
                    }
                }
                StillwaterRoot(vm, calculateWindowSizeClass(this).widthSizeClass, locked = locked)
                if (locked && !pip.inPip) app.stillwater.lock.LockScreen(onUnlocked = container.appLock::unlocked)
            }
            }
        }
    }

    /** "Open with…": Android's chooser, see [app.stillwater.ui.openExternally]. */
    private fun openWith(target: app.stillwater.source.OpenTarget.External, vm: AppViewModel) {
        if (!app.stillwater.ui.openExternally(this, target)) vm.showMessage("No app on this device can open this file")
    }

    /**
     * Android 17 (API 37) adds ACCESS_LOCAL_NETWORK. Requesting it is harmless if the platform
     * treats it as install-time; without it LAN serving/discovery may be blocked.
     */
    private fun requestLocalNetworkIfNeeded() {
        if (Build.VERSION.SDK_INT < 37) return
        val perm = "android.permission.ACCESS_LOCAL_NETWORK"
        if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
            localNetworkPermission.launch(perm)
        }
    }
}
