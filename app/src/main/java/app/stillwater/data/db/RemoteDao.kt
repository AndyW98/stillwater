package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Every query is scoped to one peer: there is deliberately no "all remote videos" query. */
@Dao
interface RemoteDao {
    @Query(
        """
        SELECT * FROM remote_videos
        WHERE peerId = :peerId
          AND (:allFolders OR folderId IS :folderId)
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY addedAt DESC
        """,
    )
    fun observeVideos(peerId: String, allFolders: Boolean, folderId: Long?, query: String): Flow<List<RemoteVideoEntity>>

    @Query("SELECT * FROM remote_videos WHERE peerId = :peerId AND remoteId = :remoteId")
    fun observeVideo(peerId: String, remoteId: String): Flow<RemoteVideoEntity?>

    @Query("SELECT * FROM remote_videos WHERE peerId = :peerId AND remoteId = :remoteId")
    suspend fun video(peerId: String, remoteId: String): RemoteVideoEntity?

    @Query("SELECT * FROM remote_folders WHERE peerId = :peerId ORDER BY name COLLATE NOCASE")
    fun observeFolders(peerId: String): Flow<List<RemoteFolderEntity>>

    @Query("DELETE FROM remote_videos WHERE peerId = :peerId")
    suspend fun clearVideos(peerId: String)

    @Query("DELETE FROM remote_folders WHERE peerId = :peerId")
    suspend fun clearFolders(peerId: String)

    @Insert
    suspend fun insertVideos(rows: List<RemoteVideoEntity>)

    @Insert
    suspend fun insertFolders(rows: List<RemoteFolderEntity>)

    /** Replaces a peer's cached catalog atomically with what it just reported. */
    @Transaction
    suspend fun replaceCatalog(peerId: String, folders: List<RemoteFolderEntity>, videos: List<RemoteVideoEntity>) {
        clearVideos(peerId)
        clearFolders(peerId)
        insertFolders(folders)
        insertVideos(videos)
    }

    @Transaction
    suspend fun forget(peerId: String) {
        clearVideos(peerId)
        clearFolders(peerId)
    }
}
