package com.therafsh.dlauncher

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.abs
import kotlin.math.sign

object Ui {
    var density = 3f
        private set
    private var fontScale = 1f

    /** Pixels per iPhone point: the 402 pt wide iPhone 17 layout stretched to this screen's width. */
    var ptScale = 3f
        private set

    fun init(c: Context) {
        val dm = c.resources.displayMetrics
        density = dm.density
        fontScale = c.resources.configuration.fontScale.coerceIn(0.85f, 1.3f)
        ptScale = minOf(dm.widthPixels, dm.heightPixels) / IosSpec.SCREEN_W
        Letters.init(c.applicationContext.resources)
    }

    /** iPhone points to pixels. */
    fun pt(v: Float) = v * ptScale

    fun dp(v: Float) = v * density
    fun px(v: Float) = (v * density + 0.5f).toInt()
    fun sp(v: Float) = v * density * fontScale

    fun exactly(px: Float) = View.MeasureSpec.makeMeasureSpec(px.toInt().coerceAtLeast(0), View.MeasureSpec.EXACTLY)
    fun exactly(px: Int) = View.MeasureSpec.makeMeasureSpec(px.coerceAtLeast(0), View.MeasureSpec.EXACTLY)
    val unspecified: Int get() = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)

    const val BLUE = 0xFF0A84FF.toInt()
    const val RED = 0xFFFF3B30.toInt()
    const val GREEN = 0xFF34C759.toInt()

    fun isDark(c: Context) =
        (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun tick(v: View) = v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    fun thump(v: View) = v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun clamp01(v: Float) = v.coerceIn(0f, 1f)
    fun progress(v: Float, from: Float, to: Float) = clamp01((v - from) / (to - from))

    fun withAlpha(color: Int, a: Float): Int =
        (color and 0x00FFFFFF) or ((clamp01(a) * 255f).toInt() shl 24)

    /** UIScrollView's rubber band: b = (1 - 1 / (x * c / d + 1)) * d, c = 0.55. */
    fun rubber(x: Float, d: Float, c: Float = 0.55f): Float {
        if (d <= 0f) return 0f
        val a = abs(x)
        return sign(x) * (1f - 1f / (a * c / d + 1f)) * d
    }

    /** The iOS icon outline: continuous corners with radius 0.26 × size (16.64 pt on a 64 pt icon). */
    fun squircle(left: Float, top: Float, size: Float, out: Path = Path()): Path =
        continuous(left, top, size, size, size * IosSpec.ICON_CORNER, out)

    // Apple's continuous ("squircle") corner, as drawn by CALayer cornerCurve = .continuous.
    // Offsets are in units of the radius: u runs back along the incoming edge, v along the outgoing one.
    private val CU = floatArrayOf(1.52866483f, 1.08849323f, 0.86840689f, 0.63149399f, 0.37282401f, 0.16906001f, 0.07491100f, 0f, 0f, 0f)
    private val CV = floatArrayOf(0f, 0f, 0f, 0.07491100f, 0.16906001f, 0.37282401f, 0.63149399f, 0.86840689f, 1.08849323f, 1.52866483f)

    fun continuous(left: Float, top: Float, w: Float, h: Float, radius: Float, out: Path = Path()): Path {
        out.reset()
        val half = minOf(w, h) / 2f
        if (radius >= half - 0.01f) {
            out.addRoundRect(RectF(left, top, left + w, top + h), half, half, Path.Direction.CW)
            return out
        }
        val r = minOf(radius, half / 1.52866483f)
        if (r <= 0f) {
            out.addRect(left, top, left + w, top + h, Path.Direction.CW)
            return out
        }
        val right = left + w
        val bottom = top + h
        // corners in drawing order: top-right, bottom-right, bottom-left, top-left
        val cx = floatArrayOf(right, right, left, left)
        val cy = floatArrayOf(top, bottom, bottom, top)
        val inX = floatArrayOf(1f, 0f, -1f, 0f)
        val inY = floatArrayOf(0f, 1f, 0f, -1f)
        val outX = floatArrayOf(0f, -1f, 0f, 1f)
        val outY = floatArrayOf(1f, 0f, -1f, 0f)
        fun px(c: Int, i: Int) = cx[c] - CU[i] * r * inX[c] + CV[i] * r * outX[c]
        fun py(c: Int, i: Int) = cy[c] - CU[i] * r * inY[c] + CV[i] * r * outY[c]
        out.moveTo(px(3, 9), py(3, 9))
        for (c in 0 until 4) {
            out.lineTo(px(c, 0), py(c, 0))
            out.cubicTo(px(c, 1), py(c, 1), px(c, 2), py(c, 2), px(c, 3), py(c, 3))
            out.cubicTo(px(c, 4), py(c, 4), px(c, 5), py(c, 5), px(c, 6), py(c, 6))
            out.cubicTo(px(c, 7), py(c, 7), px(c, 8), py(c, 8), px(c, 9), py(c, 9))
        }
        out.close()
        return out
    }

    fun continuous(r: RectF, radius: Float, out: Path = Path()): Path =
        continuous(r.left, r.top, r.width(), r.height(), radius, out)

    fun roundRect(r: RectF, radius: Float, out: Path = Path()): Path {
        out.reset()
        out.addRoundRect(r, radius, radius, Path.Direction.CW)
        return out
    }

    fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    fun pressable(pressColor: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(pressColor))
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }

    /** Top-left of [v] inside [ancestor]: layout position + translation - parent scroll (scale and rotation ignored). */
    fun offsetIn(v: View, ancestor: View?, out: FloatArray) {
        var x = 0f
        var y = 0f
        var cur: View = v
        while (cur !== ancestor) {
            x += cur.left + cur.translationX
            y += cur.top + cur.translationY
            val p = cur.parent as? View ?: break
            x -= p.scrollX
            y -= p.scrollY
            cur = p
        }
        out[0] = x
        out[1] = y
    }
}
