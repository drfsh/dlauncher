package com.therafsh.dlauncher

import android.view.Choreographer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A spring described the way Apple describes them: a damping ratio and a response (seconds).
 * stiffness = (2π / response)², mass = 1 — the model behind UIKit, SwiftUI and SpringBoard.
 * It is advanced with the exact solution of the damped oscillator, so any frame time is stable,
 * and retargeting keeps the current velocity: every animation can be grabbed and redirected.
 */
class Spring(initial: Float = 0f, var damping: Float = 1f, var response: Float = 0.4f) {
    var value = initial
        private set
    var velocity = 0f
        private set
    var target = initial
        private set

    /** Seconds it still sits where it is before it starts to move. */
    var wait = 0f

    /** Rest threshold in value units: 0.5 for pixels, 0.001 for a 0..1 progress. */
    var precision = 0.5f
    var onUpdate: ((Float) -> Unit)? = null
    var isRunning = false
        private set
    private var onEnd: (() -> Unit)? = null

    fun set(damping: Float, response: Float): Spring {
        this.damping = damping
        this.response = response
        return this
    }

    fun animateTo(target: Float, velocity: Float = this.velocity, end: (() -> Unit)? = null) {
        this.target = target
        this.velocity = velocity
        onEnd = end
        if (!isRunning) {
            isRunning = true
            Motion.add(this)
        }
    }

    fun snapTo(v: Float) {
        halt()
        value = v
        target = v
        onUpdate?.invoke(v)
    }

    /** Stops where it is: keeps the value, drops the velocity and the pending end callback. */
    fun halt() {
        onEnd = null
        velocity = 0f
        if (isRunning) {
            isRunning = false
            Motion.remove(this)
        }
    }

    internal fun step(frame: Float): Boolean {
        var dt = frame
        if (wait > 0f) {
            dt -= wait
            wait = max(0f, wait - frame)
            if (dt <= 0f) return false
        }
        val w0 = 2.0 * PI / max(0.02f, response)
        val z = damping.toDouble()
        val x0 = (value - target).toDouble()
        val v0 = velocity.toDouble()
        val t = dt.toDouble()
        val x: Double
        val v: Double
        if (abs(z - 1.0) < 1e-3) {
            val e = exp(-w0 * t)
            val b = v0 + w0 * x0
            x = e * (x0 + b * t)
            v = e * (b - w0 * (x0 + b * t))
        } else if (z < 1.0) {
            val wd = w0 * sqrt(1.0 - z * z)
            val e = exp(-z * w0 * t)
            val b = (v0 + z * w0 * x0) / wd
            val c = cos(wd * t)
            val s = sin(wd * t)
            x = e * (x0 * c + b * s)
            v = e * (-z * w0 * (x0 * c + b * s) + (-x0 * wd * s + b * wd * c))
        } else {
            val sq = sqrt(z * z - 1.0)
            val r1 = -w0 * (z - sq)
            val r2 = -w0 * (z + sq)
            val c2 = (v0 - r1 * x0) / (r2 - r1)
            val c1 = x0 - c2
            val e1 = exp(r1 * t)
            val e2 = exp(r2 * t)
            x = c1 * e1 + c2 * e2
            v = c1 * r1 * e1 + c2 * r2 * e2
        }
        value = (target + x).toFloat()
        velocity = v.toFloat()
        onUpdate?.invoke(value)
        return abs(x) < precision && abs(v) < precision * 12
    }

    internal fun finish() {
        isRunning = false
        Motion.remove(this)
        value = target
        velocity = 0f
        onUpdate?.invoke(value)
        val e = onEnd
        onEnd = null
        e?.invoke()
    }
}

/** One Choreographer callback drives every running spring and ticker. [slowmo] stretches all motion in time. */
object Motion : Choreographer.FrameCallback {
    var slowmo = 1f
    private val springs = ArrayList<Spring>()
    private val tickers = ArrayList<(Float) -> Unit>()
    private var last = 0L
    private var posted = false

    fun add(s: Spring) {
        if (!springs.contains(s)) springs.add(s)
        post()
    }

    fun remove(s: Spring) {
        springs.remove(s)
    }

