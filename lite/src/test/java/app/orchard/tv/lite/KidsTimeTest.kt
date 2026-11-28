package app.orchard.tv.lite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** The full app's KidsTimeTest, on Lite's Calendar version of the same rules. */
class KidsTimeTest {
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) =
        Calendar.getInstance(zone).apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis
    private val min = 60_000L

    // 2026-11-02 is a Monday, 2026-11-07 a Saturday.
    private val monday = at(2026, 11, 2, 16)
    private val saturday = at(2026, 11, 7, 16)

    @Test
    fun timedRestEndsOnScheduleWithoutAQuizAndPreservesTodayUsage() {
        val rules = KidsRules(breakEvery = 20, breakMinutes = 7, breakRequiresQuiz = false)
        val initial = KidsUsage(usedMs = 19 * min, continuousMs = 19 * min)
        assertEquals(min, KidsTime.untilLockMs(rules, initial, monday, zone))
        val rest = KidsTime.advance(rules, initial, min, 0L, monday)
        assertEquals(20 * min, rest.usedMs)
        val lock = KidsTime.lock(rules, rest, monday, zone) as? KidsLock.Break
        assertEquals(monday + 7 * min, lock?.untilMs)
        assertEquals(rest.breakUntil, KidsTime.advance(rules, rest, 0L, min, monday + min).breakUntil)
        assertNull(KidsTime.lock(rules, rest, monday + 7 * min, zone))
        val next = KidsTime.advance(rules, rest, min, 0L, monday + 8 * min)
        assertEquals(21 * min, next.usedMs)
        assertEquals(min, next.continuousMs)
        assertEquals(0L, next.breakUntil)
    }

    @Test
    fun aZeroRestIntervalDisablesSessionRestButKeepsTheDailyLimit() {
        val rules = KidsRules(weekdayMinutes = 40, breakEvery = 20, breakMinutes = 0, breakRequiresQuiz = false)
        val initial = KidsUsage(usedMs = 19 * min, continuousMs = 19 * min)
        assertEquals(21 * min, KidsTime.untilLockMs(rules, initial, monday, zone))
        val watched = KidsTime.advance(rules, initial, min, 0L, monday)
        assertNull(KidsTime.lock(rules, watched, monday, zone))
        assertEquals(20 * min, KidsTime.untilLockMs(rules, watched, monday, zone))
    }

    @Test
    fun limitsByDay() {
        val rules = KidsRules(weekdayMinutes = 60, weekendMinutes = 120)
        assertNull(KidsTime.lock(rules, KidsUsage(usedMs = 59 * min), monday, zone))
        assertEquals(KidsLock.DayUsed, KidsTime.lock(rules, KidsUsage(usedMs = 60 * min), monday, zone))
        assertNull(KidsTime.lock(rules, KidsUsage(usedMs = 90 * min), saturday, zone))
        assertEquals(10 * min, KidsTime.untilLockMs(rules, KidsUsage(usedMs = 50 * min), monday, zone))
    }

    @Test
    fun lateHours() {
        val rules = KidsRules(endMinute = 21 * 60)
        assertNull(KidsTime.lock(rules, KidsUsage(), at(2026, 11, 2, 20, 59), zone))
        assertEquals(KidsLock.Late, KidsTime.lock(rules, KidsUsage(), at(2026, 11, 2, 21), zone))
        assertEquals(KidsLock.Late, KidsTime.lock(rules, KidsUsage(), at(2026, 11, 3, 5, 30), zone))
        assertEquals(30 * min, KidsTime.untilLockMs(rules, KidsUsage(), at(2026, 11, 2, 20, 30), zone))
    }

    @Test
    fun allowanceWarnsAtTheNextLimitIncludingEarnedQuizTime() {
        val rules = KidsRules(weekdayMinutes = 60, breakEvery = 30)
        val usage = KidsUsage(usedMs = 59 * min, allowUntil = monday + min / 2)
        assertEquals(min, KidsTime.untilLockMs(rules, usage, monday, zone))
        val earned = KidsUsage(continuousMs = 4 * min, quizBudget = 5 * min, allowUntil = monday + min / 2)
        assertEquals(min, KidsTime.untilLockMs(rules, earned, monday, zone))
        assertEquals(2 * min, KidsTime.untilLockMs(rules, earned.copy(allowUntil = monday + 2 * min), monday, zone))
        assertNull(KidsTime.untilLockMs(KidsRules(), usage, monday, zone))
    }

    @Test
    fun allowanceAcrossMidnightUsesOnlyTheNewWeekendBudget() {
        val friday = at(2026, 11, 6, 23, 58)
        val rules = KidsRules(weekdayMinutes = 5, weekendMinutes = 15)
        val usage = KidsUsage(usedMs = 30 * min, allowUntil = friday + 5 * min)
        assertEquals(17 * min, KidsTime.untilLockMs(rules, usage, friday, zone))
        val quiz = KidsRules(breakEvery = 10)
        val earned = usage.copy(continuousMs = 4 * min, quizBudget = 5 * min)
        assertEquals(12 * min, KidsTime.untilLockMs(quiz, earned, friday, zone))
    }

    @Test fun dailyAndEarnedQuizDeadlinesThatReachMidnightUseFreshCounters() {
        val friday = at(2026, 11, 6, 23, 58)
        val rules = KidsRules(weekdayMinutes = 60)
        for (allowUntil in listOf(0L, friday + min / 2)) {
            val usage = KidsUsage(usedMs = 57 * min, allowUntil = allowUntil)
            assertNull(KidsTime.untilLockMs(rules, usage, friday, zone))
            assertNull(KidsTime.untilLockMs(rules, usage.copy(usedMs = 58 * min), friday, zone))
            assertEquals(min, KidsTime.untilLockMs(rules, usage.copy(usedMs = 59 * min), friday, zone))
            assertEquals(4 * min, KidsTime.untilLockMs(rules.copy(weekendMinutes = 2), usage, friday, zone))
            assertEquals(12 * min, KidsTime.untilLockMs(rules.copy(breakEvery = 10),
                usage.copy(continuousMs = 3 * min, quizBudget = 5 * min), friday, zone))
        }
    }

    @Test
    fun breaksAndAllowance() {
        val rules = KidsRules(breakEvery = 30)
        val u = KidsTime.advance(rules, KidsUsage(continuousMs = 29 * min), min, 0, monday)
        assertEquals(KidsLock.Quiz, KidsTime.lock(rules, u, monday + min, zone))
        val earned = KidsTime.advance(rules, KidsUsage(continuousMs = 4 * min, quizBudget = 5 * min), min, 0, monday)
        assertEquals(KidsLock.Quiz, KidsTime.lock(rules, earned, monday, zone))
        assertEquals(KidsLock.DayUsed, KidsTime.lock(rules.copy(weekdayMinutes = 30), u.copy(usedMs = 30 * min), monday, zone))
        val allowed = KidsUsage(usedMs = 60 * min, allowUntil = monday + 15 * min)
        assertNull(KidsTime.lock(KidsRules(weekdayMinutes = 60), allowed, monday, zone))
        assertEquals(15 * min, KidsTime.untilLockMs(KidsRules(weekdayMinutes = 60), allowed, monday, zone))
        assertEquals("2026-11-02", KidsTime.dayOf(monday, zone))
    }
}
