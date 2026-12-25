package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.abs

/**
 * What a swipe back looks like: a round button with an arrow, like the one for going back in iOS 26, comes in from the side
 * with the finger. Its arrow is grey until the swipe has gone far enough. On the iPhone the page itself moves with the
 * finger and shows the one before; no app can know what that is in another app, so this has no model there.
 *
 * It belongs to the thread that the strips at the sides live on.
 */
@SuppressLint("ViewConstructor")
class BackHint(s: EdgeService, slow: () -> Double) : View(s) {
    private val pt = Ui.pt(1f)
    private var left = true
    private var dark = false
    /** A finger holds it. */
    private var held = false
    private var armed = false

    /** Points: how far its middle is from the edge, and its height on the screen. */
    private val far = Spr(HIDDEN)
    private val y = Spr(0.0).tune(1.0, 0.18)
    private val size = Spr(0.8)
    private val seen = Spr(0.0)
    private val lit = Spr(0.0).tune(1.0, 0.18)

    private val beat = Beat(slow) { dt ->
        for (q in arrayOf(far, y, size, seen, lit)) q.step(dt)
        invalidate()
        if (!held && (seen.x < 0.01 || far.x < HIDDEN + 1)) {
            visibility = GONE
            false
        } else !(far.near(0.05) && y.near(0.05) && size.near(0.001) && seen.near(0.004) && lit.near(0.004))
    }

    init { visibility = GONE }

    /** The finger is [d] points away from where it came down, [py] points below the upper edge. */
    fun pull(left: Boolean, d: Float, py: Float, armed: Boolean) {
        if (!held) {
            held = true
            this.left = left
            dark = Ui.isDark(context)
            far.snap(HIDDEN)
            y.snap(py.toDouble())
            size.snap(0.8)
            seen.snap(0.0)
            lit.snap(0.0)
            seen.tune(1.0, 0.15).aim(1.0)
            visibility = VISIBLE
        }
        val on = Ui.clamp01(d / ENOUGH)
        far.tune(1.0, 0.12).aim(Ui.lerp(HIDDEN.toFloat(), REST, on).toDouble() + Ui.rubber(maxOf(0f, d - ENOUGH), 46f, 0.3f))
        y.aim(py.toDouble())
        size.tune(0.6, 0.3).aim(if (armed) 1.08 else 0.8 + 0.12 * on)
        lit.aim(if (armed) 1.0 else 0.0)
        this.armed = armed
        beat.run()
    }

    /** The finger is gone. [back]: the swipe counts. */
    fun drop(back: Boolean) {
        if (!held) return
        held = false
        if (back) {
            far.tune(1.0, 0.3).aim(far.x + 10)
            size.tune(1.0, 0.25).aim(1.25)
            seen.tune(1.0, 0.25).aim(0.0)
        } else {
            far.tune(1.0, 0.3).aim(HIDDEN)
            size.tune(1.0, 0.3).aim(0.8)
            lit.aim(0.0)
        }
        beat.run()
    }

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeCap = Paint.Cap.ROUND
        it.strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val a = Ui.clamp01(seen.x.toFloat())
        if (a <= 0f) return
        c.save()
        if (!left) c.translate(width.toFloat(), 0f)
        c.scale(pt, pt)
        c.translate(if (left) far.x.toFloat() else -far.x.toFloat(), y.x.toFloat())
        // quick, it is a little longer than high
        val rush = (abs(far.v) / 6000).toFloat().coerceAtMost(0.12f)
        c.scale(size.x.toFloat() * (1 + rush), size.x.toFloat() * (1 - rush))
        ink.color = if (dark) Color.argb((240 * a).toInt(), 58, 58, 62) else Color.argb((245 * a).toInt(), 250, 250, 252)
        ink.setShadowLayer(9f, 0f, 2f, Color.argb((90 * a).toInt(), 0, 0, 0))
        c.drawCircle(0f, 0f, ROUND, ink)
        ink.clearShadowLayer()
        // the edge of glass, so that it is seen on its own colour too
        pen.strokeWidth = 0.7f
        pen.color = if (dark) Color.argb((80 * a).toInt(), 255, 255, 255) else Color.argb((38 * a).toInt(), 0, 0, 0)
        c.drawCircle(0f, 0f, ROUND - 0.35f, pen)
        val on = Ui.clamp01(lit.x.toFloat())
        pen.strokeWidth = 2.6f
        pen.color = if (dark) Color.WHITE else Color.BLACK
        pen.alpha = (255 * a * Ui.lerp(0.32f, 1f, on)).toInt()
        // back is to the left on either side, as on the iPhone
        path.reset()
        path.moveTo(3f, -7.5f)
        path.lineTo(-4.5f, 0f)
        path.lineTo(3f, 7.5f)
        c.drawPath(path, pen)
        c.restore()
    }

    companion object {
        /** Points: how large it is, and where it is when it cannot be seen and when the swipe is far enough. */
        const val ROUND = 22f
        const val HIDDEN = -32.0
        const val REST = 34f
        /** So far the finger has to go, see the strips. */
        const val ENOUGH = 26f
        /** How wide its window is. */
        const val WIDE = 130f
    }
}
