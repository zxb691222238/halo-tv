package app.orchard.tv.system

import android.view.InputDevice
import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DirectionalKeyFilterTest {
    private val gate = DirectionalKeyFilter(400, 75)
    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private fun key(down: Long, at: Long, repeats: Int = 0, up: Boolean = false, code: Int = right, device: Int = 3): Boolean =
        gate.consumes(KeyEvent(down, at, if (up) KeyEvent.ACTION_UP else KeyEvent.ACTION_DOWN,
            code, repeats, 0, device, 0, 0, InputDevice.SOURCE_DPAD))

    @Test fun oneTapWithDuplicateDownsEarlyRepeatsAndReleasedEchoMovesOnlyOnce() {
        assertFalse(key(100,100)); assertTrue(key(100,100)); assertTrue(key(100,119,1))
        assertFalse(key(100,122,up=true)); assertTrue(key(124,124)); assertTrue(key(124,132,up=true))
        assertTrue(key(100,540,3))
    }
    @Test fun deliberateTapsAndOtherDirectionsDevicesAreIndependent() {
        assertFalse(key(100,100)); assertFalse(key(100,130,up=true)); assertFalse(key(145,145))
        assertFalse(key(146,146,code=KeyEvent.KEYCODE_DPAD_UP)); assertFalse(key(148,148,device=7))
    }
    @Test fun heldKeyNavigatesAfterSystemHoldTimeAtBoundedCadence() {
        assertFalse(key(100,100)); assertTrue(key(100,490,5)); assertFalse(key(100,500,6))
        assertTrue(key(100,519,7)); assertFalse(key(100,580,8)); assertFalse(key(100,583,up=true))
        assertTrue(key(100,700,9))
    }
    @Test fun missingLiftAndFocusLossDoNotLockNextPressOrAffectOtherKeys() {
        assertFalse(key(100,100)); assertFalse(key(200,200)); assertTrue(key(100,600,4))
        gate.clear(); assertTrue(key(200,605,2)); assertFalse(key(610,610))
        for (code in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_PLAY)) {
            assertFalse(key(800,820,3,code=code))
        }
    }
    @Test fun pulsesWithFreshTimestampsAndNoLiftRemainOnePressUntilHeld() {
        assertFalse(key(100,100))
        for (t in listOf(146L, 198L, 265L, 321L, 390L, 452L)) assertTrue(key(t,t))
        assertTrue(key(100,470))
        assertFalse(key(510,510))
        assertTrue(key(565,565)); assertFalse(key(610,610)); assertFalse(key(610,622,up=true))
        assertFalse(key(655,655))
    }
}
