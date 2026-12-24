package com.therafsh.dlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** The dock: a liquid-glass platter (inset 17 pt, corner 39 pt continuous) with up to four icons. */
class Dock(c: Context, private val m: Metrics) : FrameLayout(c) {
    private val glass = Glass(this, GlassLook.DOCK)
    private val path = Path()
    private val rect = RectF()

    init {
        clipChildren = false
        clipToPadding = false
        setWillNotDraw(false)
    }

    /** Dock-relative position of the IconView for slot [i] of [n]. */
    fun slotX(i: Int, n: Int) = m.dockX(i, n)
    fun slotY() = m.dockY() - m.dockTop

    override fun onDraw(canvas: Canvas) {
        rect.set(m.dockLeft, 0f, m.dockRight, m.dockBottom - m.dockTop)
        Ui.continuous(rect, m.dockCorner, path)
        glass.draw(canvas, path, rect, radius = m.dockCorner)
    }
}

/**
 * The iOS 26 "Search" capsule above the dock. While the pages move or icons are being edited it shows page dots
 * instead, in the same glass; the word comes back some time after the pages have stopped.
 */
class PageIndicator(c: Context, private val m: Metrics) : FrameLayout(c) {
    var onSearch: (() -> Unit)? = null
    var onPageTap: ((Int) -> Unit)? = null

    var pages = 1
        set(v) {
            field = v.coerceAtLeast(1)
            invalidate()
        }
    var pageF = 0f
        set(v) {
            field = v
            val at = v.roundToInt()
            if (at != current) {
                left = current
                current = at
                leaving.snap(1f)
                leaving.start(0f, IosSpec.DOT_FADE_MS, Ease.OUT)
            }
            invalidate()
        }
    var forceDots = false
        set(v) {
            field = v
            removeCallbacks(later)
            if (v) update() else postDelayed(later, Motion.ms(IosSpec.PILL_AFTER_EDIT_MS))
        }

    private var scrolling = false
    /** The dot of this page is white at once, the one of the page before turns grey in a quarter of a second. */
    private var current = 0
    private var left = -1
    private val leaving = Tween { invalidate() }

    /** Dots instead of the word: which way it goes, since when, and what was to be seen then. */
    private var dots = false
    private var clock = 9f
    private var word0 = 1f
    private var dots0 = 0f
    private val ticker: (Float) -> Unit = { dt ->
        clock += dt
        invalidate()
        if (clock > 1f) halt()
    }

