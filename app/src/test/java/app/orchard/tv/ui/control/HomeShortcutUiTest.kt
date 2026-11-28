package app.orchard.tv.ui.control

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import app.orchard.tv.R
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.Restricted
import app.orchard.tv.settings.RestrictedKind
import app.orchard.tv.ui.home.KidsSetupSheet
import app.orchard.tv.ui.theme.Palette
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class HomeShortcutUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun eachProfileHasARemoteOperableStartupOptionToTheRightOfTurnOff() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        val activity = host.get()
        try {
            compose.runOnUiThread {
                AerialSettings.init(activity)
                Restricted.init(activity)
                AerialSettings.choosePin("2468")
                Restricted.chooseKind(RestrictedKind.Kids)
                Restricted.chooseAllowedFor(RestrictedKind.Kids, listOf("kids.player"))
                Restricted.chooseAllowedFor(RestrictedKind.Elders, listOf("elders.player"))
                Restricted.chooseEnabled(true)
                activity.setContent { KidsSetupSheet(true, emptyList(), {}, {}) }
            }
            fun button(id: Int) = compose.onNodeWithText(activity.getString(id))
            val startup = button(R.string.family_startup)
            for (kind in listOf(RestrictedKind.Kids, RestrictedKind.Elders)) {
                if (kind == RestrictedKind.Elders) button(R.string.kids_kind_elders).performScrollTo().performClick()
                val off = button(R.string.kids_turn_off)
                off.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
                assertTrue(startup.fetchSemanticsNode().boundsInRoot.left >= off.fetchSemanticsNode().boundsInRoot.right)
                off.performKeyInput { pressKey(Key.DirectionRight) }
                startup.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
                assertEquals(kind, Restricted.startupKind)
            }
            startup.performKeyInput { pressKey(Key.DirectionCenter) }
            assertNull(Restricted.startupKind)
        } finally { compose.runOnUiThread { host.close() } }
    }

    @Test fun remoteTraversesThreeShortcutsAndTheOrangeDotFollowsAvailability() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        val activity = host.get()
        val available = mutableStateOf(false)
        var selected: RestrictedKind? = null
        var shuffled = 0
        var updates = 0
        try {
            compose.runOnUiThread {
                activity.setContent {
                    Column(Modifier.width(388.dp)) {
                        FamilyShortcuts({ selected = it }, { shuffled++ })
                        Box(Modifier.width(190.dp).testTag("update-cell")) {
                            UpdateShortcut(available.value) { updates++ }
                        }
                    }
                }
            }
            fun button(id: Int) = compose.onNodeWithText(activity.getString(id))
            val kids = button(R.string.halo_kids_mode)
            val elders = button(R.string.halo_elders_mode)
            val wallpaper = button(R.string.cc_shuffle_wallpaper)
            wallpaper.performSemanticsAction(SemanticsActions.RequestFocus)
            compose.waitForIdle()
            fun labelLeft(id: Int) = compose.onNodeWithText(activity.getString(id), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot.left
            assertEquals(labelLeft(R.string.halo_update_manage), labelLeft(R.string.halo_kids_mode), 1f)
            for (id in listOf(R.string.halo_kids_mode, R.string.halo_elders_mode, R.string.cc_shuffle_wallpaper)) {
                val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                compose.onNodeWithText(activity.getString(id), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                assertFalse(results.single().isLineEllipsized(0))
            }
            kids.performSemanticsAction(SemanticsActions.RequestFocus)
            kids.performKeyInput { pressKey(Key.DirectionRight) }
            elders.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter); pressKey(Key.DirectionRight) }
            wallpaper.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            assertEquals(RestrictedKind.Elders, selected)
            assertEquals(1, shuffled)
            fun orangePixels(): Int {
                val cell = compose.onNodeWithTag("update-cell").fetchSemanticsNode().boundsInRoot
                return compose.runOnIdle {
                    val content = activity.findViewById<View>(android.R.id.content)
                    val bitmap = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
                    try {
                        content.draw(Canvas(bitmap))
                        (cell.top.toInt() until cell.top.toInt() + 20).sumOf { y ->
                            (cell.right.toInt() - 20 until cell.right.toInt()).count { x ->
                                bitmap.getPixel(x, y) == Palette.Orange.toArgb()
                            }
                        }
                    } finally { bitmap.recycle() }
                }
            }
            assertEquals(0, orangePixels())
            compose.runOnIdle { available.value = true }
            assertTrue(orangePixels() >= 4)
            button(R.string.halo_update_new).performClick()
            assertEquals(1, updates)
            compose.runOnIdle { available.value = false }
            button(R.string.halo_update_manage).assertExists()
            assertEquals(0, orangePixels())
        } finally { compose.runOnUiThread { host.close() } }
    }
}
