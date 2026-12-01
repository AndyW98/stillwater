package app.stillwater.ui

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import app.stillwater.source.OpenTarget

/**
 * "Open with": the one way Stillwater hands a library file to another app. It always shows Android's chooser, with
 * temporary read access to the file's URI, so the person picks the app. Stillwater never opens files in other apps
 * on its own: tapping a file opens it inside Stillwater. Returns false when no app can open it.
 */
fun openExternally(context: Context, target: OpenTarget.External): Boolean {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(target.uri.toUri(), target.mimeType ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(chooser) }.isSuccess
}
