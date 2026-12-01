package app.stillwater.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import app.stillwater.source.OpenTarget

/**
 * The one way Stillwater hands a library file to another app ("Open", "Open with…"): ACTION_VIEW with temporary read
 * access to its URI. If nothing handles the file's own type, related types are tried (e.g. MusicXML apps that only
 * register XML). Returns false when no app can open it.
 */
fun openExternally(context: Context, target: OpenTarget.External): Boolean {
    val types = listOfNotNull(target.mimeType) + FALLBACK_TYPES[target.mimeType].orEmpty() + "*/*"
    for (type in types.distinct()) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(target.uri.toUri(), type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // try the next type
        }
    }
    return false
}

private val FALLBACK_TYPES = mapOf(
    "application/vnd.recordare.musicxml+xml" to listOf("application/xml", "text/xml"),
)
