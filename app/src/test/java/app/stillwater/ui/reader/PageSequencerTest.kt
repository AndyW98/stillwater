package app.stillwater.ui.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class PageSequencerTest {
    @Test fun scrollStepsArePages() {
        val s = PageSequencer(5, ReadingMode.SCROLL)
        assertEquals(5, s.stepCount)
        assertEquals(PageView.Single(3), s.view(3))
        assertEquals(4, s.next(3))
        assertEquals(4, s.next(4))
        assertEquals(0, s.previous(0))
    }

    @Test fun halfPageTurnReplacesTheHalfYouFinished() {
        val s = PageSequencer(3, ReadingMode.HALF_PAGE)
        assertEquals(5, s.stepCount)
        // Whole page 0, then the top of page 1 over the bottom of page 0, then whole page 1, ...
        val views = (0 until s.stepCount).map { s.view(it) }
        assertEquals(
            listOf(
                PageView.Halves(0, 0), PageView.Halves(1, 0),
                PageView.Halves(1, 1), PageView.Halves(2, 1),
                PageView.Halves(2, 2),
            ),
            views,
        )
    }

    @Test fun halfPageWalksForwardAndBackToTheEdges() {
        val s = PageSequencer(3, ReadingMode.HALF_PAGE)
        var step = 0
        val forward = mutableListOf(step)
        repeat(10) { step = s.next(step); forward += step }
        assertEquals(listOf(0, 1, 2, 3, 4, 4, 4, 4, 4, 4, 4), forward)
        assertEquals(3, s.previous(4))
        assertEquals(0, s.previous(0))
    }

    @Test fun halfPagePageOfIsThePageBeingFinished() {
        val s = PageSequencer(4, ReadingMode.HALF_PAGE)
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 3), (0 until s.stepCount).map { s.pageOf(it) })
        assertEquals(4, s.stepFor(2))
        assertEquals(s.stepCount - 1, s.stepFor(99))
        assertEquals(0, s.stepFor(-3))
    }

    @Test fun singlePageHalfPageIsOneStep() {
        val s = PageSequencer(1, ReadingMode.HALF_PAGE)
        assertEquals(1, s.stepCount)
        assertEquals(PageView.Halves(0, 0), s.view(0))
        assertEquals(0, s.next(0))
    }

    @Test fun twoUpPairsPagesOneTwoThenThreeFour() {
        val s = PageSequencer(6, ReadingMode.TWO_UP)
        assertEquals(3, s.stepCount)
        assertEquals(PageView.Spread(0, 1), s.view(0))
        assertEquals(PageView.Spread(2, 3), s.view(1))
        assertEquals(PageView.Spread(4, 5), s.view(2))
        assertEquals(2, s.next(2))
        assertEquals(0, s.previous(0))
    }

    @Test fun twoUpOddCountEndsWithALonePage() {
        val s = PageSequencer(5, ReadingMode.TWO_UP)
        assertEquals(3, s.stepCount)
        assertEquals(PageView.Spread(4, null), s.view(2))
        assertEquals(2, s.stepFor(4))
        assertEquals(1, s.stepFor(3))
        assertEquals(4, s.pageOf(2))
    }

    @Test fun twoUpSinglePageCount() {
        val s = PageSequencer(1, ReadingMode.TWO_UP)
        assertEquals(1, s.stepCount)
        assertEquals(PageView.Spread(0, null), s.view(0))
    }

    @Test fun emptyDocumentDoesNotCrash() {
        ReadingMode.entries.forEach { mode ->
            val s = PageSequencer(0, mode)
            assertEquals(1, s.stepCount)
            assertEquals(0, s.next(0))
            assertEquals(0, s.previous(0))
        }
    }

    @Test fun switchingModeKeepsThePage() {
        val half = PageSequencer(9, ReadingMode.HALF_PAGE)
        val two = PageSequencer(9, ReadingMode.TWO_UP)
        // On page 5 (index 4) in scroll, then half-page: whole page 4; then two-up: the spread holding page 4.
        val halfStep = half.stepFor(4)
        assertEquals(PageView.Halves(4, 4), half.view(halfStep))
        assertEquals(PageView.Spread(4, 5), two.view(two.stepFor(half.pageOf(halfStep))))
    }

    @Test fun turnFollowsDirection() {
        val s = PageSequencer(4, ReadingMode.TWO_UP)
        assertEquals(1, s.turn(0, PageTurn.NEXT))
        assertEquals(0, s.turn(1, PageTurn.PREVIOUS))
    }

    @Test fun swappedPedalReversesTheSequence() {
        val s = PageSequencer(3, ReadingMode.HALF_PAGE)
        // The key that is normally NEXT is PREVIOUS when the setting swaps them.
        val turn = PageTurnKeys.actionFor(android.view.KeyEvent.KEYCODE_PAGE_DOWN, swapped = true)!!
        assertEquals(PageTurn.PREVIOUS, turn)
        assertEquals(1, s.turn(2, turn))
    }

    @Test fun dividersDefaultToTheMiddleAndAreKeptPerPage() {
        var d = HalfDividers.None
        assertEquals(0.5f, d.get(0), 0f)
        d = d.with(2, 0.35f).with(5, 0.7f)
        assertEquals(0.35f, d.get(2), 0f)
        assertEquals(0.7f, d.get(5), 0f)
        assertEquals(0.5f, d.get(3), 0f)
    }

    @Test fun dividersAreClampedAndMiddleIsForgotten() {
        val d = HalfDividers.None.with(0, 0.01f).with(1, 0.99f)
        assertEquals(HalfDividers.MIN, d.get(0), 0f)
        assertEquals(HalfDividers.MAX, d.get(1), 0f)
        assertEquals(HalfDividers.None, d.with(0, 0.5f).with(1, 0.5f))
    }

    @Test fun dividersRoundTripAndSkipGarbage() {
        val d = HalfDividers.None.with(1, 0.3f).with(7, 0.65f)
        assertEquals(d, HalfDividers.decode(d.encode()))
        val noisy = HalfDividers.decode("1:0.3,x:0.4,2,3:NaN,-1:0.3,4:0.9,5:0.5,6:0.4:1")
        assertEquals(0.3f, noisy.get(1), 0f)
        assertEquals(HalfDividers.MAX, noisy.get(4), 0f)
        assertEquals(0.5f, noisy.get(2), 0f)
        assertEquals(0.5f, noisy.get(6), 0f)
        assertEquals(HalfDividers.None, HalfDividers.decode(null))
        assertEquals(HalfDividers.None, HalfDividers.decode(""))
    }

    @Test fun twoUpNeedsALandscapeScreen() {
        assertTrue(twoUpFits(2000, 1200))
        assertEquals(ReadingMode.SCROLL, effectiveMode(ReadingMode.TWO_UP, 1080, 2200))
        assertEquals(ReadingMode.TWO_UP, effectiveMode(ReadingMode.TWO_UP, 2200, 1080))
        assertEquals(ReadingMode.HALF_PAGE, effectiveMode(ReadingMode.HALF_PAGE, 1080, 2200))
        assertEquals(ReadingMode.SCROLL, effectiveMode(ReadingMode.SCROLL, 2200, 1080))
    }
}

@RunWith(RobolectricTestRunner::class)
class ReaderLayoutPrefsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun modeIsRememberedAcrossScoresAndDividersPerScore() {
        val a = ReaderLayoutPrefs(context, "this-device:a")
        assertEquals(ReadingMode.SCROLL, a.mode.value)
        a.setMode(ReadingMode.HALF_PAGE)
        a.setDivider(3, 0.3f)

        val again = ReaderLayoutPrefs(context, "this-device:a")
        assertEquals(ReadingMode.HALF_PAGE, again.mode.value)
        assertEquals(0.3f, again.dividers.value.get(3), 0f)

        val other = ReaderLayoutPrefs(context, "this-device:b")
        assertEquals(ReadingMode.HALF_PAGE, other.mode.value)
        assertEquals(0.5f, other.dividers.value.get(3), 0f)
    }
}
