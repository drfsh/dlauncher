package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import kotlin.math.max

enum class Glyph { APPS, INFO, MINUS, PENCIL, PHOTO, GEAR, SEARCH, MIC, CLEAR, ARROW }

class MenuAction(
    val title: String,
    val glyph: Glyph? = null,
    val mark: Mark? = null,
    val destructive: Boolean = false,
    /** Waits until the menu has gone back into its icon. */
    val late: Boolean = false,
    val run: () -> Unit,
)

/**
 * The picture of an app's shortcut the way iOS shows its quick actions: the drawing alone, in the colour of the
 * text and as large as the other marks. A picture that fills its frame, like a face, stays as it is, in a circle.
 */
class Mark(d: Drawable) {
    private val n = 96
    private val art = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    private val face: Boolean
    private val ink = android.graphics.Rect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val to = RectF()

    init {
        val c = Canvas(art)
        if (d is AdaptiveIconDrawable) paint(d.foreground, c, n / 4) else paint(d, c, 0)
        var full = 0
        var x0 = n
        var y0 = n
        var x1 = -1
        var y1 = -1
        val px = IntArray(n * n)
        art.getPixels(px, 0, n, 0, 0, n, n)
        for (i in px.indices) {
            if (Color.alpha(px[i]) < 100) continue
            full++
            x0 = minOf(x0, i % n)
            x1 = maxOf(x1, i % n)
            y0 = minOf(y0, i / n)
            y1 = maxOf(y1, i / n)
        }
        face = full > n * n * 0.45f || x1 < 0
        if (face) {
            art.eraseColor(0)
            if (d is AdaptiveIconDrawable) paint(d.background, c, n / 4)
            paint(if (d is AdaptiveIconDrawable) d.foreground else d, c, if (d is AdaptiveIconDrawable) n / 4 else 0)
        } else ink.set(x0, y0, x1 + 1, y1 + 1)
    }

    /** An adaptive picture is half as large again as what is seen of it. */
    private fun paint(d: Drawable?, c: Canvas, out: Int) {
        d ?: return
        d.setBounds(-out, -out, n + out, n + out)
        d.draw(c)
    }

    fun draw(c: Canvas, cx: Float, cy: Float, color: Int) {
        if (face) {
            val r = Ui.pt(10.5f)
            paint.shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                it.setLocalMatrix(Matrix().apply {
                    setScale(2f * r / n, 2f * r / n)
                    postTranslate(cx - r, cy - r)
                })
            }
            c.drawCircle(cx, cy, r, paint)
            return
        }
        val k = Ui.pt(18f) / max(ink.width(), ink.height())
        to.set(cx - ink.width() * k / 2f, cy - ink.height() * k / 2f, cx + ink.width() * k / 2f, cy + ink.height() * k / 2f)
        paint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        c.drawBitmap(art, ink, to, paint)
    }
}

/** SF Symbol stand-ins drawn with strokes (about 20 pt). */
object Glyphs {
    private val p = Path()
    private val line = Path()
    private val cut = Path()
    private val r = RectF()

