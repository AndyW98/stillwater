package app.stillwater.ai.speech

import app.stillwater.ai.provider.AiProviderException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceConversationTest {
    /** A fake microphone: each listen takes the next phrase from [phrases] (or waits for one). */
    private class Fakes {
        val events = mutableListOf<String>()
        val phrases = Channel<String>(Channel.UNLIMITED)
        val enabled = MutableStateFlow(true)
        val approval = MutableStateFlow(false)
        var finished = 0
        var stopped = 0
        var speak: suspend (Flow<String>, () -> Unit) -> Unit = { reply, onPlaying ->
            onPlaying()
            events += "speak ${reply.toList().last()}"
        }
        var ask: suspend (String) -> Flow<String> = { words -> events += "ask $words"; flowOf("Re", "Re: $words") }

        fun conversation() = VoiceConversation(
            listen = { onTranscribing ->
                events += "listen"
                val words = phrases.receive()
                onTranscribing()
                yield()
                words
            },
            finishListening = { finished++ },
            ask = { ask(it) },
            speak = { reply, onPlaying -> speak(reply, onPlaying) },
            stopReply = { stopped++ },
            aiEnabled = enabled,
            approvalPending = approval,
        )
    }

    @Test fun `it listens, asks, speaks the streamed reply and listens again`() = runTest {
        val fakes = Fakes()
        val talk = fakes.conversation()
        val call = launch { talk.run() }
        runCurrent()
        assertEquals(VoicePhase.LISTENING, talk.phase.value)
        fakes.phrases.send("  Hello  ")
        runCurrent()
        assertEquals(listOf("listen", "ask Hello", "speak Re: Hello", "listen"), fakes.events)
        assertEquals(VoicePhase.LISTENING, talk.phase.value)
        call.cancelAndJoin()
        assertEquals(VoicePhase.IDLE, talk.phase.value)
    }

    @Test fun `silence doesn't send anything`() = runTest {
        val fakes = Fakes()
        val call = launch { fakes.conversation().run() }
        fakes.phrases.send(" ")
        fakes.phrases.send("Hi")
        runCurrent()
        testScheduler.advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("listen", "listen", "ask Hi", "speak Re: Hi", "listen"), fakes.events)
        call.cancelAndJoin()
    }

    @Test fun `the phase follows transcribing, thinking and speaking`() = runTest {
        val fakes = Fakes()
        val seen = mutableListOf<VoicePhase>()
        val reply = CompletableDeferred<Unit>()
        val playing = CompletableDeferred<Unit>()
        fakes.ask = { flowOf("Ok") }
        fakes.speak = { _, onPlaying -> reply.await(); onPlaying(); playing.await() }
        val talk = fakes.conversation()
        val watch = launch { talk.phase.collect { seen += it } }
        val call = launch { talk.run() }
        runCurrent()
        fakes.phrases.send("Hi")
        runCurrent()
        reply.complete(Unit)
        runCurrent()
        playing.complete(Unit)
        runCurrent()
        call.cancelAndJoin()
        runCurrent()
        watch.cancel()
        assertEquals(
            listOf(
                VoicePhase.IDLE, VoicePhase.LISTENING, VoicePhase.TRANSCRIBING, VoicePhase.THINKING,
                VoicePhase.SPEAKING, VoicePhase.LISTENING, VoicePhase.IDLE,
            ),
            seen,
        )
    }

    @Test fun `push to talk finishes only while listening`() = runTest {
        val fakes = Fakes()
        val talk = fakes.conversation()
        talk.finishTalking()
        assertEquals(0, fakes.finished)
        val call = launch { talk.run() }
        runCurrent()
        talk.finishTalking()
        assertEquals(1, fakes.finished)
        call.cancelAndJoin()
    }

    @Test fun `interrupting stops the reply and listens again`() = runTest {
        val fakes = Fakes()
        fakes.speak = { _, onPlaying ->
            onPlaying()
            try { awaitCancellation() } finally { fakes.events += "speech stopped" }
        }
        val talk = fakes.conversation()
        val call = launch { talk.run() }
        fakes.phrases.send("Tell me a long story")
        runCurrent()
        assertEquals(VoicePhase.SPEAKING, talk.phase.value)
        talk.interrupt()
        runCurrent()
        assertEquals(1, fakes.stopped)
        assertEquals(listOf("listen", "ask Tell me a long story", "speech stopped", "listen"), fakes.events)
        assertEquals(VoicePhase.LISTENING, talk.phase.value)
        assertTrue(call.isActive)
        call.cancelAndJoin()
    }

    @Test fun `the microphone stays off while an action waits for approval`() = runTest {
        val fakes = Fakes()
        val replyDone = CompletableDeferred<Unit>()
        fakes.speak = { _, _ -> replyDone.await() }
        val talk = fakes.conversation()
        val call = launch { talk.run() }
        fakes.phrases.send("Delete the old files")
        runCurrent()
        fakes.approval.value = true
        runCurrent()
        assertEquals(VoicePhase.WAITING_FOR_APPROVAL, talk.phase.value)
        // The reply ends (e.g. the agent's turn finished) while the approval is still pending.
        replyDone.complete(Unit)
        runCurrent()
        assertEquals(VoicePhase.WAITING_FOR_APPROVAL, talk.phase.value)
        assertEquals(1, fakes.events.count { it == "listen" })
        fakes.approval.value = false
        runCurrent()
        assertEquals(VoicePhase.LISTENING, talk.phase.value)
        assertEquals(2, fakes.events.count { it == "listen" })
        call.cancelAndJoin()
    }

    @Test fun `turning AI off ends the conversation`() = runTest {
        val fakes = Fakes()
        val talk = fakes.conversation()
        var failure: Throwable? = null
        val call = launch { failure = runCatching { talk.run() }.exceptionOrNull() }
        runCurrent()
        fakes.enabled.value = false
        runCurrent()
        assertTrue(call.isCompleted)
        assertTrue(failure.toString(), failure is AiProviderException)
        assertEquals(VoicePhase.IDLE, talk.phase.value)
    }

    @Test fun `a failed reply ends the conversation with its error`() = runTest {
        val fakes = Fakes()
        fakes.ask = { throw AiProviderException("No connection") }
        var failure: Throwable? = null
        val call = launch { failure = runCatching { fakes.conversation().run() }.exceptionOrNull() }
        fakes.phrases.send("Hi")
        runCurrent()
        assertTrue(call.isCompleted)
        assertEquals("No connection", failure?.message)
    }
}
