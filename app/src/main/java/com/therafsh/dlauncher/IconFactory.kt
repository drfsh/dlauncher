package com.therafsh.dlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.UserHandle
import kotlin.math.abs
import kotlin.math.max

/**
 * Turns any Android icon into an iOS one: full-bleed artwork cut to the continuous-corner
 * squircle. Adaptive icons give their whole 72dp viewport (no shrinking into a circle);
 * old square icons fill the shape; transparent legacy icons sit on white, as iOS would show them.
 */
object IconFactory {
    /** Render size in px: a little above the home icon size, so lift and zoom stay sharp. */
    var size = 192
        private set

    /** Call after [Ui.init]: renders at the 64 pt icon size plus the 1.1 lift, so zooms stay sharp. */
    fun init(@Suppress("UNUSED_PARAMETER") c: Context) {
        // can be halved twice
        size = (Ui.pt(IosSpec.ICON) * 1.15f).toInt().coerceIn(96, 420) / 4 * 4
    }

    /** The same picture half as large: every pixel is the mean of four. */
    fun half(b: Bitmap): Bitmap {
        val s = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        val fixed = s.copy(Bitmap.Config.ARGB_8888, false) ?: return s
        s.recycle()
        return fixed
    }

    /** The artwork as a full square, before the mask cuts it. */
    private fun artwork(d: Drawable?): Bitmap {
        val s = size
        val content = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val cv = Canvas(content)
        when (d) {
            is AdaptiveIconDrawable -> {
                // Layers are 108dp; the middle 72dp is what a launcher shows.
                val inset = s / 4
                val bg = d.background
                if (bg != null) {
                    bg.setBounds(-inset, -inset, s + inset, s + inset)
                    bg.draw(cv)
                } else {
                    cv.drawColor(Color.WHITE)
                }
                d.foreground?.let {
                    it.setBounds(-inset, -inset, s + inset, s + inset)
                    it.draw(cv)
                }
            }
            null -> cv.drawColor(0xFF8E8E93.toInt())
            else -> drawLegacy(cv, d, s)
        }
        return content
    }

    /**
     * The square artwork with its bottom edge running on: the picture that lies over an app card
     * near its icon. [ratio] is the height of a full card over its width; [packed]: it is out of an icon pack.
     */
    fun tall(d: Drawable?, ratio: Float, packed: Boolean = false): Bitmap {
        val art = plate(d, packed) ?: artwork(d)
        val s = size
        val out = Bitmap.createBitmap(s, (s * ratio).toInt(), Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val band = max(1, s / 20)
        val edge = Bitmap.createScaledBitmap(Bitmap.createBitmap(art, 0, s - band, s, band), 5, 1, true)
        cv.drawColor(dominant(edge))
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        cv.drawBitmap(edge, null, RectF(0f, s - 1f, s.toFloat(), out.height.toFloat()), p)
        cv.drawBitmap(art, 0f, 0f, null)
        art.recycle()
        return out
    }

    fun render(c: Context, d: Drawable?, user: UserHandle?, work: Boolean, packed: Boolean = false): Bitmap {
        val s = size
        // the pictures of a pack have their own light at the edge
        val content = plate(d, packed) ?: artwork(d).also { rim(Canvas(it), s) }
        var out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = BitmapShader(content, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        Canvas(out).drawPath(Ui.squircle(0f, 0f, s.toFloat()), p)
        content.recycle()
        if (work && user != null) {
            val badged = c.packageManager.getUserBadgedIcon(BitmapDrawable(c.resources, out), user)
            val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            badged.setBounds(0, 0, s, s)
            badged.draw(Canvas(b))
            out.recycle()
            out = b
        }
        // an immutable picture is not copied each time the home screen is recorded
        val fixed = out.copy(Bitmap.Config.ARGB_8888, false) ?: return out
        out.recycle()
        return fixed
    }

    /**
     * The light along the edge of every icon on iOS 26: 8% of white at the very edge, going evenly to nothing
     * 1.42 pt further in, the same on all sides and on every colour (measured on four icons).
     */
    private fun rim(cv: Canvas, s: Int) {
        val path = Ui.squircle(0f, 0f, s.toFloat())
        val width = s * 1.42f / IosSpec.ICON
        val steps = 5
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            blendMode = BlendMode.PLUS
            color = Ui.withAlpha(Color.WHITE, 0.08f / steps)
        }
        // half of every stroke lies outside the icon and is cut off
        for (k in 1..steps) {
            p.strokeWidth = 2f * width * k / steps
            cv.drawPath(path, p)
        }
    }

    /**
     * A picture out of an icon pack as a full square. Packs that look like iOS cut the corners themselves: their plate is laid
     * out to the edges and the colours beside the corners fill them, so that only our own shape cuts it. Null for a picture
     * that is no plate.
     */
    private fun plate(d: Drawable?, packed: Boolean): Bitmap? {
        if (!packed || d == null || d is AdaptiveIconDrawable) return null
        val s = size
        val raw = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, s, s)
        d.draw(Canvas(raw))
        val px = IntArray(s * s)
        raw.getPixels(px, 0, s, 0, 0, s, s)
        val box = Rect(s, s, 0, 0)
        var solid = 0
        for (y in 0 until s) for (x in 0 until s) if (Color.alpha(px[y * s + x]) > 127) {
            box.union(x, y, x + 1, y + 1)
            solid++
        }
        if (solid == s * s) return raw
        val w = box.width()
        val h = box.height()
        // the shape of an iOS icon covers 95% of its square, a circle 79%
        if (w < s * 0.7f || h < s * 0.7f || abs(w - h) > s * 0.05f || solid < w * h * 0.9f) {
            raw.recycle()
            return null
        }
        // without its soft edge
        box.inset(1, 1)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        val e = s * 0.12f
        cv.drawBitmap(raw, box, RectF(-e, -e, s + e, s + e), p)
        cv.drawBitmap(raw, box, RectF(0f, 0f, s.toFloat(), s.toFloat()), p)
        raw.recycle()
        return out
    }

    private fun drawLegacy(cv: Canvas, d: Drawable, s: Int) {
        val probe = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, s, s)
        d.draw(Canvas(probe))
        val m = (s * 0.08f).toInt()
        val corners = intArrayOf(
            probe.getPixel(m, m), probe.getPixel(s - 1 - m, m),
            probe.getPixel(m, s - 1 - m), probe.getPixel(s - 1 - m, s - 1 - m),
        )
        val fullBleed = corners.all { Color.alpha(it) > 220 }
        if (fullBleed) {
            // Square artwork: scale it slightly so its own rounded corners fall outside the squircle.
            val e = (s * 0.04f).toInt()
            d.setBounds(-e, -e, s + e, s + e)
            d.draw(cv)
        } else {
            cv.drawColor(Color.WHITE)
            val inset = (s * 0.14f).toInt()
            d.setBounds(inset, inset, s - inset, s - inset)
            d.draw(cv)
        }
        probe.recycle()
    }

    /** Average colour, used for placeholders and the launch tint. */
    fun dominant(b: Bitmap): Int {
        val one = Bitmap.createScaledBitmap(b, 1, 1, true)
        val c = one.getPixel(0, 0)
        one.recycle()
        val a = Color.alpha(c).coerceAtLeast(1) / 255f
        return Color.rgb(
            (Color.red(c) / a).toInt().coerceIn(0, 255),
            (Color.green(c) / a).toInt().coerceIn(0, 255),
            (Color.blue(c) / a).toInt().coerceIn(0, 255),
        )
    }
}
