package app.orchard.tv.lite

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Static pastel cards and the same D-pad grid navigation as the rest of Lite. */
internal class LiteQuizSheet(
    context: Context,
    private val parent: () -> Unit,
    private val finish: (Int) -> Unit,
) : Sheet(context, {}) {
    private val main = card(0xFFF8F5FD.toInt())
    private val help = card(0xFFF5EFFC.toInt())
    private var questions = Kids.questions()
    private var index = 0
    private var correct = 0
    private var reward = 0
    private var finished = false
    private var inputEnabled = true
    private val chosen = mutableSetOf<Int>()
    private val ink = 0xFF34274F.toInt()

    init {
        setBackgroundColor(0xFFE8DDF7.toInt())
        val layout = LinearLayout(context)
        addView(layout, FrameLayout.LayoutParams(Ui.pxi(872f), Ui.pxi(414f), Gravity.CENTER).apply {
            bottomMargin = Ui.pxi(22f)
        })
        layout.addView(main, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 2.05f))
        layout.addView(help, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
            leftMargin = Ui.pxi(14f)
        })
        addView(label(context.getString(R.string.quiz_remote_hint), 17f), FrameLayout.LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = Ui.pxi(18f) })
        render()
    }

    private fun card(color: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.pxi(20f), Ui.pxi(20f), Ui.pxi(20f), Ui.pxi(18f))
        @Suppress("DEPRECATION")
        setBackgroundDrawable(GradientDrawable().apply { setColor(color); cornerRadius = Ui.px(26f) })
    }

    private fun label(text: String, size: Float, weight: Int = 500) =
        context.label(text, size, weight, ink).apply {
            setSingleLine(false); setHorizontallyScrolling(false); maxLines = 3; ellipsize = null
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

    private fun action(text: String, block: () -> Unit) =
        QuizButton(context, text, 0xFF6555A3.toInt(), 0xFFFFFFFF.toInt()) { false }.apply { action = block }

    private fun render(focus: Pair<Int, Int> = 0 to 0) {
        clearRows()
        main.removeAllViews()
        help.removeAllViews()
        main.addView(label(context.getString(R.string.quiz_title), 26f, 700))
        main.addView(label(context.getString(R.string.quiz_position, (index + 1).coerceAtMost(5), 5), 14f))
        val progress = LinearLayout(context)
        repeat(5) { step ->
            progress.addView(android.view.View(context).apply {
                @Suppress("DEPRECATION")
                setBackgroundDrawable(GradientDrawable().apply {
                    setColor(if (step <= index) 0xFF7868BA.toInt() else 0xFFD6CCE9.toInt())
                    cornerRadius = Ui.px(4f)
                })
            }, LinearLayout.LayoutParams(0, Ui.pxi(6f), 1f).apply { rightMargin = Ui.pxi(4f) })
        }
        main.addView(progress, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = Ui.pxi(10f); bottomMargin = Ui.pxi(10f)
        })
        main.addView(label(context.getString(R.string.quiz_goal), 15f))
        val parentButton = action(context.getString(R.string.kids_parent), parent)
        help.addView(label("✦", 50f, 700))
        help.addView(label(context.getString(R.string.quiz_rest_title), 23f, 700))
        help.addView(label(context.getString(R.string.quiz_rest_message), 16f).apply { maxLines = 10 },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.pxi(10f) })
        help.addView(android.view.View(context), LinearLayout.LayoutParams(1, 0, 1f))
        help.addView(parentButton, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.pxi(47f)))
        val question = questions.getOrNull(index)
        val options = mutableListOf<QuizButton>()
        lateinit var next: QuizButton
        if (question == null) {
            main.addView(label(context.getString(R.string.quiz_score, correct, 5), 31f, 700))
            main.addView(label(context.getString(if (correct >= 4) R.string.quiz_pass else R.string.quiz_retry), 19f))
        } else {
            main.addView(label(question.prompt, 25f, 700))
            main.addView(label(context.getString(if (question.answers.size > 1) R.string.quiz_pick_multiple else R.string.quiz_pick_one), 14f))
            val colors = intArrayOf(0xFFFFBBC5.toInt(), 0xFFFFDF95.toInt(), 0xFFB8EDDA.toInt(), 0xFFB9DFFD.toInt())
            question.choices.indices.chunked(2).forEach { indices ->
                val line = LinearLayout(context)
                val buttons = indices.map { n ->
                    QuizButton(context, "${'A' + n}   ${question.choices[n]}", colors[n], ink, wrapAnswer = true) { n in chosen }.apply {
                        contentDescription = question.choices[n]
                        action = {
                            if (question.answers.size == 1) { chosen.clear(); chosen += n }
                            else if (!chosen.remove(n)) chosen += n
                            // Selection never rebuilds the page or its remote focus graph.
                            options.forEach { it.invalidate() }
                            next.text = context.getString(if (chosen.isEmpty()) R.string.quiz_pick_before_submit else R.string.quiz_submit)
                        }
                        options += this
                        line.addView(this, LinearLayout.LayoutParams(0, Ui.pxi(49f), 1f).apply {
                            topMargin = Ui.pxi(6f)
                            if (n % 2 == 1) leftMargin = Ui.pxi(8f)
                        })
                    }
                }
                main.addView(line)
                row(*buttons.toTypedArray())
            }
        }
        main.addView(android.view.View(context), LinearLayout.LayoutParams(1, 0, 1f))
        next = action(context.getString(when {
            question == null && correct >= 4 -> R.string.quiz_continue
            question == null -> R.string.quiz_again
            chosen.isEmpty() -> R.string.quiz_pick_before_submit
            else -> R.string.quiz_submit
        })) {
            if (question == null) {
                if (correct >= 4) {
                    if (!finished) { finished = true; finish(reward) }
                }
                else { questions = Kids.questions(); index = 0; correct = 0; reward = 0; render() }
            } else if (chosen.isNotEmpty()) {
                if (chosen == question.answers) { correct++; reward += question.difficulty }
                chosen.clear()
                index++
                render()
            }
        }
        main.addView(next, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Ui.pxi(47f)).apply { topMargin = Ui.pxi(8f) })
        row(next, parentButton)
        focusFirst(focus.first, focus.second)
    }

    fun setInteractionEnabled(enabled: Boolean) {
        if (inputEnabled == enabled) return
        inputEnabled = enabled
        // focusFirst also cancels any press that began before a modal covered the quiz.
        focusFirst(position.first, position.second)
        focused?.focusedLook = enabled
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean = if (!inputEnabled) true else super.dispatchTouchEvent(e)

    override fun onKey(e: KeyEvent) = when {
        !inputEnabled -> false
        e.keyCode == KeyEvent.KEYCODE_BACK -> true
        else -> super.onKey(e)
    }
}

