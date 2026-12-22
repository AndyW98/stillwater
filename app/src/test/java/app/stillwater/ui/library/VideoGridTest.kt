package app.stillwater.ui.library

import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.stillwater.core.model.FileKind
import app.stillwater.source.FileCard
import app.stillwater.source.SourceId
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp")
class VideoGridTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `a header that loads after the files is in view, not above the top`() {
        val header = mutableStateOf(false)
        val files = List(20) { FileCard(SourceId.ThisDevice, "f$it", "File $it", FileKind.PDF, null, null) }
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                VideoGrid(files, onOpen = {}, header = if (header.value) ({ Text("Recent scores") }) else null)
            }
        }
        compose.onNodeWithText("File 0").assertIsDisplayed()
        compose.runOnIdle { header.value = true }
        compose.onNodeWithText("Recent scores").assertIsDisplayed()
    }

    @Test fun `a tall header over a few files shows from its top`() {
        val header = mutableStateOf(false)
        val files = List(2) { FileCard(SourceId.ThisDevice, "f$it", "File $it", FileKind.PDF, null, null) }
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                VideoGrid(files, onOpen = {}, header = if (header.value) ({ Text("Recent scores", Modifier.height(200.dp)) }) else null)
            }
        }
        compose.onNodeWithText("File 0").assertIsDisplayed()
        compose.runOnIdle { header.value = true }
        compose.onNodeWithText("Recent scores").assertTopPositionInRootIsEqualTo(16.dp)
    }
}
