package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** What the status bar has to say; [Signals] finds it out. */
data class Signs(
    val time: String = "",
    /** Do not disturb: the moon beside the time. */
    val quiet: Boolean = false,
    val plane: Boolean = false,
    /** The SIM cards, the one with the internet first. */
    val sims: List<Sim> = emptyList(),
    /** How good the Wi-Fi is, 1 to 3; 0 when the internet does not come from there. */
    val wifi: Int = 0,
    /** Otherwise the kind of mobile network that it comes from. */
    val net: String = "",
    val battery: Int = 100,
    val plugged: Boolean = false,
    val saving: Boolean = false,
    /** The battery shows its number. */
    val number: Boolean = true,
) {
    /** [bars]: 0 to 4, or -1 without a network. */
    data class Sim(val name: String, val bars: Int)

    /** What stands for the network in the corner of the lock screen and of Notification Center. */
    val carrier get() = sims.firstOrNull { it.bars >= 0 }?.name.orEmpty()
}

/**
 * Draws the signs of the iPhone's status bar. All lengths are points, and y is always the middle of the line: the middle of
 * the island, 32.5 points below the edge on the iPhone 17. The numbers were read from its simulator (iOS 26.5). The tone is
 * 0 for white signs and 1 for black ones. The canvas has to be scaled to points.
 */
@TargetApi(31)
class StatusLine(c: Context) {
    /** Where the signs stand beside the island: the wider that is, the smaller they are and the further out, until some give way. */
    class Place {
        var time = TIME
        var right = RIGHT
        /** How large they are, on the left and on the right. */
        var kl = 1f
        var k = 1f
        var clock = 1f
        var net = 1f
        var cell = 1f
        /** What is left on the right side then, the battery; only an island that was moved there takes its room. */
        var some = 1f

        /** The island is [w] points wide, its middle at [x]. */
        fun beside(w: Float, x: Float = 201f): Place {
            // each side has the room that it would have beside an island in the middle which reaches as far
            val l = w + 2 * (201f - x)
            val r = w + 2 * (x - 201f)
            val tl = Ui.progress(l, 140f, 168f)
            val tr = Ui.progress(r, 140f, 168f)
            time = Ui.lerp(TIME, (201f - max(l, 168f) / 2) / 2 + 5.85f, tl)
            right = Ui.lerp(RIGHT, (201f + max(r, 168f) / 2) / 2 + 192.65f, tr)
            kl = Ui.lerp(1f, 0.94f, tl)
            k = Ui.lerp(1f, 0.94f, tr)
            net = 1f - Ui.progress(r, 176f, 196f)
            cell = 1f - Ui.progress(r, 228f, 246f)
            some = 1f - Ui.progress(r, 300f, 318f)
            clock = 1f - Ui.progress(l, 254f, 272f)
            return this
        }
    }

