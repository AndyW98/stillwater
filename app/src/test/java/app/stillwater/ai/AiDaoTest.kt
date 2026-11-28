package app.stillwater.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiChatEntity
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiDao
import app.stillwater.ai.data.AiMessageEntity
import app.stillwater.ai.data.AiProviderType
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.data.AiTier
import app.stillwater.data.db.StillwaterDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiDaoTest {
    private lateinit var db: StillwaterDatabase
    private lateinit var dao: AiDao

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java)
            .allowMainThreadQueries().build()
        dao = db.ai()
    }

    @After fun tearDown() = db.close()

    private fun conn(id: String, createdAt: Long, isDefault: Boolean = false) = AiConnectionEntity(
        id = id, name = "n$id", providerType = AiProviderType.OPENAI_COMPATIBLE, baseUrl = "http://h/v1", model = "m",
        encryptedKey = null, isDefault = isDefault, createdAt = createdAt,
    )

    private suspend fun defaults() = dao.observeConnections().first().filter { it.isDefault }.map { it.id }

    @Test fun `setDefault leaves exactly one default`() = runBlocking {
        dao.upsertConnection(conn("a", 1, isDefault = true))
        dao.upsertConnection(conn("b", 2))
        dao.upsertConnection(conn("c", 3))
        dao.setDefault("c")
        assertEquals(listOf("c"), defaults())
        dao.setDefault("b")
        assertEquals(listOf("b"), defaults())
    }

    @Test fun `deleting the default promotes the newest remaining`() = runBlocking {
        dao.upsertConnection(conn("a", 1))
        dao.upsertConnection(conn("b", 3))
        dao.upsertConnection(conn("c", 2, isDefault = true))
        dao.deleteAndRepairDefault("c")
        assertNull(dao.getConnection("c"))
        assertEquals(listOf("b"), defaults())
    }

    @Test fun `deleting a non-default keeps the default`() = runBlocking {
        dao.upsertConnection(conn("a", 1, isDefault = true))
        dao.upsertConnection(conn("b", 2))
        dao.deleteAndRepairDefault("b")
        assertEquals(listOf("a"), defaults())
    }

    @Test fun `editing a connection keeps its chats linked`() = runBlocking {
        val connection = conn("a", 1, isDefault = true)
        dao.upsertConnection(connection)
        dao.createChat(AiChatEntity("chat", "t", connection.id, 1, 1))
        dao.upsertConnection(connection.copy(name = "Edited"))
        assertEquals("Edited", dao.getConnection("a")?.name)
        assertEquals("a", dao.observeChats().first().single().connectionId)
    }

    @Test fun `deleting a connection nulls the chat connection`() = runBlocking {
        dao.upsertConnection(conn("a", 1, isDefault = true))
        dao.createChat(AiChatEntity("chat", "t", "a", 1, 1))
        dao.deleteAndRepairDefault("a")
        assertNull(dao.observeChats().first().single().connectionId)
    }

    @Test fun `deleting a chat cascades its messages`() = runBlocking {
        dao.createChat(AiChatEntity("chat", "t", null, 1, 1))
        dao.createChat(AiChatEntity("other", "t", null, 1, 1))
        dao.insertMessage(AiMessageEntity("m1", "chat", AiRole.USER, "hi", null, 1))
        dao.insertMessage(AiMessageEntity("m2", "other", AiRole.USER, "yo", null, 2))
        dao.deleteChat("chat")
        assertEquals(emptyList<AiMessageEntity>(), dao.observeMessages("chat").first())
        assertEquals(listOf("m2"), dao.observeMessages("other").first().map { it.id })
    }

    @Test fun `rename chat and update message content`() = runBlocking {
        dao.createChat(AiChatEntity("chat", "old", null, 1, 1))
        dao.insertMessage(AiMessageEntity("m1", "chat", AiRole.ASSISTANT, "par", null, 1))
        dao.renameChat("chat", "new", 5)
        dao.updateMessageContent("m1", "partial done")
        assertEquals("new", dao.observeChats().first().single().title)
        assertEquals("partial done", dao.observeMessages("chat").first().single().content)
    }

    @Test fun `chat system prompt round trips`() = runBlocking {
        dao.createChat(AiChatEntity("chat", "t", null, 1, 1))
        assertNull(dao.observeChats().first().single().systemPrompt)
        dao.setSystemPrompt("chat", "Answer briefly.")
        assertEquals("Answer briefly.", dao.observeChats().first().single().systemPrompt)
        dao.setSystemPrompt("chat", null)
        assertNull(dao.observeChats().first().single().systemPrompt)
    }

    @Test fun `approvals can be set and read`() = runBlocking {
        dao.setApproval(AiApprovalEntity("search_library", AiTier.ALLOW))
        dao.setApproval(AiApprovalEntity("search_library", AiTier.NEVER))
        assertEquals(AiTier.NEVER, dao.getApproval("search_library")?.tier)
        assertEquals(1, dao.observeApprovals().first().size)
    }

    @Test fun `wipeAll empties all four tables`() = runBlocking {
        dao.upsertConnection(conn("a", 1, isDefault = true))
        dao.createChat(AiChatEntity("chat", "t", "a", 1, 1))
        dao.insertMessage(AiMessageEntity("m1", "chat", AiRole.USER, "hi", null, 1))
        dao.setApproval(AiApprovalEntity("x", AiTier.ASK))
        dao.wipeAll()
        for (t in listOf("ai_connections", "ai_chats", "ai_messages", "ai_approvals")) {
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $t").use { c -> c.moveToFirst(); assertEquals(t, 0, c.getInt(0)) }
        }
    }
}
