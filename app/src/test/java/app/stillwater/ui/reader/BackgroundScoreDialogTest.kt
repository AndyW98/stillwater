package app.stillwater.ui.reader

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.score.CurrentScoreConversion
import app.stillwater.score.ScoreConversionStatus
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackgroundScoreDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `closing and reopening progress neither cancels nor submits the conversion`() {
        val id = UUID.randomUUID()
        var cancelled = 0
        var submitted = 0
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                var open by remember { mutableStateOf(true) }
                TextButton(onClick = { open = true }) { Text("Original PDF options") }
                if (open) BackgroundScoreDialog(3, 0, CurrentScoreConversion(ScoreConversionStatus.Running(id, 35, false)),
                    findConnection = { null }, enqueue = { _, _, _ -> submitted++ }, saveDraft = {}, cancel = { cancelled++ },
                    onDismiss = { open = false }, onQueued = {}, onOpenFile = null)
            }
        }
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Original PDF options").performClick()
        compose.onNodeWithText("Reading sheet music… 35%").assertExists()
        compose.onNodeWithText("Stop…").performClick()
        compose.onNodeWithText("Your provider may finish and charge", substring = true).assertExists()
        compose.onNodeWithText("Keep working").performClick()
        assertEquals(0, cancelled)
        assertEquals(0, submitted)
    }

    private val connection = app.stillwater.ai.data.AiConnectionEntity(
        id = "c", name = "Cloud", providerType = app.stillwater.ai.data.AiProviderType.OPENAI_COMPATIBLE,
        baseUrl = "https://example.test", model = "vision-1", encryptedKey = null, canSeeImages = true, canUseTools = false,
        isDefault = true, createdAt = 0,
    )

    private fun again(before: app.stillwater.score.ScoreProvenance?, page: Int, sent: MutableList<Pair<Int, Int>>) {
        val done = ScoreConversionStatus.Complete(UUID.randomUUID(), "old", 4, emptyList())
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                BackgroundScoreDialog(6, page, CurrentScoreConversion(done), findConnection = { connection },
                    enqueue = { start, count, _ -> sent += start to count }, saveDraft = {}, cancel = {}, onDismiss = {},
                    onQueued = {}, onOpenFile = {}, again = ConvertAgain(before))
            }
        }
        compose.waitForIdle()
    }

    @Test fun `converting again explains what is kept and sends nothing until confirmed`() {
        val sent = mutableListOf<Pair<Int, Int>>()
        again(null, 0, sent)
        compose.onNodeWithText("stay as they are", substring = true).assertExists()
        compose.onNodeWithText("aren't copied to the new one", substring = true).assertExists()
        compose.onNodeWithText("Your provider may charge", substring = true).assertExists()
        assertEquals(emptyList<Pair<Int, Int>>(), sent)
        compose.onNodeWithText("Start new conversion").performClick()
        compose.waitForIdle()
        assertEquals(listOf(0 to 6), sent)
    }

    @Test fun `converting again starts from the single page used before`() {
        val sent = mutableListOf<Pair<Int, Int>>()
        again(app.stillwater.score.ScoreProvenance(1, "3.4.0", "vision-1", 3, 1, 0), 3, sent)
        compose.onNodeWithText("Page 4").assertExists()
        compose.onNodeWithText("Start new conversion").performClick()
        compose.waitForIdle()
        assertEquals(listOf(3 to 1), sent)
    }
}
