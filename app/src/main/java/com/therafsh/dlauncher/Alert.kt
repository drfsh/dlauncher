package com.therafsh.dlauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import kotlin.math.ceil

class AlertAction(val title: String, val style: Style = Style.DEFAULT, val run: () -> Unit) {
    enum class Style { DEFAULT, CANCEL, DESTRUCTIVE }
}

/**
 * An alert of iOS 26, measured in SpringBoard's "Remove App": a card of the menu's glass, 320 points wide, with its text
 * on the left and the actions as capsules below it. It comes in from 1.2 of its size and goes by fading.
 */
object Alert {
    private var current: AlertView? = null
    val showing get() = current != null

    fun show(act: MainActivity, title: String, message: String?, actions: List<AlertAction>) {
        current?.dismiss(null)
        val v = AlertView(act, title, message, actions)
        current = v
        act.front.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        v.appear()
    }

    fun dismissIfShowing(): Boolean {
        val v = current ?: return false
        v.dismiss(null)
        return true
    }

    private class AlertView(
        private val act: MainActivity,
        title: String,
        message: String?,
        private val actions: List<AlertAction>,
    ) : View(act) {
        private val m = act.home.m
        private val dark = Ui.isDark(act)
        private val veil = if (dark) IosSpec.ALERT_DIM_DARK else IosSpec.ALERT_DIM
        private val fg = if (dark) Color.WHITE else Color.BLACK
        private val red = if (dark) 0xFFFF5761.toInt() else 0xFFE92E35.toInt()
        private val w = Ui.pt(IosSpec.ALERT_W).coerceAtMost(m.width - Ui.pt(40f))
        private val textX = Ui.pt(IosSpec.ALERT_TEXT_X)
        private val pad = Ui.pt(IosSpec.ALERT_PAD)
        private val buttonH = Ui.pt(IosSpec.ALERT_BUTTON_H)
        private val gap = Ui.pt(IosSpec.ALERT_BUTTON_GAP)
        private val buttonText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            Letters.set(this, 17f, Letters.MEDIUM)
            textAlign = Paint.Align.CENTER
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val name: StaticLayout
        private val words: StaticLayout?
        private val wordsY: Float
        private val buttonsY: Float
        /** The card when it is open. */
        private val card = RectF()
        private val button = RectF()
        private val plate = RectF()
        private val path = Path()
        private val pane: MenuPane? = if (Saver.deepGlass) MenuPane(act.surroundings(), m.width, m.height, dark, veil) else null
        private val frost = Glass(this)
        private val tint = Paint().apply { color = veil }
        private var pressed = -1
        private var gone = false

        private val show = Spring(0f, IosSpec.ALERT.first, IosSpec.ALERT.second).apply {
            precision = 0.001f
            onUpdate = { moved() }
        }
        private val give = Spring(1f, 1f, 0.2f).apply {
            precision = 0.0003f
            onUpdate = { moved() }
        }

        init {
            val room = ceil(w - 2 * textX).toInt()
            name = lines(title, 17f, Letters.SEMIBOLD, 20.33f, 1f, room)
            words = message?.let { lines(it, 15f, Letters.REGULAR, 20f, if (dark) 0.6f else 0.55f, room) }
            wordsY = Ui.pt(29f + 20.33f * name.lineCount)
            // below the text; 92 points down with a title of one line and a message of two
            val head = if (words == null) wordsY - Ui.pt(2.7f) else wordsY + Ui.pt(2.7f + 20f * words.lineCount)
            buttonsY = head + pad
            val h = buttonsY + actions.size * buttonH + (actions.size - 1) * gap + pad
            val left = (m.width - w) / 2f
            val top = (m.insetTop + m.height - m.insetBottom - h) / 2f
            card.set(left, top, left + w, top + h)
            // it comes from a larger size
            pane?.room(RectF(card).apply { inset(-w * (IosSpec.ALERT_FROM - 1f) / 2f, -h * (IosSpec.ALERT_FROM - 1f) / 2f) }, m.width, m.height)
        }

        /** Text whose lines are [pitch] points apart. */
        private fun lines(s: String, size: Float, weight: Int, pitch: Float, alpha: Float, room: Int): StaticLayout {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                Letters.set(this, size, weight)
                color = Ui.withAlpha(fg, alpha)
            }
            val f = p.fontMetrics
            return StaticLayout.Builder.obtain(s, 0, s.length, p, room).setIncludePad(false)
                .setLineSpacing(Ui.pt(pitch) - (f.descent - f.ascent), 1f).build()
        }

