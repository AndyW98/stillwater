package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.stillwater.core.model.IngestStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalVideoDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(video: LocalVideoEntity)

    @Query("SELECT * FROM local_videos WHERE id = :id")
    suspend fun get(id: String): LocalVideoEntity?

    @Query("SELECT * FROM local_videos ORDER BY addedAt ASC")
    suspend fun all(): List<LocalVideoEntity>

    @Query("SELECT id FROM local_videos")
    suspend fun allIds(): List<String>

    @Query("SELECT * FROM local_videos WHERE id = :id")
    fun observe(id: String): Flow<LocalVideoEntity?>

    /**
     * [allFolders] = true ignores [folderId]; otherwise `folderId IS :folderId` matches
     * a specific folder, or the unsorted bucket when [folderId] is null.
     */
    @Query(
        """
        SELECT * FROM local_videos
        WHERE (:allFolders OR folderId IS :folderId)
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY addedAt DESC
        """,
    )
    fun observeList(allFolders: Boolean, folderId: Long?, query: String): Flow<List<LocalVideoEntity>>

    /** Local copy previously downloaded from a peer item (matched by its provenance URL). */
    @Query("SELECT * FROM local_videos WHERE sourceUrl = :sourceUrl ORDER BY addedAt DESC LIMIT 1")
    fun observeBySourceUrl(sourceUrl: String): Flow<LocalVideoEntity?>

    @Query(
        """SELECT * FROM local_videos WHERE favorite = 1
           AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\') ORDER BY addedAt DESC""",
    )
    fun observeFavorites(query: String): Flow<List<LocalVideoEntity>>

    @Query(
        """SELECT v.* FROM local_videos v JOIN video_tags vt ON vt.videoId = v.id WHERE vt.tagId = :tagId
           AND (:query = '' OR v.title LIKE '%' || :query || '%' ESCAPE '\') ORDER BY v.addedAt DESC""",
    )
    fun observeTagged(tagId: Long, query: String): Flow<List<LocalVideoEntity>>

    @Query("SELECT * FROM local_videos WHERE sourceUrl IN (:urls) OR pageUrl IN (:urls) LIMIT 1")
    suspend fun findByUrl(urls: List<String>): LocalVideoEntity?

    @Query(
        """SELECT u FROM (SELECT sourceUrl AS u FROM local_videos WHERE sourceUrl IN (:urls)
           UNION SELECT pageUrl AS u FROM local_videos WHERE pageUrl IN (:urls))""",
    )
    suspend fun matchingUrls(urls: List<String>): List<String>

    @Query("SELECT * FROM local_videos WHERE title = :title COLLATE NOCASE AND sizeBytes = :size LIMIT 1")
    suspend fun findByTitleAndSize(title: String, size: Long): LocalVideoEntity?

    @Query("SELECT * FROM local_videos WHERE folderId = :folderId")
    suspend fun inFolder(folderId: Long): List<LocalVideoEntity>

    @Query("SELECT * FROM local_videos WHERE status = 'READY' ORDER BY addedAt DESC")
    suspend fun allReady(): List<LocalVideoEntity>

    /** Everything not yet in the library: queued, in progress, paused or failed. */
    @Query("SELECT * FROM local_videos WHERE status != 'READY' ORDER BY addedAt ASC")
    fun observeNotReady(): Flow<List<LocalVideoEntity>>

    @Query("SELECT id FROM local_videos WHERE status = 'FAILED'")
    suspend fun failedIds(): List<String>

    @Query("SELECT * FROM local_videos WHERE status IN ('PENDING','ACQUIRING','PROBING')")
    suspend fun unfinished(): List<LocalVideoEntity>

    @Query("SELECT COUNT(*) FROM local_videos WHERE location = :location")
    suspend fun countWithLocation(location: String): Int

    @Query("UPDATE local_videos SET status = :status, progress = :progress, error = NULL WHERE id = :id")
    suspend fun setStatus(id: String, status: IngestStatus, progress: Float?)

    @Query(
        """
        UPDATE local_videos SET status = 'READY', progress = NULL, error = NULL,
            title = :title, location = :location, sourceUrl = :sourceUrl, durationMs = :durationMs,
            sizeBytes = :sizeBytes, mimeType = :mimeType, width = :width, height = :height,
            thumbnailPath = :thumbnailPath, pageUrl = :pageUrl
        WHERE id = :id
        """,
    )
    suspend fun markReady(
        id: String, title: String, location: String, sourceUrl: String?, durationMs: Long?,
        sizeBytes: Long?, mimeType: String?, width: Int?, height: Int?, thumbnailPath: String?, pageUrl: String?,
    )

    @Query("UPDATE local_videos SET status = 'FAILED', progress = NULL, error = :message WHERE id = :id")
    suspend fun markFailed(id: String, message: String)

    @Query("UPDATE local_videos SET folderId = :folderId, location = :location WHERE id = :id")
    suspend fun moveTo(id: String, folderId: Long?, location: String?)

    @Query("UPDATE local_videos SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE local_videos SET title = :title, titleIsExplicit = 1 WHERE id = :id")
    suspend fun rename(id: String, title: String)

    @Query(
        """UPDATE local_videos SET durationMs = :durationMs, width = :width, height = :height,
           thumbnailPath = :thumbnailPath, sizeBytes = COALESCE(:sizeBytes, sizeBytes) WHERE id = :id""",
    )
    suspend fun updateProbe(id: String, durationMs: Long?, width: Int?, height: Int?, thumbnailPath: String?, sizeBytes: Long?)

    @Query("DELETE FROM local_videos WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface FolderDao {
    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun get(id: Long): FolderEntity?

    @Query("SELECT * FROM folders ORDER BY id")
    suspend fun all(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun byName(name: String): FolderEntity?

    @Query(
        """
        SELECT f.id, f.name, COUNT(v.id) AS videoCount
        FROM folders f LEFT JOIN local_videos v ON v.folderId = f.id
        GROUP BY f.id ORDER BY f.name COLLATE NOCASE
        """,
    )
    fun observeWithCounts(): Flow<List<FolderWithCount>>

    @Query("SELECT COUNT(*) FROM local_videos WHERE folderId IS NULL")
    fun observeUnsortedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM local_videos")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM folders WHERE name = :name COLLATE NOCASE AND id != :exceptId")
    suspend fun countNamed(name: String, exceptId: Long = -1): Int

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
}
