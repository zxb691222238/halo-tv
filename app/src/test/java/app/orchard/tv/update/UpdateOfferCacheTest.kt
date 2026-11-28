package app.orchard.tv.update

import android.content.Context
import androidx.core.content.edit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdateOfferCacheTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("test-offer", Context.MODE_PRIVATE)
    private val version = "3.5.4"
    private val digest = "a".repeat(64)

    private fun seed(flavor: String, source: String = "halo-independent-v1") = prefs.edit {
        putString("source", source)
        putString("latest", version)
        putString("apk_url", "${Updates.WEBSITE}/updates/HaloTV-$version-$flavor.apk")
        putString("apk_sha", digest)
        putLong("apk_code", 320)
        putString("auto_attempt_key", "previous download")
        putLong("checked_at", 1)
        putBoolean("auto_download", true)
    }

    @Test fun oldMatchingEditionRetainsOfferAndDownloadPreferenceAcrossRestarts() {
        seed("guard")
        repeat(2) { Updates.prepareOfferCache(prefs, "guard") }
        assertEquals("guard", prefs.getString("offer_edition", null))
        assertEquals(version, prefs.getString("latest", null))
        assertEquals(320, prefs.getLong("apk_code", 0))
        assertTrue(prefs.getBoolean("auto_download", false))
    }

    @Test fun changingEditionDropsOfferAndThrottleButKeepsTheUserPreference() {
        seed("standard")
        Updates.prepareOfferCache(prefs, "standard")
        Updates.prepareOfferCache(prefs, "guard")
        assertEquals("guard", prefs.getString("offer_edition", null))
        for (key in listOf("apk_url", "apk_sha", "apk_code", "latest", "auto_attempt_key", "checked_at"))
            assertFalse(key, prefs.contains(key))
        assertTrue(prefs.getBoolean("auto_download", false))
    }

    @Test fun legacyOfferOfAnotherEditionOrSourceIsDiscarded() {
        seed("guard")
        Updates.prepareOfferCache(prefs, "standard")
        assertFalse(prefs.contains("latest"))
        prefs.edit { clear() }
        seed("standard", source = "another-feed")
        Updates.prepareOfferCache(prefs, "standard")
        assertFalse(prefs.contains("latest"))
    }

    @Test fun mirrorCanRetainTheKnownBuildOnlyForIdenticalReleaseBytes() {
        val mirrored = Updates.Release(version, "https://example.invalid/app.apk", "", sha256 = digest)
        assertEquals(320L, mirrored.withCachedBuild(version, digest, 320).code)
        assertNull(mirrored.withCachedBuild(version, "b".repeat(64), 320).code)
        assertNull(mirrored.withCachedBuild("3.5.3", digest, 320).code)
        assertNull(mirrored.copy(sha256 = null).withCachedBuild(version, null, 320).code)
        assertEquals(321L, mirrored.copy(code = 321).withCachedBuild(version, digest, 320).code)
    }
}