    /** A ticker receives the frame time in (slow-motion scaled) seconds. */
    fun addTicker(t: (Float) -> Unit) {
        if (!tickers.contains(t)) tickers.add(t)
        post()
    }

    fun removeTicker(t: (Float) -> Unit) {
        tickers.remove(t)
    }

    /** Duration helper for the few time-based effects (press highlight, fades). */
    fun ms(v: Long): Long = (v * slowmo).toLong()

    private fun post() {
        if (!posted) {
            posted = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        posted = false
        if (Saver.early(frameTimeNanos, last)) return post()
        val dt = if (last == 0L) 1f / 120f else ((frameTimeNanos - last) / 1e9f).coerceIn(0.0005f, 1f / 15f)
        last = frameTimeNanos
        val sdt = dt / slowmo.coerceAtLeast(0.1f)
        if (springs.isNotEmpty()) {
            for (s in springs.toTypedArray()) if (s.isRunning && s.step(sdt)) s.finish()
        }
        if (tickers.isNotEmpty()) {
            for (t in tickers.toTypedArray()) t(sdt)
        }
        if (springs.isNotEmpty() || tickers.isNotEmpty()) post() else last = 0L
    }
}

/** CSS / CAMediaTimingFunction cubic Bézier easing (x1, y1, x2, y2). */
class Ease(private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float) {
    private fun bx(t: Float) = ((1 - 3 * x2 + 3 * x1) * t + (3 * x2 - 6 * x1)) * t * t + 3 * x1 * t
    private fun by(t: Float) = ((1 - 3 * y2 + 3 * y1) * t + (3 * y2 - 6 * y1)) * t * t + 3 * y1 * t
    private fun dx(t: Float) = 3 * (1 - 3 * x2 + 3 * x1) * t * t + 2 * (3 * x2 - 6 * x1) * t + 3 * x1

    fun at(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        var t = x
        repeat(8) {
            val d = dx(t)
            if (abs(d) < 1e-5f) return@repeat
            t -= (bx(t) - x) / d
        }
        t = t.coerceIn(0f, 1f)
        return by(t)
    }

    companion object {
        /** kCAMediaTimingFunctionEaseInEaseOut: icon press release, edit buttons, folder hover. */
        val IN_OUT = Ease(0.42f, 0f, 0.58f, 1f)
        val OUT = Ease(0f, 0f, 0.58f, 1f)
        val IN = Ease(0.42f, 0f, 1f, 1f)
        /** The curve of implicit Core Animation changes. */
        val DEFAULT = Ease(0.25f, 0.1f, 0.25f, 1f)
        /** SpringBoard's jiggle loops. */
        val JIGGLE = Ease(0.36f, 0f, 0.63f, 1f)
    }
}

/** A time-based tween (for the few non-spring iOS effects), stretched by [Motion.slowmo]. */
class Tween(private val onValue: (Float) -> Unit) {
    var value = 0f
        private set
    private var from = 0f
    private var to = 0f
    private var elapsed = 0f
    private var duration = 0f
    private var delay = 0f
    private var ease: Ease = Ease.IN_OUT
    private var end: (() -> Unit)? = null
    private var running = false

    private val ticker: (Float) -> Unit = { dt -> step(dt) }

    fun start(target: Float, ms: Long, curve: Ease = Ease.IN_OUT, delayMs: Long = 0, done: (() -> Unit)? = null) {
        from = value
        to = target
        elapsed = 0f
        duration = ms / 1000f
        delay = delayMs / 1000f
        ease = curve
        end = done
        if (!running) {
            running = true
            Motion.addTicker(ticker)
        }
    }

    fun snap(v: Float) {
        stop()
        value = v
        onValue(v)
    }

    fun stop() {
        if (running) {
            running = false
            Motion.removeTicker(ticker)
        }
        end = null
    }

    private fun step(dt: Float) {
        elapsed += dt
        val t = if (duration <= 0f) 1f else ((elapsed - delay) / duration).coerceIn(0f, 1f)
        value = from + (to - from) * ease.at(t)
        onValue(value)
        if (elapsed - delay >= duration) {
            running = false
            Motion.removeTicker(ticker)
            val e = end
            end = null
            e?.invoke()
        }
    }
}
