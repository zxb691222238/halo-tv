package app.orchard.tv.settings

import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.viewModelScope
import app.orchard.tv.HomeViewModel
import app.orchard.tv.Overlay
import app.orchard.tv.system.BootOpen
import app.orchard.tv.ui.home.PinMode
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 28])
class FamilyStartupTest {
    private val app = RuntimeEnvironment.getApplication()
    private val kids = RestrictedKind.Kids
    private val elders = RestrictedKind.Elders

    @Before fun configure() {
        ReflectionHelpers.setStaticField(AerialSettings::class.java, "started", false)
        ReflectionHelpers.setStaticField(Restricted::class.java, "started", false)
        AerialSettings.init(app)
        Restricted.init(app)
        Restricted.turnOff()
        AerialSettings.choosePin("1234")
        Restricted.chooseAllowedFor(kids, listOf("kids.video"))
        Restricted.chooseAllowedFor(elders, listOf("elders.video"))
    }

    @Test fun openingFromHomeNeedsNoPinButBothLeavingAndSwitchingStillRequireIt() {
        val vm = HomeViewModel(app)
        try {
            for (kind in listOf(elders, kids)) {
                assertFalse(Restricted.active)
                vm.toggleRestricted(kind)
                assertEquals(Overlay.None, vm.overlay)
                assertTrue(Restricted.active)
                assertEquals(kind, Restricted.kind)
                vm.toggleRestricted(if (kind == kids) elders else kids)
                assertEquals(PinMode.Verify, (vm.overlay as Overlay.Pin).mode)
                assertEquals(kind, Restricted.kind)
                vm.leaveKidsMode()
                val exit = vm.overlay as Overlay.Pin
                assertEquals(PinMode.Unlock, exit.mode)
                assertFalse(AerialSettings.unlock("0000"))
                assertTrue(Restricted.active)
                assertTrue(AerialSettings.unlock("1234"))
                exit.onDone()
                assertFalse(Restricted.active)
                assertEquals(Overlay.None, vm.overlay)
            }
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun wakeAndColdBootEnterExactlyOneProfileAndRespectAnAuthenticatedExit() {
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        shadowOf(power).setIsInteractive(true)
        assertNull(Restricted.startupKind)
        Restricted.chooseStartup(kids)
        Restricted.chooseStartup(elders)
        assertEquals(elders, Restricted.startupKind)
        assertFalse(Restricted.enterOnPowerOn())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        BootOpen.noteScreenOff(app)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        assertTrue("The screen-off marker should be newer than the last entry: " +
            app.getSharedPreferences("system", Context.MODE_PRIVATE).all, BootOpen.familyDue(app))
        assertEquals(elders, Restricted.startupKind)
        assertTrue(AerialSettings.pinSet)
        assertEquals(listOf("elders.video"), Restricted.allowedFor(elders))
        assertSame(app.applicationContext, ReflectionHelpers.getStaticField<Context>(Restricted::class.java, "app"))
        assertTrue(Restricted.enterOnPowerOn())
        assertEquals(elders, Restricted.kind)
        assertEquals(listOf("elders.video"), Restricted.allowed)
        assertTrue(Restricted.active)
        assertFalse(Restricted.enterOnPowerOn())
        Restricted.suspend()
        assertFalse(Restricted.enterOnPowerOn())
        // Simulate a process restart on the same boot, then a marker from an earlier boot.
        ReflectionHelpers.setStaticField(BootOpen::class.java, "familyEntryInProcess", -1L)
        ReflectionHelpers.setStaticField(Restricted::class.java, "started", false)
        Restricted.init(app)
        assertFalse(Restricted.enterOnPowerOn())
        app.getSharedPreferences("system", Context.MODE_PRIVATE).edit()
            .putString("family_home_boot_id", "previous-boot").putLong("family_home_boot", -1)
            .putInt("family_home_boot_count", -1).commit()
        assertTrue(Restricted.enterOnPowerOn())
        assertTrue(Restricted.active)
        assertFalse(Restricted.enterOnPowerOn())
        Restricted.chooseEnabled(false)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        BootOpen.noteScreenOff(app)
        assertFalse(Restricted.enterOnPowerOn())
        assertNull(Restricted.startupKind)
    }

    @Test fun startupNeedsAPinAndAllowedAppsAndIsClearedIfTheyAreRemoved() {
        AerialSettings.choosePin(null)
        Restricted.chooseStartup(kids)
        assertNull(Restricted.startupKind)
        AerialSettings.choosePin("1234")
        Restricted.chooseAllowedFor(kids, emptyList())
        Restricted.chooseStartup(kids)
        assertNull(Restricted.startupKind)
        Restricted.chooseStartup(elders)
        Restricted.chooseAllowedFor(elders, emptyList())
        assertNull(Restricted.startupKind)
        assertFalse(Restricted.active)
    }

    @Test fun switchingKeepsLegacyAndPhoneEditedBlockingSettingsPerProfile() {
        val prefs = app.getSharedPreferences("restricted", Context.MODE_PRIVATE)
        prefs.edit().putString("kind", kids.key).putBoolean("block_others", false)
            .remove("block_others_kids").remove("block_others_elders").commit()
        ReflectionHelpers.setStaticField(Restricted::class.java, "started", false)
        Restricted.init(app)
        assertFalse(Restricted.blockOthers)
        Restricted.chooseBlockOthers(true, elders)
        assertFalse(Restricted.blockOthers)
        Restricted.enter(elders)
        assertTrue(Restricted.blockOthers)
        Restricted.enter(kids)
        assertFalse(Restricted.blockOthers)
        ReflectionHelpers.setStaticField(Restricted::class.java, "started", false)
        Restricted.init(app)
        assertFalse(Restricted.blockOthers)
        Restricted.chooseKind(elders)
        assertTrue(Restricted.blockOthers)
    }

    @Test fun switchingBetweenIdenticalTilesPreservesResolvedPackages() {
        val tiles = listOf("shortcut.video")
        Restricted.chooseAllowedFor(kids, tiles)
        Restricted.chooseAllowedFor(elders, tiles)
        Restricted.enter(kids)
        Restricted.notePackages(setOf("actual.video.player"), emptySet())
        Restricted.enter(elders)
        assertEquals(setOf("actual.video.player"), Restricted.allowedPackages)
        Restricted.chooseAllowedFor(kids, listOf("different.tile"))
        Restricted.enter(kids)
        assertTrue(Restricted.allowedPackages.isEmpty())
    }

    @Test fun restartingFromPhoneRelocksPreviousParentalSession() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        Restricted.enter(kids)
        assertTrue(AerialSettings.unlock("1234"))
        Restricted.suspend()
        assertFalse(AerialSettings.locked)
        Restricted.start()
        assertTrue(Restricted.active)
        assertTrue(AerialSettings.locked)
    }

    @Test fun familyStartupConsumesBootAppForThisWakeEvenAfterParentExits() {
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(power).setIsInteractive(true)
        AerialSettings.chooseBootApp("elders.video")
        Restricted.chooseStartup(kids)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        BootOpen.noteScreenOff(app)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        assertTrue(BootOpen.due(app))
        assertTrue(Restricted.enterOnPowerOn())
        Restricted.suspend()
        assertFalse(BootOpen.due(app))
        assertFalse(BootOpen.openedWithin(app, 60_000L))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        BootOpen.noteScreenOff(app)
        assertTrue(BootOpen.due(app))
    }
}
