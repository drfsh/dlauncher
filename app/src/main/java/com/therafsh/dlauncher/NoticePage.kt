package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.VelocityTracker
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Notification Center: a sheet of clear glass that comes down with the finger, the lock screen's clock and the
 * notifications on it. The numbers are SpringBoard's own, or come from films of iOS 26.5; points and seconds.
 */
@TargetApi(33)
class NoticePage(private val bar: TopBar, private val host: Curtain) : Sheet {
    private val pt = bar.pt
    private val w = bar.w.toFloat()
    private val h = bar.h.toFloat()
    private val high = bar.high

    /** The lower edge of the sheet. */
    private val edge = Spr(0.0)
    /** How far the screen behind the glass has given way to the wallpaper. */
    private val wall = Spr(0.0).tune(1.0, 0.5)
    /** How much of the shadow under it is there: it goes as soon as the sheet does. */
    private val dim = Spr(1.0).tune(1.0, 0.345)
    /** The signs of the status bar: they come when it is open, and go up with it. */
    private val signs = Spr(0.0).tune(1.0, 0.3)
    private var held = false
    private var closing = false
    /** It has been open: on its way back there is only the wallpaper in it. */
    private var opened = false
    private var time = 0.0
    override var gone = false
        private set

    private inner class Row(var n: Notice) {
        val x = Spr(0.0).tune(0.9, 0.35)
        val y = Spr(0.0).tune(0.9, 0.4)
        val seen = Spr(0.0).tune(1.0, 0.3)
        var tall = 0f
        var title = Words("", 15f, Letters.SEMIBOLD, 1f)
        var text: Words? = null
        var ago = Words("", 13f, Letters.REGULAR, 1f)
        var leaving = false

        init { set(n) }

        fun set(q: Notice) {
            n = q
            ago = Words(TopBar.ago(bar.s, q.time), 13f, Letters.REGULAR, 90 * pt)
            title = Words(q.title, 15f, Letters.SEMIBOLD, (RIGHT - TEXT) * pt - ago.wide - 8 * pt)
            text = if (q.text.isEmpty()) null else Words(q.text, 15f, Letters.REGULAR, (RIGHT - TEXT) * pt, 2, step = 18 * pt)
            tall = 41.5f + 18f * (text?.lines ?: 0)
        }
    }

    private val rows = ArrayList<Row>()
    /** The way the list is scrolled up. */
    private val roll = Spr(0.0)
    private var most = 0f

    private var day = Words("", 22f, Letters.SEMIBOLD, 1f)
    private var hour = ""
    private val digits = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rim = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val face = Path()
    private var hint: Words? = null

    /** The wallpaper, and a little blurred for the glass on it. */
    private var paper: Pic? = null
    private var mist: Pic? = null
    private var of: Bitmap? = null

