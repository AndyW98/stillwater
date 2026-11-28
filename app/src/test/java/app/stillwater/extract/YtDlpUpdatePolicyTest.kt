package app.stillwater.extract

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpUpdatePolicyTest {
    private val day = YtDlpUpdatePolicy.INTERVAL_MS

    @Test fun `due when never checked`() = assertTrue(YtDlpUpdatePolicy.isDue(null, 1_000))

    @Test fun `not due within a day of the last check`() {
        assertFalse(YtDlpUpdatePolicy.isDue(10_000, 10_000 + day - 1))
    }

    @Test fun `due once a day has passed`() = assertTrue(YtDlpUpdatePolicy.isDue(10_000, 10_000 + day))

    @Test fun `due if the clock went backwards`() = assertTrue(YtDlpUpdatePolicy.isDue(10_000 + day, 10_000))
}
