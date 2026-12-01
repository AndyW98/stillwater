package app.stillwater.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import androidx.core.net.toUri
import app.stillwater.score.MusicXml
import app.stillwater.source.OpenTarget

/**
 * The one way Stillwater hands a library file to another app ("Open", "Open with…"): ACTION_VIEW with temporary read
 * access to its URI. Returns false when no suitable app takes it, so the caller can fall back (MusicXML: Stillwater's
 * own viewer).
 *
 * MusicXML only goes to apps that declare a real type for it: an app registered for "any file" (Termux, file
 * managers) matches every type, so it would otherwise win each time and Stillwater's viewer would never show.
 * [anyApp] (an explicit "Open with another app") offers every app through Android's chooser instead.
 */
fun openExternally(context: Context, target: OpenTarget.External, anyApp: Boolean = false): Boolean {
    val uri = target.uri.toUri()
    fun view(type: String) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    if (anyApp) {
        val chooser = Intent.createChooser(view(target.mimeType ?: "*/*"), "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(chooser) }.isSuccess
    }
    if (MusicXml.isMusicXml(target.mimeType)) {
        val intent = view(target.mimeType!!)
        val handlers = handlers(context.packageManager, intent)
        val real = handlers.filterNot { isCatchAll(it.filter) }
        if (real.isEmpty()) return false
        val only = real.singleOrNull()?.activityInfo
        val launch = if (only != null) {
            intent.setComponent(ComponentName(only.packageName, only.name))
        } else {
            Intent.createChooser(intent, "Open with")
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, (handlers - real.toSet())
                    .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(launch) }.isSuccess
    }
    return try {
        context.startActivity(view(target.mimeType ?: "*/*"))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

private fun handlers(pm: PackageManager, intent: Intent): List<ResolveInfo> {
    val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER
    return if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
    } else {
        @Suppress("DEPRECATION") pm.queryIntentActivities(intent, flags)
    }
}

/** An app that matched only because it takes any file (the all-types wildcard): its filter names no real type. */
internal fun isCatchAll(filter: IntentFilter?): Boolean {
    if (filter == null) return true
    val types = (0 until filter.countDataTypes()).map { filter.getDataType(it) }
    return types.isEmpty() || types.all { isWildcardType(it) }
}

/** The all-types wildcard, in the form an app declares it or the shortened form IntentFilter stores it in. */
internal fun isWildcardType(type: String) = type == "*" || type == "*/*"
