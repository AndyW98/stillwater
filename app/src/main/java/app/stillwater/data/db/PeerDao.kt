package app.stillwater.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PeerDao {
    @Query("SELECT * FROM peers ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<PeerEntity>>

    @Query("SELECT * FROM peers")
    suspend fun all(): List<PeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(peer: PeerEntity)

    @Query("UPDATE peers SET name = :name WHERE installId = :installId AND name != :name")
    suspend fun updateName(installId: String, name: String)

    @Query("DELETE FROM peers WHERE installId = :installId")
    suspend fun delete(installId: String)
}
