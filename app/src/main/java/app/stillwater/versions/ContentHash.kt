package app.stillwater.versions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.MessageDigest

/** Content identity for a file: the same bytes on two devices give the same hash, so they share a version tree. */
object ContentHash {
    /** Lower-case hex SHA-256 of [stream]; reads it to the end (does not close it). */
    suspend fun sha256(stream: InputStream): String = withContext(Dispatchers.IO) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }
}
