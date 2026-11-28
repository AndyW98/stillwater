package app.stillwater.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.stillwater.core.model.IngestStatus
import app.stillwater.core.model.Origin
import app.stillwater.core.model.Provenance
import app.stillwater.core.model.StorageMode

@Entity(tableName = "folders", indices = [Index(value = ["name"], unique = true)])
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

/**
 * This device's own library. Content that lives on peers is NOT stored here (it has its own
 * table), so a query on this table can never return a mix of local and remote rows.
 */
@Entity(
    tableName = "local_videos",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("folderId"), Index("addedAt"), Index("title")],
)
data class LocalVideoEntity(
    @PrimaryKey val id: String,
    val title: String,
    val titleIsExplicit: Boolean,
    val origin: Origin,
    val storageMode: StorageMode,
    /** Original ingest input: the pasted URL or the picked content URI. */
    val input: String,
    val sourceUrl: String?,
    /** Relative path under the library root (MANAGED) or a content URI (REFERENCE); null until acquired. */
    val location: String?,
    val folderId: Long?,
    val durationMs: Long?,
    val sizeBytes: Long?,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val thumbnailPath: String?,
    val addedAt: Long,
    val status: IngestStatus,
    val progress: Float?,
    val error: String?,
    @ColumnInfo(defaultValue = "LOCAL") val provenance: Provenance = Provenance.LOCAL,
    /** Requested download quality for extractor-handled links (kept so retries match). */
    val downloadQuality: String? = null,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    /** Canonical page URL reported by the extractor (e.g. youtube.com/watch?v=… for a youtu.be link). */
    val pageUrl: String? = null,
)

data class FolderWithCount(
    val id: Long,
    val name: String,
    val videoCount: Int,
)

/**
 * The peer allowlist. Only devices listed here ever appear as sources; discovery results for
 * anything else are ignored except while the user is actively adding a device in Settings.
 */
@Entity(tableName = "peers")
data class PeerEntity(
    /** Stable per-install id advertised in the NSD TXT record and /info. */
    @PrimaryKey val installId: String,
    /** Device name as last seen in discovery (shown in the UI instead of an IP). */
    val name: String,
    val addedAt: Long,
)

/**
 * Cached catalog of a peer's library (content that lives ELSEWHERE and is streamed on demand).
 * Kept in its own table, keyed by peer, so it can never be listed together with local rows.
 */
@Entity(tableName = "remote_videos", primaryKeys = ["peerId", "remoteId"], indices = [Index("peerId")])
data class RemoteVideoEntity(
    val peerId: String,
    val remoteId: String,
    val title: String,
    val folderId: Long?,
    val durationMs: Long?,
    val sizeBytes: Long?,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val addedAt: Long,
    val hasThumbnail: Boolean,
    val syncedAt: Long,
    /** Comma-separated subtitle languages the peer offers. */
    @ColumnInfo(defaultValue = "") val subtitleLangs: String = "",
    @ColumnInfo(defaultValue = "PEER") val provenance: Provenance = Provenance.PEER,
)

@Entity(tableName = "remote_folders", primaryKeys = ["peerId", "remoteId"])
data class RemoteFolderEntity(
    val peerId: String,
    val remoteId: Long,
    val name: String,
)
