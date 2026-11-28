package app.orchard.tv.lite

import android.os.Looper
import android.os.PowerManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
@LooperMode(LooperMode.Mode.PAUSED)
class PendingBootAppTest {
    @Test fun usageChargesTimeInThePlayerAndExcludesTimeAtHome() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(true)
        Kids.init(context)
        Kids.chooseAllowed(listOf("example.tv.player"))
        Kids.chooseEnabled(true)
        Kids.homeInFront = true
        Kids.start()
        val clock = shadowOf(Looper.getMainLooper())
        clock.idleFor(Duration.ofSeconds(8))
        Kids.homeInFront = false
        clock.idle()
        assertEquals(0L, Kids.usage.usedMs)
        clock.idleFor(Duration.ofSeconds(3))
        Kids.homeInFront = true
        clock.idle()
        assertEquals(3_000L, Kids.usage.usedMs)
        clock.idleFor(Duration.ofSeconds(9))
        assertEquals(3_000L, Kids.usage.usedMs)
    }

    @Test fun pendingAppRechecksSelectionAndChildLockAfterWaiting() {
        val context = RuntimeEnvironment.getApplication()
        LiteSettings.init(context)
        Kids.init(context)
        val home = Robolectric.buildActivity(HomeActivity::class.java).get()
        val player = "example.tv.player"
        LiteSettings.chooseBootApp(player)
        Kids.chooseAllowed(listOf(player))
        Kids.chooseEnabled(true)
        Kids.start()
        assertTrue(home.bootAppAllowed(player))
        Kids.saveUsage(KidsUsage(breakUntil = Long.MAX_VALUE))
        assertFalse(home.bootAppAllowed(player))
        Kids.allow(15)
        assertTrue(home.bootAppAllowed(player))
        LiteSettings.chooseBootApp(null)
        assertFalse(home.bootAppAllowed(player))
    }
}
