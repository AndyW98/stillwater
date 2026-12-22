package app.stillwater.ui.reader

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.stillwater.score.ScoreConversionStatus
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicXmlActionTest {
    @get:Rule val compose = createComposeRule()

    private val id = UUID.randomUUID()
    private val running = ScoreConversionStatus.Running(id, 40, saving = false)
    private val failed = ScoreConversionStatus.Failed(id, "x", chargePossible = false, savedDraft = null)
    private val complete = ScoreConversionStatus.Complete(id, "f", 4, emptyList())

    private fun action(
        concert: Boolean = false, link: ScoreLink = ScoreLink.NONE, canConvert: Boolean = false,
        conversion: ScoreConversionStatus? = null, view: ScoreView = ScoreView.ORIGINAL,
    ) = musicXmlAction(concert, link, canConvert, conversion, view)

    @Test fun `a converted score offers every view, whichever is shown`() {
        for (view in ScoreView.entries) assertEquals(MusicXmlAction.Choose(view), action(link = ScoreLink.LINKED, view = view))
        // Whether conversion is available or running does not matter once a score exists.
        assertEquals(MusicXmlAction.Choose(ScoreView.ORIGINAL), action(link = ScoreLink.LINKED, canConvert = true, conversion = running))
    }

    @Test fun `without a converted score it offers converting when available`() {
        assertEquals(MusicXmlAction.Convert, action(canConvert = true))
        assertEquals(MusicXmlAction.Convert, action(canConvert = true, conversion = complete))
        assertEquals(MusicXmlAction.Converting("Reading sheet music… 40%"), action(canConvert = true, conversion = running))
        assertEquals(MusicXmlAction.Converting("MusicXML conversion stopped"), action(canConvert = true, conversion = failed))
    }

    @Test fun `it shows a loading state while the link resolves`() {
        assertEquals(MusicXmlAction.Resolving, action(link = ScoreLink.RESOLVING))
        assertEquals(MusicXmlAction.Resolving, action(link = ScoreLink.RESOLVING, canConvert = true, conversion = running))
    }

    @Test fun `nothing is offered when there is no score and no way to convert`() {
        assertEquals(MusicXmlAction.Hidden, action())
        assertEquals(MusicXmlAction.Hidden, action(conversion = running))
    }

    @Test fun `Concert Mode hides it whatever else is true`() {
        for (link in ScoreLink.entries) for (can in listOf(true, false)) for (view in ScoreView.entries) {
            for (c in listOf(null, running, failed, complete)) {
                assertEquals(MusicXmlAction.Hidden, action(true, link, can, c, view))
            }
        }
    }

    @Test fun `the action shows outside Concert Mode, hides in it and returns after`() {
        val concert = mutableStateOf(false)
        val view = mutableStateOf(ScoreView.ORIGINAL)
        val chosen = mutableListOf<ScoreView>()
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                val a = musicXmlAction(concert.value, ScoreLink.LINKED, canConvert = true, conversion = null, view = view.value)
                MusicXmlActionRow(a, enabled = true, onView = { chosen += it }) {}
            }
        }
        compose.onNodeWithText("Page").assertIsSelected()
        compose.onNodeWithText("MusicXML").assertIsEnabled().performClick()
        compose.onNodeWithText("MIDI").performClick()
        concert.value = true
        compose.waitForIdle()
        compose.onNodeWithText("MusicXML").assertDoesNotExist()
        concert.value = false
        compose.waitForIdle()
        compose.onNodeWithText("MusicXML").assertExists()
        view.value = ScoreView.MUSICXML
        compose.waitForIdle()
        compose.onNodeWithText("MusicXML").assertIsSelected()
        assertEquals(listOf(ScoreView.MUSICXML, ScoreView.MIDI), chosen)
    }

    @Test fun `the label follows the link and conversion state`() {
        val link = mutableStateOf(ScoreLink.RESOLVING)
        val conversion = mutableStateOf<ScoreConversionStatus?>(null)
        compose.setContent {
            StillwaterTheme(Palettes.default) {
                MusicXmlActionRow(musicXmlAction(false, link.value, true, conversion.value, ScoreView.ORIGINAL), enabled = true) {}
            }
        }
        compose.onNodeWithText("Finding MusicXML…").assertIsNotEnabled()
        link.value = ScoreLink.NONE
        compose.waitForIdle()
        compose.onNodeWithText("Convert to MusicXML").assertIsEnabled()
        conversion.value = running
        compose.waitForIdle()
        compose.onNodeWithText("Reading sheet music… 40%").assertExists()
        link.value = ScoreLink.LINKED
        compose.waitForIdle()
        compose.onNodeWithText("MusicXML").assertExists()
    }
}
