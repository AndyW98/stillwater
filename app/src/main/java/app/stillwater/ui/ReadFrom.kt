package app.stillwater.ui

import android.content.Context
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Reads a small file into memory: this device's file or content URI, or a peer's stream (never stored here). */
internal suspend fun <T> readFrom(context: Context, http: OkHttpClient, uri: String, read: (InputStream) -> T): T = withContext(Dispatchers.IO) {
    val u = uri.toUri()
    when (u.scheme) {
        "file" -> File(requireNotNull(u.path)).inputStream().use(read)
        "content" -> (context.contentResolver.openInputStream(u) ?: throw FileNotFoundException(uri)).use(read)
        "http", "https" -> http.newCall(Request.Builder().url(uri).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Device responded ${r.code}")
            r.body.byteStream().use(read)
        }
        else -> throw IOException("Unsupported address")
    }
}
