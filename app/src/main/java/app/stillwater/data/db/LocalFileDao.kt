package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import kotlinx.coroutines.flow.Flow

/** A name attached to a file: a tag or a music label. */
data class FileName(val fileId: String, val name: String)

@Dao
interface LocalFileDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(file: LocalFileEntity)

    @Transaction
    @Query("SELECT * FROM local_files WHERE id = :id")
    suspend fun get(id: String): LocalFileWithDetails?

    @Transaction
    @Query("SELECT * FROM local_files ORDER BY addedAt ASC")
    suspend fun all(): List<LocalFileWithDetails>

    @Query("SELECT id FROM local_files")
    suspend fun allIds(): List<String>

    @Transaction
    @Query("SELECT * FROM local_files WHERE id = :id")
    fun observe(id: String): Flow<LocalFileWithDetails?>

    /**
     * [allFolders] = true ignores [folderId]; otherwise `folderId IS :folderId` matches
     * a specific folder, or the unsorted bucket when [folderId] is null.
     */
    @Transaction
    @Query(
        """
        SELECT * FROM local_files
        WHERE (:allFolders OR folderId IS :folderId)
        ORDER BY addedAt DESC
        """,
    )
    fun observeList(allFolders: Boolean, folderId: Long?): Flow<List<LocalFileWithDetails>>

    /** Local copy previously downloaded from a peer item (matched by its provenance URL). */
    @Transaction
    @Query("SELECT * FROM local_files WHERE sourceUrl = :sourceUrl ORDER BY addedAt DESC LIMIT 1")
    fun observeBySourceUrl(sourceUrl: String): Flow<LocalFileWithDetails?>

    @Transaction
    @Query("SELECT * FROM local_files WHERE favorite = 1 ORDER BY addedAt DESC")
    fun observeFavorites(): Flow<List<LocalFileWithDetails>>

    @Transaction
    @Query(
        """SELECT f.* FROM local_files f JOIN file_tags ft ON ft.fileId = f.id WHERE ft.tagId = :tagId
           ORDER BY f.addedAt DESC""",
    )
    fun observeTagged(tagId: Long): Flow<List<LocalFileWithDetails>>

    /** Every name a file can be found by besides its title: its tags and its music labels, hidden ones included (#83). */
    @Query(
        """SELECT ft.fileId AS fileId, t.name AS name FROM file_tags ft JOIN tags t ON t.id = ft.tagId
           UNION ALL
           SELECT fl.fileId AS fileId, l.name AS name FROM file_music_labels fl JOIN music_labels l ON l.id = fl.labelId""",
    )
    fun observeNames(): Flow<List<FileName>>

    @Query(
        """SELECT fl.fileId AS fileId, l.name AS name FROM file_music_labels fl JOIN music_labels l ON l.id = fl.labelId
           WHERE l.kind = 'COMPOSER' ORDER BY l.name COLLATE NOCASE""",
    )
    fun observeComposers(): Flow<List<FileName>>

    @Transaction
    @Query("SELECT * FROM local_files WHERE sourceUrl IN (:urls) OR pageUrl IN (:urls) LIMIT 1")
    suspend fun findByUrl(urls: List<String>): LocalFileWithDetails?

    @Query(
        """SELECT u FROM (SELECT sourceUrl AS u FROM local_files WHERE sourceUrl IN (:urls)
           UNION SELECT pageUrl AS u FROM local_files WHERE pageUrl IN (:urls))""",
    )
    suspend fun matchingUrls(urls: List<String>): List<String>

    @Query("SELECT DISTINCT input FROM local_files WHERE input IN (:inputs)")
    suspend fun matchingInputs(inputs: List<String>): List<String>

    @Transaction
    @Query("SELECT * FROM local_files WHERE title = :title COLLATE NOCASE AND sizeBytes = :size LIMIT 1")
    suspend fun findByTitleAndSize(title: String, size: Long): LocalFileWithDetails?

    @Transaction
    @Query("SELECT * FROM local_files WHERE folderId = :folderId")
    suspend fun inFolder(folderId: Long): List<LocalFileWithDetails>

    @Transaction
    @Query("SELECT * FROM local_files WHERE status = 'READY' ORDER BY addedAt DESC")
    suspend fun allReady(): List<LocalFileWithDetails>

    /** Everything not yet in the library: queued, in progress, paused or failed. */
    @Transaction
    @Query("SELECT * FROM local_files WHERE status != 'READY' ORDER BY addedAt ASC")
    fun observeNotReady(): Flow<List<LocalFileWithDetails>>

    @Query("SELECT id FROM local_files WHERE status = 'FAILED'")
    suspend fun failedIds(): List<String>

    @Transaction
    @Query("SELECT * FROM local_files WHERE status IN ('PENDING','ACQUIRING','PROBING')")
    suspend fun unfinished(): List<LocalFileWithDetails>

    @Query("SELECT COUNT(*) FROM local_files WHERE location = :location")
    suspend fun countWithLocation(location: String): Int

    @Query("UPDATE local_files SET status = :status, progress = :progress, error = NULL WHERE id = :id")
    suspend fun setStatus(id: String, status: IngestStatus, progress: Float?)

    /** Returns the number of rows updated (0 if the file was deleted meanwhile). */
    @Query(
        """
        UPDATE local_files SET status = 'READY', progress = NULL, error = NULL,
            title = :title, location = :location, sourceUrl = :sourceUrl,
            sizeBytes = :sizeBytes, mimeType = :mimeType, thumbnailPath = :thumbnailPath, pageUrl = :pageUrl,
            kind = :kind
        WHERE id = :id
        """,
    )
    suspend fun markReady(
        id: String, title: String, location: String, sourceUrl: String?,
        sizeBytes: Long?, mimeType: String?, thumbnailPath: String?, pageUrl: String?, kind: FileKind,
    ): Int

    @Query("UPDATE local_files SET status = 'FAILED', progress = NULL, error = :message WHERE id = :id")
    suspend fun markFailed(id: String, message: String)

    @Query("UPDATE local_files SET folderId = :folderId, location = :location WHERE id = :id")
    suspend fun moveTo(id: String, folderId: Long?, location: String?)

    @Query("UPDATE local_files SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    /** What the files are for (#65); null clears it. */
    @Query("UPDATE local_files SET role = :role WHERE id IN (:ids)")
    suspend fun setRole(ids: List<String>, role: app.stillwater.core.model.ContentRole?)

    @Query("UPDATE local_files SET title = :title, titleIsExplicit = 1 WHERE id = :id")
    suspend fun rename(id: String, title: String)

    @Query("UPDATE local_files SET thumbnailPath = :thumbnailPath, sizeBytes = COALESCE(:sizeBytes, sizeBytes) WHERE id = :id")
    suspend fun updateProbe(id: String, thumbnailPath: String?, sizeBytes: Long?): Int

    @Query("DELETE FROM local_files WHERE id = :id")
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
        FROM folders f LEFT JOIN local_files v ON v.folderId = f.id
        GROUP BY f.id ORDER BY f.name COLLATE NOCASE
        """,
    )
    fun observeWithCounts(): Flow<List<FolderWithCount>>

    @Query("SELECT COUNT(*) FROM local_files WHERE folderId IS NULL")
    fun observeUnsortedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM local_files")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM folders WHERE name = :name COLLATE NOCASE AND id != :exceptId")
    suspend fun countNamed(name: String, exceptId: Long = -1): Int

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
}
