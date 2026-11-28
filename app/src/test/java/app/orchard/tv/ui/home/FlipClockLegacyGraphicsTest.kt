package app.orchard.tv.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlipClockLegacyGraphicsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val typeface = Typeface.create("sans-serif-black", Typeface.BOLD)

    @Test fun emptyAndZeroWidthOutlinesUseTheBakedDigitsAndLogOncePerGeometry() {
        val requestedSizes = mutableListOf<Float>()
        val renderer = LegacyFlipClockDigits(context, typeface, false) { paint, text, _, path ->
            requestedSizes += paint.textSize
            if (text.toInt() % 2 == 0) {
                path.moveTo(0f, -30f)
                path.lineTo(0f, 0f)
                path.close()
            }
        }
        val before = ShadowLog.getLogsForTag("HaloFlipClock").size
        renderer.prepare(360f, 470f, false)
        renderer.prepare(360f, 470f, false)
        val bitmap = Bitmap.createBitmap(360, 470, Bitmap.Config.ARGB_8888)
        try {
            val card = RectF(0f, 0f, 360f, 470f)
            val signatures = ('0'..'9').map { digit ->
                bitmap.eraseColor(Color.BLACK)
                renderer.draw(Canvas(bitmap), card, digit)
                val sample = sample(bitmap, 10, 10, 350, 460)
                assertTrue("fallback $digit", sample.ink > 100)
                sample.signature
            }
            assertEquals(10, signatures.distinct().size)
            renderer.prepare(720f, 940f, false)
            assertEquals(List(10) { 96f }, requestedSizes)
            val logs = ShadowLog.getLogsForTag("HaloFlipClock").drop(before)
            assertEquals(2, logs.size)
            assertTrue(logs.all { "fallback=3ff" in it.msg })
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun validSmallOutlinesRenderAllTenDigitsInTheirCardsAt1080pAnd4k() {
        val view = FlipClockView(context, outlineLargeDigits = true)
        val before = ShadowLog.getLogsForTag("HaloFlipClock").size
        for ((width, height) in listOf(1920 to 1080, 3840 to 2160)) {
            drawAtSize(view, width, height) { bitmap, frame ->
                val samples = mutableSetOf<Int>()
                for (time in listOf("0123", "4567", "8901")) {
                    view.setContents(time, "Date · Weather", false)
                    frame(1f)
                    time.forEachIndexed { index, digit ->
                        val ink = cardSample(bitmap, index)
                        assertTrue("$digit failed at ${width}x$height", ink.ink > 100)
                        if (time != "8901" || index < 2) samples += ink.signature
                    }
                }
                assertEquals(10, samples.size)
            }
        }
        val logs = ShadowLog.getLogsForTag("HaloFlipClock").drop(before)
        assertEquals(2, logs.size)
        assertTrue(logs.all { "fallback=0" in it.msg })
    }

    @Test fun legacyAndModernPreserveAlignmentAndFlipTheChangedDigitsAcrossAMinute() {
        val width = 1920
        val height = 1080
        val modern = FlipClockView(context, outlineLargeDigits = false)
        val legacy = FlipClockView(context, outlineLargeDigits = true)
        val restingInk = listOf(modern, legacy).map { view ->
            drawAtSize(view, width, height) { bitmap, frame ->
                view.setContents("1259", "Date · Weather", true)
                frame(1f)
                val old = (0..3).map { cardSample(bitmap, it) }
                view.setContents("1300", "Date · Weather", true)
                frame(0.25f)
                val firstHalf = (0..3).map { cardSample(bitmap, it) }
                frame(0.75f)
                val secondHalf = (0..3).map { cardSample(bitmap, it) }
                frame(1f)
                val settled = (0..3).map { cardSample(bitmap, it) }
                assertEquals(old[0], settled[0])
                for (index in 1..3) {
                    assertTrue(firstHalf[index].ink > 100)
                    assertTrue(secondHalf[index].ink > 100)
                    assertNotEquals(old[index].signature, settled[index].signature)
                    assertNotEquals(firstHalf[index].signature, settled[index].signature)
                    assertNotEquals(secondHalf[index].signature, old[index].signature)
                }
                old
            }
        }
        restingInk[0].zip(restingInk[1]).forEach { (native, raster) ->
            assertEquals(native.xCenter.toDouble(), raster.xCenter.toDouble(), 3.0)
            assertEquals(native.yCenter.toDouble(), raster.yCenter.toDouble(), 3.0)
        }
    }

    private fun <R> drawAtSize(
        view: FlipClockView,
        width: Int,
        height: Int,
        test: (Bitmap, (Float) -> Unit) -> R,
    ): R {
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        try {
            return test(bitmap) { progress ->
                bitmap.eraseColor(Color.BLACK)
                ReflectionHelpers.setField(view, "progress", progress)
                view.draw(canvas)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun cardSample(bitmap: Bitmap, index: Int): Sample {
        val middle = listOf(0.16f, 0.35f, 0.58f, 0.77f)[index]
        val w = bitmap.width
        val h = bitmap.height
        return sample(bitmap, ((middle - 0.085f) * w).toInt(), (h * 0.20f).toInt(),
            ((middle + 0.085f) * w).toInt(), (h * 0.74f).toInt())
    }

    private data class Sample(val ink: Int, val signature: Int, val xCenter: Float, val yCenter: Float)

    private fun sample(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Sample {
        val row = IntArray(right - left)
        var count = 0
        var hash = 1
        var xSum = 0
        var ySum = 0
        for (y in top until bottom step 4) {
            bitmap.getPixels(row, 0, row.size, left, y, row.size, 1)
            for (x in row.indices step 4) {
                val hasInk = Color.red(row[x]) > 215
                hash = hash * 31 + if (hasInk) 1 else 0
                if (hasInk) {
                    count++
                    xSum += left + x
                    ySum += y
                }
            }
        }
        return Sample(count, hash, xSum.toFloat() / count, ySum.toFloat() / count)
    }
}