    /** Inter, fitted to pictures of the iPhone's bar. */
    private class Type(private val size: Float, cut: Int, weight: Int, private val space: Float, private val squeeze: Float = 1f) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).also { Letters.exact(it, size, cut, weight, space, squeeze) }

        fun wide(t: String) = paint.measureText(t) - space * size * squeeze

        /** The middle of its capitals is at [y]. */
        fun draw(c: Canvas, t: CharSequence, x: Float, y: Float, color: Int, a: Float = 1f) {
            paint.color = color
            paint.alpha = (255 * a).toInt()
            c.drawText(t, 0, t.length, x, y + size * 0.727f / 2, paint)
        }
    }

    private val clock = Type(16.66f, 18, 600, 0.021f)
    private val word = Type(14f, 16, 500, 0f)
    private val tight = Type(14f, 16, 500, 0f, 0.86f)
    private val name = Type(14.7f, 14, 510, -0.002f)
    private val digit = Type(11.32f, 14, 700, 0.012f)
    private val digits = Type(11.32f, 14, 700, 0.02f, 0.94f)

    private val moon = c.getDrawable(R.drawable.glyph_dark_mode)!!.mutate()
    private val plane = c.getDrawable(R.drawable.glyph_airplanemode_active)!!.mutate()

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()

    fun colour(tone: Float) = (255 * (1 - Ui.clamp01(tone)) + 0.5f).toInt().let { Color.rgb(it, it, it) }

    /** Everything in [draw] as strong as [a], also where it overlaps. */
    private inline fun faded(c: Canvas, a: Float, l: Float, t: Float, r: Float, b: Float, draw: () -> Unit) {
        if (a < 0.004f) return
        val n = c.saveCount
        if (a < 0.996f) c.saveLayerAlpha(l, t, r, b, (255 * a).toInt()) else c.save()
        draw()
        c.restoreToCount(n)
    }

    // ---- left ----------------------------------------------------------------------------------------------

    fun time(c: Canvas, s: Signs, p: Place, y: Float, tone: Float, a: Float = 1f) {
        val w = clock.wide(s.time)
        val all = if (s.quiet) w + 2.667f + MOON else w
        faded(c, a * p.clock, p.time - all / 2 - 2, y - 12, p.time + all / 2 + 2, y + 12) {
            c.translate(p.time, y)
            c.scale(p.kl, p.kl)
            clock.draw(c, s.time, -all / 2 - LEAN, 0f, colour(tone))
            if (s.quiet) glyph(c, moon, all / 2 - MOON / 2, 0f, MOON * 24 / 18, colour(tone))
        }
    }

    fun timeBox(s: Signs, p: Place, y: Float): RectF {
        val half = (clock.wide(s.time) + if (s.quiet) 2.667f + MOON else 0f) / 2 * p.kl
        return RectF(p.time - half - 1 - LEAN, y - 8.5f, p.time + half + 1, y + 8.5f)
    }

    /** Where the lock screen has no time there is the name of the network. */
    fun carrier(c: Canvas, s: Signs, y: Float, tone: Float, a: Float = 1f, x: Float = TIME) {
        if (s.carrier.isEmpty() || s.plane || a < 0.004f) return
        // a wide island leaves less room for it
        val t = TextUtils.ellipsize(s.carrier, name.paint, min(104f, 2 * x - 16), TextUtils.TruncateAt.END).toString()
        name.draw(c, t, x - name.wide(t) / 2, y, colour(tone), a)
    }

    // ---- right ---------------------------------------------------------------------------------------------

    private fun cellWide(s: Signs) = if (s.plane) PLANE else CELL
    private fun netWide(s: Signs) = if (s.wifi > 0) WIFI else if (s.net.isEmpty() || s.plane) 0f else if (s.net.length < 3) WIFI else 20.667f

    private fun wide(s: Signs, p: Place) = BATTERY + (cellWide(s) + GAP) * p.cell + (if (netWide(s) > 0) netWide(s) + GAP else 0f) * p.net

    fun rightBox(s: Signs, p: Place, y: Float): RectF {
        val half = wide(s, p) / 2 * p.k
        return RectF(p.right - half - 1, y - 8.5f, p.right + half + 1, y + 8.5f)
    }

    fun right(c: Canvas, s: Signs, p: Place, y: Float, tone: Float, a: Float = 1f) {
        val all = wide(s, p)
        faded(c, a * p.some, p.right - all / 2 - 2, y - 12, p.right + all / 2 + 2, y + 12) {
            c.translate(p.right, y)
            c.scale(p.k, p.k)
            var x = -all / 2
            faded(c, p.cell, x - 1, -10f, x + CELL + 1, 10f) { network(c, s, x, 0f, tone) }
            x += (cellWide(s) + GAP) * p.cell
            if (netWide(s) > 0) {
                faded(c, p.net, x - 1, -10f, x + netWide(s) + 1, 10f) { net(c, s, x, 0f, tone) }
                x += (netWide(s) + GAP) * p.net
            }
            battery(c, s, x, 0f, tone)
        }
    }

    /** The bars of the network, or the plane instead of them, from [x] on. */
    private fun network(c: Canvas, s: Signs, x: Float, y: Float, tone: Float) {
        if (s.plane) {
            c.save()
            c.translate(x + PLANE / 2, y + 0.167f)
            // on the iPhone it flies to the right
            c.rotate(90f)
            glyph(c, plane, 0f, 0f, PLANE * 24 / 20, colour(tone))
            c.restore()
            return
        }
        ink.style = Paint.Style.FILL
        val one = s.sims.firstOrNull()?.bars ?: -1
        val two = s.sims.getOrNull(1)
        bars(c, x, y + if (two == null) 6.167f else 1.5f, if (two == null) TALL else SHORT, one, tone)
        // the second card has a row of its own, all of one height
        if (two != null) for (i in 0..3) bar(c, x + STEP * i, y + 6.833f, 3.667f, i < two.bars, tone)
    }

    private fun bars(c: Canvas, x: Float, low: Float, tall: FloatArray, n: Int, tone: Float) {
        for (i in 0..3) bar(c, x + STEP * i, low, if (n < 0) 3.333f else tall[i], i < n, tone)
    }

    private fun bar(c: Canvas, x: Float, low: Float, tall: Float, lit: Boolean, tone: Float) {
        ink.color = colour(tone)
        ink.alpha = if (lit) 255 else FAINT
        c.drawRoundRect(x, low - tall, x + 3.333f, low, 1.167f, 1.167f, ink)
    }

    private fun net(c: Canvas, s: Signs, x: Float, y: Float, tone: Float) {
        if (s.wifi > 0) wifi(c, s.wifi, x, y, tone)
        else {
            val t = if (s.net.length < 3) word else tight
            t.draw(c, s.net, x + (netWide(s) - t.wide(s.net)) / 2, y + 0.56f, colour(tone))
        }
    }

    /** Three pieces of a fan of 90 degrees. */
    private val fan by lazy { listOf(piece(0f, 3.64f, 0.13f), piece(5.4f, 7.87f, 0.22f), piece(9.65f, 12.13f, 0.5f)) }

    /** From [from] to [to] points away from the lower end of the fan, its corners rounded by [soft]. */
    private fun piece(from: Float, to: Float, soft: Float): Path {
        val p = Path()
        // the shape inside, round which a pen with a round tip goes
        fun arc(r: Float, back: Boolean) {
            val edge = (asin(soft / r) * 180 / PI).toFloat()
            box.set(-r, -r, r, r)
            if (back) p.arcTo(box, -45f - edge, -90f + 2 * edge) else p.arcTo(box, -135f + edge, 90f - 2 * edge)
        }
        arc(to - soft, false)
        if (from == 0f) p.lineTo(0f, -soft * sqrt(2f)) else arc(from + soft, true)
        p.close()
        val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        pen.style = Paint.Style.FILL_AND_STROKE
        pen.strokeJoin = Paint.Join.ROUND
        pen.strokeWidth = 2 * soft
        val out = Path()
        pen.getFillPath(p, out)
        out.offset(8.5f, 12.15f - 6.167f)
        return out
    }

    private fun wifi(c: Canvas, n: Int, x: Float, y: Float, tone: Float) {
        c.save()
        c.translate(x, y)
        ink.style = Paint.Style.FILL
        ink.color = colour(tone)
        for (i in 0..2) {
            ink.alpha = if (i < n) 255 else FAINT
            c.drawPath(fan[i], ink)
        }
        c.restore()
    }

    // ---- the battery -------------------------------------------------------------------------------------------

    private val hole = Paint(Paint.ANTI_ALIAS_FLAG).also { it.blendMode = BlendMode.DST_OUT }
    /** In a box of 32 x 40, and what is left free around it. */
    private val bolt = shape("M12.429,37.023 L27.272,19.152 C27.583,18.779 27.738,18.422 27.738,18.034 C27.738,17.304 27.179,16.792 26.418,16.792 " +
        "L17.258,16.792 L22.024,4.309 C22.738,2.477 20.813,1.483 19.571,2.974 L4.728,20.844 C4.417,21.217 4.262,21.574 4.262,21.978 " +
        "C4.262,22.692 4.821,23.220 5.582,23.220 L14.742,23.220 L9.976,35.688 C9.262,37.535 11.187,38.513 12.429,37.023 Z")
    private val rim = shape("M27.828,-2.500 L20.172,-2.500 L17.286,0.948 L2.351,18.929 C1.579,19.856 1.188,20.886 1.188,21.990 C1.188,24.373 3.090,26.240 5.517,26.240 " +
        "L10.376,26.240 L7.140,34.705 L4.180,42.500 L11.834,42.500 L14.714,39.048 L29.648,21.067 C30.421,20.140 30.813,19.115 30.813,18.021 " +
        "C30.813,15.638 28.912,13.771 26.484,13.771 L21.623,13.771 L24.858,5.299 L27.828,-2.500 Z")
    /** 4.667 high. */
    private val pin = shape("M0,0.225 L0,4.442 C1.164,3.889 1.660,2.498 1.108,1.333 C0.878,0.847 0.486,0.456 0,0.225 Z")
    private val at = Matrix()

    private fun put(c: Canvas, p: Path, x: Float, y: Float, k: Float, paint: Paint) {
        at.setScale(k, k)
        at.postTranslate(x, y)
        p.transform(at, path)
        c.drawPath(path, paint)
    }

    /** Half see-through parts lie over each other in it, and things are cut out: so it is always drawn apart from the rest. */
    fun battery(c: Canvas, s: Signs, x: Float, y: Float, tone: Float, a: Float = 1f, number: Boolean = s.number) {
        if (a < 0.004f) return
        c.saveLayerAlpha(x - 1, y - 9, x + BATTERY + 1, y + 9, (255 * a).toInt())
        ink.style = Paint.Style.FILL
        val low = s.battery <= 20 && !s.plugged && !s.saving
        val inside = when {
            s.saving -> Color.rgb(255, if (tone < 0.5f) 214 else 204, 0)
            s.plugged -> GREEN
            low -> RED
            else -> colour(tone)
        }
        if (number) numbered(c, s, x, y - 6.833f, tone, low, inside) else plain(c, s, x, y - 6.5f, tone, inside)
        c.restore()
    }

    private fun plain(c: Canvas, s: Signs, x: Float, y: Float, tone: Float, inside: Int) {
        ink.color = colour(tone)
        ink.alpha = 102
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 1f
        c.drawPath(Ui.continuous(x + 0.5f, y + 0.5f, 24f, 12f, 3.66f, path), ink)
        ink.style = Paint.Style.FILL
        ink.alpha = 128
        put(c, pin, x + 26, y + 4.25f, 4.5f / 4.667f, ink)
        val w = max(1.5f, 21f * s.battery / 100)
        // a narrow one follows the round end of the battery
        val h = min(9f, 7.17f + (w - 2) * 0.45f)
        ink.color = inside
        c.drawPath(Ui.continuous(x + 2, y + 6.5f - h / 2, w, h, min(2.88f, w / 2), path), ink)
        if (!s.plugged) return
        val k = 12.058f / 32
        put(c, rim, x + 6.471f, y - 1.036f, k, hole)
        ink.color = colour(tone)
        put(c, bolt, x + 6.471f, y - 1.036f, k, ink)
    }

    private val full = Path()

    private fun numbered(c: Canvas, s: Signs, x: Float, y: Float, tone: Float, low: Boolean, inside: Int) {
        val most = s.battery >= 100
        val white = if (most) 1f else if (s.plugged || low) 0.3f else 0.5f
        val black = if (most) 1f else if (s.saving) 0.2f else 0.3f
        ink.color = colour(tone)
        ink.alpha = (255 * Ui.lerp(white, black, Ui.clamp01(tone))).toInt()
        Ui.continuous(x, y, 25f, 13.667f, 4.373f, full)
        c.drawPath(full, ink)
        put(c, pin, x + 26, y + 4.583f, 4.5f / 4.667f, ink)
        path.reset()
        path.addRect(x, y, x + 25f * min(100, s.battery) / 100, y + 13.667f, Path.Direction.CW)
        path.op(full, Path.Op.INTERSECT)
        ink.color = inside
        c.drawPath(path, ink)
        val t = s.battery.toString()
        val type = if (t.length > 2) digits else digit
        val w = type.wide(t)
        val mid = y + 6.993f
        val coloured = s.plugged || s.saving || low
        val tint = if (s.saving) Color.BLACK else Color.WHITE
        if (s.plugged && !most) {
            // the bolt has slipped a little under the number
            val from = x + 13.1f - (w + 6.375f) / 2
            type.draw(c, t, from, mid, tint)
            ink.color = tint
            put(c, bolt, from + w - 1.2f, y + 2.432f, 7.575f / 32, ink)
        } else if (coloured) type.draw(c, t, x + 12.5f - w / 2, mid, tint)
        else {
            type.paint.blendMode = BlendMode.DST_OUT
            type.draw(c, t, x + 12.5f - w / 2, mid, Color.BLACK)
            type.paint.blendMode = null
        }
    }

    // ---- the first line of Control Center ---------------------------------------------------------------------------

    /**
     * On its way down the right side of the bar turns into this line: [t] from 0 to 1. The signs of the network give way to
     * the name of it on the left, and the battery gets its number beside it. A second card and the Wi-Fi have lines below.
     */
    fun header(c: Canvas, s: Signs, p: Place, y: Float, t: Float, tone: Float) {
        if (t <= 0f) {
            right(c, s, p, y, tone)
            return
        }
        val all = wide(s, p) * p.k
        val x = Ui.lerp(p.right + all / 2 - BATTERY * p.k, 329f, Ui.clamp01(t))
        val k = Ui.lerp(p.k, 1.07f, Ui.clamp01(t))
        val old = 1f - Ui.progress(t, 0.35f, 0.95f)
        if (old > 0.004f) {
            c.save()
            c.translate(x - (p.right + all / 2 - BATTERY * p.k), 0f)
            c.clipRect(p.right - all / 2 - 2, y - 12, p.right + all / 2 - BATTERY * p.k - 2, y + 12)
            right(c, s, p, y, tone, old)
            c.restore()
        }
        c.save()
        c.translate(x, y)
        c.scale(k, k)
        if (s.number) battery(c, s, 0f, 0f, tone, old)
        battery(c, s, 0f, 0f, tone, if (s.number) 1f - old else 1f, false)
        c.restore()
        val percent = "${s.battery}%"
        name.draw(c, percent, 324f - name.wide(percent), y, colour(tone), 1f - old)
        val here = Ui.progress(t, 0f, 0.3f)
        if (here <= 0f) return
        var line = y
        faded(c, here, 40f, y - 12, 200f, y + 60) {
            if (s.plane) {
                network(c, s, 44f, line, tone)
                line += 22f
            } else for ((i, q) in s.sims.ifEmpty { listOf(Signs.Sim("", -1)) }.withIndex()) {
                c.save()
                c.translate(44f, line)
                c.scale(1.07f, 1.07f)
                ink.style = Paint.Style.FILL
                bars(c, 0f, 6.07f, TALL, q.bars, tone)
                c.restore()
                val who = q.name.ifEmpty { "No Service" }
                val more = if (i == 0 && s.wifi == 0 && s.net.isNotEmpty()) " " + s.net else ""
                val room = 130f - name.wide(more)
                name.draw(c, TextUtils.ellipsize(who, name.paint, room, TextUtils.TruncateAt.END).toString() + more, 69f, line, colour(tone))
                line += 22f
            }
            if (s.wifi > 0) wifi(c, s.wifi, 53f - WIFI / 2, line, tone)
        }
    }

    // ---- pictures ----------------------------------------------------------------------------------------------------

    /** The whole bar for a screen [w] pixels wide, [h] high, its middle at [y] points. Takes its time: not for the thread that draws. */
    fun picture(s: Signs, p: Place, w: Int, h: Int, y: Float, left: Float, right: Float): Bitmap {
        val q = Picture()
        val c = q.beginRecording(w, h)
        c.scale(w / 402f, w / 402f)
        time(c, s, p, y, left)
        right(c, s, p, y, right)
        q.endRecording()
        return Bitmap.createBitmap(q, w, h, Bitmap.Config.HARDWARE)
    }

    private fun glyph(c: Canvas, d: android.graphics.drawable.Drawable, x: Float, y: Float, size: Float, color: Int) {
        c.save()
        c.translate(x, y)
        c.scale(size / 200, size / 200)
        d.setBounds(-100, -100, 100, 100)
        d.setTint(color)
        d.draw(c)
        c.restore()
    }

    companion object {
        const val TIME = 74f
        /** The digits of the iPhone stand that much more to the left between their margins than those of our font. */
        const val LEAN = 0.83f
        const val RIGHT = 327.5f
        private const val GAP = 7.333f
        private const val CELL = 19.333f
        private const val WIFI = 17f
        private const val PLANE = 17.333f
        private const val BATTERY = 27.333f
        private const val MOON = 15.667f
        private const val STEP = 5.333f
        /** What does not shine. */
        private const val FAINT = 51
        private val TALL = floatArrayOf(4.667f, 7f, 9.667f, 12.333f)
        private val SHORT = floatArrayOf(4f, 5f, 6.667f, 8.333f)
        private val GREEN = Color.rgb(52, 199, 89)
        private val RED = Color.rgb(255, 56, 60)

        /** A shape of straight lines and curves, all in absolute numbers. */
        private fun shape(s: String): Path {
            val p = Path()
            var kind = 'M'
            val n = ArrayList<Float>()
            for (q in s.split(' ')) {
                if (q == "Z") {
                    p.close()
                    continue
                }
                if (q[0].isLetter()) kind = q[0]
                val (x, y) = q.trimStart('M', 'L', 'C').split(',').map { it.toFloat() }
                when (kind) {
                    'M' -> p.moveTo(x, y)
                    'L' -> p.lineTo(x, y)
                    else -> {
                        n.add(x)
                        n.add(y)
                        if (n.size == 6) {
                            p.cubicTo(n[0], n[1], n[2], n[3], n[4], n[5])
                            n.clear()
                        }
                    }
                }
            }
            return p
        }
    }
}
