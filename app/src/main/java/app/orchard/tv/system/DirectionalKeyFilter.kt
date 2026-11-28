package app.orchard.tv.system

import android.view.KeyEvent
import android.view.ViewConfiguration

/** Normalize only focus movement. OK, Back, volume, media buttons and their long presses pass through. */
internal class DirectionalKeyFilter(
    private val holdMs: Int = ViewConfiguration.getKeyRepeatTimeout(),
    private val stepMs: Int = maxOf(ViewConfiguration.getKeyRepeatDelay(), 75),
) {
    private data class Key(val device: Int, val source: Int, val code: Int)
    private data class Press(var down: Long, val started: Long, var lastStep: Long,
                             var released: Boolean = false, var suppressLift: Boolean = false)
    private val presses = HashMap<Key, Press>()

    fun clear() = presses.clear()

    fun consumes(event: KeyEvent): Boolean {
        if (event.keyCode !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return false
        val key = Key(event.deviceId, event.source, event.keyCode)
        val press = presses[key]
        if (event.action == KeyEvent.ACTION_UP) {
            if (press?.down != event.downTime) return false
            press.released = true
            return press.suppressLift
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.repeatCount == 0 && press?.down != event.downTime) {
            if (press != null && event.downTime < press.down) return true
            if (press != null && !press.released && event.downTime - press.down in 0L until 90L) {
                // Some IR drivers stamp a fresh DOWN on each pulse without sending a lift.
                press.down = event.downTime
            } else {
                // A complete duplicate press can arrive inside one or two display frames.
                val lastStep = press?.lastStep
                val echo = lastStep != null && event.eventTime - lastStep in 0L until 32L
                presses[key] = Press(event.downTime, event.downTime,
                    if (echo) lastStep else event.eventTime, suppressLift = echo)
                return echo
            }
        }
        if (press == null || press.down != event.downTime || press.released) return true
        if (event.eventTime - press.started < holdMs || event.eventTime - press.lastStep < stepMs) return true
        press.suppressLift = false
        press.lastStep = event.eventTime
        return false
    }
}
