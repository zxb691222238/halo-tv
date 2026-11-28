package app.orchard.tv.ui.home

import android.view.KeyEvent as RemoteKey
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import app.orchard.tv.CcPage
import app.orchard.tv.HomeViewModel
import app.orchard.tv.Overlay
import app.orchard.tv.R
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.DesktopShortcut
import app.orchard.tv.settings.Restricted
import app.orchard.tv.settings.RestrictedKind
import app.orchard.tv.system.NetworkStatus
import app.orchard.tv.weather.Weather
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w960dp-h540dp-land-mdpi")
@OptIn(ExperimentalTestApi::class)
class DesktopToolbarTest {
    @get:Rule val compose = createEmptyComposeRule()

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun centeredLargeClockWithLongWeatherClearsThreeShortcutsAndKeepsItsCenter() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        val activity = host.get()
        val choices = mutableStateOf(emptyList<DesktopShortcut>())
        val position = mutableStateOf(1)
        val requesters = mutableMapOf<DesktopShortcut?, FocusRequester>()
        try {
            compose.runOnUiThread {
                AerialSettings.init(activity)
                val city = "内蒙古自治区锡林郭勒盟苏尼特右旗"
                activity.getSharedPreferences("weather", 0).edit()
                    .putString("place", city).putString("kind", "Cloudy").putInt("celsius", 14)
                    .putInt("high", 21).putInt("low", -3).putLong("fetched_at", System.currentTimeMillis()).apply()
                ReflectionHelpers.setStaticField(Weather::class.java, "started", false)
                Weather.init(activity)
                check(Weather.now != null && Weather.place == city)
                activity.setContent {
                    Box(Modifier.width(960.dp).testTag("canvas")) {
                        CleanStyleClock(now = LocalDateTime.of(2026,11,24,7,52),
                            alignment = Alignment.CenterHorizontally, scale = 1.4f,
                            modifier = Modifier.align(Alignment.TopCenter)
                                .padding(horizontal = centeredClockInset(86.dp, position.value, choices.value.size))
                                .testTag("clock"))
                        StatusPills(choices.value, NetworkStatus(), true,
                            requesterFor = { requesters.getOrPut(it) { FocusRequester() } },
                            onFocusWithin = {}, onButtonFocused = {}, onClick = {},
                            modifier = Modifier.align(Alignment.TopEnd).padding(end = 86.dp).testTag("toolbar"))
                    }
                }
            }
            fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val center = bounds("canvas").center.x
            val original = bounds("clock")
            compose.runOnIdle { choices.value = listOf(DesktopShortcut.Clean, DesktopShortcut.Network, DesktopShortcut.Power) }
            val fitted = bounds("clock")
            assertEquals(center, fitted.center.x, 1f)
            assertTrue(fitted.right + 7 <= bounds("toolbar").left)
            assertTrue("long weather should exercise the width limit", fitted.width < original.width)
            compose.runOnIdle { position.value = 2 }
            assertEquals(original, bounds("clock"))
        } finally { compose.runOnUiThread { host.close() } }
    }

    @Test fun shortcutsGrowLeftOfTheGearAndRespondToRemoteOkInDisplayOrder() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        val activity = host.get()
        val choices = mutableStateOf(emptyList<DesktopShortcut>())
        val enabled = mutableStateOf(true)
        val requesters = mutableMapOf<DesktopShortcut?, FocusRequester>()
        val clicks = mutableListOf<DesktopShortcut?>()
        var within = false
        try {
            compose.runOnUiThread {
                activity.setContent {
                    Box(Modifier.width(600.dp), contentAlignment = Alignment.TopEnd) {
                        StatusPills(choices.value, NetworkStatus(), enabled.value,
                            requesterFor = { requesters.getOrPut(it) { FocusRequester() } },
                            onFocusWithin = { within = it }, onButtonFocused = {}, onClick = { clicks += it })
                    }
                }
            }
            fun button(id: Int) = compose.onNodeWithContentDescription(activity.getString(id))
            val gear = button(R.string.cc_settings)
            val gearPosition = gear.fetchSemanticsNode().boundsInRoot
            DesktopShortcut.entries.forEach { button(it.label).assertDoesNotExist() }
            // The second set covers the two glyphs that do not fit alongside the first three.
            for (selected in listOf(
                listOf(DesktopShortcut.Wallpaper, DesktopShortcut.Source, DesktopShortcut.Clean),
                listOf(DesktopShortcut.Power, DesktopShortcut.Network),
            )) {
                compose.runOnIdle { choices.value = selected }
                assertEquals(gearPosition, gear.fetchSemanticsNode().boundsInRoot)
                val buttons = selected.map { button(it.label) } + gear
                buttons.zipWithNext().forEach { (a, b) ->
                    assertTrue(a.fetchSemanticsNode().boundsInRoot.right <= b.fetchSemanticsNode().boundsInRoot.left)
                }
                gear.performSemanticsAction(SemanticsActions.RequestFocus)
                for (i in buttons.lastIndex downTo 1) buttons[i].performKeyInput { pressKey(Key.DirectionLeft) }
                clicks.clear()
                buttons.forEachIndexed { index, node ->
                    node.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
                    if (index < buttons.lastIndex) node.performKeyInput { pressKey(Key.DirectionRight) }
                }
                assertEquals(selected + listOf<DesktopShortcut?>(null), clicks)
                assertTrue(within)
            }
            compose.runOnIdle { enabled.value = false }
            gear.assertIsNotEnabled()
            button(DesktopShortcut.Network.label).assertIsNotEnabled()
        } finally { compose.runOnUiThread { host.close() } }
    }

    @Test fun transparentShortcutsLetTouchesThroughButStillReceiveRemoteFocus() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        val activity = host.get()
        val acceptsTouch = mutableStateOf(false)
        val requesters = mutableMapOf<DesktopShortcut?, FocusRequester>()
        var behindClicks = 0
        val clicks = mutableListOf<DesktopShortcut?>()
        try {
            compose.runOnUiThread {
                activity.setContent {
                    Box {
                        Box(Modifier.matchParentSize().pointerInput(Unit) {
                            detectTapGestures { behindClicks++; acceptsTouch.value = true }
                        })
                        StatusPills(listOf(DesktopShortcut.Power), NetworkStatus(), true,
                            requesterFor = { requesters.getOrPut(it) { FocusRequester() } },
                            onFocusWithin = {}, onButtonFocused = {}, onClick = { clicks += it },
                            pointerEnabled = acceptsTouch.value)
                    }
                }
            }
            val power = compose.onNodeWithContentDescription(activity.getString(DesktopShortcut.Power.label))
            power.performSemanticsAction(SemanticsActions.RequestFocus)
            power.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            power.performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(1, behindClicks)
                assertEquals(listOf(DesktopShortcut.Power), clicks)
            }
            power.performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(listOf(DesktopShortcut.Power, DesktopShortcut.Power), clicks)
                assertEquals(1, behindClicks)
            }
        } finally { compose.runOnUiThread { host.close() } }
    }

    @Test fun toolbarWakeBelongsToTheCurrentVisibilityModeAndVisit() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        val mode = mutableStateOf(2)
        val resumed = mutableStateOf(true)
        val wake = mutableStateOf(0)
        var visible = true
        try {
            compose.mainClock.autoAdvance = false
            compose.runOnUiThread {
                host.get().setContent {
                    val awake = settingsIconAwake(mode.value, resumed.value, wake.value)
                    SideEffect { visible = awake }
                }
            }
            fun expect(expected: Boolean, advance: Long = 48L) {
                // Let the host deliver snapshot changes before advancing the paused frame clock.
                compose.waitForIdle()
                if (advance > 48L) compose.mainClock.advanceTimeBy(advance - 48L)
                repeat(3) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.waitForIdle()
                }
                compose.runOnIdle {
                    assertEquals("mode=${mode.value}, resumed=${resumed.value}, wake=${wake.value}", expected, visible)
                }
            }
            expect(false)
            compose.runOnUiThread { wake.value++ }
            expect(true)
            expect(false, 1100L)
            compose.runOnUiThread { resumed.value = false }
            expect(false)
            compose.runOnUiThread { resumed.value = true }
            expect(false)
            compose.runOnUiThread { mode.value = 1 }
            expect(true)
            expect(false, 5200L)
            compose.runOnUiThread { mode.value = 0 }
            expect(true)
            compose.runOnUiThread { mode.value = 2 }
            expect(false)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnUiThread { host.close() }
        }
    }

    @Test fun heldPanelKeysAreSinglePressActionsAndVendorInputStillPassesThrough() {
        for (code in listOf(RemoteKey.KEYCODE_MENU, RemoteKey.KEYCODE_SETTINGS, RemoteKey.KEYCODE_TV_INPUT)) {
            assertFalse(repeatedHomePanelKey(code, repeatCount = 0, firmwareInputPanel = false))
            assertTrue(repeatedHomePanelKey(code, repeatCount = 1, firmwareInputPanel = false))
        }
        assertFalse(repeatedHomePanelKey(RemoteKey.KEYCODE_TV_INPUT, repeatCount = 2, firmwareInputPanel = true))
        for (code in listOf(RemoteKey.KEYCODE_VOLUME_UP, RemoteKey.KEYCODE_DPAD_RIGHT, RemoteKey.KEYCODE_DPAD_CENTER)) {
            assertFalse(repeatedHomePanelKey(code, repeatCount = 2, firmwareInputPanel = false))
        }
    }

    @Test fun desktopSourceReturnsHomeAndFamilyModesCannotRunAnyOwnerShortcut() {
        val app = RuntimeEnvironment.getApplication()
        AerialSettings.init(app)
        Restricted.init(app)
        Restricted.turnOff()
        val vm = HomeViewModel(app)
        try {
            vm.runDesktopShortcut(DesktopShortcut.Source) { fail("Unexpected external launch") }
            val source = vm.overlay as Overlay.ControlCenter
            assertEquals(CcPage.Inputs, source.page)
            val returned = source.copy(page = CcPage.InputSettings).back() as Overlay.ControlCenter
            assertEquals(source.copy(focusInputSettings = true), returned)
            assertEquals(Overlay.None, returned.back())
            assertEquals(Overlay.None, source.back())
            assertEquals(Overlay.ControlCenter(), Overlay.ControlCenter(CcPage.Inputs).back())
            vm.overlay = Overlay.None
            vm.runDesktopShortcut(DesktopShortcut.Power) { fail("Power requires confirmation") }
            assertEquals(Overlay.Power, vm.overlay)
            vm.overlay = Overlay.None
            for (kind in RestrictedKind.entries) {
                Restricted.chooseAllowedFor(kind, listOf("test.player"))
                Restricted.enter(kind)
                assertTrue(Restricted.active)
                for (action in DesktopShortcut.entries) {
                    vm.runDesktopShortcut(action) { fail("External launch from family mode") }
                    assertEquals(Overlay.None, vm.overlay)
                }
            }
        } finally {
            Restricted.turnOff()
            vm.viewModelScope.cancel()
        }
    }
}
