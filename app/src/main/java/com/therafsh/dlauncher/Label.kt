package com.therafsh.dlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max

/**
 * The name under an icon, with the shadow SpringBoard gives it: 5.3 pt soft and 1 pt lower, in a dark shade of the
 * wallpaper's own colour. It is strong on a bright wallpaper and gone on a dark one.
 */
class Label(private val paint: TextPaint) {
    private var name = ""
    private var room = 0f
    private var shown: CharSequence = ""
    private var spacing = 0f
    private val normal = paint.letterSpacing
    private var halo: Bitmap? = null
    private var peak = 0f
    private val tint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Shows [text] within [width] pixels: a long name first moves together, then it is cut. */
    fun set(text: String, width: Float): Label {
        if (text == name && width == room) return this
        name = text
        room = width
        halo = null
        spacing = normal
        paint.letterSpacing = normal
        val w = paint.measureText(text)
        if (w > width && text.length > 1) {
            spacing = max(normal - TIGHTEST, normal - (w - width) / paint.textSize / text.length)
            paint.letterSpacing = spacing
        }
        // a hair of room, or rounding would cut a name that just fits
        shown = TextUtils.ellipsize(text, paint, width + 1f, TextUtils.TruncateAt.END)
        return this
    }

    /** With its middle at [cx], on [baseline]; [ground] is the wallpaper's colour there, 0 when nobody knows it. */
    fun draw(c: Canvas, cx: Float, baseline: Float, ground: Int, alpha: Float = 1f) {
        if (shown.isEmpty() || alpha <= 0f) return
        paint.letterSpacing = spacing
        shade(c, cx, baseline, if (ground == 0) UNKNOWN else ground, alpha)
        paint.alpha = (255 * alpha.coerceAtMost(1f)).toInt()
        c.drawText(shown, 0, shown.length, cx, baseline, paint)
    }

    private fun shade(c: Canvas, cx: Float, baseline: Float, ground: Int, alpha: Float) {
        val r = Color.red(ground) / 255f
        val g = Color.green(ground) / 255f
        val b = Color.blue(ground) / 255f
        val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val a = (2.05f * (l - 0.41f)).coerceIn(0f, 1f)
        if (a < 0.03f) return
        // how much every channel loses: more where there is less of it, so the shade gets a stronger colour
        val dr = a * (0.76f + 1.45f * (l - r)).coerceAtLeast(0f)
        val dg = a * (0.76f + 1.45f * (l - g)).coerceAtLeast(0f)
        val db = a * (0.76f + 1.45f * (l - b)).coerceAtLeast(0f)
        val k = max(dr / max(r, 0.05f), max(dg / max(g, 0.05f), db / max(b, 0.05f)))
        val h = halo ?: soften().also { halo = it }
        tint.color = Color.rgb(channel(r - dr / k), channel(g - dg / k), channel(b - db / k))
        tint.alpha = (255 * (k * peak).coerceAtMost(1f) * alpha.coerceAtMost(1f)).toInt()
        c.save()
        c.translate(cx - h.width * LOW / 2f, baseline + Ui.pt(1f) - h.height * LOW * BASE)
        c.scale(LOW.toFloat(), LOW.toFloat())
        c.drawBitmap(h, 0f, 0f, tint)
        c.restore()
    }

    private fun channel(v: Float) = (v * 255f + 0.5f).toInt().coerceIn(0, 255)

    /** The text's outline, blurred, small. */
    private fun soften(): Bitmap {
        val sigma = Ui.pt(5.3f) / LOW
        val edge = ceil(3 * sigma) * 2
        val w = ceil(paint.measureText(shown, 0, shown.length) / LOW + edge).toInt()
        val h = ceil(paint.textSize * 1.2f / LOW + edge).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val c = Canvas(b)
        c.scale(1f / LOW, 1f / LOW)
        paint.alpha = 255
        c.drawText(shown, 0, shown.length, w * LOW / 2f, h * LOW * BASE, paint)
        val raw = ByteArray(b.rowBytes * h)
        b.copyPixelsToBuffer(ByteBuffer.wrap(raw))
        var from = FloatArray(w * h) { (raw[it / w * b.rowBytes + it % w].toInt() and 255) / 255f }
        var to = FloatArray(w * h)
        // three runs of a box, as wide as the gaussian
        val n = ((kotlin.math.sqrt(4.0 * sigma * sigma + 1.0) - 1.0) / 2.0 + 0.5).toInt().coerceAtLeast(1)
        repeat(3) {
            box(from, to, w, h, n, 1, w)
            val t = from
            from = to
            to = t
            box(from, to, h, w, n, w, 1)
            val u = from
            from = to
            to = u
        }
        peak = from.max().coerceAtLeast(0.001f)
        for (i in from.indices) raw[i / w * b.rowBytes + i % w] = (from[i] / peak * 255f + 0.5f).toInt().toByte()
        b.copyPixelsFromBuffer(ByteBuffer.wrap(raw))
        return b
    }

    /** Averages [count] lines of [length] values over 2 [n] + 1 of them; [step] from value to value, [next] from line to line. */
    private fun box(a: FloatArray, out: FloatArray, length: Int, count: Int, n: Int, step: Int, next: Int) {
        val d = 1f / (2 * n + 1)
        for (j in 0 until count) {
            val o = j * next
            var sum = 0f
            for (i in 0 until minOf(n, length)) sum += a[o + i * step]
            for (i in 0 until length) {
                if (i + n < length) sum += a[o + (i + n) * step]
                if (i - n - 1 >= 0) sum -= a[o + (i - n - 1) * step]
                out[o + i * step] = sum * d
            }
        }
    }

    private companion object {
        const val LOW = 4
        /** Where the baseline is in the small picture, from its top. */
        const val BASE = 0.58f
        /** How far letters may move together, em. */
        const val TIGHTEST = 0.05f
        /** On a wallpaper that cannot be read: as on a light grey one. */
        const val UNKNOWN = 0xFFC4C4C4.toInt()
    }
}
