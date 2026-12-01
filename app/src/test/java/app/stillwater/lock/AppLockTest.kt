package app.stillwater.lock

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppLockTest {
    private var now = 0L
    private fun lock() = AppLock(ApplicationProvider.getApplicationContext()) { now }

    @Test fun `disabled lock never locks`() {
        val l = lock()
        l.onBackground(); now += 10_000_000; l.onForeground()
        assertFalse(l.locked.value)
    }

    @Test fun `locks on launch and after the timeout, not before`() {
        lock().update { it.copy(enabled = true, timeout = LockTimeout.ONE_MINUTE) }
        val l = lock() // fresh launch
        assertTrue(l.locked.value)
        l.unlocked()

        l.onBackground(); now += 30_000; l.onForeground()
        assertFalse(l.locked.value)   // back within a minute
        l.onBackground(); now += 61_000; l.onForeground()
        assertTrue(l.locked.value)

        l.update { it.copy(enabled = false) }
        assertFalse(l.locked.value)   // turning it off unlocks
    }

    @Test fun `immediately locks on any return, and foreground without background does nothing`() {
        val l = lock()
        l.update { it.copy(enabled = true, timeout = LockTimeout.IMMEDIATELY) }
        l.unlocked()
        l.onForeground()
        assertFalse(l.locked.value)
        l.onBackground(); l.onForeground()
        assertTrue(l.locked.value)
    }

    @Test fun `a clock that goes backwards still locks`() {
        val l = lock()
        l.update { it.copy(enabled = true, timeout = LockTimeout.FIVE_MINUTES) }
        l.unlocked()
        now = 1_000_000
        l.onBackground(); now -= 500_000; l.onForeground()
        assertTrue(l.locked.value)
    }
}
