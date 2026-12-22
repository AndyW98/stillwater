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

/**
 * A concert (#28, #64): a named programme of this device's scores. [date] is an ISO day ("2026-12-24") or null for
 * an undated concert; [venue] and [notes] are optional. Deleting a concert never deletes a file.
 */
@Entity(tableName = "concerts")
data class ConcertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val date: String? = null,
    val venue: String? = null,
    val notes: String? = null,
    val createdAt: Long,
)

/**
 * A score in a concert. It links the library file (never a copy), once per concert. [ordered] pieces make up the
 * performance order by [position]; the others wait in Unordered (also by [position], the order they were added).
 * Deleting the file or the concert removes the row only.
 */
@Entity(
    tableName = "concert_pieces",
    primaryKeys = ["concertId", "fileId"],
    foreignKeys = [
        ForeignKey(entity = ConcertEntity::class, parentColumns = ["id"], childColumns = ["concertId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = LocalFileEntity::class, parentColumns = ["id"], childColumns = ["fileId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("fileId")],
)
data class ConcertPieceEntity(val concertId: Long, val fileId: String, val position: Int, val ordered: Boolean)

data class ConcertWithCount(
    val id: Long, val name: String, val date: String?, val venue: String?, val notes: String?, val createdAt: Long, val pieceCount: Int,
)

/** A piece with what the concert screens show of its file. */
data class ConcertPieceRow(
    val concertId: Long,
    val fileId: String,
    val position: Int,
    val ordered: Boolean,
    val title: String,
    val kind: app.stillwater.core.model.FileKind,
    val mimeType: String?,
    val location: String?,
    val status: app.stillwater.core.model.IngestStatus,
)

@Dao
interface ConcertDao {
    @Query(
        """SELECT c.id, c.name, c.date, c.venue, c.notes, c.createdAt, COUNT(p.fileId) AS pieceCount FROM concerts c
           LEFT JOIN concert_pieces p ON p.concertId = c.id GROUP BY c.id ORDER BY c.name COLLATE NOCASE""",
    )
    fun observeWithCounts(): Flow<List<ConcertWithCount>>

    @Query("SELECT * FROM concerts ORDER BY id")
    suspend fun all(): List<ConcertEntity>

    @Query("SELECT * FROM concerts WHERE id = :id")
    fun observe(id: Long): Flow<ConcertEntity?>

    @Query("SELECT * FROM concerts WHERE id = :id")
    suspend fun get(id: Long): ConcertEntity?

    @Query("SELECT * FROM concerts WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun byName(name: String): ConcertEntity?

    @Insert
    suspend fun insert(concert: ConcertEntity): Long

    @Query("UPDATE concerts SET name = :name, date = :date, venue = :venue, notes = :notes WHERE id = :id")
    suspend fun update(id: Long, name: String, date: String?, venue: String?, notes: String?)

    @Query("DELETE FROM concerts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        """SELECT p.concertId, p.fileId, p.position, p.ordered, f.title, f.kind, f.mimeType, f.location, f.status FROM concert_pieces p
           JOIN local_files f ON f.id = p.fileId WHERE p.concertId = :concertId ORDER BY p.ordered DESC, p.position""",
    )
    fun observePieces(concertId: Long): Flow<List<ConcertPieceRow>>

    @Query(
        """SELECT p.concertId, p.fileId, p.position, p.ordered, f.title, f.kind, f.mimeType, f.location, f.status FROM concert_pieces p
           JOIN local_files f ON f.id = p.fileId WHERE p.concertId = :concertId ORDER BY p.ordered DESC, p.position""",
    )
    suspend fun pieces(concertId: Long): List<ConcertPieceRow>

    @Query("SELECT * FROM concert_pieces ORDER BY concertId, ordered DESC, position")
    suspend fun allPieces(): List<ConcertPieceEntity>

    @Query("SELECT * FROM concert_pieces")
    fun observeAllPieces(): Flow<List<ConcertPieceEntity>>

    @Query("SELECT COALESCE(MAX(position), -1) FROM concert_pieces WHERE concertId = :concertId AND ordered = :ordered")
    suspend fun lastPosition(concertId: Long, ordered: Boolean): Int

    /** Ignores files already in the concert: adding a piece twice changes nothing. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPieces(rows: List<ConcertPieceEntity>)

    @Query("DELETE FROM concert_pieces WHERE concertId = :concertId AND fileId IN (:fileIds)")
    suspend fun removePieces(concertId: Long, fileIds: List<String>)

    @Query("DELETE FROM concert_pieces WHERE concertId = :concertId")
    suspend fun clearPieces(concertId: Long)

    /** Replaces the concert's pieces with [rows] (a reorder): one transaction, so nothing is lost halfway. */
    @Transaction
    suspend fun replacePieces(concertId: Long, rows: List<ConcertPieceEntity>) {
        clearPieces(concertId)
        insertPieces(rows)
    }
}
