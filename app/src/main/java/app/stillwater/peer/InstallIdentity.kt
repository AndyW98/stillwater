package app.stillwater.peer

import android.content.Context
import java.util.UUID

/** A random id generated once per install; how peers recognise each other across IP changes. */
class InstallIdentity(context: Context) {
    private val prefs = context.getSharedPreferences("identity", Context.MODE_PRIVATE)

    val installId: String = prefs.getString(KEY, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(KEY, it).apply()
    }

    private companion object { const val KEY = "install_id" }
}
