package app.orchard.tv.apps

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TileDiskCacheTest {
    private lateinit var directory: File
    private val key = "installed"

    @Before fun initialize() {
        TileDiskCache.init(RuntimeEnvironment.getApplication())
        directory = ReflectionHelpers.getField(TileDiskCache, "dir")
        directory.mkdirs()
    }

    private fun art(color: Color): TileArt {
        val image = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(color.toArgb()) }.asImageBitmap()
        return TileArt(image, null, Rect.Zero, color, image)
    }

    private fun writeExisting(name: String, layers: DataOutputStream.() -> Unit) {
        DataOutputStream(File(directory, "$name.tile").outputStream().buffered()).use { out ->
            out.writeUTF(key)
            out.writeUTF("kept label")
            out.writeInt(Color.Blue.toArgb())
            repeat(4) { out.writeFloat(0f) }
            out.layers()
        }
    }

    private fun DataOutputStream.layer(width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream()
        try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) }
        finally { bitmap.recycle() }
        writeInt(bytes.size())
        bytes.writeTo(this)
    }

    @Test fun concurrentRequestsPublishCompleteLastWriteAndPruneInOrder() {
        val pink = art(Color.Magenta)
        val blue = art(Color.Blue)
        val pkg = "cache.replaced"
        val removed = "cache.removed"
        val marker = "cache.done"
        File(directory, "$marker.tile").delete()
        repeat(20) { TileDiskCache.write(pkg, "v$it", "old $it", pink) }
        TileDiskCache.keepOnly(emptySet())
        TileDiskCache.write(pkg, key, "last", blue)
        TileDiskCache.write(removed, key, "uninstalled", pink)
        TileDiskCache.keepOnly(setOf(pkg))
        TileDiskCache.write(marker, key, "done", blue)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (TileDiskCache.readHeader(marker, key) == null && System.nanoTime() < deadline) Thread.sleep(5)
        assertNotNull(TileDiskCache.readHeader(marker, key))
        val (label, actual) = requireNotNull(TileDiskCache.read(pkg, key))
        assertEquals("last", label)
        assertEquals(Color.Blue.toArgb(), actual.back.asAndroidBitmap().getPixel(0, 0))
        assertEquals(Color.Blue.toArgb(), actual.backdrop.asAndroidBitmap().getPixel(0, 0))
        assertNull(actual.fore)
        assertFalse(File(directory, "$removed.tile").exists())
        assertFalse(File(directory, "$pkg.tmp").exists())
    }

    @Test fun readsExistingThreeLayerFormatAtLargestProducedBannerSize() {
        val pkg = "cache.old"
        writeExisting(pkg) { layer(1776, 999); layer(256, 128); layer(192, 108) }
        val (label, actual) = requireNotNull(TileDiskCache.read(pkg, key))
        assertEquals("kept label", label)
        assertEquals(1776, actual.back.width)
        assertEquals(999, actual.back.height)
        assertEquals(256, actual.fore?.width)
        assertEquals(108, actual.backdrop.height)
        assertNull(TileDiskCache.read(pkg, "another-key"))
    }

    @Test fun partialAndImplausiblyLargeLayersAreCacheMisses() {
        val pkg = "cache.bad"
        for (declared in listOf(-1, 256, 8 * 1024 * 1024 + 1)) {
            writeExisting(pkg) { writeInt(declared); writeByte(1) }
            assertNull(TileDiskCache.read(pkg, key))
        }
        writeExisting(pkg) { layer(2049, 1); writeInt(0); layer(192, 108) }
        assertNull(TileDiskCache.read(pkg, key))
    }
}
