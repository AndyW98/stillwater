package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import app.stillwater.versions.RemoteFileVersionEntity
import kotlinx.coroutines.flow.Flow

/** Every query is scoped to one peer: there is deliberately no "all remote files" query. */
@Dao
interface RemoteDao {
    @Query(
        """
        SELECT $WITH_DETAILS
        WHERE f.peerId = :peerId
          AND (:allFolders OR f.folderId IS :folderId)
          AND (:query = '' OR f.title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY f.addedAt DESC
        """,
    )
    fun observeFiles(peerId: String, allFolders: Boolean, folderId: Long?, query: String): Flow<List<RemoteFileWithDetails>>

    @Query("SELECT $WITH_DETAILS WHERE f.peerId = :peerId AND f.remoteId = :remoteId")
    fun observeFile(peerId: String, remoteId: String): Flow<RemoteFileWithDetails?>

    @Query("SELECT $WITH_DETAILS WHERE f.peerId = :peerId AND f.remoteId = :remoteId")
    suspend fun file(peerId: String, remoteId: String): RemoteFileWithDetails?

    @Query("SELECT * FROM remote_folders WHERE peerId = :peerId ORDER BY name COLLATE NOCASE")
    fun observeFolders(peerId: String): Flow<List<RemoteFolderEntity>>

    /** Details rows go with their file rows (ON DELETE CASCADE). */
    @Query("DELETE FROM remote_files WHERE peerId = :peerId")
    suspend fun clearFiles(peerId: String)

    @Query("DELETE FROM remote_folders WHERE peerId = :peerId")
    suspend fun clearFolders(peerId: String)

    @Insert
    suspend fun insertFiles(rows: List<RemoteFileEntity>)

    @Insert
    suspend fun insertVideoDetails(rows: List<RemoteVideoDetailsEntity>)

    @Insert
    suspend fun insertPdfDetails(rows: List<RemotePdfDetailsEntity>)

    @Insert
    suspend fun insertFolders(rows: List<RemoteFolderEntity>)

    @Insert
    suspend fun insertVersions(rows: List<RemoteFileVersionEntity>)

    /** Replaces a peer's cached catalog atomically with what it just reported. */
    @Transaction
    suspend fun replaceCatalog(
        peerId: String,
        folders: List<RemoteFolderEntity>,
        files: List<RemoteFileEntity>,
        videoDetails: List<RemoteVideoDetailsEntity>,
        pdfDetails: List<RemotePdfDetailsEntity>,
        versions: List<RemoteFileVersionEntity> = emptyList(),
    ) {
        clearFiles(peerId)
        clearFolders(peerId)
        insertFolders(folders)
        insertFiles(files)
        insertVideoDetails(videoDetails)
        insertPdfDetails(pdfDetails)
        insertVersions(versions)
    }

    @Transaction
    suspend fun forget(peerId: String) {
        clearFiles(peerId)
        clearFolders(peerId)
    }
}

/** A file row plus its (optional) details, prefixed to match [RemoteFileWithDetails]. */
private const val WITH_DETAILS = """f.*,
    vd.peerId AS vd_peerId, vd.remoteId AS vd_remoteId, vd.durationMs AS vd_durationMs,
    vd.width AS vd_width, vd.height AS vd_height, vd.subtitleLangs AS vd_subtitleLangs,
    pd.peerId AS pd_peerId, pd.remoteId AS pd_remoteId, pd.pageCount AS pd_pageCount,
    (SELECT COUNT(*) FROM remote_file_versions v
        WHERE v.peerId = f.peerId AND v.remoteFileId = f.remoteId) AS versionCount
    FROM remote_files f
    LEFT JOIN remote_video_details vd ON vd.peerId = f.peerId AND vd.remoteId = f.remoteId
    LEFT JOIN remote_pdf_details pd ON pd.peerId = f.peerId AND pd.remoteId = f.remoteId"""