    override fun begin() {
        gone = false
        closing = false
        held = true
        opened = false
        time = 0.0
        edge.snap(0.0)
        wall.snap(0.0)
        dim.snap(1.0)
        roll.snap(0.0)
        signs.snap(0.0)
        val now = Date()
        val l = Locale.getDefault()
        day = Words(android.icu.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(l, "EEEMMMd"), l).format(now), 22f, Letters.SEMIBOLD, w - 40 * pt)
        hour = android.icu.text.SimpleDateFormat(if (DateFormat.is24HourFormat(bar.s)) "HH:mm" else "h:mm", l).format(now)
        for (p in listOf(digits, rim)) {
            Letters.set(p, DIGITS, Letters.SEMIBOLD)
            p.textScaleX = 0.86f
            p.textAlign = Paint.Align.CENTER
        }
        rim.style = Paint.Style.STROKE
        rim.strokeWidth = 0.7f * pt
        // the strokes of a digit overlap in the font: as one shape it has no lines inside
        val strokes = Path()
        digits.getTextPath(hour, 0, hour.length, w / 2, 206f * pt, strokes)
        face.reset()
        face.op(strokes, Path.Op.UNION)
        rows.clear()
        list(false)
        val b = bar.s.wallpaper
        if (b !== of) {
            of = b
            paper = b?.let { Pic(it, bar.w, bar.h) }
            mist = null
            val p = paper
            if (p != null) bar.s.work.post {
                val q = Behind(null, p).soft(bar.w, bar.h, 2.2f, 4)
                host.post { if (of === b) { mist = q; host.invalidateAll() } }
            }
        }
    }

    override fun changed() = list(true)

    /** Puts the notifications in their places, new ones too. */
    private fun list(move: Boolean) {
        val now = Notices.list
        for (q in rows) if (!q.leaving && now.none { it.key == q.n.key }) {
            q.leaving = true
            q.seen.aim(0.0)
        }
        for (n in now) {
            val old = rows.firstOrNull { it.n.key == n.key && !it.leaving }
            if (old != null) {
                if (old.n !== n) old.set(n)
            } else rows.add(Row(n).also {
                it.y.snap(Double.NaN)
                it.seen.snap(if (move) 0.0 else 1.0)
                it.seen.aim(1.0)
            })
            if (n.icon == null) bar.icon(n)
        }
        hint = if (Notices.service == null) Words("Turn on notification access for dLauncher to see your notifications here.", 15f, Letters.REGULAR, 300 * pt, 3, step = 19 * pt) else null
        val stay = rows.filter { !it.leaving }.sortedBy { q -> now.indexOfFirst { it.key == q.n.key } }
        val sum = stay.sumOf { (it.tall + GAP).toDouble() }.toFloat() - GAP
        val room = high - BOTTOM
        var y = max(FIRST, room - sum)
        most = max(0f, y + sum - room)
        for (q in stay) {
            if (q.y.x.isNaN()) q.y.snap(y.toDouble()) else q.y.aim(y.toDouble())
            if (!move) q.y.snap(y.toDouble())
            y += q.tall + GAP
        }
        if (roll.to > most) roll.aim(most.toDouble())
    }

    override fun behind() {}

    override fun end() {
        rows.clear()
    }

    // ---- the sheet follows the finger -----------------------------------------------------------------------

    override fun pull(y: Float, way: Float) {
        edge.snap(y.toDouble().coerceIn(0.0, high.toDouble()))
    }

    override fun release(v: Float) {
        held = false
        settle(if (abs(v) > 300f) v > 0 else edge.x > high / 2, v)
    }

    private fun settle(on: Boolean, v: Float) {
        Edge.log("the sheet at ${edge.x.toInt()} goes ${if (on) "down" else "up"}, ${v.toInt()} a second")
        closing = !on
        if (on) opened = true
        edge.tune(0.9815, 0.36276).aim(if (on) high.toDouble() else 0.0)
        edge.v = v.toDouble().coerceIn(-9000.0, 9000.0)
    }

    override fun close() {
        if (closing && !held) return
        held = false
        settle(false, 0f)
    }

    override fun step(dt: Double): Boolean {
        time += dt
        if (!held) edge.step(dt)
        dim.aim(if (closing && !held) 0.0 else 1.0).step(dt)
        val on = opened || edge.x > high * 0.87
        wall.aim(if (on) 1.0 else 0.0).step(dt)
        if (opened && edge.x > high * 0.97) signs.aim(1.0)
        signs.step(dt)
        if (closing && !held && edge.x < 14.0) bar.crown.sheet = false
        if (closing && !held && edge.x < 1.0 && dim.x < 0.02) gone = true
        if (!drag) {
            if (roll.x < 0) roll.aim(0.0) else if (roll.x > most) roll.aim(most.toDouble())
            roll.step(dt)
        }
        for (q in rows) {
            q.y.step(dt)
            q.seen.step(dt)
            if (q !== swiped) q.x.step(dt)
        }
        rows.removeAll { it.leaving && it.seen.x < 0.02 }
        return !(edge.near(0.05) && wall.near(0.003) && signs.near(0.004) && dim.near(0.004) && roll.near(0.05) && rows.all { it.y.near(0.05) && it.seen.near(0.004) && it.x.near(0.05) }) ||
            time < 1.5 && edge.x < high - 1
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    private val place = StatusLine.Place()
    private val glass = PictureGlass()
    private val plain = Paint()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheet = RectF()
    private val r = RectF()
    private val path = Path()
    /** Darker towards the bottom, where the notifications are. */
    private val shade = Paint().also {
        val at = floatArrayOf(200f, 256f, 301f, 346f, 390f, 435f, 480f, 524f, 569f)
        val a = floatArrayOf(0f, 0.027f, 0.073f, 0.148f, 0.232f, 0.298f, 0.333f, 0.346f, 0.35f)
        it.shader = LinearGradient(0f, at.first() * pt, 0f, at.last() * pt, IntArray(9) { i -> Color.argb((a[i] * 255 + 0.5f).toInt(), 0, 0, 0) },
            FloatArray(9) { i -> (at[i] - at.first()) / (at.last() - at.first()) }, Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val e = edge.x.toFloat().coerceIn(0f, high)
        val y = e * pt
        val veil = Ui.clamp01(dim.x.toFloat()) * if (opened) 0.3f else 0.13f + 0.18f * (1 - Math.exp(-time / 0.25)).toFloat()
        val far = Ui.progress(e, high * 0.8f, high)
        if (e < high) {
            ink.color = Color.argb((255 * veil).toInt(), 0, 0, 0)
            // the corners of the sheet let it be seen, too
            c.drawRect(0f, max(0f, y - ROUND * 1.5f * pt), w, h, ink)
        }
        // near the end its rounded corners and the bent edges leave the screen
        val out = far * far * 100f * pt
        sheet.set(-out, -200f * pt, w + out, y + out)
        val on = Ui.clamp01(wall.x.toFloat())
        val dark = paper == null
        val pic = host.pic
        if (pic != null && on < 1f) glass(c, pic, 1f, y)
        if (dark) {
            ink.color = Color.argb((255 * max(on, if (pic == null) 0.9f else 0f)).toInt(), 28, 28, 32)
            c.save()
            c.clipPath(Ui.continuous(sheet, ROUND * pt, path))
            c.drawRect(0f, 0f, w, y, ink)
            c.restore()
        } else if (on > 0f) glass(c, paper!!, on, y)
        c.save()
        c.clipRect(0f, 0f, w, y)
        c.translate(0f, y - h)
        if (rows.isNotEmpty()) {
            shade.alpha = (255 * on).toInt()
            c.drawRect(0f, 0f, w, h, shade)
        }
        if (bar.ours && signs.x > 0.004) {
            val a = Ui.clamp01(signs.x.toFloat())
            c.save()
            c.scale(pt, pt)
            bar.beside(place)
            bar.line.carrier(c, bar.signals.now, bar.mid, 0f, a * place.clock, place.time)
            bar.line.right(c, bar.signals.now, place, bar.mid, 0f, a)
            c.restore()
        }
        clock(c, y - h)
        list(c, on, y - h)
        // the bar to push it up again comes when it is let go
        ink.color = Color.argb((255 * on).toInt(), 255, 255, 255)
        c.drawRoundRect(w / 2 - 72 * pt, h - 13.2f * pt, w / 2 + 72 * pt, h - 8.2f * pt, 3 * pt, 3 * pt, ink)
        c.restore()
    }

    /** [p] in the sheet down to [y]; the glass bends it only along its edges, so only there it has to be worked out. */
    private fun glass(c: Canvas, p: Pic, a: Float, y: Float) {
        plain.shader = p.shader
        plain.alpha = (255 * a).toInt()
        // whole pixels: between two of them a seam would be seen
        val side = floor(SIDE * pt)
        val low = floor(y - BAND * pt)
        if (sheet.bottom - y > BAND * pt) {
            c.drawRect(0f, 0f, w, y, plain)
            return
        }
        if (low > 0) c.drawRect(side, 0f, w - side, low, plain)
        val g = glass.paint(p.shader, sheet, ROUND, GlassLook.SHEET, a, sx = pt, sy = pt)
        if (low > 0) {
            c.drawRect(0f, 0f, side, low, g)
            c.drawRect(w - side, 0f, w, low, g)
        }
        c.drawRect(0f, max(0f, low), w, min(h, y + 2), g)
    }

    /** The sheet lies [low] pixels lower than when it is open; what its glass shows does not move with it. */
    private fun clock(c: Canvas, low: Float) {
        day.draw(c, (w - day.wide) / 2, 95.5f * pt, 0.92f)
        val m = mist
        if (m != null) {
            digits.shader = m.shader
            digits.alpha = 255
            face.offset(0f, low, path)
            c.translate(0f, -low)
            c.drawPath(path, digits)
            c.translate(0f, low)
            digits.shader = null
        }
        digits.color = Color.WHITE
        digits.alpha = if (m != null) 115 else 230
        c.drawPath(face, digits)
        rim.color = Color.WHITE
        rim.alpha = 120
        c.drawPath(face, rim)
    }

    private fun list(c: Canvas, on: Float, low: Float) {
        hint?.let {
            r.set(EDGE * pt, h - (BOTTOM + 90) * pt, w - EDGE * pt, h - BOTTOM * pt)
            ink.color = Color.argb(46, 255, 255, 255)
            c.drawPath(Ui.continuous(r, CORNER * pt, path), ink)
            it.draw(c, (w - it.wide) / 2, r.centerY() - (it.lines - 1) * 9.5f * pt)
        }
        if (rows.isEmpty()) return
        c.save()
        c.clipRect(0f, 222f * pt, w, h)
        for (q in rows) {
            val x = q.x.x.toFloat()
            val y = (q.y.x - roll.x).toFloat()
            if (y > high || y + q.tall < 200) continue
            // it fades below the clock
            val a = Ui.clamp01(q.seen.x.toFloat()) * Ui.progress(y + q.tall * 0.4f, 222f, 262f) * (1f - Ui.progress(-x, 200f, 380f))
            if (a > 0f) row(c, q, x, y, a, on, low)
        }
        c.restore()
    }

    private fun row(c: Canvas, q: Row, x: Float, y: Float, a: Float, on: Float, low: Float) {
        val left = (EDGE + x) * pt
        r.set(left, y * pt, left + w - 2 * EDGE * pt, (y + q.tall) * pt)
        val m = mist
        if (m != null) {
            // as long as the app is still seen in the sheet it is seen in this glass, too
            val s = host.soft
            if (on < 1f && s != null) c.drawRect(r.left - 2, r.top - 2, r.right + 2, r.bottom + 2, glass.paint(s.shader, r, CORNER, GlassLook.NOTICE, a, 0.8f, pt, pt, low))
            if (on > 0f || s == null) c.drawRect(r.left - 2, r.top - 2, r.right + 2, r.bottom + 2,
                glass.paint(m.shader, r, CORNER, GlassLook.NOTICE, a * if (s == null) 1f else on, Ui.lerp(1f, 0.65f, on), pt, pt, low))
        } else {
            ink.color = Color.argb((46 * a).toInt(), 255, 255, 255)
            c.drawPath(Ui.continuous(r, CORNER * pt, path), ink)
        }
        bar.picture(c, q.n, left + 14f * pt, r.centerY() - 19 * pt, 38 * pt, a)
        val tx = left + TEXT * pt
        val ty = r.top + 20.7f * pt
        q.title.draw(c, tx, ty, a)
        q.ago.draw(c, left + RIGHT * pt - q.ago.wide, ty + 0.3f * pt, a * 0.72f)
        q.text?.draw(c, tx, ty + 18 * pt, a)
    }

    // ---- fingers --------------------------------------------------------------------------------------------------

    private var x0 = 0f
    private var y0 = 0f
    private var from = 0f
    private var under: Row? = null
    private var swiped: Row? = null
    private var drag = false
    private var lift = false
    private var decided = false

    override fun touch(e: MotionEvent, v: VelocityTracker) {
        val x = e.rawX / pt
        val y = e.rawY / pt
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = x
                y0 = y
                decided = false
                drag = false
                lift = false
                swiped = null
                under = rows.firstOrNull { !it.leaving && y >= it.y.x - roll.x && y < it.y.x - roll.x + it.tall && y > 222 }
                from = roll.x.toFloat()
                if (edge.x < high - 2) {
                    // caught on its way
                    held = true
                    lift = true
                    decided = true
                    y0 = y - (edge.x.toFloat() - high)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - x0
                val dy = y - y0
                if (!decided && (abs(dx) > 10f || abs(dy) > 10f)) {
                    decided = true
                    val q = under
                    when {
                        q != null && abs(dx) > abs(dy) -> swiped = q
                        // from the bottom, or where nothing can be scrolled
                        y0 > high - 60 || dy < 0 && (q == null || most <= 0f) -> {
                            lift = true
                            held = true
                        }
                        else -> drag = true
                    }
                    x0 = x
                    y0 = y
                    return
                }
                val q = swiped
                when {
                    lift -> edge.snap((high + dy).toDouble().coerceIn(0.0, high.toDouble()))
                    q != null -> q.x.snap((if (dx < 0 && q.n.clearable) dx else Ui.rubber(dx, 120f, 0.4f)).toDouble())
                    drag -> {
                        val to = from - dy
                        roll.snap((if (to < 0) Ui.rubber(to, high) else if (to > most) most + Ui.rubber(to - most, high) else to).toDouble())
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.computeCurrentVelocity(1000)
                val vy = v.yVelocity / pt
                val vx = v.xVelocity / pt
                val q = swiped
                val t = under
                val fine = e.actionMasked == MotionEvent.ACTION_UP
                swiped = null
                under = null
                held = false
                when {
                    lift -> settle(if (abs(vy) > 300f) vy > 0 else edge.x > high * 0.6, vy)
                    q != null -> {
                        if (fine && q.n.clearable && (q.x.x < -150 || q.x.x < -40 && vx < -500)) {
                            q.x.aim(-420.0)
                            q.x.v = min(vx, -900f).toDouble()
                            Notices.clear(q.n)
                        } else {
                            q.x.aim(0.0)
                            q.x.v = vx.toDouble()
                        }
                    }
                    drag -> {
                        // it runs on for a while, and comes to rest within the list
                        roll.tune(1.0, 0.8).aim((roll.x - vy * 0.325).coerceIn(0.0, most.toDouble()))
                        roll.v = -vy.toDouble()
                    }
                    fine && !decided && t != null -> {
                        Ui.tick(host)
                        close()
                        bar.open(t.n)
                    }
                    fine && !decided && hint != null && y > high - BOTTOM - 90 && y < high - BOTTOM -> {
                        close()
                        bar.start(bar.access())
                    }
                }
                drag = false
                lift = false
            }
        }
    }

    companion object {
        /** The corners of the sheet, and how far in from its edges it bends what is behind it. */
        private const val ROUND = 60f
        private const val SIDE = 21f
        private const val BAND = 90f
        /** Capitals of 88 points. */
        private const val DIGITS = 121f
        /** The list: from the sides, from the bottom, between two of them, and the highest place below the clock. */
        private const val EDGE = 13.9f
        private const val BOTTOM = 128f
        private const val GAP = 8f
        private const val FIRST = 236f
        private const val CORNER = 27f
        /** In a plate: where the words begin and where the time ends. */
        private const val TEXT = 64.7f
        private const val RIGHT = 356.3f
    }
}
