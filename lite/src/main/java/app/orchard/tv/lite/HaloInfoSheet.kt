package app.orchard.tv.lite

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout

class HaloInfoSheet(context: Context, close: () -> Unit) : Sheet(context, close) {
    init {
        setBackgroundColor(0xFF1D2A3A.toInt())
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        val content = AboutColumn(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.pxi(14f), Ui.pxi(12f), Ui.pxi(14f), Ui.pxi(18f))
        }
        val window = Viewport(context)
        addView(window, FrameLayout.LayoutParams(Ui.pxi(884f), Ui.screenH - Ui.pxi(40f), Gravity.CENTER))
        window.addView(content, FrameLayout.LayoutParams(-1, -2))
        scroller = content; viewport = Ui.screenH - Ui.pxi(40f)
        fun addText(target: LinearLayout, id: Int, size: Float, top: Float = 0f, weight: Int = 500, color: Int = Ui.WHITE) {
            target.addView(context.label(context.getString(id), size, weight, color).apply {
                setSingleLine(false); ellipsize = null
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.pxi(top) })
        }
        addText(content, R.string.halo_notice_title, 24f, weight = 600)
        listOf(R.string.halo_notice_body, R.string.halo_free_notice, R.string.bing_source_notice, R.string.halo_project_links_body).forEach { id ->
            val card = ReadingCard(context, context.getString(id), padding = 9f)
            content.paragraphs.add(card)
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.pxi(8f) }); row(card)
        }
        val back = Chip(context, context.getString(R.string.halo_notice_close), { false }).apply { action = close }
        content.addView(back, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.pxi(16f) })
        row(back); focusFirst()
    }
}

/** The native About page fits its complete text before first drawing, without a scroll jump. */
private class AboutColumn(context: Context) : LinearLayout(context) {
    val paragraphs = ArrayList<ReadingCard>()
    private var fittedWidth = -1
    private var fittedHeight = -1

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val available = (Ui.screenH - Ui.pxi(40f)).coerceAtLeast(1)
        if (width != fittedWidth || available != fittedHeight) {
            for (half in 26 downTo 18) {
                paragraphs.forEach { it.fitFont(half / 2f) }
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                if (measuredHeight <= available) break
            }
            fittedWidth = width
            fittedHeight = available
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
