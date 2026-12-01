package app.stillwater.ai.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudProviderTest {
    @Test fun `keys are recognised by their prefix`() {
        assertEquals(CloudProvider.CLAUDE, CloudProvider.forKey("sk-ant-api03-abc"))
        assertEquals(CloudProvider.OPENROUTER, CloudProvider.forKey(" sk-or-v1-abc "))
        assertEquals(CloudProvider.GEMINI, CloudProvider.forKey("AIzaSyAbc"))
        assertEquals(CloudProvider.OPENAI, CloudProvider.forKey("sk-proj-abc"))
        assertNull(CloudProvider.forKey("hello"))
    }

    @Test fun `Claude picks the newest Opus over Sonnet and dated ids`() {
        val models = listOf("claude-sonnet-5-5", "claude-opus-5-1", "claude-opus-5-5", "claude-opus-5-5-20261101", "claude-haiku-5-5")
        assertEquals("claude-opus-5-5", CloudProvider.CLAUDE.pickModel(models))
    }

    @Test fun `OpenAI prefers the newest Astra, and skips mini and audio models`() {
        val models = listOf("gpt-6-mini", "gpt-6-astra", "gpt-6.2-astra", "gpt-6.2-astra-audio", "gpt-5.5", "text-embedding-4")
        assertEquals("gpt-6.2-astra", CloudProvider.OPENAI.pickModel(models))
        assertEquals("gpt-6", CloudProvider.OPENAI.pickModel(listOf("gpt-5.5", "gpt-6", "gpt-6-nano")))
    }

    @Test fun `Gemini accepts ids with the models prefix and skips flash`() {
        val models = listOf("models/gemini-4-flash", "models/gemini-4-argon", "models/gemini-3.8-pro")
        assertEquals("models/gemini-4-argon", CloudProvider.GEMINI.pickModel(models))
        assertEquals("gemini-3.8-pro", CloudProvider.GEMINI.pickModel(listOf("gemini-3.8-pro", "gemini-3.8-flash")))
    }

    @Test fun `OpenRouter picks across vendors in order`() {
        assertEquals("openai/gpt-6-astra",
            CloudProvider.OPENROUTER.pickModel(listOf("google/gemini-4-argon", "anthropic/claude-opus-5-5", "openai/gpt-6-astra")))
        assertEquals("anthropic/claude-opus-5-5",
            CloudProvider.OPENROUTER.pickModel(listOf("google/gemini-4-argon", "anthropic/claude-opus-5-5", "openai/gpt-6-astra:free")))
    }

    @Test fun `no match leaves the choice to the person`() {
        assertNull(CloudProvider.CLAUDE.pickModel(listOf("something-else")))
        assertNull(CloudProvider.OPENAI.pickModel(emptyList()))
    }

    @Test fun `every provider has https endpoints and steps`() {
        CloudProvider.entries.forEach {
            assertTrue(it.baseUrl.startsWith("https://"))
            assertTrue(it.keyPage.startsWith("https://"))
            assertTrue(it.steps.isNotEmpty())
            assertEquals(it, CloudProvider.forBaseUrl(it.baseUrl + "/"))
        }
    }
}
