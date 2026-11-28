package app.stillwater

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.ui.AppViewModel
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.StillwaterTheme

class MainActivity : ComponentActivity() {
    private val container get() = (application as StillwaterApp).container

    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) container.peerNetworking.restart()
    }

    /** Text shared into the app, buffered until the UI is ready. */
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
            StillwaterTheme(palette) {
                val vm: AppViewModel = viewModel { AppViewModel(container) }
                LaunchedEffect(vm) {
                    // Share intents arrive at launch or (singleTask) via onNewIntent.
                    for (text in shareIntents) vm.handleSharedText(text)
                }
                StillwaterRoot(vm, calculateWindowSizeClass(this).widthSizeClass)
            }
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
