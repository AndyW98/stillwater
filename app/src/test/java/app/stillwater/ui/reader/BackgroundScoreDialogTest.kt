package app.stillwater.ui.reader

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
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
}
