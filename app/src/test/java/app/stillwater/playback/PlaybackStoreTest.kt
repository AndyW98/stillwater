package app.stillwater.playback

import app.stillwater.data.local.FolderFilter
import app.stillwater.ingest.IngestRequest
import app.stillwater.source.LocalLibrarySource
import app.stillwater.testing.TestLibrary
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var t: TestLibrary
    private lateinit var store: PlaybackStore
    private var now = 1_000L

    @Before fun setUp() {
        t = TestLibrary(tmp.newFolder("lib"))
        store = PlaybackStore(t.db.playback()) { now }
    }

    @After fun tearDown() = t.close()

    @Test fun `saving near the end marks watched and resets the position`() = runTest {
        store.save("local/a", 120_000, 600_000)
        assertEquals(120_000L, store.get("local/a")!!.positionMs)
        store.save("local/a", 598_000, 600_000)
        val s = store.get("local/a")!!
        assertTrue(s.watched)
        assertEquals(0L, s.positionMs)
        // Rewatching part of it keeps the watched mark.
        store.save("local/a", 30_000, 600_000)
        assertTrue(store.get("local/a")!!.watched)
    }

    @Test fun `manual toggle and forgetting a peer`() = runTest {
        store.setWatched("peer/p1/x", true, 1000)
        store.setWatched("peer/p1/y", false, 1000)
        store.save("peer/p2/z", 50_000, 600_000)
        store.forgetPeer("p1")
        assertNull(store.get("peer/p1/x"))
        assertNull(store.get("peer/p1/y"))
        assertEquals(50_000L, store.get("peer/p2/z")!!.positionMs)
    }

    @Test fun `local cards carry progress and resumability`() = runTest {
        val id = t.add(IngestRequest.Link("https://h/a.mp4"))
        val source = LocalLibrarySource(t.library, store)
        now = 5_000
        store.save(PlaybackKeys.local(id), 30_000, 60_000)
        val card = source.videos(FolderFilter.All, "").first { it.single().watchFraction != null }.single()
        assertEquals(0.5f, card.watchFraction!!, 0.001f)
        assertTrue(card.resumable)
        assertFalse(card.watched)
        assertEquals(5_000L, card.lastPlayedAt)
    }
}
