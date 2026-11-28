package app.stillwater.ai.actions

import app.stillwater.ingest.IngestRequest
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchLibraryActionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `finds matching local files by kind`() = runBlocking {
        val fixture = TestLibrary(temp.newFolder())
        try {
            val id = fixture.add(IngestRequest.Link("http://host/guide.pdf", title = "Guide to Stillwater"))
            fixture.add(IngestRequest.Link("http://host/guide.mp4", title = "Guide video"))
            val action = SearchLibraryAction(fixture.library)
            assertEquals("$id · PDF · Guide to Stillwater", action.run("""{"query":"guide","kind":"PDF"}"""))
            assertEquals("No matches", action.run("""{"query":"unrelated"}"""))
        } finally {
            fixture.close()
        }
    }
}
