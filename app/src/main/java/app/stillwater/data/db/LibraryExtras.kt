package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** A free-form label; unlike folders, a video can have many. Local library only. */
@Entity(tableName = "tags", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "video_tags",
    primaryKeys = ["videoId", "tagId"],
    foreignKeys = [
        ForeignKey(entity = LocalVideoEntity::class, parentColumns = ["id"], childColumns = ["videoId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tagId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tagId")],
)
data class VideoTagEntity(val videoId: String, val tagId: Long)

data class TagWithCount(val id: Long, val name: String, val videoCount: Int)

@Dao
interface TagDao {
    @Query(
        """SELECT t.id, t.name, COUNT(vt.videoId) AS videoCount FROM tags t
           LEFT JOIN video_tags vt ON vt.tagId = t.id GROUP BY t.id ORDER BY t.name COLLATE NOCASE""",
    )
    fun observeWithCounts(): Flow<List<TagWithCount>>

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE")
    suspend fun all(): List<TagEntity>

    @Query("SELECT * FROM tags WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun byName(name: String): TagEntity?

    @Insert
    suspend fun insert(tag: TagEntity): Long

    @Query("UPDATE tags SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM tags WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT t.* FROM tags t JOIN video_tags vt ON vt.tagId = t.id WHERE vt.videoId = :videoId ORDER BY t.name COLLATE NOCASE")
    fun observeForVideo(videoId: String): Flow<List<TagEntity>>

    @Query("SELECT * FROM video_tags")
    suspend fun allLinks(): List<VideoTagEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun link(rows: List<VideoTagEntity>)

    @Query("DELETE FROM video_tags WHERE videoId = :videoId AND tagId = :tagId")
    suspend fun unlink(videoId: String, tagId: Long)

    @Query("DELETE FROM video_tags WHERE videoId = :videoId")
    suspend fun clearVideo(videoId: String)

    @Transaction
    suspend fun replaceForVideo(videoId: String, tagIds: List<Long>) {
        clearVideo(videoId)
        link(tagIds.map { VideoTagEntity(videoId, it) })
    }
}

/** A device folder whose videos are added to the library automatically. */
@Entity(tableName = "watched_folders", indices = [Index(value = ["treeUri"], unique = true)])
data class WatchedFolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val treeUri: String,
    val name: String,
    /** Library folder new videos go into (null = Unsorted). */
    val targetFolderId: Long?,
    /** true = copy into the library; false = link in place. */
    val copy: Boolean,
    val lastScanAt: Long? = null,
)

@Entity(tableName = "watched_folder_seen", primaryKeys = ["watchId", "documentUri"])
data class WatchedSeenEntity(val watchId: Long, val documentUri: String)

@Dao
interface WatchedFolderDao {
    @Query("SELECT * FROM watched_folders ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<WatchedFolderEntity>>

    @Query("SELECT * FROM watched_folders")
    suspend fun all(): List<WatchedFolderEntity>

    @Query("SELECT * FROM watched_folders WHERE treeUri = :uri")
    suspend fun byUri(uri: String): WatchedFolderEntity?

    @Insert
    suspend fun insert(w: WatchedFolderEntity): Long

    @Query("UPDATE watched_folders SET lastScanAt = :at WHERE id = :id")
    suspend fun scanned(id: Long, at: Long)

    @Query("DELETE FROM watched_folders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT documentUri FROM watched_folder_seen WHERE watchId = :id")
    suspend fun seen(id: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markSeen(rows: List<WatchedSeenEntity>)

    @Query("DELETE FROM watched_folder_seen WHERE watchId = :id")
    suspend fun clearSeen(id: Long)
}
