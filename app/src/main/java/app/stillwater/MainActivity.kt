package app.stillwater

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.lifecycle.viewmodel.compose.viewModel
import app.stillwater.ui.AppViewModel
import app.stillwater.ui.shell.StillwaterRoot
import app.stillwater.ui.theme.StillwaterTheme

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as StillwaterApp).container
        setContent {
            StillwaterTheme {
                val vm: AppViewModel = viewModel { AppViewModel(container) }
                StillwaterRoot(vm, calculateWindowSizeClass(this).widthSizeClass)
            }
        }
    }
}
