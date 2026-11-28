package app.orchard.tv.lite

import android.graphics.Bitmap
import android.graphics.Color
import java.io.File
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OnlineWallpaperRefreshTest {
    // Robolectric creates a new filesDir per case while the Kotlin object can outlive its Application.
    @Before @After fun clearWallpaperContext() {
        Wallpapers::class.java.getDeclaredField("app").apply { isAccessible = true }.set(null, null)
        val field = Wallpapers::class.java.getDeclaredField("thumbs").apply { isAccessible = true }
        (field.get(null) as MutableMap<*, *>).clear()
    }

    private fun color(bitmap: Bitmap, green: Boolean): Boolean {
        val p = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
        return if (green) Color.green(p) > Color.blue(p) + 30 else Color.blue(p) > Color.green(p) + 30
    }
    @Test fun manualNextUsesAnotherStaticImageAndPreservesRotationChoices() {
        val app = RuntimeEnvironment.getApplication()
        Ui.init(app); LiteSettings.init(app); Wallpapers.init(app)
        val photoDir = File(app.filesDir, "photos")
        fun save(file: File, ink: Int) {
            val bitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).apply { eraseColor(ink) }
            try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) } }
            finally { bitmap.recycle() }
        }
        val colors = mapOf("first" to Color.GREEN, "second" to Color.BLUE)
        colors.forEach { (name, ink) -> save(File(photoDir, "$name.jpg"), ink) }
        val dailyDir = File(app.filesDir, "daily")
        fun daily(days: List<String>) {
            File(dailyDir, "index.json").writeText(days.joinToString(",", "[", "]") {
                """{"date":"$it","title":"$it","caption":"Test"}"""
            })
            Wallpapers.rebuildList()
        }
        save(File(dailyDir, "20261101.jpg"), Color.GREEN)
        save(File(dailyDir, "20261102.jpg"), Color.BLUE)
        daily(listOf("20261102", "20261101"))
        fun verifyGroup(id: String, green: Boolean) {
            assertTrue(color(Wallpapers.thumbnail(id)!!, green))
            val backdrop = Wallpapers.load()
            try { assertTrue(color(backdrop.home, green)); assertTrue(color(backdrop.frost, green)) }
            finally { backdrop.home.recycle(); backdrop.frost.recycle() }
        }
        Wallpapers.select(Wallpapers.ROTATE_PHOTOS)
        val original = Wallpapers.resolve()!!.id
        verifyGroup(Wallpapers.ROTATE_PHOTOS, original == "photo:first")
        assertTrue(Wallpapers.shuffle())
        assertEquals(Wallpapers.ROTATE_PHOTOS, Wallpapers.selectedId)
        assertNotEquals(original, Wallpapers.resolve()!!.id)
        verifyGroup(Wallpapers.ROTATE_PHOTOS, original != "photo:first")
        Wallpapers.select(Wallpapers.LATEST_DAILY)
        verifyGroup(Wallpapers.LATEST_DAILY, false)
        assertTrue(Wallpapers.shuffle())
        assertEquals(Wallpapers.LATEST_DAILY, Wallpapers.selectedId)
        assertEquals("daily:20261101", Wallpapers.previewKey(Wallpapers.LATEST_DAILY))
        verifyGroup(Wallpapers.LATEST_DAILY, true)
        save(File(dailyDir, "20261103.jpg"), Color.BLUE)
        daily(listOf("20261103", "20261102", "20261101"))
        assertEquals("daily:20261103", Wallpapers.previewKey(Wallpapers.LATEST_DAILY))
        verifyGroup(Wallpapers.LATEST_DAILY, false)
        val builtin = Wallpapers.items.first { it.kind == WallpaperKind.Builtin }
        Wallpapers.select(builtin.id)
        assertTrue(Wallpapers.shuffle())
        assertEquals(WallpaperKind.Builtin, Wallpapers.resolve()!!.kind)
        assertNotEquals(builtin.id, Wallpapers.resolve()!!.id)
    }

    @Test fun sameIdRefreshInvalidatesBakeAndThumbnailAndOldRequestsCannotPublish() {
        val app = RuntimeEnvironment.getApplication()
        Ui.init(app); LiteSettings.init(app); Wallpapers.init(app)
        val green = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val blue = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        fun apply(bitmap: Bitmap): String {
            val request = Wallpapers.beginOnlineRequest()
            val temp = Wallpapers.prepareOnline(bitmap)
            return try { Wallpapers.commitOnline(temp, request)!! }
            finally { temp.delete(); Wallpapers.finishOnlineRequest(request) }
        }
        fun verify(green: Boolean, id: String) {
            val frame = Wallpapers.load()
            assertTrue(color(frame.home, green)); assertTrue(color(frame.frost, green))
            frame.home.recycle(); frame.frost.recycle()
            assertTrue(color(Wallpapers.thumbnail(id)!!, green))
        }
        try {
            val id = apply(green); verify(true, id)
            val prefs = app.getSharedPreferences("wallpaper", 0)
            val oldKey = prefs.getString("baked", null)
            val target = File(app.filesDir, "bing-current.jpg")
            val stamp = target.lastModified()
            assertEquals(id, apply(blue)); assertTrue(target.setLastModified(stamp))
            verify(false, id)
            assertNotEquals(oldKey, prefs.getString("baked", null))

            val old = Wallpapers.beginOnlineRequest()
            val latest = Wallpapers.beginOnlineRequest()
            val lateTemp = Wallpapers.prepareOnline(blue)
            val newTemp = Wallpapers.prepareOnline(green)
            try {
                assertEquals(id, Wallpapers.commitOnline(newTemp, latest))
                assertNull(Wallpapers.commitOnline(lateTemp, old))
            } finally { lateTemp.delete(); newTemp.delete(); Wallpapers.finishOnlineRequest(old); Wallpapers.finishOnlineRequest(latest) }
            verify(true, id)
            val valid = target.readBytes()
            val broken = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { recycle() }
            assertTrue(runCatching { Wallpapers.prepareOnline(broken) }.isFailure)
            assertArrayEquals(valid, target.readBytes())
            val cancelled = Wallpapers.beginOnlineRequest()
            val cancelledTemp = Wallpapers.prepareOnline(blue)
            Wallpapers.finishOnlineRequest(cancelled)
            assertNull(Wallpapers.commitOnline(cancelledTemp, cancelled)); cancelledTemp.delete()
            assertArrayEquals(valid, target.readBytes())
            val aba = Wallpapers.beginOnlineRequest()
            val stale = Wallpapers.prepareOnline(blue)
            Wallpapers.select("grad:hills_dusk"); Wallpapers.select(id)
            assertNull(Wallpapers.commitOnline(stale, aba))
            stale.delete(); Wallpapers.finishOnlineRequest(aba)
            verify(true, id)
            assertNull(Wallpapers.onlinePicture(byteArrayOf(1, 2, 3)))
            assertArrayEquals(valid, target.readBytes())
            Wallpapers.select("grad:hills_dusk")
            assertEquals(id, apply(blue)); verify(false, id)
        } finally { green.recycle(); blue.recycle() }
    }
}
