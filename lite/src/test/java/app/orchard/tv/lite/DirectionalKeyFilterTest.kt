package app.orchard.tv.lite

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class DirectionalKeyFilterTest {
    @Test fun activityAndNativePanelsReceiveOneStepFromANoisyTap() {
        val filter = DirectionalKeyFilter(400, 75)
        fun event(t: Long, action: Int, n: Int) = KeyEvent(100, t, action, KeyEvent.KEYCODE_DPAD_DOWN, n)
        assertFalse(filter.consumes(event(100, KeyEvent.ACTION_DOWN, 0)))
        assertTrue(filter.consumes(event(104, KeyEvent.ACTION_DOWN, 0)))
        assertTrue(filter.consumes(event(122, KeyEvent.ACTION_DOWN, 1)))
        assertFalse(filter.consumes(event(130, KeyEvent.ACTION_UP, 0)))
        assertTrue(filter.consumes(event(510, KeyEvent.ACTION_DOWN, 2)))
    }
}
