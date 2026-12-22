package app.stillwater.backup

import android.content.Context
import android.net.Uri

/**
 * Whether a restore may relink the backed-up [reference]: another app still lets Stillwater read it. Stillwater can
 * always open its own providers (notes' versions, exported chats), so those are refused without opening them. Otherwise
 * a tampered backup could add the app's private files to the library, which peers can stream (#117).
 */
internal fun canRelink(context: Context, reference: String): Boolean {
    val uri = Uri.parse(reference)
    // Android accepts "user@authority" too.
    val authority = uri.authority?.substringAfterLast('@') ?: return false
    if (authority == context.packageName || authority.startsWith("${context.packageName}.")) return false
    return runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.close() != null }.getOrDefault(false)
}
