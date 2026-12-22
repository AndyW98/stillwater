package app.stillwater.ui.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecentScoresTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun `newest first, each once, and remembered`() {
        val recent = RecentScores(context)
        assertEquals(emptyList<String>(), recent.ids.value)
        listOf("a", "b", "c", "a").forEach(recent::opened)
        assertEquals(listOf("a", "c", "b"), recent.ids.value)
        assertEquals(listOf("a", "c", "b"), RecentScores(context).ids.value)
    }

    @Test fun `only so many are kept`() {
        val recent = RecentScores(context)
        repeat(RecentScores.KEPT + 5) { recent.opened("s$it") }
        assertEquals(RecentScores.KEPT, recent.ids.value.size)
        assertEquals("s${RecentScores.KEPT + 4}", recent.ids.value.first())
    }
}
