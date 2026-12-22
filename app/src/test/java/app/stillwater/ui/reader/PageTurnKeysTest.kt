package app.stillwater.ui.reader

import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class PageTurnKeysLogicTest {
    @Test fun `next keys`() {
        listOf(
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER,
        ).forEach { assertEquals(PageTurn.NEXT, PageTurnKeys.actionFor(it, false)) }
    }

    @Test fun `previous keys`() {
        listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP)
            .forEach { assertEquals(PageTurn.PREVIOUS, PageTurnKeys.actionFor(it, false)) }
    }

    @Test fun `swapping reverses the directions`() {
        assertEquals(PageTurn.PREVIOUS, PageTurnKeys.actionFor(KeyEvent.KEYCODE_PAGE_DOWN, true))
        assertEquals(PageTurn.NEXT, PageTurnKeys.actionFor(KeyEvent.KEYCODE_DPAD_LEFT, true))
    }

    @Test fun `other keys are not page turns, volume keys included`() {
        assertNull(PageTurnKeys.actionFor(KeyEvent.KEYCODE_A, false))
        assertNull(PageTurnKeys.actionFor(KeyEvent.KEYCODE_VOLUME_UP, false))
        assertNull(PageTurnKeys.actionFor(KeyEvent.KEYCODE_BACK, true))
    }

    @Test fun `target stops at the first and last page`() {
        assertEquals(1, PageTurnKeys.target(0, 5, PageTurn.NEXT))
        assertEquals(4, PageTurnKeys.target(4, 5, PageTurn.NEXT))
        assertEquals(0, PageTurnKeys.target(0, 5, PageTurn.PREVIOUS))
        assertEquals(2, PageTurnKeys.target(3, 5, PageTurn.PREVIOUS))
        assertEquals(0, PageTurnKeys.target(0, 0, PageTurn.NEXT))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalTestApi::class)
class PageTurnKeysUiTest {
    @get:Rule val compose = createComposeRule()

    private var shown = 0
    private val calls = mutableListOf<Int>()

    private fun setContent(swapped: Boolean = false, pages: Int = 5) {
        compose.setContent {
            LazyColumn(
                modifier = Modifier.pageTurnKeys(
                    pages, swapped, current = { shown },
                    goTo = { calls += it; shown = it },
                ),
            ) { items(pages) { Text("Page $it", Modifier.fillMaxWidth().height(40.dp)) } }
        }
        compose.waitForIdle()
    }

    @Test fun `a key press on the focused pages moves to the next page`() {
        setContent()
        compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
        compose.waitForIdle()
        assertEquals(listOf(1), calls)
    }

    @Test fun `left goes back and does not go before the first page`() {
        setContent()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertEquals(emptyList<Int>(), calls)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertEquals(listOf(1, 2, 1), calls)
    }

    @Test fun `swapped reverses the keys`() {
        setContent(swapped = true)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        assertEquals(listOf(1), calls)
    }

    @Test fun `a held key turns one page`() {
        setContent()
        compose.onRoot().performKeyInput {
            keyDown(Key.Spacebar)
            advanceEventTime(1000) // the dispatcher sends auto-repeats while held
            keyUp(Key.Spacebar)
        }
        compose.waitForIdle()
        assertEquals(listOf(1), calls)
    }

    @Test fun `does not turn past the last page`() {
        setContent(pages = 2)
        compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.PageDown) }
        compose.waitForIdle()
        assertEquals(listOf(1), calls)
    }
}
