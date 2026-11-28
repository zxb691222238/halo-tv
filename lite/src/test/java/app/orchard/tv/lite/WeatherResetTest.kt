package app.orchard.tv.lite

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class WeatherResetTest {
    @Test fun phoneAutomaticLocationImmediatelyClearsTheOldCityAndReading() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("weather", 0)
        prefs.edit().putString("place", "A").putBoolean("chosen", true)
            .putFloat("lat", 23f).putFloat("lon", 114f)
            .putString("kind", "Clear").putLong("fetched_at", System.currentTimeMillis()).apply()
        Weather.init(context)
        assertNotNull(Weather.now)
        Weather.useNetworkLocation()
        assertNull(Weather.place)
        assertNull(Weather.now)
        assertFalse(Weather.chosen)
        assertFalse(prefs.contains("fetched_at"))
    }
}
