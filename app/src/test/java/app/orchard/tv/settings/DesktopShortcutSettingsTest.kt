package app.orchard.tv.settings

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class DesktopShortcutSettingsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun reload() {
        ReflectionHelpers.setStaticField(AerialSettings::class.java, "started", false)
        AerialSettings.init(context)
    }

    @Test fun oldInstallStaysEmptyAndSelectionSurvivesRestartInChosenOrder() {
        prefs.edit().putInt("settings_icon_position", 2).putInt("settings_icon_visibility", 1).commit()
        reload()
        assertTrue(AerialSettings.desktopShortcuts.isEmpty())
        assertFalse(prefs.contains(DesktopShortcut.PREF_KEY))

        val firstThree = listOf(DesktopShortcut.Wallpaper, DesktopShortcut.Source, DesktopShortcut.Power)
        firstThree.forEach(AerialSettings::toggleDesktopShortcut)
        AerialSettings.toggleDesktopShortcut(DesktopShortcut.Network)
        assertEquals(firstThree, AerialSettings.desktopShortcuts)
        reload()
        assertEquals(firstThree, AerialSettings.desktopShortcuts)
        AerialSettings.toggleDesktopShortcut(DesktopShortcut.Source)
        AerialSettings.toggleDesktopShortcut(DesktopShortcut.Network)
        reload()
        assertEquals(listOf(DesktopShortcut.Wallpaper, DesktopShortcut.Power, DesktopShortcut.Network), AerialSettings.desktopShortcuts)

        AerialSettings.chooseDesktopShortcuts(emptyList())
        reload()
        assertTrue(AerialSettings.desktopShortcuts.isEmpty())
        assertFalse(prefs.contains(DesktopShortcut.PREF_KEY))
        assertEquals(2, AerialSettings.settingsIconPosition)
        assertEquals(1, AerialSettings.settingsIconVisibility)
    }

    @Test fun ignoresUnknownDuplicateAndExcessRestoredEntries() {
        prefs.edit().putString(DesktopShortcut.PREF_KEY, "unknown,power,power,source,,clean,wallpaper").commit()
        reload()
        assertEquals(listOf(DesktopShortcut.Power, DesktopShortcut.Source, DesktopShortcut.Clean), AerialSettings.desktopShortcuts)
    }
}
