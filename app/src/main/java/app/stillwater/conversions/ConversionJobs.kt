package app.stillwater.conversions

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** What a job produces from its source. */
enum class ConversionKind(
    val label: String,
    /** Sends pages to an AI provider, which may charge. The others run on this device, need no approval and cost nothing. */
    val usesProvider: Boolean,
) {
    MUSICXML("MusicXML", usesProvider = true),
    /** A score's MusicXML as a MIDI file (#97). */
    MIDI("MIDI", usesProvider = false),
}

/** The one state machine every conversion follows (#122): queued → running → completed / failed / cancelled. */
enum class ConversionState {
    QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED;

    val finished: Boolean get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

/**
 * One submission: a single score from the reader, or many from a multi-select or Convert all. Groups its jobs in
 * Downloads › Conversions and records that a paid batch was approved before anything was sent.
 */
@Entity(tableName = "conversion_batches")
data class ConversionBatchEntity(
    @PrimaryKey val id: String,
    val label: String,
    val kind: ConversionKind,
    /** Where the request came from (reader, library selection, convert all, rescan), for history only. */
    val origin: String,
    /** The connection's display name. Never its URL or key. */
    val providerLabel: String?,
    /** The person confirmed that the provider may charge for every item in this batch. */
    val costApproved: Boolean,
    val createdAt: Long,
)

/**
 * One source file converted once. [id] is also the WorkManager request id and, for a new conversion, the journal
 * whose checkpoint guards against sending the same pages twice ([app.stillwater.score.ScoreConversionCheckpoint]).
 */
@Entity(
    tableName = "conversion_jobs",
    indices = [Index("batchId"), Index("sourceId"), Index("requestKey")],
)
data class ConversionJobEntity(
    @PrimaryKey val id: String,
    val batchId: String,
    val kind: ConversionKind,
    val sourceId: String,
    val sourceTitle: String,
    /** Order within the batch, as the person selected the files. */
    val position: Int = 0,
    /** Idempotency key: the same source, pages, kind and approved connection give the same key. */
    val requestKey: String,
    val connectionId: String?,
    val connectionFingerprint: String?,
    val startPage: Int,
    val pageCount: Int,
    /** Set when this job only finishes saving an earlier job's draft: it never calls the provider. */
    val resumeJournal: String? = null,
    /** The failed or cancelled job this one retries. */
    val retryOf: String? = null,
    val state: ConversionState = ConversionState.QUEUED,
    /** Handed to the background runner. Undispatched queued jobs wait for a free slot. */
    val dispatched: Boolean = false,
    val progress: Int? = null,
    val saving: Boolean = false,
    val message: String? = null,
    /** Pages were sent, so the provider may have charged even though the job didn't finish. */
    val chargePossible: Boolean = false,
    /** A finished draft is saved on the device and can be added to the library without another request. */
    val draftAvailable: Boolean = false,
    val resultFileId: String? = null,
    val measures: Int = 0,
    /** Warnings about the draft, one per line. */
    val warnings: String? = null,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val finishedAt: Long? = null,
) {
    /** The checkpoint journal: the earlier job's for a save-only retry, else this job's own. */
    val journal: String get() = resumeJournal ?: id
}

@Dao
interface ConversionJobDao {
    @Insert suspend fun insertBatch(batch: ConversionBatchEntity)
    @Insert suspend fun insertJobs(jobs: List<ConversionJobEntity>)
    @Update suspend fun update(job: ConversionJobEntity)

    @Transaction
    suspend fun insert(batch: ConversionBatchEntity, jobs: List<ConversionJobEntity>) {
        insertBatch(batch)
        insertJobs(jobs)
    }

    @Query("SELECT * FROM conversion_jobs WHERE id = :id") suspend fun job(id: String): ConversionJobEntity?
    @Query("SELECT * FROM conversion_batches WHERE id = :id") suspend fun batch(id: String): ConversionBatchEntity?

    @Query("SELECT * FROM conversion_jobs ORDER BY createdAt, position") fun observeJobs(): Flow<List<ConversionJobEntity>>
    @Query("SELECT * FROM conversion_batches ORDER BY createdAt DESC, id") fun observeBatches(): Flow<List<ConversionBatchEntity>>

    /** The newest job for a source, which the reader shows. */
    @Query("SELECT * FROM conversion_jobs WHERE sourceId = :sourceId AND kind = :kind ORDER BY createdAt DESC, position DESC LIMIT 1")
    fun observeLatest(sourceId: String, kind: ConversionKind): Flow<ConversionJobEntity?>

    @Query("SELECT * FROM conversion_jobs WHERE sourceId = :sourceId AND kind = :kind AND state IN ('QUEUED', 'RUNNING') LIMIT 1")
    suspend fun active(sourceId: String, kind: ConversionKind): ConversionJobEntity?

    @Query("SELECT * FROM conversion_jobs WHERE requestKey = :key AND state = 'COMPLETED' ORDER BY createdAt DESC LIMIT 1")
    suspend fun completed(key: String): ConversionJobEntity?

    @Query("SELECT * FROM conversion_jobs WHERE state = 'QUEUED' AND dispatched = 0 ORDER BY createdAt, position")
    suspend fun waiting(): List<ConversionJobEntity>

    @Query("SELECT * FROM conversion_jobs WHERE dispatched = 1 AND state IN ('QUEUED', 'RUNNING')")
    suspend fun dispatchedUnfinished(): List<ConversionJobEntity>

    /** The newest finished attempt for [sourceId] that wrote checkpoint [journal]. */
    @Query(
        """SELECT * FROM conversion_jobs WHERE sourceId = :sourceId AND (id = :journal OR resumeJournal = :journal)
           AND state IN ('FAILED', 'CANCELLED') ORDER BY createdAt DESC, position DESC LIMIT 1""",
    )
    suspend fun finishedWithJournal(sourceId: String, journal: String): ConversionJobEntity?

    @Query("SELECT * FROM conversion_jobs WHERE batchId = :batchId") suspend fun jobsIn(batchId: String): List<ConversionJobEntity>

    /** Removes finished jobs (never their files) and the batches left empty. */
    @Transaction
    suspend fun clearFinished() {
        deleteFinished()
        deleteEmptyBatches()
    }

    /** Keeps the newest [keep] finished jobs as recent history. */
    @Transaction
    suspend fun prune(keep: Int) {
        deleteOldFinished(keep)
        deleteEmptyBatches()
    }

    @Query("DELETE FROM conversion_jobs WHERE state IN ('COMPLETED', 'FAILED', 'CANCELLED')") suspend fun deleteFinished()

    @Query(
        """DELETE FROM conversion_jobs WHERE state IN ('COMPLETED', 'FAILED', 'CANCELLED') AND id NOT IN (
           SELECT id FROM conversion_jobs WHERE state IN ('COMPLETED', 'FAILED', 'CANCELLED')
           ORDER BY COALESCE(finishedAt, updatedAt) DESC LIMIT :keep)""",
    )
    suspend fun deleteOldFinished(keep: Int)

    @Query("DELETE FROM conversion_batches WHERE id NOT IN (SELECT DISTINCT batchId FROM conversion_jobs)")
    suspend fun deleteEmptyBatches()
}
