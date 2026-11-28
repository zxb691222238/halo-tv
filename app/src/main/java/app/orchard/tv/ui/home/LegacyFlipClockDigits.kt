package app.orchard.tv.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Lollipop's HWUI can drop large clock digits. Rasterize from a small outline on a
 * software Canvas once, then use filtered bitmap draws through the existing flip clips.
 */
internal class LegacyFlipClockDigits(
    context: Context,
    typeface: Typeface,
    private val probePreviousOutlines: Boolean,
    private val readOutline: (Paint, String, Float, Path) -> Unit = ::textOutline,
) {
    private class Digit(
        val bitmap: Bitmap,
        val source: Rect,
        val em: Float,
        val bounds: RectF,
        var textSize: Float = 0f,
        var baselineOffset: Float = 0f,
    )

    private val measure = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface
        textAlign = Paint.Align.LEFT
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val metrics = Paint.FontMetrics()
    private val destination = RectF()
    private val fallbackAtlas by lazy {
        context.assets.open("flip-clock-digits.png").use { checkNotNull(BitmapFactory.decodeStream(it)) }
    }
    private val glyphs = arrayOfNulls<Digit>(10)
    private var fallbackMask = 0
    private var lastWidth = -1f
    private var lastHeight = -1f

    fun prepare(cardWidth: Float, cardHeight: Float, hardwareCanvas: Boolean) {
        if (lastWidth == cardWidth && lastHeight == cardHeight) return
        lastWidth = cardWidth
        lastHeight = cardHeight
        var previousEmpty = 0
        var previousInvalid = 0
        var previousOutside = 0
        val probe = Path()
        val bounds = RectF()
        for (index in glyphs.indices) {
            val text = index.toString()
            val digit = glyphs[index] ?: createDigit(index, text).also { glyphs[index] = it }
            measure.textSize = cardHeight * 1.20f
            while (measure.textSize > 2f && measure.measureText(text) > cardWidth * 0.98f) {
                measure.textSize -= 2f
            }
            measure.getFontMetrics(metrics)
            digit.textSize = measure.textSize
            digit.baselineOffset = -(metrics.ascent + metrics.descent) * 0.5f

            // Record the published APK's direct-size path for comparison on reported devices.
            // This path is never sent to HWUI and is probed only when the card geometry changes.
            if (probePreviousOutlines) {
                probe.rewind()
                textOutline(measure, text, -measure.measureText(text) * 0.5f, probe)
                probe.computeBounds(bounds, true)
                if (probe.isEmpty) previousEmpty = previousEmpty or (1 shl index)
                else if (!validBounds(bounds)) previousInvalid = previousInvalid or (1 shl index)
                else {
                    bounds.offset(0f, digit.baselineOffset)
                    val halfWidth = cardWidth * 0.5f
                    val halfHeight = cardHeight * 0.5f
                    if (!bounds.intersects(-halfWidth, -halfHeight, halfWidth, halfHeight)) {
                        previousOutside = previousOutside or (1 shl index)
                    }
                }
            }
        }

        val previous = if (probePreviousOutlines) {
            "previousEmpty=${previousEmpty.toString(16)} previousInvalid=${previousInvalid.toString(16)} " +
                "previousOutside=${previousOutside.toString(16)}"
        } else "previous=drawText"
        Log.i("HaloFlipClock", "sdk=${Build.VERSION.SDK_INT} card=${cardWidth.toInt()}x${cardHeight.toInt()} " +
            "hw=$hardwareCanvas rasterBitmap $previous fallback=${fallbackMask.toString(16)}")
    }

    fun draw(canvas: Canvas, card: RectF, digit: Char) {
        val glyph = glyphs[digit - '0'] ?: return
        // Keep the previous text layout: centered advance and font-metrics baseline.
        val scale = glyph.textSize / glyph.em
        val x = card.centerX()
        val y = card.centerY() + glyph.baselineOffset
        val bounds = glyph.bounds
        destination.set(x + bounds.left * scale, y + bounds.top * scale,
            x + bounds.right * scale, y + bounds.bottom * scale)
        canvas.drawBitmap(glyph.bitmap, glyph.source, destination, bitmapPaint)
    }

    // This class is also built into Lite, which does not depend on AndroidX KTX.
    @SuppressLint("UseKtx")
    private fun createDigit(index: Int, text: String): Digit {
        measure.textSize = BASE_EM
        val path = Path()
        readOutline(measure, text, -measure.measureText(text) * 0.5f, path)
        val ink = RectF()
        path.computeBounds(ink, true)
        if (!path.isEmpty && validBounds(ink) && ink.left >= -BASE_EM && ink.top >= -BASE_EM * 1.5f &&
            ink.right <= BASE_EM && ink.bottom <= BASE_EM) {
            val left = floor(ink.left * RASTER_SCALE).toInt() - 1
            val top = floor(ink.top * RASTER_SCALE).toInt() - 1
            val right = ceil(ink.right * RASTER_SCALE).toInt() + 1
            val bottom = ceil(ink.bottom * RASTER_SCALE).toInt() + 1
            val bitmap = Bitmap.createBitmap(right - left, bottom - top, Bitmap.Config.ARGB_8888)
            val raster = Canvas(bitmap)
            raster.translate(-left.toFloat(), -top.toFloat())
            raster.scale(RASTER_SCALE, RASTER_SCALE)
            raster.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(244, 244, 244) })
            return Digit(bitmap, Rect(0, 0, bitmap.width, bitmap.height), BASE_EM,
                RectF(left / RASTER_SCALE, top / RASTER_SCALE, right / RASTER_SCALE, bottom / RASTER_SCALE))
        }

        // Baked from the project's bundled Inter Black. Available even if the device's
        // font implementation cannot supply a usable small outline.
        fallbackMask = fallbackMask or (1 shl index)
        return Digit(fallbackAtlas, Rect(index * ATLAS_WIDTH, 0, (index + 1) * ATLAS_WIDTH, ATLAS_HEIGHT),
            ATLAS_EM, RectF(-ATLAS_WIDTH * 0.5f, -ATLAS_BASELINE, ATLAS_WIDTH * 0.5f, ATLAS_HEIGHT - ATLAS_BASELINE))
    }

    companion object {
        private const val BASE_EM = 96f
        private const val RASTER_SCALE = 4f
        private const val ATLAS_WIDTH = 128
        private const val ATLAS_HEIGHT = 160
        private const val ATLAS_EM = 144f
        private const val ATLAS_BASELINE = 126f

        private fun textOutline(paint: Paint, text: String, x: Float, path: Path) {
            paint.getTextPath(text, 0, text.length, x, 0f, path)
        }

        private fun validBounds(bounds: RectF): Boolean =
            bounds.left.isFinite() && bounds.top.isFinite() && bounds.right.isFinite() && bounds.bottom.isFinite() &&
                bounds.width() > 0f && bounds.height() > 0f
    }
}
