package app.orchard.tv.lite

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.Formatter
import android.view.View
import java.util.Calendar

/** Halo's home header, drawn once per minute in a single lightweight View. */
class HaloClockView(context: Context) : View(context) {
    var large = true
    var sizeMode = 0
        set(value) { field = value.coerceIn(0, 2); requestLayout(); invalidate() }
    var alignEnd = false
        set(value) { field = value; invalidate() }
    var alignCenter = false
        set(value) { field = value; invalidate() }
    var compactStatus = false
        set(value) { field = value; requestLayout(); invalidate() }
    var weather: WeatherLine? = null
        set(value) { field = value; invalidate() }

    private var time = ""
    private var date = ""
    private var greeting = ""
    private var lunar: String? = null
    private var capacity = ""
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val outfit: Typeface? by lazy { runCatching { Typeface.createFromAsset(context.assets, "outfit.ttf") }.getOrNull() }
    private val headerFaces = HashMap<Int, Typeface>()
    private fun headerFont(weight: Int): Typeface = headerFaces.getOrPut(weight) {
        if (Build.VERSION.SDK_INT >= 26) runCatching {
            Typeface.Builder(context.assets, "outfit.ttf")
                .setFontVariationSettings("'wght' $weight").build()
        }.getOrNull() ?: Ui.font(weight)
        else if (weight <= 300) outfit ?: Ui.font(weight) else Ui.font(weight)
    }
    private val icon = Paint(Paint.FILTER_BITMAP_FLAG)
    private data class DigitsStyle(val time: String, val size: Float, val color: Int, val font: Typeface)
    private var digitsStyle: DigitsStyle? = null
    private var digitsBitmap: Bitmap? = null
    private val scale get() = when (sizeMode) { 1 -> 1.2f; 2 -> 1.4f; else -> 1f }
    private val ink get() = when (LiteSettings.desktopTextColor) {
        1 -> 0xFF252A30.toInt()
        2 -> 0xFF000000.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    fun refresh() {
        val now = Calendar.getInstance()
        time = timeText(context, now.timeInMillis)
        date = dateText(now.timeInMillis)
        lunar = Lunar.text(now)
        greeting = context.getString(when (now.get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> R.string.home_good_morning
            in 12..16 -> R.string.home_good_afternoon
            in 17..21 -> R.string.home_good_evening
            else -> R.string.home_good_night
        })
        invalidate()
    }

    fun updateCapacity(value: String) {
        if (capacity != value) { capacity = value; invalidate() }
    }

    companion object {
        fun readCapacity(context: Context): String = if (LiteSettings.showDeviceCapacity) runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
            val fs = StatFs(Environment.getDataDirectory().path)
            val storage = if (Build.VERSION.SDK_INT >= 18) fs.availableBytes else fs.availableBlocks.toLong() * fs.blockSize
            context.getString(R.string.home_device_capacity,
                Formatter.formatShortFileSize(context, memory.availMem),
                Formatter.formatShortFileSize(context, storage))
        }.getOrDefault("") else ""
    }

    override fun hasOverlappingRendering() = false

