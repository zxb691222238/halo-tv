package app.orchard.tv.lite

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.android.controller.ServiceController
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
@Suppress("DEPRECATION")
class LiteQuizInterruptionTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val home = ComponentName(app, HomeActivity::class.java)
    private val player = ComponentName("test.player", "test.player.Watch")
    private val menu = ComponentName("test.menu", "test.menu.Offers")
    private val receiver = ComponentName(player.packageName, "test.player.MediaKeys")
    private val main = shadowOf(Looper.getMainLooper())
    private lateinit var guard: ServiceController<LiteHomeGuard>

    @Before fun prepare() {
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(player)
        pm.addOrUpdateReceiver(pm.addReceiverIfNotPresent(receiver).apply { exported = true; enabled = true })
        pm.addIntentFilterForReceiver(receiver, IntentFilter(Intent.ACTION_MEDIA_BUTTON))
        shadowOf(app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).setIsMusicActive(true)
        shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(true)
        val prefs = app.getSharedPreferences("restricted", Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("enabled", true).putString("allowed_kids", player.packageName)
            .putStringSet("allowed_packages", setOf(player.packageName)).putInt("break_every", 1).commit()
        ReflectionHelpers.setStaticField(Kids::class.java, "started", false)
        Kids.init(app)
        Kids.clearQuizOrigin()
        Kids.homeInFront = false
        main.idle()
        guard = Robolectric.buildService(LiteHomeGuard::class.java).create()
        LiteHomeGuard::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(guard.get())
    }

    @After fun reset() {
        Kids.onChange = {}
        guard.destroy()
        Kids.leave()
        main.idle()
        ReflectionHelpers.setStaticField(Kids::class.java, "started", false)
    }

    private fun window(activity: ComponentName) {
        guard.get().onAccessibilityEvent(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = activity.packageName
            className = activity.className
        })
    }

    private fun expireInterval() {
        Kids.saveUsage(KidsUsage(continuousMs = 59_500))
        main.idleFor(Duration.ofSeconds(10))
        assertEquals(KidsLock.Quiz, Kids.lock)
    }

    private fun mediaKeys() = shadowOf(app).broadcastIntents.filter { it.action == Intent.ACTION_MEDIA_BUTTON }

    @Test fun actualTimeoutPausesOnlyTheForegroundPlayerBeforeShowingQuizAndNeverSendsPlay() {
        window(player)
        var pausedAtShow = false
        Kids.onChange = { if (Kids.lock === KidsLock.Quiz) pausedAtShow = mediaKeys().size == 2 }
        expireInterval()
        assertTrue(pausedAtShow)
        window(home)
        Kids.homeInFront = true
        main.idle()
        assertTrue(Kids.completeQuiz(1))
        val interrupted = requireNotNull(Kids.takeQuizOrigin())
        assertEquals(player, interrupted.activity)
        assertTrue(interrupted.canReveal(app))
        main.idle()
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), mediaKeys().map {
            assertEquals(receiver, it.component)
            val key = it.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)!!
            assertEquals(KeyEvent.KEYCODE_MEDIA_PAUSE, key.keyCode)
            key.action
        })
        assertNull(Kids.takeQuizOrigin())
    }

    @Test fun changedExternalWindowNeverTargetsTheEarlierPlayer() {
        window(player)
        window(menu)
        expireInterval()
        assertTrue(mediaKeys().isEmpty())
        assertNull(Kids.takeQuizOrigin())
    }

    @Test fun returningRequiresAnUninterruptedPlayerToHaloWindowTransition() {
        window(player)
        val origin = requireNotNull(LiteQuizOrigin.current(app, setOf(player.packageName)))
        assertFalse(origin.canReveal(app))
        window(menu)
        window(home)
        assertFalse(origin.canReveal(app))
        window(player)
        window(home)
        window(home)
        assertTrue(origin.canReveal(app))
        guard.get().onInterrupt()
        assertFalse(origin.canReveal(app))
    }

    @Test fun legacyReturnChecksTheExactTaskImmediatelyBehindHome() {
        fun task(activity: ComponentName, number: Int) = ActivityManager.RunningTaskInfo().apply {
            topActivity = activity
            id = number
        }
        val am = shadowOf(app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
        val origin = LiteQuizOrigin(player, 7)
        am.setTasks(listOf(task(home, 1), task(player, 7)))
        assertTrue(origin.canReveal(app))
        am.setTasks(listOf(task(home, 1), task(menu, 8), task(player, 7)))
        assertFalse(origin.canReveal(app))
        am.setTasks(listOf(task(home, 1), task(player, 9)))
        assertFalse(origin.canReveal(app))
    }
}
