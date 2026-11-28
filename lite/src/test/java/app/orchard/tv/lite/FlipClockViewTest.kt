package app.orchard.tv.lite

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlipClockViewTest {
    @Test fun colonBlinksWithoutMovingTheDigitsAndCanBeDisabled() {
        val clock = FlipClockView(RuntimeEnvironment.getApplication())
        clock.layout(0, 0, 960, 540)
        val bitmap = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        fun pixels(): Int {
            clock.draw(Canvas(bitmap))
            return (470..490).sumOf { x -> (180..320).count { y -> android.graphics.Color.red(bitmap.getPixel(x, y)) > 200 } }
        }
        try {
            clock.setContents("1215", "Date", "30", 1)
            assertTrue(pixels() > 0)
            clock.setContents("1215", "Date", "31", 1)
            assertEquals(0, pixels())
            clock.setContents("1215", "Date", null, 1)
            assertEquals(0, pixels())
            clock.setContents("1215", "Date", "30", 0)
            assertEquals(0, pixels())
        } finally { bitmap.recycle() }
    }
    @Test fun shortAndNormalCanvasesRenderWithoutAnInvalidFontRange() {
        val clock = FlipClockView(RuntimeEnvironment.getApplication())
        clock.setContents("0915", "日期 · 农历 · 天气", "30")
        for ((width, height) in listOf(320 to 180, 720 to 400, 800 to 480, 960 to 540, 1280 to 720)) {
            clock.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            clock.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try { clock.draw(Canvas(bitmap)) } finally { bitmap.recycle() }
        }
    }

    @Test fun secondsAndLongInfoCanRedrawTheSameCanvas() {
        val clock = FlipClockView(RuntimeEnvironment.getApplication())
        clock.layout(0, 0, 960, 540)
        val bitmap = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            for (seconds in listOf("58", "59", "00")) {
                clock.setContents("1215", "很长的日期与天气信息。".repeat(30), seconds)
                clock.draw(canvas)
            }
            clock.setContents("1215", "短信息")
            clock.draw(canvas)
        } finally { bitmap.recycle() }
    }

    @Test fun legacyRasterDrawsEveryCardAt1080pAnd4kAndKeepsTheFlipVisible() {
        val clock = FlipClockView(RuntimeEnvironment.getApplication(), outlineLargeDigits = true)
        for ((width, height) in listOf(1920 to 1080, 3840 to 2160)) {
            clock.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                fun checkFrame(progress: Float) {
                    org.robolectric.util.ReflectionHelpers.setField(clock, "progress", progress)
                    clock.draw(Canvas(bitmap))
                    for (center in listOf(0.18f, 0.39f, 0.61f, 0.82f)) {
                        val pixels = ((width * (center - 0.05f)).toInt()..(width * (center + 0.05f)).toInt() step 6).sumOf { x ->
                            ((height * 0.26f).toInt()..(height * 0.64f).toInt() step 6).count { y ->
                                android.graphics.Color.red(bitmap.getPixel(x, y)) > 215
                            }
                        }
                        assertTrue("blank card at $center for ${width}x$height (progress $progress)", pixels > 100)
                    }
                }
                clock.setContents("1259", "Date", "59")
                checkFrame(1f)
                clock.setContents("1300", "Date", "00")
                checkFrame(0.25f)
                checkFrame(0.75f)
                checkFrame(1f)
            } finally {
                bitmap.recycle()
            }
        }
    }
}
