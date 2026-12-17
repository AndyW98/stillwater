package app.stillwater.e2e

import androidx.test.platform.app.InstrumentationRegistry
import app.stillwater.score.PlayAlongSources
import app.stillwater.versions.FileLinkEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Not a test: the AI usability harness (tests/ai-usability) runs this once, through `am instrument`, to put the same
 * synthetic library on the device that the journeys use (share intents, then the converter's MusicXML link). It is
 * skipped unless started with `-e seed true`, so it never runs as part of the suite.
 */
class SeedLibraryForHarness : E2eBase() {
    @Test fun seed() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("seed") == "true")
        launchWithShare(pdf("Alpha Etude"), pdf("Beta Etude"), pdf("Gamma Etude"), musicXml("Delta Scale"))
        waitForLibrary("Alpha", "Beta", "Gamma", "Delta")
        // Every import finished (they're all ready), then the converter's link, as in E2E-04a.
        var all = emptyList<app.stillwater.data.local.LocalFile>()
        waitFor(120_000) {
            all = runBlocking { container.localLibrary.allReady() }
            listOf("Alpha", "Beta", "Gamma", "Delta").all { part -> all.any { it.title.contains(part, ignoreCase = true) } }
        }
        fun id(part: String) = all.first { it.title.contains(part, ignoreCase = true) }.id
        runBlocking {
            container.versionDao.link(FileLinkEntity(fromId = id("Delta"), toId = id("Alpha"), relation = PlayAlongSources.RELATION))
        }
    }
}
