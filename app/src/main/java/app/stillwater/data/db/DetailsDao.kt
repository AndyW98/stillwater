package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

/** Per-kind details of this device's files (rows go away with their file via ON DELETE CASCADE). */
@Dao
interface DetailsDao {
    @Upsert
    suspend fun upsertVideo(details: VideoDetailsEntity)

    @Upsert
    suspend fun upsertPdf(details: PdfDetailsEntity)

    @Query("DELETE FROM video_details WHERE fileId = :fileId")
    suspend fun deleteVideo(fileId: String)

    @Query("DELETE FROM pdf_details WHERE fileId = :fileId")
    suspend fun deletePdf(fileId: String)

    @Query("SELECT * FROM video_details WHERE fileId = :fileId")
    suspend fun video(fileId: String): VideoDetailsEntity?

    @Query("SELECT * FROM pdf_details WHERE fileId = :fileId")
    suspend fun pdf(fileId: String): PdfDetailsEntity?

    /** Remembers where the reader was left; a no-op for files without a PDF details row. */
    @Query("UPDATE pdf_details SET lastPage = :page WHERE fileId = :fileId")
    suspend fun setLastPage(fileId: String, page: Int)
}
