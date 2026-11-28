package app.orchard.tv.weather

import android.content.SharedPreferences
import androidx.core.content.edit

internal object WeatherCache {
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    fun fresh(prefs: SharedPreferences, now: Long = System.currentTimeMillis()): Boolean {
        val fetched = prefs.getLong("fetched_at", 0L)
        return fetched > 0 && fetched <= now && now - fetched < MAX_AGE_MS
    }

    /** A reading belongs to one location. Never relabel it with a new city's name. */
    fun storeLocatedCity(prefs: SharedPreferences, lat: Float, lon: Float, name: String?) {
        val changed = lat != prefs.getFloat("lat", Float.NaN) || lon != prefs.getFloat("lon", Float.NaN)
        prefs.edit {
            putFloat("lat", lat)
            putFloat("lon", lon)
            putString("place", name)
            putLong("located_at", System.currentTimeMillis())
            if (changed) remove("fetched_at")
        }
    }

    fun resetToNetwork(prefs: SharedPreferences) {
        prefs.edit {
            putBoolean("chosen", false)
            remove("place")
            remove("lat")
            remove("lon")
            remove("located_at")
            remove("fetched_at")
        }
    }
}
