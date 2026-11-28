package app.orchard.tv.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateWindowTest {
    @Test fun clockCorrectionAndUnsetClockNeverDelayAnUpdate() {
        assertFalse(withinUpdateWindow(now = 100, previous = 200, duration = 60))
        assertFalse(withinUpdateWindow(now = 1, previous = 0, duration = 60))
        assertFalse(withinUpdateWindow(now = 0, previous = 0, duration = 60))
    }

    @Test fun repeatedChecksStillWaitUntilTheEndOfTheWindow() {
        assertTrue(withinUpdateWindow(now = 100, previous = 100, duration = 60))
        assertTrue(withinUpdateWindow(now = 159, previous = 100, duration = 60))
        assertFalse(withinUpdateWindow(now = 160, previous = 100, duration = 60))
    }
}
