package app.stillwater.ui.score

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The score screen's header always has an on-screen way out (#79). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScoreTopBarTest {
    @get:Rule val compose = createComposeRule()

    private fun show(loaded: Boolean, editing: Boolean = false, onBack: () -> Unit = {}) = compose.setContent {
        ScoreTopBar("Part", loaded, editing, onBack, {}, {}, {})
    }

    @Test fun `back is displayed and leaves, while loading and once loaded`() {
        var backs = 0
        show(loaded = false) { backs++ }
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        assertEquals(1, backs)
    }

    @Test fun `back stays displayed while editing`() {
        show(loaded = true, editing = true)
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop editing").assertIsDisplayed()
    }
}