    fun draw(c: Canvas, g: Glyph, cx: Float, cy: Float, s: Float, paint: Paint) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s * 0.085f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        val h = s / 2f
        when (g) {
            // the four of the menus, from a picture of them: 17.6, 17, 17 and 13.3 pt high
            Glyph.APPS -> {
                val u = s / 19f
                paint.strokeWidth = 1.3f * u
                r.set(cx - 4.65f * u, cy - 8.05f * u, cx + 4.65f * u, cy + 8.35f * u)
                c.drawRoundRect(r, 1.75f * u, 1.75f * u, paint)
                paint.style = Paint.Style.FILL
                fun dot(col: Int, y: Float) {
                    val x = cx + (col - 1) * 2.16f * u
                    r.set(x - 0.68f * u, cy + (y - 0.68f) * u, x + 0.68f * u, cy + (y + 0.68f) * u)
                    c.drawRoundRect(r, 0.2f * u, 0.2f * u, paint)
                }
                for (col in 0..2) {
                    dot(col, -5.33f)
                    dot(col, -3.12f)
                    if (col < 2) dot(col, -0.86f)
                    dot(col, 5.81f)
                }
            }
            Glyph.INFO -> {
                val u = s / 19f
                paint.strokeWidth = 1.3f * u
                c.drawCircle(cx, cy, 7.85f * u, paint)
                c.drawLine(cx, cy - 0.9f * u, cx, cy + 3.9f * u, paint)
                c.drawLine(cx - 1.5f * u, cy - 0.9f * u, cx, cy - 0.9f * u, paint)
                c.drawLine(cx - 1.7f * u, cy + 3.9f * u, cx + 1.7f * u, cy + 3.9f * u, paint)
                paint.style = Paint.Style.FILL
                c.drawCircle(cx - 0.1f * u, cy - 3.7f * u, 1f * u, paint)
            }
            Glyph.MINUS -> {
                val u = s / 19f
                paint.strokeWidth = 1.3f * u
                c.drawCircle(cx, cy, 7.85f * u, paint)
                paint.strokeWidth = 1.4f * u
                c.drawLine(cx - 3.4f * u, cy, cx + 3.4f * u, cy, paint)
            }
            Glyph.PENCIL -> {
                // along the pencil from its point (x) and across it (y)
                val u = s / 19f
                fun at(x: Float, y: Float, first: Boolean = false) {
                    val px = cx + (-6.6f + (x + y) * 0.7071f) * u
                    val py = cy + (6.95f - (x - y) * 0.7071f) * u
                    if (first) p.moveTo(px, py) else p.lineTo(px, py)
                }
                paint.style = Paint.Style.FILL
                p.reset()
                at(0.25f, -0.3f, true)
                at(2.9f, -1f)
                at(14.9f, -1f)
                at(14.9f, 1f)
                at(2.9f, 1f)
                at(0.25f, 0.3f)
                p.close()
                at(15.75f, -1f, true)
                at(17.3f, -1f)
                at(18.1f, -0.45f)
                at(18.1f, 0.45f)
                at(17.3f, 1f)
                at(15.75f, 1f)
                p.close()
                c.drawPath(p, paint)
            }
            Glyph.PHOTO -> {
                r.set(cx - h * 0.9f, cy - h * 0.7f, cx + h * 0.9f, cy + h * 0.7f)
                c.drawRoundRect(r, h * 0.18f, h * 0.18f, paint)
                p.reset()
                p.moveTo(cx - h * 0.9f, cy + h * 0.45f)
                p.lineTo(cx - h * 0.25f, cy - h * 0.1f)
                p.lineTo(cx + h * 0.2f, cy + h * 0.3f)
                p.lineTo(cx + h * 0.45f, cy + h * 0.1f)
                p.lineTo(cx + h * 0.9f, cy + h * 0.5f)
                c.drawPath(p, paint)
                c.drawCircle(cx + h * 0.42f, cy - h * 0.32f, s * 0.06f, paint)
            }
            Glyph.GEAR -> {
                c.drawCircle(cx, cy, h * 0.55f, paint)
                c.drawCircle(cx, cy, h * 0.2f, paint)
                for (i in 0 until 8) {
                    val a = Math.PI * i / 4
                    val x0 = cx + (h * 0.55f * Math.cos(a)).toFloat()
                    val y0 = cy + (h * 0.55f * Math.sin(a)).toFloat()
                    c.drawLine(x0, y0, cx + (h * 0.9f * Math.cos(a)).toFloat(), cy + (h * 0.9f * Math.sin(a)).toFloat(), paint)
                }
            }
            Glyph.SEARCH -> {
                c.drawCircle(cx - h * 0.15f, cy - h * 0.15f, h * 0.55f, paint)
                c.drawLine(cx + h * 0.25f, cy + h * 0.25f, cx + h * 0.8f, cy + h * 0.8f, paint)
            }
            // the three of Spotlight's page, from a picture of it: 18, 17 and 12.3 pt
            Glyph.MIC -> {
                val u = s / 18f
                paint.strokeWidth = 1.33f * u
                r.set(cx - 2.45f * u, cy - 8.35f * u, cx + 2.45f * u, cy + 2.35f * u)
                c.drawRoundRect(r, 2.45f * u, 2.45f * u, paint)
                p.reset()
                p.moveTo(cx - 5.45f * u, cy - 1.8f * u)
                p.lineTo(cx - 5.45f * u, cy - 0.45f * u)
                r.set(cx - 5.45f * u, cy - 5.9f * u, cx + 5.45f * u, cy + 5f * u)
                p.arcTo(r, 180f, -180f)
                p.lineTo(cx + 5.45f * u, cy - 1.8f * u)
                c.drawPath(p, paint)
                c.drawLine(cx, cy + 5f * u, cx, cy + 8.3f * u, paint)
                c.drawLine(cx - 3.8f * u, cy + 8.3f * u, cx + 3.8f * u, cy + 8.3f * u, paint)
            }
            Glyph.CLEAR -> {
                // the cross is a hole in the disc
                val u = s / 17f
                p.reset()
                p.addCircle(cx, cy, 8.5f * u, Path.Direction.CW)
                paint.strokeWidth = 1.25f * u
                line.reset()
                line.moveTo(cx - 3f * u, cy - 3f * u)
                line.lineTo(cx + 3f * u, cy + 3f * u)
                paint.getFillPath(line, cut)
                p.op(cut, Path.Op.DIFFERENCE)
                line.reset()
                line.moveTo(cx - 3f * u, cy + 3f * u)
                line.lineTo(cx + 3f * u, cy - 3f * u)
                paint.getFillPath(line, cut)
                p.op(cut, Path.Op.DIFFERENCE)
                paint.style = Paint.Style.FILL
                c.drawPath(p, paint)
            }
            Glyph.ARROW -> {
                paint.strokeWidth = s * 0.105f
                p.reset()
                p.moveTo(cx - h * 0.62f, cy - h * 0.89f)
                p.lineTo(cx + h * 0.89f, cy - h * 0.89f)
                p.lineTo(cx + h * 0.89f, cy + h * 0.62f)
                c.drawPath(p, paint)
                c.drawLine(cx + h * 0.89f, cy - h * 0.89f, cx - h * 0.89f, cy + h * 0.89f, paint)
            }
        }
    }
}

