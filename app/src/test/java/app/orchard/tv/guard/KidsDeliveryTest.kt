package app.orchard.tv.guard

import org.junit.Assert.*
import org.junit.Test

class KidsDeliveryTest {
    private val missing = KidsDelivery.Access(0, false, false)
    private val guard = KidsDelivery.Access(1, false, true)

    @Test fun blockedRouteRemindsOnceAndHomeKeepsTheLock() {
        val route = KidsDelivery()
        var notices = 0
        fun run(at: Long) = route.attempt(at, missing, true, false,
            { "application_overlay_not_granted" }, { error("unauthorized launch") }, { notices++; "toast_requested" })
        run(0)
        assertTrue(route.state.endsWith("toast_requested"))
        run(1_000)
        run(2_000)
        route.home()
        assertEquals("on_home", route.state)
        run(30_000)
        assertEquals(1, notices)
        route.clear("not_due")
        run(60_000)
        assertEquals(2, notices)
    }

    @Test fun pendingAccessibilityWindowDoesNotLaunchOrRemindWhileAttaching() {
        val route = KidsDelivery()
        route.attempt(0, guard, true, false, { "pending:accessibility" },
            { error("window is already being attached") }, { error("duplicate reminder") })
        assertEquals("pending:accessibility", route.state)
        route.attempt(100, guard, true, true, { error("window already attached") },
            { error("window already attached") }, { error("duplicate reminder") })
        assertEquals("overlay_attached", route.state)
    }

    @Test fun failedAttachmentRequestsHomeOnceThenRemindsAndCanRecoverOnRebind() {
        val route = KidsDelivery()
        var launches = 0
        var notices = 0
        fun run(at: Long, access: KidsDelivery.Access = guard, status: String = "accessibility_overlay_attach_timeout") =
            route.attempt(at, access, true, false, { status }, { launches++; "activity_requested" },
                { notices++; "notification_posted" })
        run(0, status = "pending:accessibility")
        run(1_000)
        assertEquals(1, launches)
        assertEquals(0, notices)
        run(3_000)
        assertEquals(1, launches)
        assertEquals(1, notices)
        run(3_001, guard.copy(binding = 2), "attached:accessibility")
        assertEquals("attached:accessibility", route.state)
    }

    @Test fun countsThePreviousForegroundIntervalWithoutChargingUnknownProcessSleep() {
        assertEquals(2_000L, watchedSinceLastTick(true, 2_000L, 20_000L))
        assertEquals(0L, watchedSinceLastTick(false, 2_000L, 20_000L))
        assertEquals(0L, watchedSinceLastTick(true, 90_000L, 20_000L))
    }

    @Test fun pausesTheCapturedPlayerBeforeShowingQuizOnlyOnceAcrossBothRoutes() {
        val route = KidsDelivery()
        val order = mutableListOf<String>()
        var ownsQuiz: (() -> Boolean)? = null
        route.clear("due", "player")
        fun attempt(at: Long, access: KidsDelivery.Access, layer: String) = route.attempt(
            at, access, quiz = true, visible = false,
            overlay = { order += "window"; layer },
            launch = { order += "home"; "activity_requested" },
            remind = { "notification_posted" },
            pause = { pkg, sameQuiz -> order += "pause:$pkg"; ownsQuiz = sameQuiz },
        )
        attempt(0L, guard, "pending:accessibility")
        attempt(1_000L, guard, "attach_timeout")
        attempt(2_000L, guard.copy(binding = 2), "attached:accessibility")
        assertEquals(listOf("pause:player", "window", "window", "home", "window"), order)
        assertTrue(ownsQuiz!!.invoke())
        route.home()
        assertFalse(ownsQuiz!!.invoke())
    }

    @Test fun activityOnlyCanPauseWhileNotificationsAndSubsequentLocksCannotUseAnOldPlayer() {
        val route = KidsDelivery()
        val owners = mutableListOf<() -> Boolean>()
        route.clear("due", "player")
        fun attempt(at: Long, access: KidsDelivery.Access) = route.attempt(
            at, access, quiz = true, visible = false, overlay = { "unavailable" },
            launch = { "activity_requested" }, remind = { "notification_posted" },
            pause = { _, sameQuiz -> owners += sameQuiz },
        )
        attempt(0L, missing)
        assertTrue(owners.isEmpty())
        attempt(100L, missing.copy(launch = true))
        assertTrue(owners.single().invoke())
        route.suspended()
        assertFalse(owners.single().invoke())
        attempt(3_000L, guard)
        assertEquals(1, owners.size)
        route.clear("next lock", "player")
        attempt(4_000L, guard)
        assertFalse(owners.first().invoke())
        assertTrue(owners.last().invoke())
        route.clear("not_due")
        assertFalse(owners.last().invoke())
    }

    @Test fun aClosedPlayerOrConflictingAppSwitchNeverTargetsBackgroundPlayback() {
        val video = UsageFront.Front("video", "Player", 100, false)
        val settings = video.copy(pkg = "system.settings")
        val home = video.copy(pkg = "system.home")
        assertEquals("video", quizPlayerPackage(video, video))
        assertEquals("video", quizPlayerPackage(null, video))
        assertEquals("video", quizPlayerPackage(video, null))
        assertNull(quizPlayerPackage(null, null))
        assertNull(quizPlayerPackage(video, video.copy(closed = true)))
        assertNull(quizPlayerPackage(video, settings))
        assertNull(quizPlayerPackage(home, video))
        assertEquals("video", quizPlayerPackage(home.copy(at = 50), video))
        assertEquals("system.settings", quizPlayerPackage(settings.copy(at = 150), video))
        assertEquals("system.settings", quizPlayerPackage(video, settings.copy(at = 150)))
    }
}
