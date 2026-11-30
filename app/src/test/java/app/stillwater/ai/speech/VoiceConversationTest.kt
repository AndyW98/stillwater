package app.stillwater.ai.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceConversationTest {
    @Test fun `the microphone starts again only after speaking finishes`() = runTest {
        val events = mutableListOf<String>()
        val speaking = CompletableDeferred<Unit>()
        val finishSpeaking = CompletableDeferred<Unit>()
        val listeningAgain = CompletableDeferred<Unit>()
        val call = launch {
            runVoiceConversation(
                listen = {
                    if ("listen" in events) {
                        events += "listen again"
                        listeningAgain.complete(Unit)
                        awaitCancellation()
                    }
                    events += "listen"
                    "  Hello  "
                },
                ask = { words -> events += "ask $words"; flowOf("H", "Hi") },
                speak = { reply, _ ->
                    events += "speak ${reply.toList().last()}"
                    speaking.complete(Unit)
                    finishSpeaking.await()
                },
                showStatus = {},
            )
        }
        speaking.await()
        assertEquals(listOf("listen", "ask Hello", "speak Hi"), events)
        finishSpeaking.complete(Unit)
        listeningAgain.await()
        call.cancelAndJoin()
        assertEquals(listOf("listen", "ask Hello", "speak Hi", "listen again"), events)
    }
}