/** An icon whose menu opens: the menu comes out of it, and it stays above the shade, a little larger. */
class Held(
    /** Its place on the screen. */
    val at: RectF,
    /** How large it has grown under the finger. */
    val grown: Float = 1f,
    /** Draws the icon alone, at its place on the screen. */
    val picture: (Canvas) -> Unit,
    /** The one in its place is out of sight as long as the menu shows its own. */
    val away: (Boolean) -> Unit = {},
)

/**
 * The long-press menu of iOS 26, measured in SpringBoard: the screen behind it is only darkened, the icon stays bright at
 * 1.151 of its size, and 8 points from it lies a plate of glass, 250 points wide, that has come out of the icon: it starts
 * at the icon's size and .4 of its scale, nearly invisible, and its rows come out of a blur while it grows.
 */
object ContextMenu {
    private var current: MenuView? = null

    /** For an icon, or for something else at [anchor] (on the screen). */
    fun show(act: MainActivity, icon: Held?, anchor: RectF?, actions: List<MenuAction>) {
        current?.remove()
        val at = icon?.at ?: anchor ?: return
        val v = MenuView(act, icon, at, actions)
        current = v
        act.top.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        v.appear()
    }

    val showing get() = current != null

    fun dismissIfShowing(): Boolean {
        val v = current ?: return false
        v.dismiss()
        return true
    }

    /** The finger drags the icon away: the menu goes back without it. Says how large the icon was. */
    fun dismissForDrag(): Float {
        val v = current ?: return 1f
        return v.letGo()
    }

    private class MenuView(
        private val act: MainActivity,
        private var icon: Held?,
        private val from: RectF,
        actions: List<MenuAction>,
    ) : View(act) {
        private val m = act.home.m
        private val dark = Ui.isDark(act)
        private val rowH = Ui.pt(IosSpec.MENU_ROW_H)
        private val pad = Ui.pt(IosSpec.MENU_PAD)
        /** The open menu. */
        private val menu = RectF()
        /** The nearest to the icon is the first. */
        private val rows: List<MenuAction>
        private val pane: MenuPane? = if (Saver.deepGlass) paneFor() else null
        private val frost = Glass(this)
        private val plate = RectF()
        private val path = Path()
        private val silhouette = Path()
        private val tint = Paint().apply { color = IosSpec.MENU_BACKDROP }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { Letters.set(this, IosSpec.MENU_FONT) }
        private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = if (dark) 0xFFF5F7F8.toInt() else 0xFF07080A.toInt()
        private val red = if (dark) 0xFFFF5761.toInt() else 0xFFE92E35.toInt()
        private val press = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0x24FFFFFF else 0x1C000000 }
        private val list = RenderNode("rows")
        /** Out of an icon it starts small; a button becomes the menu itself. */
        private val small = if (icon != null) IosSpec.MENU_START else 1f
        private var pressed = -1
        private var gone = false
        private var then: (() -> Unit)? = null

        private fun spring(s: Pair<Float, Float>, from: Float) = Spring(from, s.first, s.second).apply {
            precision = 0.001f
            onUpdate = { moved() }
        }

        /** 0: in the icon, 1: open. */
        private val open = spring(IosSpec.MENU, 0f)
        private val size = spring(IosSpec.MENU, icon?.grown ?: 1f)
        private val fade = spring(IosSpec.MENU_FADE, 0f)
        private val veil = spring(IosSpec.MENU_DIM, 0f)

