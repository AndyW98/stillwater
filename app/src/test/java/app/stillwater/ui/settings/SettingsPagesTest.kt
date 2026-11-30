package app.stillwater.ui.settings

import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.stillwater.StillwaterApp
import app.stillwater.ui.theme.Palettes
import app.stillwater.ui.theme.StillwaterTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-land-mdpi")
class SettingsPagesTest {
    @get:Rule val compose = createComposeRule()
    private val container get() = ApplicationProvider.getApplicationContext<StillwaterApp>().container

    @After fun reset() {
        container.aiSettings.setEnabled(false)
        container.settingsPrefs.setLastPage(SettingsPage.General)
    }

    private fun show(width: WindowWidthSizeClass, page: SettingsPage? = null) = compose.setContent {
        StillwaterTheme(Palettes.default) { SettingsScreen(onBack = {}, widthClass = width, page = page) }
    }

    private fun assertPage(vararg present: String, absent: List<String> = emptyList()) {
        present.forEach { compose.onNodeWithText(it).assertExists() }
        absent.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun `compact width shows every page as a tab and opens on General`() {
        container.settingsPrefs.setLastPage(SettingsPage.General)
        show(WindowWidthSizeClass.Compact)
        SettingsPage.entries.forEach { compose.onNodeWithText(it.title).assertExists() }
        assertPage("Appearance", "Privacy", absent = listOf("Playback", "Backup & restore"))
    }

    @Test fun `expanded width lists the pages beside the page`() {
        show(WindowWidthSizeClass.Expanded)
        SettingsPage.entries.forEach { compose.onNodeWithText(it.title).assertExists() }
        assertPage("Appearance", absent = listOf("Playback"))
        compose.onNodeWithText("Library & playback").performClick()
        assertPage("Playback", "Notes", "Watched folders", "Library storage", absent = listOf("Appearance"))
    }

    @Test fun `switching pages shows each page's sections`() {
        show(WindowWidthSizeClass.Compact)
        compose.onNodeWithText("Devices").performClick()
        assertPage("Your devices", "Add a device", absent = listOf("Appearance"))
        compose.onNodeWithText("Downloads").performClick()
        assertPage("Link downloader", absent = listOf("Your devices"))
        compose.onNodeWithText("Backup").performClick()
        assertPage("Backup & restore")
        compose.onNodeWithText("About").performClick()
        assertPage("Troubleshooting", "Open-source licences ›", absent = listOf("Backup & restore"))
    }

    @Test fun `the AI page is only the switch while AI is off, and adds the rest when on`() {
        container.aiSettings.setEnabled(false)
        show(WindowWidthSizeClass.Compact, page = SettingsPage.Ai)
        assertPage("AI assistant", absent = listOf("Plugins", "What do you want to use it for?"))
        compose.runOnIdle { container.aiSettings.setEnabled(true) }
        assertPage("AI assistant", "Plugins", "What do you want to use it for?")
    }

    @Test fun `a deep link opens that page`() {
        container.settingsPrefs.setLastPage(SettingsPage.Backup)
        show(WindowWidthSizeClass.Compact, page = SettingsPage.Ai)
        compose.onAllNodesWithText("AI assistant").assertCountEquals(1)
        compose.onNodeWithText("Backup & restore").assertDoesNotExist()
    }

    @Test fun `the last page is remembered`() {
        show(WindowWidthSizeClass.Compact)
        compose.onNodeWithText("Backup").performClick()
        assertEquals(SettingsPage.Backup, container.settingsPrefs.lastPage.value)
    }

    @Test fun `settings reopen on the page last viewed`() {
        container.settingsPrefs.setLastPage(SettingsPage.Devices)
        show(WindowWidthSizeClass.Compact)
        assertPage("Your devices", absent = listOf("Appearance"))
    }
}
