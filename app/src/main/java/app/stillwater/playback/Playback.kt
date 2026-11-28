package app.stillwater.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Where you left off, per video. Kept apart from the catalogs (local_videos / remote_videos) so
 * a peer's catalog refresh never wipes it, and so a key never mixes local and peer items.
 */
@Entity(tableName = "playback_state")
data class PlaybackStateEntity(
    @PrimaryKey val key: String,
    val positionMs: Long,
    val durationMs: Long?,
    val watched: Boolean,
    val updatedAt: Long,
)

@Dao
interface PlaybackDao {
    @Query("SELECT * FROM playback_state")
    fun observeAll(): Flow<List<PlaybackStateEntity>>

    @Query("SELECT * FROM playback_state")
    suspend fun all(): List<PlaybackStateEntity>

    @Query("SELECT * FROM playback_state WHERE `key` = :key")
    suspend fun get(key: String): PlaybackStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: PlaybackStateEntity)

    @Query("DELETE FROM playback_state WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM playback_state WHERE `key` LIKE :prefix || '%'")
    suspend fun deletePrefix(prefix: String)
}

object PlaybackKeys {
    fun local(videoId: String) = "local/$videoId"
    fun peer(installId: String, videoId: String) = "peer/$installId/$videoId"
}

data class PlaybackState(val positionMs: Long, val durationMs: Long?, val watched: Boolean, val updatedAt: Long) {
    /** 0..1 progress for a card's bar, or null when not started / unknown length. */
    val fraction: Float?
        get() = if (watched) 1f else durationMs?.takeIf { it > 0 }?.let { (positionMs.toFloat() / it).coerceIn(0f, 1f) }
            ?.takeIf { it > 0f }
}

/** Rules for remembering and resuming playback. Pure, so it's unit-tested directly. */
object ResumePolicy {
    /** Positions this close to the start aren't worth resuming. */
    const val MIN_RESUME_MS = 5_000L
    /** Within this much of the end, or past [WATCHED_FRACTION], counts as finished. */
    const val END_MARGIN_MS = 10_000L
    const val WATCHED_FRACTION = 0.95

    fun isFinished(positionMs: Long, durationMs: Long?): Boolean {
        val d = durationMs?.takeIf { it > 0 } ?: return false
        return positionMs >= d * WATCHED_FRACTION || d - positionMs <= END_MARGIN_MS
    }

    /** Where to start, or null to start from the beginning. */
    fun resumeFrom(state: PlaybackState?): Long? {
        if (state == null || state.watched) return null
        if (state.positionMs < MIN_RESUME_MS) return null
        if (isFinished(state.positionMs, state.durationMs)) return null
        return state.positionMs
    }

    /** True if this video should appear under "Continue watching". */
    fun inProgress(state: PlaybackState?): Boolean = resumeFrom(state) != null
}

class PlaybackStore(private val dao: PlaybackDao, private val clock: () -> Long = System::currentTimeMillis) {
    val states: Flow<Map<String, PlaybackState>> = dao.observeAll().map { list ->
        list.associate { it.key to PlaybackState(it.positionMs, it.durationMs, it.watched, it.updatedAt) }
    }

    suspend fun get(key: String): PlaybackState? =
        dao.get(key)?.let { PlaybackState(it.positionMs, it.durationMs, it.watched, it.updatedAt) }

    /** Records a position; reaching the end marks the video watched (and resets the position). */
    suspend fun save(key: String, positionMs: Long, durationMs: Long?) {
        val finished = ResumePolicy.isFinished(positionMs, durationMs)
        val wasWatched = dao.get(key)?.watched == true
        dao.upsert(
            PlaybackStateEntity(
                key = key,
                positionMs = if (finished) 0 else positionMs.coerceAtLeast(0),
                durationMs = durationMs?.takeIf { it > 0 },
                watched = finished || wasWatched,
                updatedAt = clock(),
            ),
        )
    }

    suspend fun setWatched(key: String, watched: Boolean, durationMs: Long?) {
        dao.upsert(PlaybackStateEntity(key, 0, durationMs, watched, clock()))
    }

    suspend fun forget(key: String) = dao.delete(key)
    suspend fun forgetPeer(installId: String) = dao.deletePrefix("peer/$installId/")
}