        init {
            val w = Ui.pt(IosSpec.MENU_W)
            val h = actions.size * rowH + 2 * pad
            val edge = Ui.pt(12f)
            val gap = Ui.pt(IosSpec.MENU_GAP)
            val big = RectF(from)
            if (icon != null) big.inset(-from.width() * (IosSpec.MENU_LIFT - 1f) / 2f, -from.height() * (IosSpec.MENU_LIFT - 1f) / 2f)
            // flush with the icon on the left, or on the right where there is no room
            val left = (if (big.left + w <= m.width - edge) big.left else big.right - w).coerceIn(edge, m.width - edge - w)
            val below = big.bottom + gap + h <= m.height - m.insetBottom - edge
            val above = !below && big.top - gap - h >= m.insetTop
            val top = when {
                below -> big.bottom + gap
                above -> big.top - gap - h
                else -> (m.height - m.insetBottom - edge - h).coerceAtLeast(m.insetTop.toFloat())
            }
            menu.set(left, top, left + w, top + h)
            rows = if (above) actions.reversed() else actions
            list.setPosition(0, 0, w.toInt() + 1, h.toInt() + 1)
            if (pane != null) room()
            write()
        }

        @TargetApi(33)
        private fun paneFor() = MenuPane(act.surroundings(), m.width, m.height, dark, IosSpec.MENU_BACKDROP)

        /** Its spring swings past the end a little: 1.5 % at this damping. */
        @TargetApi(33)
        private fun room() {
            val r = RectF(from)
            for (p in floatArrayOf(1f, 1.03f)) {
                place(p)
                r.union(plate)
            }
            w = 0f
            pane?.room(r, m.width, m.height)
        }

        /** Records the rows. */
        private fun write() {
            val c = list.beginRecording()
            rows.forEachIndexed { i, a ->
                val y = pad + i * rowH
                if (i == pressed) c.drawRoundRect(pad, y, menu.width() - pad, y + rowH, rowH / 2f, rowH / 2f, press)
                val color = if (a.destructive) red else ink
                val cy = y + rowH / 2f
                if (a.mark != null) a.mark.draw(c, Ui.pt(IosSpec.MENU_GLYPH_X), cy, color)
                else if (a.glyph != null) {
                    mark.color = color
                    Glyphs.draw(c, a.glyph, Ui.pt(IosSpec.MENU_GLYPH_X), cy, Ui.pt(19f), mark)
                }
                text.color = color
                val x = Ui.pt(IosSpec.MENU_TEXT_X)
                val label = TextUtils.ellipsize(a.title, text, menu.width() - x - Ui.pt(16f), TextUtils.TruncateAt.END)
                c.drawText(label, 0, label.length, x, cy + Ui.pt(6.05f), text)
            }
            list.endRecording()
        }

        fun appear() {
            icon?.away?.invoke(true)
            go(1f)
        }

        private fun go(to: Float) {
            fade.animateTo(to) { settled() }
            open.wait = IosSpec.MENU_FADE_LEAD_S
            size.wait = IosSpec.MENU_FADE_LEAD_S
            open.animateTo(to) { settled() }
            size.animateTo(if (to == 1f) IosSpec.MENU_LIFT else 1f) { settled() }
            veil.animateTo(to) { settled() }
        }

        /** Back into the icon; [after] runs when nothing is left of the menu but a little shade. */
        fun dismiss(after: (() -> Unit)? = null) {
            if (gone) return
            gone = true
            if (current === this) current = null
            then = after
            veil.set(IosSpec.MENU_DIM_OUT.first, IosSpec.MENU_DIM_OUT.second)
            go(0f)
        }

        fun letGo(): Float {
            val s = size.value
            putBack()
            dismiss()
            return s
        }

        /** The icon in its place shows itself again. */
        private fun putBack() {
            icon?.away?.invoke(false)
            icon = null
        }

        private fun settled() {
            if (gone && !open.isRunning && !size.isRunning && !fade.isRunning && !veil.isRunning) remove()
        }

        fun remove() {
            gone = true
            if (current === this) current = null
            (parent as? FrameLayout)?.removeView(this)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            if (current === this) current = null
            for (s in arrayOf(open, size, fade, veil)) s.halt()
            putBack()
            act.menuMoved(null)
            pane?.done()
            runThen()
        }

        private fun runThen() {
            val t = then ?: return
            then = null
            t()
        }

