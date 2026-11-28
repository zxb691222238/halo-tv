package app.orchard.tv.lite

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.text.format.DateFormat
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The time as the full app shows it: 24- or 12-hour as chosen in Personalize, and with the setting
 * left to the TV, 24-hour unless the TV says 12 (TCL 65S515D, #15). No AM/PM, as in the full app.
 */
fun timeText(context: Context, millis: Long = System.currentTimeMillis()): String {
    val twelve = when (LiteSettings.clockHours) {
        ClockHours.H24 -> false
        ClockHours.H12 -> true
        ClockHours.System -> runCatching { android.provider.Settings.System.getString(context.contentResolver, android.provider.Settings.System.TIME_12_24) }.getOrNull() == "12"
    }
    return SimpleDateFormat(if (twelve) "h:mm" else "H:mm", Locale.getDefault()).format(Date(millis))
}

/** The date as the full app's dateText: the locale's month, day and weekday, the weekday spaced off. */
fun dateText(millis: Long = System.currentTimeMillis()): String {
    val locale = Locale.getDefault()
    val pattern = if (Build.VERSION.SDK_INT >= 18) {
        DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE")
            .replace(Regex("(?<=[^\\s,，'])EEEE"), " EEEE")
            .replace(Regex("EEEE(?=[^\\s,，'])"), "EEEE ")
    } else when (locale.language) {
        "zh" -> "M月d日 EEEE"
        "en" -> "EEEE, MMMM d"
        else -> "EEEE, d MMMM"
    }
    return SimpleDateFormat(pattern, locale).format(Date(millis))
}

/** The weather beside the clock, once known: its glyph, the temperature, and the rest dimmed. */
class WeatherLine(val glyph: Glyph, val celsius: Int, val place: String?, val detail: String)

/** A compact desktop button. HomeView coordinates D-pad selection for the entire bar. */
class StatusPill @JvmOverloads constructor(context: Context, private var glyph: Glyph = Glyph.Gear) : View(context) {
    override fun hasOverlappingRendering() = false
    var focusedLook = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private var level = 1f
    fun updateNetwork(status: NetStatus) {
        glyph = status.glyph
        level = status.level
        invalidate()
    }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(Ui.pxi(40f), Ui.pxi(40f))
    }

    override fun onDraw(canvas: Canvas) {
        if (focusedLook) {
            bg.color = Ui.FOCUS
            canvas.drawCircle(width / 2f, height / 2f, Ui.px(17f), bg)
        }
        val size = Ui.pxi(19f)
        canvas.drawBitmap(Glyphs.image(glyph, size, if (focusedLook) Ui.ON_FOCUS else Ui.WHITE, level),
            (width - size) / 2f, (height - size) / 2f, bitmapPaint)
    }
}

/** The full app's VpnBadge: "VPN" in a thin rounded frame, [size] its text size. */
class VpnBadge(context: Context, size: Float) {
    private val label = context.getString(R.string.net_vpn)
    private val text = Ui.text(size, 700)
    private val frame = Shapes.Tint()
    val width: Float = Ui.width(label, text, 0.04f) + Ui.px(8f)
    val height: Float = size * 1.2f * Ui.px(1f) + Ui.px(2f)

    /** Drawn from [x], centred on [centerY]; returns its width. */
    fun draw(canvas: Canvas, x: Float, centerY: Float, color: Int): Float {
        frame.draw(canvas, Shapes.band(Math.round(width), Math.round(height), Ui.px(4f), Ui.px(1.2f)), x, centerY - height / 2, color)
        text.color = color
        Ui.draw(canvas, label, x + Ui.px(4f), centerY - (text.descent() + text.ascent()) / 2, text, 0.04f)
        return width
    }
}

/** A [VpnBadge] as a plain view. */
class VpnBadgeView(context: Context, size: Float, private val color: Int) : View(context) {
    private val badge = VpnBadge(context, size)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(badge.width.toInt() + 1, badge.height.toInt() + 1)
    override fun onDraw(canvas: Canvas) { badge.draw(canvas, 0f, height / 2f, color) }
}
