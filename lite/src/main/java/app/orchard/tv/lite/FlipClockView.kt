package app.orchard.tv.lite

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

class FlipClockView internal constructor(
    context: Context,
    outlineLargeDigits: Boolean,
) : View(context) {
    constructor(context: Context) : this(context, Build.VERSION.SDK_INT in 21..22)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val digitTypeface = Typeface.create("sans-serif-black", Typeface.BOLD)
    private val legacyDigits = if (outlineLargeDigits) LegacyFlipClockDigits(context, digitTypeface, false) else null
    private val textTypeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val metrics = Paint.FontMetrics()
    private val card = RectF()
    private val topHalf = RectF()
    private val bottomHalf = RectF()
    private val digits = Array(10) { it.toString() }
    private var current = "0000"
    private var previous = current
    private var initialized = false
    private var info = ""
    private var seconds: String? = null
    private var secondsStyle = 0
    private var progress = 1f
    private var animator: ValueAnimator? = null

    fun setContents(time: String, newInfo: String, newSeconds: String? = null, style: Int = 0) {
        val nextStyle = style.coerceIn(0, 1)
        val secondChanged = seconds != newSeconds || secondsStyle != nextStyle
        seconds = newSeconds
        secondsStyle = nextStyle
        if (!initialized) {
            current = time
            previous = time
            initialized = true
        } else if (time != current) {
            animator?.cancel()
            previous = current
            current = time
            progress = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 620L
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (info == newInfo && !secondChanged) return
        info = newInfo
        invalidate()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Keep the clock within 83% of the canvas and centered vertically.
        val cardSize = minOf(w * 0.22f, h * 0.42f, w * 0.90f / 2.14f)
        val infoMax = h * 0.038f
        val infoSize = (cardSize * 0.070f).coerceIn(minOf(18f, infoMax), infoMax)
        val infoGap = cardSize * 0.13f
        val infoHeight = infoSize * 1.30f
        val startY = (h - cardSize - infoGap - infoHeight) * 0.5f
        val clockWidth = w * 0.83f
        val smallGap = w * 0.008f
        val middleGap = w * 0.052f
        val digitWidth = (clockWidth - middleGap - 2f * smallGap) / 4f
        val digitCenterY = startY + cardSize * 0.485f
        val digitHalfHeight = cardSize * 1.17f * 0.45f
        val top = (digitCenterY - digitHalfHeight).coerceAtLeast(0f)
        val bottom = digitCenterY + digitHalfHeight
        legacyDigits?.prepare(digitWidth, bottom - top, canvas.isHardwareAccelerated)
        var x = (w - clockWidth) * 0.5f
        for (index in 0..3) {
            card.set(x, top, x + digitWidth, bottom)
            drawDigit(canvas, card, previous[index], current[index])
            x += digitWidth + if (index == 1) middleGap else smallGap
        }

        if (secondsStyle == 1 && seconds?.toIntOrNull()?.rem(2) == 0) {
            paint.color = Color.rgb(244, 244, 244)
            val radius = middleGap * 0.105f
            canvas.drawCircle(w * 0.5f, digitCenterY - (bottom - top) * 0.13f, radius, paint)
            canvas.drawCircle(w * 0.5f, digitCenterY + (bottom - top) * 0.13f, radius, paint)
        }
        seconds?.takeIf { secondsStyle == 0 }?.let {
            paint.typeface = digitTypeface
            paint.color = Color.rgb(204, 204, 212)
            paint.textSize = cardSize * 0.17f
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(it, w * 0.96f, bottom, paint)
        }
        paint.typeface = textTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.rgb(158, 158, 158)
        paint.textSize = infoSize
        while (paint.measureText(info) > w * 0.86f && paint.textSize > 16f) paint.textSize -= 1f
        val infoCenterY = startY + cardSize + infoGap + infoHeight * 0.5f
        paint.getFontMetrics(metrics)
        val baseline = infoCenterY - (metrics.ascent + metrics.descent) * 0.5f
        canvas.drawText(info, w * 0.5f, baseline, paint)
    }

    private fun drawDigit(canvas: Canvas, card: RectF, old: Char, next: Char) {
        val hingeY = card.centerY()
        topHalf.set(card.left, card.top, card.right, hingeY)
        bottomHalf.set(card.left, hingeY, card.right, card.bottom)
        val top = topHalf
        val bottom = bottomHalf
        if (old == next || progress >= 1f) {
            drawHalf(canvas, card, next, top)
            drawHalf(canvas, card, next, bottom)
        } else if (progress < 0.5f) {
            drawHalf(canvas, card, next, top)
            drawHalf(canvas, card, old, bottom)
            drawHalf(canvas, card, old, top, (1f - progress * 2f).coerceAtLeast(0.02f))
        } else {
            drawHalf(canvas, card, next, top)
            drawHalf(canvas, card, old, bottom)
            drawHalf(canvas, card, next, bottom, ((progress - 0.5f) * 2f).coerceAtLeast(0.02f))
        }
        paint.color = Color.rgb(9, 9, 9)
        val seam = maxOf(3f, card.height() * 0.010f)
        canvas.drawRect(card.left, hingeY - seam * 0.5f, card.right, hingeY + seam * 0.5f, paint)
    }

    private fun drawHalf(canvas: Canvas, card: RectF, digit: Char, clip: RectF, fold: Float = 1f) {
        canvas.save()
        canvas.clipRect(clip)
        if (fold != 1f) canvas.scale(1f, fold, card.centerX(), card.centerY())
        if (legacyDigits != null) {
            legacyDigits.draw(canvas, card, digit)
            canvas.restore()
            return
        }
        paint.color = Color.rgb(244, 244, 244)
        paint.typeface = digitTypeface
        paint.textAlign = Paint.Align.CENTER
        // Keep Clean Your TV's sans-serif-black digits, slightly smaller within the same flip area.
        paint.textSize = card.height() * 1.20f
        val glyph = if (digit in '0'..'9') digits[digit - '0'] else digit.toString()
        while (paint.measureText(glyph) > card.width() * 0.98f && paint.textSize > 2f) paint.textSize -= 2f
        paint.getFontMetrics(metrics)
        val baseline = card.centerY() - (metrics.ascent + metrics.descent) * 0.5f
        canvas.drawText(glyph, card.centerX(), baseline, paint)
        canvas.restore()
    }
}
