package app.stillwater.ai.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class AiProviderType { OPENAI_COMPATIBLE }
enum class AiRole { SYSTEM, USER, ASSISTANT, TOOL }
enum class AiTier { ASK, ALLOW, NEVER }

/** A model endpoint. [encryptedKey] is Tink ciphertext (connection id as associated data), never plain text. */
@Entity(tableName = "ai_connections")
class AiConnectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val providerType: AiProviderType,
    val baseUrl: String,
    val model: String,
    val encryptedKey: ByteArray?,
    val canSeeImages: Boolean = false,
    val canUseTools: Boolean = true,
    val isDefault: Boolean,
    val createdAt: Long,
) {
    fun copy(
        name: String = this.name, providerType: AiProviderType = this.providerType, baseUrl: String = this.baseUrl,
        model: String = this.model, encryptedKey: ByteArray? = this.encryptedKey, canSeeImages: Boolean = this.canSeeImages,
        canUseTools: Boolean = this.canUseTools, isDefault: Boolean = this.isDefault,
    ) = AiConnectionEntity(id, name, providerType, baseUrl, model, encryptedKey, canSeeImages, canUseTools, isDefault, createdAt)
}

@Entity(
    tableName = "ai_chats",
    foreignKeys = [ForeignKey(AiConnectionEntity::class, ["id"], ["connectionId"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("connectionId")],
)
data class AiChatEntity(
    @PrimaryKey val id: String,
    val title: String,
    val connectionId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Per-chat system prompt override; null uses the owner's custom instructions. */
    val systemPrompt: String? = null,
)

@Entity(
    tableName = "ai_messages",
    foreignKeys = [ForeignKey(AiChatEntity::class, ["id"], ["chatId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("chatId")],
)
data class AiMessageEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val role: AiRole,
    val content: String,
    val toolCallJson: String?,
    val createdAt: Long,
)

@Entity(tableName = "ai_approvals")
data class AiApprovalEntity(@PrimaryKey val actionId: String, val tier: AiTier)
