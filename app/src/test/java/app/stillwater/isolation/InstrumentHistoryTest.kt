package app.stillwater.isolation

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InstrumentHistoryTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before fun clear() { context.getSharedPreferences("isolation", 0).edit().clear().commit() }

    @Test fun `most recent first and case-insensitive de-duplication`() {
        val h = InstrumentHistory(context)
        h.used("Clarinet"); h.used("Flute"); h.used("clarinet")
        assertEquals(listOf("clarinet", "Flute"), h.recent.value)
    }

    @Test fun `keeps eight and persists across instances`() {
        val h = InstrumentHistory(context)
        (1..10).forEach { h.used("inst$it") }
        assertEquals(8, h.recent.value.size)
        assertEquals("inst10", InstrumentHistory(context).recent.value.first())
        assertEquals(h.recent.value, InstrumentHistory(context).recent.value)
    }

    @Test fun `clearing forgets every instrument, also for a new instance`() {
        val h = InstrumentHistory(context)
        h.used("Clarinet")
        h.clear()
        assertEquals(emptyList<String>(), h.recent.value)
        assertEquals(emptyList<String>(), InstrumentHistory(context).recent.value)
    }

    @Test fun `suggestions put recent first and filter by what is typed`() {
        assertEquals("alto sax", suggestions(listOf("alto sax"), "").first())
        assertEquals(listOf("Clarinet"), suggestions(emptyList(), "cl"))
        assertEquals(listOf("clarinet"), suggestions(listOf("clarinet"), "CLAR"))
    }
}
