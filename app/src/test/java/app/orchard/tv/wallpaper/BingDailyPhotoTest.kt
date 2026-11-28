package app.orchard.tv.wallpaper

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class BingDailyPhotoTest {
    private val catalog = """{"images":[
        {"startdate":"20261121","url":"/th?id=OHR.Old.jpg","copyright":"old"},
        {"startdate":"20261122","url":"/th?id=OHR.New.jpg","copyright":"new"},
        {"startdate":"20261123","url":"//other.example/th?id=OHR.No.jpg"},
        {"startdate":"20261124","url":"https://other.example/th?id=OHR.No.jpg"}]}"""

    @Test fun validImageKeepsAttributionAndAvoidsLastDayAndUntrustedUrls() {
        val data = ByteArrayOutputStream().use {
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
            it.toByteArray()
        }
        val result = bingDailyPhoto("20261121") { url, _ ->
            if (url.contains("HPImageArchive")) catalog.toByteArray()
            else { assertEquals("https://www.bing.com/th?id=OHR.New.jpg", url); data }
        }
        assertArrayEquals(data, result.first)
        assertEquals("new", result.second)
        assertEquals("20261122", result.third)
    }

    @Test fun invalidBodyNeverBecomesTheSaverImage() {
        for (invalid in listOf("html".toByteArray(), byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()))) {
            assertTrue(runCatching { bingDailyPhoto("") { url, _ ->
                if (url.contains("HPImageArchive")) catalog.toByteArray() else invalid
            } }.isFailure)
        }
    }
}
