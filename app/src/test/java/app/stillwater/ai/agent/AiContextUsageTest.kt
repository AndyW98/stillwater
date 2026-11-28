package app.stillwater.ai.agent

import app.stillwater.ai.data.AiMessageEntity
import app.stillwater.ai.data.AiRole
import org.junit.Assert.assertEquals
import org.junit.Test

class AiContextUsageTest {
    @Test fun `estimate includes the draft and instructions and skips stopped replies`() {
        val messages = listOf(
            AiMessageEntity("user", "chat", AiRole.USER, "12345678", null, 1),
            AiMessageEntity("stopped", "chat", AiRole.ASSISTANT, "Partial reply", "stopped", 2),
        )
        assertEquals(21L, estimateContextTokens(messages, "abcd", "abcd", "abcd"))
    }
}
