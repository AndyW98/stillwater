package app.stillwater.score

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.stillwater.data.db.LocalFileEntity
import kotlinx.coroutines.flow.Flow

/** How the converted MusicXML [fileId] was made (#120). Scores converted before this was recorded have no row. */
@Entity(
    tableName = "score_provenance",
    foreignKeys = [
        ForeignKey(entity = LocalFileEntity::class, parentColumns = ["id"], childColumns = ["fileId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class ScoreProvenanceEntity(@PrimaryKey val fileId: String, @Embedded val made: ScoreProvenance)

/** A converted score with its original and provenance, either of which may be missing. */
data class ConvertedScoreRow(val fileId: String, val sourceId: String?, @Embedded val made: ScoreProvenance?)

@Dao
interface ScoreProvenanceDao {
    /** Keeps the first record: how a file was made never changes. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ScoreProvenanceEntity)

    @Query("SELECT * FROM score_provenance")
    suspend fun all(): List<ScoreProvenanceEntity>

    /** Every converted score that is ready, newest first. */
    @Query(
        """
        SELECT f.id AS fileId, l.toId AS sourceId, p.pipelineVersion, p.appVersion, p.model, p.startPage, p.pageCount, p.convertedAt
        FROM local_files f
        LEFT JOIN file_links l ON l.fromId = f.id AND l.relation = :relation
        LEFT JOIN score_provenance p ON p.fileId = f.id
        WHERE f.status = 'READY' AND (l.toId IS NOT NULL OR p.fileId IS NOT NULL)
        ORDER BY f.addedAt DESC, f.id
        """,
    )
    fun observeConverted(relation: String): Flow<List<ConvertedScoreRow>>
}
