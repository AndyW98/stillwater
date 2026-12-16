package app.stillwater.e2e

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import app.stillwater.MainActivity
import org.junit.Test

/** E2E-03, E2E-05 and E2E-06: opening and leaving files, surviving background and restore, metronome. */
class ReaderJourneysTest : E2eBase() {

    /** E2E-03: PDF to reader and back; MusicXML score to its viewer and back. */
    @Smoke
    @Test fun e2e03_openPdfAndMusicXmlAndGoBack() {
        launchWithShare(pdf("Alpha Etude"), musicXml("Gamma Scale"))
        waitForLibrary("Alpha", "Gamma")

        openFromLibrary("Alpha")
        waitForPage("Page 1 of 3")
        clickBack()
        waitFor(30_000) { shows("Alpha", substring = true) && shows("Gamma", substring = true) }

        openFromLibrary("Gamma")
        waitFor(60_000) { showsDesc("Score settings") || showsDesc("Open with another app") }
        clickBack()
        waitFor(30_000) { shows("Alpha", substring = true) && shows("Gamma", substring = true) }
    }

    /** E2E-05: send the app to the background and bring it back, then recreate it: the reader stays on the same page. */
    @Smoke
    @Test fun e2e05_backgroundRestoreKeepsPage() {
        launchWithShare(pdf("Alpha Etude"))
        openFromLibrary("Alpha")
        waitForPage("Page 1 of 3")
        scrollToPage("Page 2 of 3")

        scenario!!.onActivity { it.moveTaskToBack(true) }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        waitForPage("Page 2 of 3")

        scenario!!.recreate()
        waitForPage("Page 2 of 3")
    }

    /** E2E-06: the metronome of the score viewer turns on and off (no audio assertion: that needs a device). */
    @Test fun e2e06_metronomeStartStop() {
        launchWithShare(musicXml("Gamma Scale"))
        openFromLibrary("Gamma")
        waitFor(90_000) { shows("Metronome") }
        clickFirstDisplayed(androidx.compose.ui.test.hasText("Metronome") and androidx.compose.ui.test.hasClickAction())
        rule.waitForIdle()
        clickFirstDisplayed(androidx.compose.ui.test.hasText("Metronome") and androidx.compose.ui.test.hasClickAction())
        rule.waitForIdle()
        waitFor { shows("Metronome") }
    }
}