        fun appear() {
            show.animateTo(1f)
        }

        fun dismiss(action: AlertAction?) {
            if (gone) return
            gone = true
            if (current === this) current = null
            show.animateTo(0f) { (parent as? FrameLayout)?.removeView(this) }
            action?.run?.invoke()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            if (current === this) current = null
            show.halt()
            give.halt()
            act.alertMoved(null)
            pane?.done()
        }

        private val scale get() = give.value * if (gone) 1f else Ui.lerp(IosSpec.ALERT_FROM, 1f, show.value)

        private fun moved() {
            invalidate()
            if (pane == null || parent == null) return
            val k = Ui.ptScale
            val a = Ui.clamp01(show.value)
            pane.set(card.centerX(), card.centerY(), w / k, card.height() / k, scale, IosSpec.ALERT_CORNER, a, a)
            act.alertMoved(pane)
        }

        private fun place(i: Int, out: RectF) {
            val top = card.top + buttonsY + i * (buttonH + gap)
            out.set(card.left + pad, top, card.right - pad, top + buttonH)
        }

        override fun onDraw(c: Canvas) {
            val a = Ui.clamp01(show.value)
            val s = scale
            if (pane == null) {
                tint.alpha = (Color.alpha(veil) * a).toInt()
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tint)
                plate.set(card)
                plate.inset(-w * (s - 1f) / 2f, -card.height() * (s - 1f) / 2f)
                Ui.continuous(plate, Ui.pt(IosSpec.ALERT_CORNER) * s, path)
                frost.draw(c, path, plate, if (dark) 0xD01C1F26.toInt() else 0xC8F2F5F8.toInt(), a, 0.6f * a, Ui.pt(IosSpec.ALERT_CORNER) * s)
            }
            c.saveLayerAlpha(null, (255 * a).toInt())
            c.scale(s, s, card.centerX(), card.centerY())
            c.save()
            c.translate(card.left + textX, card.top + Ui.pt(22f))
            name.draw(c)
            c.translate(0f, wordsY - Ui.pt(22f))
            words?.draw(c)
            c.restore()
            actions.forEachIndexed { i, action ->
                place(i, button)
                val strong = if (i == pressed) 0.5f else 1f
                fill.color = Ui.withAlpha(fg, (if (dark) 0.11f else 0.12f) * strong)
                c.drawRoundRect(button, buttonH / 2f, buttonH / 2f, fill)
                buttonText.color = if (action.style == AlertAction.Style.DESTRUCTIVE) red else fg
                c.drawText(action.title, button.centerX(), button.top + Ui.pt(30.1f), buttonText)
            }
            c.restore()
        }

        private fun hit(x: Float, y: Float): Int {
            for (i in actions.indices) {
                place(i, button)
                if (button.contains(x, y)) return i
            }
            return -1
        }

        private fun press(i: Int) {
            if (i == pressed) return
            pressed = i
            invalidate()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (gone) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    press(hit(e.x, e.y))
                    if (card.contains(e.x, e.y)) give.animateTo(IosSpec.ALERT_PRESSED)
                }
                MotionEvent.ACTION_MOVE -> press(hit(e.x, e.y))
                MotionEvent.ACTION_UP -> {
                    val i = hit(e.x, e.y)
                    press(-1)
                    give.animateTo(1f)
                    if (i >= 0) dismiss(actions[i])
                }
                MotionEvent.ACTION_CANCEL -> {
                    press(-1)
                    give.animateTo(1f)
                }
            }
            return true
        }
    }
}
