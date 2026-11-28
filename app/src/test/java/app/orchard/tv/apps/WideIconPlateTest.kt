package app.orchard.tv.apps

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WideIconPlateTest {
    @Test fun officialTvPackagesUseTheirInstalledIconsAndPreserveTheWidthOfTheLogo() {
        val app = RuntimeEnvironment.getApplication()
        for (pkg in listOf("com.baipiaozhe.tv", "com.kanjuai.tv")) {
            val recipe = TileRecipes.of(pkg, app.packageManager)!!
            assertTrue(recipe.useIcon && recipe.extendEdges && recipe.keepsOwnArt)
        }
        assertNull(TileRecipes.of("com.kanjuai.mobile", app.packageManager))
        val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64) {
            image.setPixel(x, y, if (x in 22..42 && y in 20..45) Color.WHITE else Color.rgb(x * 3, y * 3, 20))
        }
        val icon = BitmapDrawable(app.resources, image).apply { setBounds(2, 3, 12, 18) }
        val tile = wideIconPlate(icon, 112, 64)
        assertEquals(Rect(2, 3, 12, 18), icon.bounds)
        for (y in listOf(0, 18, 31, 63)) {
            assertEquals(image.getPixel(8, y), tile.getPixel(0, y))
            assertEquals(image.getPixel(55, y), tile.getPixel(111, y))
            for (x in 8..55) assertEquals(image.getPixel(x, y), tile.getPixel(x + 24, y))
        }
    }
}
