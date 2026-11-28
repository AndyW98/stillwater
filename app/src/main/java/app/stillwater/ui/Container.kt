package app.stillwater.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.stillwater.AppContainer
import app.stillwater.StillwaterApp

@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as StillwaterApp).container
