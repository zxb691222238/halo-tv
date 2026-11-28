package app.orchard.tv.feedback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.AsyncTask
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.util.TypedValue
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.orchard.tv.R
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import kotlin.math.min
import kotlin.math.roundToInt

/** Lite already has smaller, lossless versions of the contact codes. Keep each edition's real artwork. */
internal data class SupportCodes(val wechatPay: Int, val wechat: Int, val douyin: Int, val xhs: Int)

/** Three pages in one native focus scope and one window, including on Android 4.x. */
@Suppress("DEPRECATION")
internal class SupportView(
    context: Context,
    private val codes: SupportCodes,
    private val phone: () -> String?,
    private val qr: (String) -> Bitmap,
    private val unlockFeedback: (() -> Unit) -> Unit,
    private val close: () -> Unit,
    private val executor: Executor = AsyncTask.THREAD_POOL_EXECUTOR,
    startInFeedback: Boolean = false,
) : FrameLayout(context) {
    private enum class Page { Support, Contact, Feedback }
    private data class Code(val resource: Int, val label: String, val account: String = "")

    private var page = if (startInFeedback) Page.Feedback else Page.Support
    private var enlarged: Code? = null
    private var preferredFocus = if (startInFeedback) "return" else "feedback"
    private var scale = 0f
    private var generation = 0
    private var needsLayoutContent = true
    private val work = mutableListOf<FutureTask<Unit>>()
    private val main = Handler(Looper.getMainLooper())
    private val stage = FrameLayout(context)
    // Only the small header logo and line icons are held across the three pages.
    private val icons = mutableMapOf<String, Bitmap>()
    private val ink = Color.WHITE
    private val secondary = 0xFFE2EBF8.toInt()
    private val outline = 0xFF637F9E.toInt()

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        isClickable = true
        isFocusable = false
        addView(stage, LayoutParams(1, 1, Gravity.CENTER))
    }

    private fun text(id: Int) = context.getString(id)
    private fun px(value: Int) = (value * scale).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        // One uniform transform for all text, cards and QR squares on 16:9, overscan and 4:3 outputs.
        val next = min(w / 1672f, h / 941f)
        if (next > 0f && (scale != next || needsLayoutContent)) {
            scale = next
            stage.layoutParams = LayoutParams(px(1672), px(941), Gravity.CENTER)
            render()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun stopWork() {
        generation++
        work.forEach { it.cancel(false) }
        work.clear()
    }

    override fun onDetachedFromWindow() {
        stopWork()
        needsLayoutContent = true
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (needsLayoutContent) requestLayout()
    }

    private fun <T> load(read: () -> T, apply: (T) -> Unit) {
        val current = generation
        val task = FutureTask<Unit> {
            val result = read()
            main.post { if (generation == current) apply(result) }
            Unit
        }
        work.add(task)
        executor.execute(task)
    }

    private fun show(next: Page, focus: String) {
        page = next
        enlarged = null
        preferredFocus = focus
        render()
    }

    fun back() {
        val code = enlarged
        when {
            code != null -> show(page, codeTag(code))
            page == Page.Contact -> show(Page.Support, "contact")
            page == Page.Feedback -> show(Page.Support, "feedback")
            else -> close()
        }
    }

    private fun render() {
        if (scale <= 0f) return
        stopWork()
        needsLayoutContent = false
        val focusToRestore = preferredFocus
        stage.removeAllViews()
        if (page != Page.Contact || enlarged != null) icons.remove("support/author.jpg")
        header()
        val code = enlarged
        when {
            code != null -> zoomPage(code)
            page == Page.Support -> supportPage()
            page == Page.Contact -> contactPage()
            else -> feedbackPage()
        }
        val initial = stage.findViewWithTag<View>(focusToRestore)
        if (initial != null && !initial.requestFocus()) {
            initial.post { if (initial.parent != null && initial.isShown && !isInTouchMode) initial.requestFocus() }
        }
    }

    // All actions, including Back, belong to this page. The covered Lite control panel is a sibling.
    override fun focusSearch(focused: View, direction: Int): View? =
        FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused

    private fun FrameLayout.put(v: View, x: Int, y: Int, w: Int, h: Int) {
        addView(v, LayoutParams(px(x + w) - px(x), px(y + h) - px(y)).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            leftMargin = px(x)
            topMargin = px(y)
        })
    }

    private fun shape(fill: Int, border: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius * scale
        if (stroke > 0) setStroke(px(stroke).coerceAtLeast(1), border)
    }

    private fun plate(radius: Int = 28, interactive: Boolean = false, plain: Boolean = false): android.graphics.drawable.Drawable {
        val normal = if (plain) shape(Color.TRANSPARENT, 0, 0, radius)
            else shape(0xCC112641.toInt(), outline, 2, radius)
        if (!interactive) return normal
        val focus = LayerDrawable(arrayOf(shape(0x663BA9FF, 0, 0, radius),
            shape(0xFF13395D.toInt(), 0xFFB3EBFF.toInt(), 4, radius - 4))).apply {
            val inset = px(4).coerceAtLeast(1)
            setLayerInset(1, inset, inset, inset, inset)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focus)
            addState(intArrayOf(android.R.attr.state_pressed), focus)
            addState(intArrayOf(), normal)
        }
    }

    private fun action(parent: FrameLayout, key: String, name: String, x: Int, y: Int, w: Int, h: Int,
                       plain: Boolean = false, click: () -> Unit): FrameLayout {
        val target = FrameLayout(context).apply {
            tag = key
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            contentDescription = name
            setBackgroundDrawable(plate(interactive = true, plain = plain))
            setOnClickListener { click() }
            var pressedKey = KeyEvent.KEYCODE_UNKNOWN
            onFocusChangeListener = OnFocusChangeListener { _, focused ->
                if (focused) preferredFocus = key else { pressedKey = KeyEvent.KEYCODE_UNKNOWN; isPressed = false }
            }
            setOnKeyListener { v, keyCode, e ->
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_SELECT -> {
                        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                            pressedKey = keyCode
                            v.isPressed = true
                        } else if (e.action == KeyEvent.ACTION_UP) {
                            val activate = pressedKey == keyCode && !e.isCanceled && v.hasFocus()
                            pressedKey = KeyEvent.KEYCODE_UNKNOWN
                            v.isPressed = false
                            if (activate) v.performClick()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        parent.put(target, x, y, w, h)
        return target
    }

    private fun label(parent: FrameLayout, value: String, x: Int, y: Int, w: Int, h: Int, size: Int,
                      bold: Boolean = false, center: Boolean = false, lines: Int = 1, color: Int = ink): TextView {
        val t = TextView(context).apply {
            text = value
            includeFontPadding = false
            gravity = if (center) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.LEFT
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            maxLines = lines
        }
        // Use the TV's fonts and give longer localized labels room without clipping their last line.
        val room = px(w).coerceAtLeast(1)
        var font = size * scale
        t.paint.textSize = font
        if (lines == 1) {
            val advance = t.paint.measureText(value)
            if (advance > room) font *= room / advance * .98f
        } else {
            while (font > size * scale * .60f) {
                val layout = StaticLayout(value, t.paint, room, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
                if (layout.lineCount <= lines && layout.height <= px(h)) break
                font -= scale
                t.paint.textSize = font
            }
        }
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, font)
        parent.put(t, x, y, w, h)
        return t
    }

    private fun line(parent: FrameLayout, x: Int, y: Int, w: Int, h: Int = 2, color: Int = outline) =
        parent.put(View(context).apply { setBackgroundColor(color) }, x, y, w, h)

    private fun image(parent: FrameLayout, asset: String, x: Int, y: Int, w: Int, h: Int) {
        val bitmap = icons.getOrPut(asset) { context.assets.open(asset).use { requireNotNull(BitmapFactory.decodeStream(it)) } }
        parent.put(ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bitmap)
            if (asset == "support/author.jpg" && Build.VERSION.SDK_INT >= 21) {
                setBackgroundDrawable(shape(Color.BLACK, 0, 0, 16))
                clipToOutline = true
            }
        },
            x, y, w, h)
    }

    private fun header() {
        val parent = when {
            enlarged != null && page == Page.Contact -> R.string.support_contact
            enlarged != null || page != Page.Support -> R.string.support_title
            else -> R.string.cc_title
        }
        val back = action(stage, "header", text(parent), 60, 42, 500, 88, plain = true, click = ::back)
        image(back, "support/left.png", 12, 21, 38, 46)
        label(back, text(parent), 80, 0, 410, 88, 43, true)
        image(stage, "welcome/logo.png", 1340, 49, 84, 84)
        label(stage, "HaloTV", 1444, 48, 178, 84, 47, true)
    }

    private fun codeTag(code: Code) = "code-" + code.resource

    private fun openCode(code: Code) {
        enlarged = code
        preferredFocus = "zoom-back"
        render()
    }

    private fun square(parent: FrameLayout, x: Int, y: Int, size: Int, margin: Int, name: String): ImageView {
        val white = FrameLayout(context).apply { setBackgroundDrawable(shape(Color.WHITE, 0, 0, 10)) }
        parent.put(white, x, y, size, size)
        return ImageView(context).apply {
            contentDescription = name
            scaleType = ImageView.ScaleType.FIT_CENTER
            white.put(this, margin, margin, size - 2 * margin, size - 2 * margin)
        }
    }

    private fun ImageView.display(bitmap: Bitmap?) {
        setImageDrawable(bitmap?.let { BitmapDrawable(resources, it).apply { setFilterBitmap(false) } })
    }

    private fun codeImage(parent: FrameLayout, code: Code, x: Int, y: Int, size: Int) {
        val dst = square(parent, x, y, size, 8, code.label)
        val target = px(size).coerceIn(120, 720)
        load({
            if (code.resource == codes.wechatPay) return@load WeChatAppreciation.mark(resources, code.resource, target)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(resources, code.resource, bounds)
            val options = BitmapFactory.Options().apply {
                inScaled = false
                inSampleSize = 1
                while (min(bounds.outWidth, bounds.outHeight) / (2 * inSampleSize) >= target) inSampleSize *= 2
            }
            BitmapFactory.decodeResource(resources, code.resource, options)
        }) { dst.display(it) }
    }

    private fun supportPage() {
        label(stage, text(R.string.support_title), 80, 169, 635, 121, 96, true)
        label(stage, text(R.string.support_story), 83, 304, 632, 235, 39, lines = 5)
        label(stage, "Null_ · " + text(R.string.support_role), 83, 550, 635, 62, 32, color = secondary)
        val cardBottom = 822
        label(stage, text(R.string.support_credit), 83, cardBottom - 62, 605, 50, 31, color = secondary)
        line(stage, 83, cardBottom - 2, 605, color = 0xFFB5CADA.toInt())

        fun payment(code: Code, x: Int, dotColor: Int) {
            val card = action(stage, codeTag(code), code.label, x, 180, 410, 436) { openCode(code) }
            val title = label(card, code.label, 30, 9, 350, 72, 42, true, center = true)
            val halfTitle = title.paint.measureText(code.label) / (2 * scale)
            card.put(View(context).apply { setBackgroundDrawable(shape(dotColor, 0, 0, 12)) },
                (205 - halfTitle - 34).roundToInt().coerceAtLeast(9), 35, 20, 20)
            codeImage(card, code, 50, 90, 310)
        }
        payment(Code(codes.wechatPay, text(R.string.donate_wechat)), 749, 0xFF48C547.toInt())
        payment(Code(R.drawable.donate_alipay, text(R.string.donate_alipay)), 1182, 0xFF2689FF.toInt())
        label(stage, text(R.string.support_voluntary), 740, 622, 870, 53, 31, center = true, color = secondary)

        fun link(key: String, id: Int, icon: String, x: Int, click: () -> Unit) {
            val button = action(stage, key, text(id), x, 689, 422, cardBottom - 689, click = click)
            image(button, "support/" + icon + ".png", 41, 38, 59, 56)
            line(button, 125, 39, 2, 55)
            label(button, text(id), 146, 8, 205, 115, 46, true, center = true)
            image(button, "support/right.png", 351, 45, 43, 43)
        }
        link("contact", R.string.support_contact, "user", 739) { show(Page.Contact, "code-" + codes.wechat) }
        link("feedback", R.string.support_feedback, "message", 1187) {
            unlockFeedback { show(Page.Feedback, "return") }
        }
    }

    private fun returnLink() {
        val name = text(R.string.support_back)
        val back = action(stage, "return", name, 64, 833, 350, 61, plain = true, click = ::back)
        label(back, name, 18, 0, 323, 61, 30, color = secondary)
    }

    private fun contactPage() {
        label(stage, text(R.string.support_contact), 81, 264, 477, 121, 96, true)
        label(stage, text(R.string.support_greeting), 84, 380, 469, 76, 37, lines = 2)
        image(stage, "support/author.jpg", 84, 494, 182, 182)
        label(stage, "Null_", 294, 512, 249, 76, 47, true)
        label(stage, text(R.string.support_role), 294, 581, 277, 61, 34, color = secondary)
        val contacts = listOf(
            Code(codes.wechat, text(R.string.support_wechat), text(R.string.support_scan_contact)),
            Code(codes.douyin, text(R.string.support_douyin), "eyubaobao777"),
            Code(codes.xhs, text(R.string.support_xhs), "11350972266"),
        )
        for ((i, code) in contacts.withIndex()) {
            val card = action(stage, codeTag(code), code.label + " · " + code.account,
                599 + 342 * i, 202, 329, 430) { openCode(code) }
            label(card, code.label, 12, 11, 305, 77, 43, true, center = true)
            codeImage(card, code, 40, 94, 249)
            label(card, code.account, 12, 345, 305, 64, 33, center = true, color = secondary)
        }
        val email = FrameLayout(context).apply { setBackgroundDrawable(plate()) }
        stage.put(email, 599, 665, 1014, 123)
        image(email, "support/mail.png", 121, 32, 75, 58)
        line(email, 237, 36, 2, 52)
        label(email, text(R.string.support_email), 260, 9, 130, 105, 44, true, center = true)
        label(email, "1227888560@qq.com", 420, 9, 549, 105, 43)
        returnLink()
    }

    private fun feedbackPage() {
        label(stage, text(R.string.support_feedback), 81, 169, 830, 120, 96, true)
        label(stage, text(R.string.support_intro), 83, 273, 837, 60, 37, color = secondary)
        line(stage, 83, 821, 835)
        returnLink()
        val steps = FrameLayout(context)
        stage.put(steps, 83, 364, 837, 438)
        feedbackSteps(steps, local = true)
        val card = FrameLayout(context).apply { setBackgroundDrawable(plate()) }
        stage.put(card, 983, 181, 634, 637)
        label(card, text(R.string.support_scan), 25, 15, 584, 94, 48, true, center = true)
        // The encoder omits its margin; the white surround supplies at least four QR modules.
        val image = square(card, 107, 124, 420, 52, text(R.string.support_scan))
        val caption = label(card, text(R.string.support_loading), 15, 548, 604, 71, 30, center = true, color = secondary)
        load({
            val address = runCatching(phone).getOrNull()?.takeIf { it.isNotBlank() }
            val target = address?.let { it + GithubFeedback.PHONE_PATH } ?: GithubFeedback.URL
            val bitmap = runCatching { qr(target) }.getOrNull()
            (address != null) to bitmap
        }) { (local, bitmap) ->
            image.display(bitmap)
            if (!local) feedbackSteps(steps, local = false)
            caption.text = if (local) text(R.string.support_step_network) else text(R.string.support_github_form)
            if (bitmap == null) {
                caption.visibility = View.GONE
                val retry = action(card, "retry", text(R.string.support_retry), 60, 532, 514, 85) { render() }
                label(retry, text(R.string.support_retry), 8, 0, 498, 85, 37, center = true)
                label(card, "github.com/Null9797/halo-tv/issues", 116, 270, 400, 90, 25, center = true, color = 0xFF182B43.toInt())
            }
        }
    }

    private fun feedbackSteps(parent: FrameLayout, local: Boolean) {
        parent.removeAllViews()
        if (local) {
            feedbackStep(parent, 1, R.string.support_step_scan, R.string.support_step_network)
            feedbackStep(parent, 2, R.string.support_step_copy, R.string.support_step_buttons)
        } else {
            feedbackStep(parent, 1, R.string.support_direct_title, R.string.support_direct_reason)
            feedbackStep(parent, 2, R.string.support_direct_device, R.string.support_direct_fields)
        }
        feedbackStep(parent, 3, R.string.support_step_send, if (local) R.string.support_step_details else R.string.support_direct_steps)
    }

    private fun feedbackStep(parent: FrameLayout, number: Int, title: Int, detail: Int) {
        val y = (number - 1) * 154
        val circle = FrameLayout(context).apply { setBackgroundDrawable(shape(0x44112544, 0xFF94DAFF.toInt(), 3, 43)) }
        parent.put(circle, 1, y + 16, 80, 80)
        label(circle, number.toString(), 0, 0, 80, 80, 44, true, center = true)
        label(parent, text(title), 115, y, 716, 61, 43, true)
        label(parent, text(detail), 115, y + 58, 722, 62, 31, lines = 2, color = secondary)
        if (number < 3) line(parent, 0, y + 132, 835, color = 0xFF395F86.toInt())
    }

    private fun zoomPage(code: Code) {
        val back = action(stage, "zoom-back", code.label, 526, 145, 620, 678, click = ::back)
        label(back, code.label, 24, 8, 572, 80, 46, true, center = true)
        codeImage(back, code, 60, 89, 500)
        val bottom = code.account.ifEmpty { text(R.string.support_voluntary) }
        label(back, bottom, 18, 588, 584, 81, 32, center = true)
    }
}
