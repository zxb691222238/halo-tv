package app.orchard.tv.ui.wallpaper

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import app.orchard.tv.R
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.DesktopShortcut
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "zh-rCN-w960dp-h540dp-land-mdpi")
@OptIn(ExperimentalTestApi::class)
class DesktopShortcutSettingUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun remoteCanReplaceASelectionAtTheLimit() {
        val host = compose.runOnUiThread { Robolectric.buildActivity(ComponentActivity::class.java).setup() }
        try {
            val context = host.get()
            compose.runOnUiThread {
                AerialSettings.init(context)
                context.setContent { Column(Modifier.width(384.dp)) { DesktopShortcutSetting {} } }
            }
            fun option(shortcut: DesktopShortcut) = compose.onNodeWithText(context.getString(shortcut.label))
            fun remoteClick(shortcut: DesktopShortcut) {
                option(shortcut).performSemanticsAction(SemanticsActions.RequestFocus)
                option(shortcut).assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
            }
            remoteClick(DesktopShortcut.Power)
            remoteClick(DesktopShortcut.Source)
            remoteClick(DesktopShortcut.Network)
            compose.onNodeWithText(context.getString(R.string.desktop_shortcut_hint, 3, 3)).assertExists()
            option(DesktopShortcut.Clean).assertIsNotEnabled()
            option(DesktopShortcut.Wallpaper).assertIsNotEnabled()
            option(DesktopShortcut.Source).assertIsSelected().assertIsEnabled()
            remoteClick(DesktopShortcut.Source)
            option(DesktopShortcut.Source).assertIsNotSelected()
            option(DesktopShortcut.Clean).assertIsEnabled()
            remoteClick(DesktopShortcut.Clean)
            compose.runOnIdle {
                assertEquals(listOf(DesktopShortcut.Power, DesktopShortcut.Network, DesktopShortcut.Clean), AerialSettings.desktopShortcuts)
            }
        } finally {
            compose.runOnUiThread { host.close() }
        }
    }
}