private class QuizButton(
    context: Context, text: String, private val color: Int, private val ink: Int,
    private val wrapAnswer: Boolean = false, private val selected: () -> Boolean,
) : Control(context) {
    override val focusScale = 1f
    var text: String = text
        set(value) { field = value; invalidate() }
    private val label = android.text.TextPaint(Ui.text(18f, 700, ink))
    private var wrapped: StaticLayout? = null
    private var wrapHeight = -1

    // A parent can enter an 18-character answer. Build the two-line layout only when the label
    // would otherwise be cut off, and reuse it across focus redraws on older TVs.
    @Suppress("DEPRECATION")
    private fun drawWrapped(canvas: Canvas, display: String, available: Int) {
        var layout = wrapped
        if (layout == null || layout.text != display || layout.width != available || wrapHeight != height) {
            val paint = TextPaint(label)
            var size = 18
            do {
                paint.textSize = Ui.px(size.toFloat())
                layout = StaticLayout(display, paint, available, Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
                size--
            } while (size >= 12 && (layout.lineCount > 2 || layout.height > height - Ui.pxi(3f)))
            wrapped = layout
            wrapHeight = height
        }
        val textLayout = layout ?: return
        textLayout.paint.color = label.color
        val previous = canvas.save()
        canvas.translate((width - available) / 2f, (height - textLayout.height) / 2f)
        textLayout.draw(canvas)
        canvas.restoreToCount(previous)
    }

    override fun onDraw(canvas: Canvas) {
        val radius = Ui.px(14f)
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        bg.color = if (focusedLook) 0xFFFFE6A6.toInt() else color
        canvas.drawRoundRect(rect, radius, radius, bg)
        if (focusedLook || selected()) {
            bg.color = 0xFF423473.toInt()
            bg.style = android.graphics.Paint.Style.STROKE
            bg.strokeWidth = Ui.px(if (focusedLook) 4f else 2f)
            rect.inset(bg.strokeWidth / 2f, bg.strokeWidth / 2f)
            canvas.drawRoundRect(rect, radius, radius, bg)
            bg.style = android.graphics.Paint.Style.FILL
        }
        label.color = if (focusedLook) 0xFF30234F.toInt() else ink
        val display = if (selected()) "✓" + text.drop(1) else text
        val available = (width - Ui.pxi(14f)).coerceAtLeast(1)
        if (wrapAnswer && label.measureText(display) > available) {
            drawWrapped(canvas, display, available)
            return
        }
        val fitted = android.text.TextUtils.ellipsize(display, label, available.toFloat(), android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(fitted, (width - label.measureText(fitted)) / 2f, baseline(label, height / 2f), label)
    }
}