    private val glass = Glass(this, GlassLook.PILL)
    private val path = Path()
    private val rect = RectF()
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        Letters.set(this, IosSpec.PILL_FONT, Letters.MEDIUM)
    }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = Ui.pt(1.35f)
    }
    private val later = Runnable { update() }

    init {
        setWillNotDraw(false)
        clipChildren = false
    }

    fun setScrolling(s: Boolean) {
        scrolling = s
        removeCallbacks(later)
        if (s) update() else postDelayed(later, Motion.ms(IosSpec.PILL_AFTER_SCROLL_MS))
    }

    /** What is there goes in a twelfth of a second, then comes the other: the dots soon, the word more and more slowly. */
    private fun word() = if (dots) word0 * (1f - Ui.clamp01(clock / IosSpec.PILL_OUT_S))
        else word0 + (1f - word0) * (1f - exp(-IosSpec.PILL_WORD_RATE * max(0f, clock - IosSpec.PILL_OUT_S)))

    private fun marks() = if (dots) dots0 + (1f - dots0) * Ease.OUT.at(Ui.clamp01((clock - IosSpec.PILL_OUT_S) / IosSpec.PILL_DOTS_S))
        else dots0 * (1f - Ui.clamp01(clock / IosSpec.PILL_OUT_S))

    private fun update() {
        val on = forceDots || scrolling
        if (on == dots) return
        val w = word()
        val d = marks()
        word0 = w
        dots0 = d
        dots = on
        clock = 0f
        Motion.addTicker(ticker)
        invalidate()
    }

    private fun halt() {
        Motion.removeTicker(ticker)
        clock = 9f
        word0 = if (dots) 0f else 1f
        dots0 = 1f - word0
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(later)
        leaving.stop()
        halt()
    }

    private fun pillRect(out: RectF) {
        val d = Ui.pt(IosSpec.DOT_PITCH) * (pages - 1) + Ui.pt(50f)
        val w = Ui.lerp(Ui.pt(IosSpec.PILL_W), max(Ui.pt(IosSpec.PILL_W), d), marks())
        val h = Ui.pt(IosSpec.PILL_H)
        out.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        pillRect(rect)
        path.reset()
        path.addRoundRect(rect, rect.height() / 2f, rect.height() / 2f, Path.Direction.CW)
        glass.draw(canvas, path, rect)
        val a = word()
        if (a > 0f) small(canvas, a) { drawLabel(canvas, (width - Ui.pt(IosSpec.PILL_W)) / 2f, rect.centerY(), a) }
        val b = marks()
        if (b > 0f) small(canvas, b) {
            val r = Ui.pt(IosSpec.DOT) / 2f
            val pitch = Ui.pt(IosSpec.DOT_PITCH)
            var x = (width - (pages - 1) * pitch) / 2f
            for (i in 0 until pages) {
                val on = if (i == current) 1f else if (i == left) leaving.value else 0f
                dot.alpha = (255 * b * Ui.lerp(IosSpec.DOT_ALPHA, 1f, on)).toInt()
                canvas.drawCircle(x, rect.centerY(), r, dot)
                x += pitch
            }
        }
    }

    /** Word and dots are a fiftieth smaller while they are not there. */
    private inline fun small(c: Canvas, a: Float, draw: () -> Unit) {
        val s = Ui.lerp(0.98f, 1f, a)
        c.save()
        c.scale(s, s, rect.centerX(), rect.centerY())
        draw()
        c.restore()
    }

    /** "Search" and its magnifier in a pill that starts at [left]; Spotlight draws them too while the pill grows. */
    fun drawLabel(canvas: Canvas, left: Float, cy: Float, alpha: Float) {
        if (alpha <= 0f) return
        // measured: the ring's middle 16.2 pt from the left and 1.1 above the middle, 7.3 pt across, the handle ends 5.2 pt away
        val gx = left + Ui.pt(16.2f)
        val gy = cy - Ui.pt(1.1f)
        val r = Ui.pt(3f)
        glyph.alpha = (255 * alpha * IosSpec.PILL_TEXT_ALPHA).toInt()
        canvas.drawCircle(gx, gy, r, glyph)
        glyph.strokeWidth = Ui.pt(1.75f)
        canvas.drawLine(gx + r * 0.85f, gy + r * 0.85f, gx + Ui.pt(4.5f), gy + Ui.pt(4.5f), glyph)
        glyph.strokeWidth = Ui.pt(1.35f)
        text.alpha = (255 * alpha * IosSpec.PILL_TEXT_ALPHA).toInt()
        canvas.drawText("Search", left + Ui.pt(26f), cy - (text.ascent() + text.descent()) / 2f, text)
    }

    private var downIn = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        pillRect(rect)
        rect.inset(-Ui.pt(8f), -Ui.pt(8f))
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downIn = rect.contains(e.x, e.y)
                return downIn
            }
            MotionEvent.ACTION_UP -> {
                if (downIn && rect.contains(e.x, e.y)) {
                    if (!dots) onSearch?.invoke()
                    else {
                        onPageTap?.invoke(if (e.x < width / 2f) current - 1 else current + 1)
                    }
                }
                downIn = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> downIn = false
        }
        return downIn
    }
}

/** Glass capsule button ("Edit", "Done"): 66 × 28 pt in the status bar row of edit mode. */
class GlassButton(c: Context, private val label: String) : FrameLayout(c) {
    var onClick: (() -> Unit)? = null
    private val glass = Glass(this, GlassLook.BUTTON)
    private val path = Path()
    private val rect = RectF()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        Letters.set(this, 15.3f, Letters.SEMIBOLD)
        textAlign = Paint.Align.CENTER
    }
    private var pressed = false

    init {
        setWillNotDraw(false)
        layoutParams = LayoutParams(Ui.pt(IosSpec.EDIT_BUTTON_W).toInt(), Ui.pt(IosSpec.EDIT_BUTTON_H).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        path.reset()
        path.addRoundRect(rect, rect.height() / 2f, rect.height() / 2f, Path.Direction.CW)
        glass.draw(canvas, path, rect, if (pressed) 0x33FFFFFF else 0)
        canvas.drawText(label, rect.centerX(), rect.centerY() - (text.ascent() + text.descent()) / 2f, text)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = true; invalidate() }
            MotionEvent.ACTION_UP -> {
                pressed = false
                invalidate()
                if (e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat()) onClick?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = false; invalidate() }
        }
        return true
    }
}
