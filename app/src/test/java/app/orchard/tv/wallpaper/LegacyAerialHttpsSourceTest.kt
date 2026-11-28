@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.orchard.tv.wallpaper

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.EOFException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23])
class LegacyAerialHttpsSourceTest {
    private val url = "https://sylvan.apple.com/Videos/test.mov"
    private class Reply(url: String, val code: Int, val range: String?, val bytes: ByteArray) : HttpsURLConnection(URL(url)) {
        var closed = false
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun connect() = Unit
        override fun getResponseCode() = code
        override fun getCipherSuite() = "TLS"
        override fun getLocalCertificates(): Array<java.security.cert.Certificate>? = null
        override fun getServerCertificates(): Array<java.security.cert.Certificate> = emptyArray()
        override fun getHeaderField(name: String?) = if (name == "Content-Range") range else null
        override fun getInputStream() = bytes.inputStream()
    }
    private fun spec() = DataSpec.Builder().setUri(url).setPosition(4).setLength(3).build()
    @Test fun movieMetadataCanSeekWithoutDownloadingFromTheBeginning() {
        val reply = Reply(url, 206, "bytes 4-6/99", byteArrayOf(4,5,6))
        val source = LegacyAerialHttpsSource { reply }
        assertEquals(3L, source.open(spec())); assertEquals("bytes=4-6", reply.getRequestProperty("Range"))
        val block = ByteArray(6)
        assertEquals(3, source.read(block,1,4)); assertArrayEquals(byteArrayOf(0,4,5,6,0,0), block)
        assertEquals(C.RESULT_END_OF_INPUT, source.read(block,0,1))
        source.close(); assertTrue(reply.closed); assertNull(source.getUri())
    }
    @Test fun ignoredRangesAndTruncatedReadsAreNotAcceptedAsValidMedia() {
        for ((code, range) in listOf(200 to null, 206 to "bytes 0-2/99", 302 to null)) {
            val reply = Reply(url, code, range, byteArrayOf())
            assertTrue(runCatching { LegacyAerialHttpsSource { reply }.open(spec()) }.isFailure)
            assertTrue(reply.closed)
        }
        val reply = Reply(url,206,"bytes 4-6/99",byteArrayOf(4))
        val source = LegacyAerialHttpsSource { reply }
        source.open(spec()); assertEquals(1, source.read(ByteArray(3),0,3))
        assertTrue(runCatching { source.read(ByteArray(3),0,3) }.exceptionOrNull() is EOFException)
        source.close()
    }
}
