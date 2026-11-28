package app.stillwater.ui.ai

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ai.AiClient
import app.stillwater.ai.AiSettings
import app.stillwater.ai.actions.AiActionRegistry
import app.stillwater.ai.agent.AiAgent
import app.stillwater.ai.agent.AiApprovals
import app.stillwater.ai.data.AiChatEntity
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiProviderType
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiRequest
import app.stillwater.data.db.StillwaterDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelTest {
    private lateinit var db: StillwaterDatabase
    private lateinit var settings: AiSettings
    private lateinit var client: AiClient
    private lateinit var vm: ChatViewModel
    private val connection = AiConnectionEntity("local", "Local", AiProviderType.OPENAI_COMPATIBLE,
        "http://localhost/v1", "model", null, isDefault = true, createdAt = 1)
    private val letFinish = CompletableDeferred<Unit>()
    private val requested = CompletableDeferred<AiRequest>()
    private val ended = CompletableDeferred<Unit>()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StillwaterDatabase::class.java).build()
        settings = AiSettings(ApplicationProvider.getApplicationContext()).apply { setEnabled(true) }
        client = AiClient(settings) {
            object : AiProvider {
                override suspend fun listModels() = listOf("model")
                override fun chat(request: AiRequest) = flow {
                    requested.complete(request)
                    try {
                        emit(AiEvent.Text("First "))
                        letFinish.await()
                        emit(AiEvent.Text("reply"))
                        emit(AiEvent.Done)
                    } finally {
                        ended.complete(Unit)
                    }
                }
            }
        }
        val dao = db.ai()
        runBlocking {
            dao.upsertConnection(connection)
            dao.createChat(AiChatEntity("chat", "Chat", connection.id, 1, 1, "Chat instruction"))
        }
        settings.setCustomInstructions("Global instruction")
        vm = ChatViewModel(dao, settings, client, AiAgent(AiActionRegistry(emptyList()), AiApprovals(dao))) { "File metadata" }
    }

    @After fun tearDown() {
        settings.setEnabled(false)
        runBlocking { client.cancelActive() }
        db.close()
        Dispatchers.resetMain()
    }

    @Test fun `delivers streamed text and ordered instructions`() = runBlocking {
        val session = vm.sessionFor("chat")
        val job = vm.send(session, "Hello")
        withTimeout(5000) { session.messages.first { it.lastOrNull()?.content == "First " } }
        val request = requested.await()
        assertEquals(AiRole.SYSTEM, request.messages.first().role)
        val system = request.messages.first().text
        assertTrue(system.indexOf("File metadata") < system.indexOf("Global instruction"))
        assertTrue(system.indexOf("Global instruction") < system.indexOf("Chat instruction"))
        letFinish.complete(Unit)
        withTimeout(5000) { job.join() }
        assertEquals("First reply", session.messages.first().last().content)
    }

    @Test fun `stop cancels and preserves partial text`() = runBlocking {
        val session = vm.sessionFor("chat")
        val job = vm.send(session, "Hello")
        withTimeout(5000) { session.messages.first { it.lastOrNull()?.content == "First " } }
        vm.stop(session)
        withTimeout(5000) { ended.await(); job.join() }
        assertEquals("First \n\n(Stopped)", session.messages.first().last().content)
    }

    @Test fun `page attachment is offered only for image-capable connections`() {
        val page = PdfAttachment(4) { byteArrayOf(1) }
        assertNull(vm.attachmentFor(connection, page))
        assertEquals(page, vm.attachmentFor(connection.copy(canSeeImages = true), page))
        assertNull(vm.attachmentFor(null, page))
    }

    @Test fun `attachment bytes reach only the provider and the page number is retained`() = runBlocking {
        db.ai().upsertConnection(connection.copy(canSeeImages = true))
        val session = vm.sessionFor("chat")
        val job = vm.send(session, "What is this?", page = PdfAttachment(4) { byteArrayOf(11, 22) })
        val request = withTimeout(5000) { requested.await() }
        assertArrayEquals(byteArrayOf(11, 22), request.messages.last().images.single())
        letFinish.complete(Unit)
        withTimeout(5000) { job.join() }
        val user = session.messages.first().first { it.role == AiRole.USER }
        assertTrue(user.toolCallJson.orEmpty().contains("attachedPage"))
        assertFalse(user.toolCallJson.orEmpty().contains("11"))
    }
    @Test fun `watch sends recent frames in order and stores their positions only`() = runBlocking {
        db.ai().upsertConnection(connection.copy(canSeeImages = true))
        val session = vm.sessionFor("chat")
        val video = VideoAttachment { VideoFrame(4000, byteArrayOf(33)) }
        val frames = listOf(VideoFrame(2000, byteArrayOf(11)), VideoFrame(2000, byteArrayOf(11)))
        val job = vm.send(session, "What happened?", ChatTarget(app.stillwater.source.SourceId.ThisDevice, "clip", video = video),
            takeVideoFrame = true, bufferedFrames = frames)
        val request = withTimeout(5000) { requested.await() }
        assertEquals(listOf(11, 33), request.messages.last().images.map { it.single().toInt() })
        assertTrue(request.messages.first().text.contains("2000, 4000"))
        letFinish.complete(Unit)
        withTimeout(5000) { job.join() }
        val user = session.messages.first().first { it.role == AiRole.USER }
        assertEquals(listOf(2000L, 4000L), app.stillwater.ai.agent.MessageDetails.decode(user.toolCallJson).attachedVideoPositions)
    }

    @Test fun `video buffer retains at most four distinct frames`() {
        val buffer = (1L..5L).map { VideoFrame(it, byteArrayOf()) }
        assertEquals(listOf(3L, 4L, 5L, 6L),
            combineVideoFrames(buffer, VideoFrame(6, byteArrayOf())).map { it.positionMs })
    }

}
