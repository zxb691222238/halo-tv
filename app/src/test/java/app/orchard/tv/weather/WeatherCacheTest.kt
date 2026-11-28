package app.orchard.tv.weather

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class WeatherCacheTest {
    private val prefs = RuntimeEnvironment.getApplication()
        .getSharedPreferences("weather", Context.MODE_PRIVATE)

    @Test fun relocationKeepsTheReadingOnlyAtItsOriginalCoordinates() {
        WeatherCache.storeLocatedCity(prefs, 23f, 114f, "A")
        prefs.edit().putLong("fetched_at", 100L).apply()
        WeatherCache.storeLocatedCity(prefs, 23f, 114f, "A")
        assertTrue(WeatherCache.fresh(prefs, 101L))
        WeatherCache.storeLocatedCity(prefs, 24f, 114f, "B")
        assertEquals("B", prefs.getString("place", null))
        assertFalse(WeatherCache.fresh(prefs, 101L))
    }

    @Test fun oldReadingsAndFutureTimestampsAfterClockCorrectionAreStale() {
        prefs.edit().putLong("fetched_at", 1000L).apply()
        assertFalse(WeatherCache.fresh(prefs, 999L))
        assertTrue(WeatherCache.fresh(prefs, 1000L + 86_400_000L - 1))
        assertFalse(WeatherCache.fresh(prefs, 1000L + 86_400_000L))
    }

    @Test fun returningToAutomaticLocationCannotRestoreThePreviousCityAfterRestart() {
        WeatherCache.storeLocatedCity(prefs, 23f, 114f, "A")
        prefs.edit().putLong("fetched_at", 100L).putBoolean("chosen", true).apply()
        WeatherCache.resetToNetwork(prefs)
        assertFalse(prefs.getBoolean("chosen", true))
        assertNull(prefs.getString("place", null))
        assertFalse(prefs.contains("lat"))
        assertFalse(prefs.contains("lon"))
        assertFalse(prefs.contains("located_at"))
        assertFalse(WeatherCache.fresh(prefs, 101L))
    }
}
