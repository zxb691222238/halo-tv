package app.orchard.tv.settings

import app.orchard.tv.MainActivity
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PlaybackAllowanceTest {
    private val player = "example.tv.player"

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        AerialSettings.init(context)
        Restricted.init(context)
        Restricted.chooseKind(RestrictedKind.Kids)
        Restricted.chooseAllowed(listOf(player))
        Restricted.chooseRules(RestrictedRules(weekdayMinutes = 20, weekendMinutes = 20, breakEvery = 5))
        Restricted.chooseEnabled(true)
        Restricted.start()
    }

    @Test fun explicitParentGrantSurvivesTheNextTickAndEndsAtItsDeadline() {
        Restricted.saveUsage(KidsUsage(usedMs = 20 * 60_000L))
        assertEquals(KidsLock.DayUsed, Restricted.lockNow())
        Restricted.allow(15)
        val now = System.currentTimeMillis()
        val until = Restricted.usage.allowUntil
        assertNull(Restricted.lockNow(now))
        assertEquals(until - now, Restricted.untilLockMs(now))
        Restricted.count(6 * 60_000L, 0, now)
        assertEquals(0L, Restricted.usage.breakUntil)
        assertFalse(Restricted.completeQuiz(10))
        assertEquals(until, Restricted.usage.allowUntil)
        Restricted.saveUsage(Restricted.usage.copy(allowUntil = now))
        assertEquals(KidsLock.DayUsed, Restricted.lockNow(now))
    }

    @Test fun quizRewardCannotGrantExtraDailyTimeOrApplyTwice() {
        Restricted.saveUsage(KidsUsage(usedMs = 19 * 60_000L, breakUntil = Long.MAX_VALUE))
        assertTrue(Restricted.completeQuiz(8))
        assertFalse(Restricted.completeQuiz(8))
        assertEquals(0L, Restricted.usage.allowUntil)
        assertEquals(60_000L, Restricted.untilLockMs())
        Restricted.count(60_000L, 0, System.currentTimeMillis())
        assertEquals(KidsLock.DayUsed, Restricted.lockNow())
        assertFalse(Restricted.completeQuiz(8))
    }

    @Test fun pendingBootLaunchFollowsTheCurrentChoiceAndViewingLock() {
        val home = Robolectric.buildActivity(MainActivity::class.java).get()
        AerialSettings.chooseBootApp(player)
        assertTrue(home.bootTargetAllowed(null, player))
        Restricted.saveUsage(KidsUsage(breakUntil = Long.MAX_VALUE))
        assertFalse(home.bootTargetAllowed(null, player))
        Restricted.allow(15)
        assertTrue(home.bootTargetAllowed(null, player))
        AerialSettings.chooseBootSource("hdmi1")
        assertFalse(home.bootTargetAllowed(null, player))
        assertFalse(home.bootTargetAllowed("hdmi1", null))
        Restricted.turnOff()
        assertTrue(home.bootTargetAllowed("hdmi1", null))
    }

    @Test fun leavingHomeCancelsAWaitingBootLaunch() {
        val home = Robolectric.buildActivity(MainActivity::class.java).get()
        val waiting = Job()
        ReflectionHelpers.setField(home, "bootTargetWork", waiting)
        ReflectionHelpers.callInstanceMethod<Unit>(home, "onPause")
        assertTrue(waiting.isCancelled)
        assertNull(ReflectionHelpers.getField<Job?>(home, "bootTargetWork"))
    }
}
