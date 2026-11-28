package app.stillwater.ui.player

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Shared between the activity (which enters picture-in-picture) and the player screen (which knows
 * whether something is playing).
 */
class PipController {
    /** True while a video is playing on screen, so leaving the app should enter PiP. */
    var wantsPip by mutableStateOf(false)
    /** Set by the activity while in picture-in-picture: render only the video. */
    var inPip by mutableStateOf(false)
}

val LocalPip = compositionLocalOf { PipController() }
