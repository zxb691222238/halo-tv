package app.orchard.tv.system

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class AerialThumbnailTlsTest {
    @Test fun unconnectedLegacySocketSupportsTls12WithoutChangingGlobalDefaults() {
        val global = HttpsURLConnection.getDefaultSSLSocketFactory()
        CompatibleHttp.init(RuntimeEnvironment.getApplication())
        val connection = CompatibleHttp.open("https://ygn-bing-wallpaper.pages.dev/data/index.json") as HttpsURLConnection
        (connection.sslSocketFactory.createSocket() as javax.net.ssl.SSLSocket).use {
            assertTrue("TLSv1.2" in it.enabledProtocols)
            assertFalse("SSLv3" in it.enabledProtocols)
        }
        assertSame(global, HttpsURLConnection.getDefaultSSLSocketFactory())
        assertSame(HttpsURLConnection.getDefaultHostnameVerifier(), connection.hostnameVerifier)
        connection.disconnect()
    }

    @Test fun legacyAppleTrustDoesNotChangeGlobalTrustOrHostVerification() {
        val context = RuntimeEnvironment.getApplication()
        val defaultSocket = HttpsURLConnection.getDefaultSSLSocketFactory()
        val defaultVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        val connection = CompatibleHttp.openAerialThumbnail(context, "https://sylvan.apple.com/test.png")
        try {
            assertNotSame(defaultSocket, connection.sslSocketFactory)
            assertSame(defaultVerifier, connection.hostnameVerifier)
            assertFalse(connection.instanceFollowRedirects)
            assertSame(defaultSocket, HttpsURLConnection.getDefaultSSLSocketFactory())
            assertThrows(IllegalArgumentException::class.java) {
                CompatibleHttp.openAerialThumbnail(context, "https://sylvan.apple.com.example.org/test.png")
            }
            assertThrows(IllegalArgumentException::class.java) {
                CompatibleHttp.openAerialThumbnail(context, "http://sylvan.apple.com/test.png")
            }
        } finally { connection.disconnect() }
    }
}
