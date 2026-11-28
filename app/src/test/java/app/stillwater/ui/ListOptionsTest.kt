package app.stillwater.ui

import app.stillwater.core.model.IngestStatus
import app.stillwater.source.SourceId
import app.stillwater.source.VideoCard
import app.stillwater.ui.library.ListOptions
import app.stillwater.ui.library.QuickFilter
import app.stillwater.ui.library.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class ListOptionsTest {
    private fun c(
        id: String, title: String = id, added: Long = 0, dur: Long? = null, size: Long? = null, played: Long? = null,
        watched: Boolean = false, resumable: Boolean = false, fav: Boolean = false, status: IngestStatus = IngestStatus.READY,
    ) = VideoCard(SourceId.ThisDevice, id, title, dur, null, size, status, addedAt = added, watched = watched,
        resumable = resumable, lastPlayedAt = played, favorite = fav)

    private val cards = listOf(
        c("a", "banana", added = 3, dur = 60_000, size = 10, played = 5),
        c("b", "Apple", added = 1, dur = 30 * 60_000, size = 30, watched = true, played = 9),
        c("c", "cherry", added = 2, dur = null, size = null, resumable = true, fav = true, played = 7),
        c("d", "date", added = 4, status = IngestStatus.ACQUIRING),
    )
    private fun ids(o: ListOptions) = o.apply(cards).map { it.id }

    @Test fun sorts() {
        assertEquals(listOf("d", "a", "c", "b"), ids(ListOptions(sort = SortOrder.NEWEST)))
        assertEquals(listOf("b", "c", "a", "d"), ids(ListOptions(sort = SortOrder.OLDEST)))
        assertEquals(listOf("b", "a", "c", "d"), ids(ListOptions(sort = SortOrder.TITLE)))
        assertEquals(listOf("b", "a", "c", "d"), ids(ListOptions(sort = SortOrder.LONGEST)))   // unknown lengths last
        assertEquals(listOf("a", "b", "c", "d"), ids(ListOptions(sort = SortOrder.SHORTEST)))
        assertEquals(listOf("b", "a", "c", "d"), ids(ListOptions(sort = SortOrder.LARGEST)))
        assertEquals(listOf("b", "c", "a", "d"), ids(ListOptions(sort = SortOrder.RECENTLY_WATCHED)))
    }

    @Test fun `filters keep items that are still being added`() {
        assertEquals(setOf("a", "d"), ids(ListOptions(filter = QuickFilter.UNWATCHED)).toSet())
        assertEquals(setOf("c", "d"), ids(ListOptions(filter = QuickFilter.IN_PROGRESS)).toSet())
        assertEquals(setOf("b", "d"), ids(ListOptions(filter = QuickFilter.WATCHED)).toSet())
        assertEquals(setOf("c", "d"), ids(ListOptions(filter = QuickFilter.FAVORITES)).toSet())
        assertEquals(setOf("a", "d"), ids(ListOptions(filter = QuickFilter.SHORT)).toSet())
        assertEquals(setOf("b", "d"), ids(ListOptions(filter = QuickFilter.LONG)).toSet())
    }
}
