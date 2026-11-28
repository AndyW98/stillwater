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
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.ui.AppViewModel
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.StillwaterTheme

class MainActivity : ComponentActivity() {
    private val container get() = (application as StillwaterApp).container

    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) container.peerNetworking.restart()
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        requestLocalNetworkIfNeeded()
        setContent {
            StillwaterTheme {
                val vm: AppViewModel = viewModel { AppViewModel(container) }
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