    internal val preferredWidth get() = minOf((Ui.screenW - Ui.pxi(112f)).coerceAtLeast(1),
        Ui.pxi((if (compactStatus) 520f else 450f) * scale))
    internal val preferredHeight get() = Ui.pxi((if (compactStatus) 40f else 148f) * scale)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(preferredWidth, preferredHeight)
    }

    private fun style(size: Float, weight: Int, alpha: Int = 255) {
        text.textSize = Ui.px(size * scale)
        text.typeface = headerFont(if (sizeMode == 2) 700 else weight)
        text.color = (ink and 0x00FFFFFF) or (alpha shl 24)
        if (LiteSettings.desktopTextColor == 0) text.setShadowLayer(Ui.px(6f), 0f, Ui.px(1f), 0x69000000) else text.clearShadowLayer()
    }

    private fun start(width: Float): Float = when {
        alignEnd -> this.width - width - Ui.px(2f)
        alignCenter -> (this.width - width) / 2f
        else -> 0f
    }

    private fun label(canvas: Canvas, value: String, size: Float, weight: Int, y: Float,
                      alpha: Int = 255) {
        style(size, weight, alpha)
        canvas.drawText(value, start(text.measureText(value)), Ui.px(y * scale), text)
    }

    /** Cache just the large digits on GLES 2 devices with jagged hardware text (Aerial #1658). */
    private fun drawLargeTime(canvas: Canvas, y: Float) {
        style(54f, 300)
        val width = text.measureText(time)
        val baseline = Ui.px(y * scale)
        if (!Ui.needsSoftwareClockDigits || !canvas.isHardwareAccelerated) {
            canvas.drawText(time, start(width), baseline, text)
            return
        }
        val key = DigitsStyle(time, text.textSize, text.color, headerFont(if (sizeMode == 2) 700 else 300))
        val pad = Ui.pxi(8f).toFloat()
        val ascent = text.ascent()
        val bitmap = digitsBitmap?.takeIf { digitsStyle == key } ?: Bitmap.createBitmap(
            kotlin.math.ceil(width + pad * 2).toInt().coerceAtLeast(1),
            kotlin.math.ceil(text.descent() - ascent + pad * 2).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        ).also {
            Canvas(it).drawText(time, pad, pad - ascent, text)
            digitsStyle = key
            digitsBitmap = it
        }
        canvas.drawBitmap(bitmap, start(width) - pad, baseline + ascent - pad, icon)
    }

    override fun onDraw(canvas: Canvas) {
        if (time.isEmpty()) refresh()
        if (compactStatus) drawCompact(canvas) else drawHeader(canvas)
    }

    private fun drawHeader(c: Canvas) {
        var y = 0f
        if (LiteSettings.showHomeGreeting) {
            label(c, greeting, 13f, 500, 12f, 200)
            y += 22f
        }
        if (LiteSettings.showHomeTime) {
            y += 46f
            drawLargeTime(c, y)
        }
        val civilDate = date.takeIf { LiteSettings.showHomeDate }
        val lunarDate = lunar?.takeIf { LiteSettings.showLunarDate }?.let { context.getString(R.string.lunar_date_value, it) }
        if (civilDate != null || lunarDate != null) {
            y += 22f
            style(14f, 400, 225)
            val dateLine = TextUtils.ellipsize(
                listOfNotNull(civilDate, lunarDate).joinToString(" · "), text, (width - if (alignEnd) Ui.px(2f) else 0f).coerceAtLeast(0f), TextUtils.TruncateAt.END,
            ).toString()
            c.drawText(dateLine, start(text.measureText(dateLine)), Ui.px(y * scale), text)
        }
        if (LiteSettings.showWeather && weather != null) { y += 27f; drawWeather(c, y) }
        if (capacity.isNotEmpty()) label(c, capacity, 12f, 500, y + 21f, 210)
    }

    private fun drawWeather(c: Canvas, baseline: Float) {
        if (!LiteSettings.showWeather) return
        val w = weather ?: return
        val range = Weather.now?.let { now ->
            if (now.high != null && now.low != null) context.getString(R.string.weather_high_low, now.high, now.low) else null
        }
        val current = context.getString(R.string.weather_current_temperature, w.celsius)
        val value = listOfNotNull(w.place?.takeIf(String::isNotBlank), current).joinToString("  ")
        val glyph = Ui.pxi(24f * scale)
        val gap = Ui.px(6f * scale)
        val split = if (range == null) 0f else Ui.px(9f * scale)
        style(13f, 400, 174)
        val rangeLabel = range?.let { TextUtils.ellipsize("·  $it", text, width * 0.48f, TextUtils.TruncateAt.END).toString() }.orEmpty()
        val rangeWidth = text.measureText(rangeLabel)
        style(17f, 500, 235)
        val currentLabel = TextUtils.ellipsize(value, text, (width - glyph - gap - split - rangeWidth).coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()
        val currentWidth = text.measureText(currentLabel)
        val x = start(glyph + gap + currentWidth + split + rangeWidth)
        val y = Ui.px(baseline * scale)
        c.drawBitmap(Glyphs.image(w.glyph, glyph, ink), x, Ui.px((baseline - 18f) * scale), icon)
        c.drawText(currentLabel, x + glyph + gap, y, text)
        if (rangeLabel.isNotEmpty()) {
            style(13f, 400, 174)
            c.drawText(rangeLabel, x + glyph + gap + currentWidth + split, y, text)
        }
    }

    private fun drawCompact(c: Canvas) {
        style(23f, 500, 235)
        var x = 0f
        val y = Ui.px(29f * scale)
        if (LiteSettings.showHomeTime) {
            c.drawText(time, x, y, text)
            x += text.measureText(time) + Ui.px(10f * scale)
        }
        style(14f, 400, 210)
        if (LiteSettings.showHomeDate) {
            c.drawText(date, x, y, text)
            x += text.measureText(date) + Ui.px(14f * scale)
        }
        if (LiteSettings.showLunarDate) lunar?.let {
            val value = context.getString(R.string.lunar_date_value, it)
            c.drawText(value, x, y, text)
            x += text.measureText(value) + Ui.px(14f * scale)
        }
        if (LiteSettings.showWeather) weather?.let { w ->
            val glyph = Ui.pxi(18f * scale)
            c.drawBitmap(Glyphs.image(w.glyph, glyph, ink), x, Ui.px(11f * scale), icon)
            x += glyph + Ui.px(5f * scale)
            val current = listOfNotNull(w.place, context.getString(R.string.weather_current_temperature, w.celsius)).joinToString(" ")
            val visible = TextUtils.ellipsize(current, text, (width - x).coerceAtLeast(0f), TextUtils.TruncateAt.END)
            c.drawText(visible.toString(), x, y, text)
        }
    }
}
