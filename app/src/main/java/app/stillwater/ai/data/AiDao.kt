package app.stillwater.ai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AiDao {
    // Connections
    @Query("SELECT * FROM ai_connections ORDER BY createdAt")
    fun observeConnections(): Flow<List<AiConnectionEntity>>

    @Query("SELECT * FROM ai_connections WHERE id = :id")
    suspend fun getConnection(id: String): AiConnectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConnection(c: AiConnectionEntity)

    @Query("DELETE FROM ai_connections WHERE id = :id")
    suspend fun deleteConnection(id: String)

    @Query("UPDATE ai_connections SET isDefault = (id = :id)")
    suspend fun markOnlyDefault(id: String)

    @Transaction
    suspend fun setDefault(id: String) = markOnlyDefault(id)

    @Query("SELECT id FROM ai_connections ORDER BY createdAt DESC LIMIT 1")
    suspend fun newestConnectionId(): String?

    @Query("SELECT COUNT(*) FROM ai_connections WHERE isDefault = 1")
    suspend fun defaultCount(): Int

    /** Deletes a connection; if no default remains, the newest remaining one becomes the default. */
    @Transaction
    suspend fun deleteAndRepairDefault(id: String) {
        deleteConnection(id)
        if (defaultCount() == 0) newestConnectionId()?.let { markOnlyDefault(it) }
    }

    // Chats
    @Query("SELECT * FROM ai_chats ORDER BY updatedAt DESC")
    fun observeChats(): Flow<List<AiChatEntity>>

    @Insert
    suspend fun createChat(chat: AiChatEntity)

    @Query("UPDATE ai_chats SET title = :title, updatedAt = :at WHERE id = :id")
    suspend fun renameChat(id: String, title: String, at: Long)

    @Query("UPDATE ai_chats SET systemPrompt = :prompt WHERE id = :chatId")
    suspend fun setSystemPrompt(chatId: String, prompt: String?)

    @Query("DELETE FROM ai_chats WHERE id = :id")
    suspend fun deleteChat(id: String)

    // Messages
    @Query("SELECT * FROM ai_messages WHERE chatId = :chatId ORDER BY createdAt, rowid")
    fun observeMessages(chatId: String): Flow<List<AiMessageEntity>>

    @Insert
    suspend fun insertMessage(m: AiMessageEntity)

    @Query("UPDATE ai_messages SET content = :content WHERE id = :id")
    suspend fun updateMessageContent(id: String, content: String)

    // Approvals
    @Query("SELECT * FROM ai_approvals WHERE actionId = :actionId")
    suspend fun getApproval(actionId: String): AiApprovalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setApproval(a: AiApprovalEntity)

    @Query("SELECT * FROM ai_approvals")
    fun observeApprovals(): Flow<List<AiApprovalEntity>>

    // Wipe
    @Query("DELETE FROM ai_messages") suspend fun deleteAllMessages()
    @Query("DELETE FROM ai_chats") suspend fun deleteAllChats()
    @Query("DELETE FROM ai_connections") suspend fun deleteAllConnections()
    @Query("DELETE FROM ai_approvals") suspend fun deleteAllApprovals()

    @Transaction
    suspend fun wipeAll() {
        deleteAllMessages(); deleteAllChats(); deleteAllConnections(); deleteAllApprovals()
    }
}
