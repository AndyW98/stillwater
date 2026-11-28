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

    private val shareIntents = kotlinx.coroutines.channels.Channel<String?>(kotlinx.coroutines.channels.Channel.BUFFERED)

    private fun handleIntent(intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            shareIntents.trySend(intent.getStringExtra(android.content.Intent.EXTRA_TEXT))
            intent.action = null // don't re-handle on recreation
        }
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
                    for (text in shareIntents) vm.handleSharedText(text)
                }
                LaunchedEffect(vm) {
                    repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                        vm.events.collect { e ->
                            when (e) {
                                is app.stillwater.ui.UiEvent.OpenExternal -> openExternally(e.target, vm)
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

    /** "Open with…": hands a file to another app with temporary read access to its URI. */
    private fun openExternally(target: app.stillwater.source.OpenTarget.External, vm: AppViewModel) {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(android.net.Uri.parse(target.uri), target.mimeType ?: "*/*")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            vm.showMessage("No app on this device can open this file")
        }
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