        private fun moved() {
            if (gone && then != null && open.value < 0.02f && size.value < 1.005f) {
                putBack()
                runThen()
            }
            invalidate()
            place()
            if (pane != null && parent != null) glass()
        }

        private var w = 0f
        private var h = 0f
        private var scale = 1f
        private var corner = 0f

        /** Where the plate is: its own size, how large that is drawn, and its middle. */
        private fun place(p: Float = open.value) {
            w = Ui.lerp(from.width(), menu.width(), p)
            h = Ui.lerp(from.height(), menu.height(), p)
            scale = Ui.lerp(small, 1f, p)
            corner = Ui.lerp(minOf(from.width(), from.height()) * IosSpec.ICON_CORNER, Ui.pt(IosSpec.MENU_CORNER), p)
            val x = Ui.lerp(from.centerX(), menu.centerX(), p)
            val y = Ui.lerp(from.centerY(), menu.centerY(), p)
            plate.set(x - w * scale / 2f, y - h * scale / 2f, x + w * scale / 2f, y + h * scale / 2f)
        }

        /** The plate can be seen a little even in the icon. */
        private val shown get() = Ui.lerp(0.02f, 1f, Ui.clamp01(fade.value))

        @TargetApi(33)
        private fun glass() {
            val k = Ui.ptScale
            pane!!.set(plate.centerX(), plate.centerY(), w / k, h / k, scale, corner / k, if (gone && !open.isRunning) 0f else shown, Ui.clamp01(veil.value))
            act.menuMoved(pane)
        }

        override fun onDraw(c: Canvas) {
            if (w == 0f) place()
            val q = Ui.clamp01(fade.value)
            if (pane == null) {
                // no shaders before Android 13: a shade and a frosted plate
                tint.alpha = (Color.alpha(IosSpec.MENU_BACKDROP) * Ui.clamp01(veil.value)).toInt()
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tint)
                Ui.continuous(plate, corner * scale, path)
                frost.draw(c, path, plate, if (dark) 0xD01C1F26.toInt() else 0xC8F2F5F8.toInt(), q, 0.6f * q, corner * scale)
            }
            if (!gone || open.isRunning) {
                c.save()
                c.translate(plate.centerX(), plate.centerY())
                c.scale(scale, scale)
                Ui.continuous(-w / 2f, -h / 2f, w, h, corner, path)
                c.clipPath(path)
                rows(c, q)
                c.restore()
            }
            val i = icon ?: return
            c.save()
            c.scale(size.value, size.value, from.centerX(), from.centerY())
            if (q > 0.01f) {
                Ui.squircle(from.left, from.top, from.width(), silhouette)
                c.save()
                c.clipOutPath(silhouette)
                LiftShade.draw(c, from, IosSpec.MENU_LIFT_SHADE * q)
                c.restore()
            }
            i.picture(c)
            c.restore()
        }

        /** The rows, filling the plate; the fainter, the more blurred. */
        private fun rows(c: Canvas, alpha: Float) {
            if (alpha <= 0.004f || !c.isHardwareAccelerated) return
            val k = max(w / menu.width(), h / menu.height())
            val r = (Ui.pt(IosSpec.MENU_SOFT * (1f - alpha)) - 0.5f) / 0.57735f
            list.setRenderEffect(if (r < 0.5f || Saver.noBlur) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL))
            list.alpha = alpha
            c.save()
            c.scale(k, k)
            c.translate(-menu.width() / 2f, -menu.height() / 2f)
            c.drawRenderNode(list)
            c.restore()
        }

        private fun rowAt(x: Float, y: Float): Int {
            if (!menu.contains(x, y)) return -1
            val i = ((y - menu.top - pad) / rowH).let { if (it < 0f) -1 else it.toInt() }
            return if (i in rows.indices) i else -1
        }

        private fun press(i: Int) {
            if (i == pressed) return
            pressed = i
            write()
            invalidate()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (gone) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> press(rowAt(e.x, e.y))
                MotionEvent.ACTION_MOVE -> {
                    val i = rowAt(e.x, e.y)
                    if (i >= 0 && i != pressed) Ui.tick(this)
                    press(i)
                }
                MotionEvent.ACTION_UP -> {
                    val a = rows.getOrNull(rowAt(e.x, e.y))
                    press(-1)
                    // between the rows nothing happens, as on the iPhone
                    if (a == null && menu.contains(e.x, e.y)) return true
                    if (a != null && a.late) dismiss(a.run)
                    else {
                        dismiss()
                        a?.run?.invoke()
                    }
                }
                MotionEvent.ACTION_CANCEL -> press(-1)
            }
            return true
        }
    }
}
