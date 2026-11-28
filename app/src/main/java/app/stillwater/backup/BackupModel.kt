package app.stillwater.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `stillwater-backup.json`. New fields must have defaults so older backups keep loading;
 * bump [FORMAT] only for incompatible changes.
 */
@Serializable
data class BackupManifest(
    val format: Int = FORMAT,
    val exportedAt: Long,
    val appVersion: String,
    val device: String,
    val folders: List<BackupFolder> = emptyList(),
    val videos: List<BackupVideo> = emptyList(),
    val playback: List<BackupPlayback> = emptyList(),
    val peers: List<BackupPeer> = emptyList(),
    val tags: List<BackupTag> = emptyList(),
    val subscriptions: List<BackupSubscription> = emptyList(),
) {
    companion object {
        const val FORMAT = 1
        const val FILE_NAME = "stillwater-backup.json"
        const val VIDEOS_DIR = "videos"
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    }
}

@Serializable data class BackupFolder(val id: Long, val name: String)

@Serializable
data class BackupVideo(
    val id: String,
    val title: String,
    val folderId: Long? = null,
    /** "REMOTE_LINK" or "LOCAL_FILE". */
    val origin: String,
    /** "MANAGED" or "REFERENCE". */
    val storageMode: String,
    val sourceUrl: String? = null,
    /** For REFERENCE videos: the user's own file. */
    val referenceUri: String? = null,
    val durationMs: Long? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val addedAt: Long,
    /** Path of the copied video inside the backup, when files were included. */
    val file: String? = null,
    val favorite: Boolean = false,
    val tagIds: List<Long> = emptyList(),
)

@Serializable data class BackupPlayback(val key: String, val positionMs: Long, val durationMs: Long? = null, val watched: Boolean, val updatedAt: Long)
@Serializable data class BackupPeer(val installId: String, val name: String)
@Serializable data class BackupTag(val id: Long, val name: String)
@Serializable data class BackupSubscription(val url: String, val title: String? = null, val folderId: Long? = null, val quality: String? = null)

/** Readable, unique file names for the backup's videos/ folder. */
object BackupNames {
    private val illegal = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    fun sanitize(name: String, maxLength: Int = 80): String =
        name.replace(illegal, "_").replace(Regex("\\s+"), " ").trim().trim('.').take(maxLength).trim().ifBlank { "Untitled" }

    /** Returns `videos/<folder>/<title>.<ext>`, adding " (2)", " (3)"… if [taken] already has it. */
    fun videoPath(folder: String?, title: String, ext: String, taken: MutableSet<String>): String {
        val dir = "${BackupManifest.VIDEOS_DIR}/${sanitize(folder ?: "Unsorted")}"
        val base = sanitize(title)
        val e = ext.lowercase().filter { it.isLetterOrDigit() }.ifBlank { "mp4" }
        var candidate = "$dir/$base.$e"
        var n = 2
        while (!taken.add(candidate.lowercase())) candidate = "$dir/$base ($n).$e".also { n++ }
        return candidate
    }
}
