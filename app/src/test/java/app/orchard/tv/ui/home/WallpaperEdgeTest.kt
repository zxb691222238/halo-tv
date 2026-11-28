package app.orchard.tv.ui.home

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperEdgeTest {
    @Test fun narrowCorruptEdgeIsRejectedWhileTexturedGreenEdgesRemainUsable() {
        val b = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        for (x in 0 until b.width) for (y in 0 until b.height)
            b.setPixel(x, y, if (x < 150) Color.rgb(80 + x, 80, 92) else Color.GREEN)
        assertEquals("green", unreadable(b))
        for (x in 150 until b.width) for (y in 0 until b.height) b.setPixel(x, y, Color.rgb(0, 130 + y, 0))
        assertNull(unreadable(b))
    }
}
