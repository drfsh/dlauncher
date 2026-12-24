package com.therafsh.dlauncher

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The movements of iOS 26.5 for opening, closing, the bottom swipe and the app switcher.
 * Every number was read from SpringBoard (docs/ios26-gesture-spec.md). Lengths are points of a
 * screen that is 402 wide, times are seconds. There is no Android class in this file, so
 * tools/gesture-check can run the recorded iPhone gestures through this very code.
 */

/** A spring given by damping ratio and response, solved exactly for any time step. */
class Spr(var x: Double) {
    var v = 0.0
    var to = x
    private var z = 1.0
    private var r = 0.3

    constructor(s: Spr) : this(s.x) {
        v = s.v; to = s.to; z = s.z; r = s.r
    }

    fun tune(damping: Double, response: Double): Spr {
        z = damping
        r = response
        return this
    }

    fun aim(target: Double): Spr {
        to = target
        return this
    }

    fun snap(value: Double) {
        x = value
        to = value
        v = 0.0
    }

    /**
     * The finger has moved on: a quick springy follower that also gets the pull of the first
     * milliseconds at once, so it does not hang behind.
     */
    fun follow(target: Double) {
        tune(Ios.TRACK[0], Ios.TRACK[1])
        val w = 2 * PI / r
        v += Ios.PUSH * w * w * (target - to)
        to = target
    }

    fun near(eps: Double, speed: Double = eps * 10) = abs(x - to) < eps && abs(v) < speed

    fun step(dt: Double) {
        if (dt <= 0.0) return
        val d = x - to
        if (d == 0.0 && v == 0.0) return
        val w = 2 * PI / r
        when {
            z < 1.0 -> {
                val a = z * w
                val wd = w * sqrt(1 - z * z)
                val e = exp(-a * dt)
                val c = cos(wd * dt)
                val s = sin(wd * dt)
                val b = (v + a * d) / wd
                x = to + e * (d * c + b * s)
                v = e * ((b * wd - a * d) * c - (d * wd + a * b) * s)
            }
            z == 1.0 -> {
                val e = exp(-w * dt)
                val b = v + w * d
                x = to + e * (d + b * dt)
                v = e * (b - w * (d + b * dt))
            }
            else -> {
                val q = sqrt(z * z - 1)
                val a = w * (z - q)
                val b = w * (z + q)
                val c2 = (v + a * d) / (a - b)
                val c1 = d - c2
                val ea = exp(-a * dt)
                val eb = exp(-b * dt)
                x = to + c1 * ea + c2 * eb
                v = -a * c1 * ea - b * c2 * eb
            }
        }
    }
}

/**
 * The size of the home screen while a finger pulls on it. In the launcher the news of the finger comes late and in
 * heaps, so each piece is worked in at the moment it happened: the motion is the one of a finger seen without delay.
 * All times are in seconds of the same clock.
 */
class Give {
    /** As it was at [at], when the last news happened; [spring] after the lift, until then the one of the pull. */
    private val x = Spr(1.0)
    private var at = 0.0
    /** The lift, which takes effect a frame later than the moves before it. */
    private var lift = Double.NaN
    private var free = true
    /** A finger has pulled and not let go yet. */
    val held get() = !free && lift.isNaN()

    fun pull(size: Double, time: Double) {
        // the first step is taken at once
        if (free) x.snap(size)
        else {
            if (!lift.isNaN()) lift = Double.NaN
            forward(time)
            x.aim(size)
        }
        x.tune(Ios.HOME_PULL[0], Ios.HOME_PULL[1])
        at = max(at, time)
        free = false
    }

    fun letGo(time: Double) {
        if (held) lift = max(at, time + LATE)
    }

    /** At rest with the size [size], from where it returns to the full one. */
    fun set(size: Double, time: Double) {
        x.snap(size)
        at = time
        lift = time
        free = false
    }

    private fun forward(time: Double) {
        if (time <= at) return
        x.step(time - at)
        at = time
    }

    /** The size at [time], or null when it is back at rest. */
    fun size(time: Double): Double? {
        if (free) return null
        if (time >= lift) {
            forward(lift)
            lift = Double.POSITIVE_INFINITY
            x.tune(Ios.HOME_SCALE[0], Ios.HOME_SCALE[1]).aim(1.0)
        }
        val now = Spr(x)
        now.step(time - at)
        if (lift != Double.POSITIVE_INFINITY || !now.near(0.0002, 0.004)) return now.x
        free = true
        lift = Double.NaN
        return null
    }

    private companion object {
        const val LATE = 0.016
    }
}

/** The settings of SpringBoard, as (damping ratio, response). */
object Ios {
    const val W = 402.0
    /** Corner radius of a full card, and of the icon at the end, both in card units (402 wide). */
    const val CORNER = 62.0
    const val ICON_CORNER = 104.5
    const val GAP = 24.0
    val TRACK = doubleArrayOf(0.577, 0.145)
    /** Seconds of the spring's pull that every new place of the finger adds as speed. */
    const val PUSH = 0.008
    val OPEN = doubleArrayOf(1.0, 0.24)
    val BACK = doubleArrayOf(0.845, 0.478)
    val TO_DECK = doubleArrayOf(0.94, 0.531)
    val FLY_IN = doubleArrayOf(0.845, 0.3)
    /** The other cards on the way home, and how they fade. */
    val FLY_HOME = doubleArrayOf(0.845, 0.41)
    val FADE_HOME = doubleArrayOf(1.0, 0.284)
    /** Sideways to another app. */
    val SLIDE = doubleArrayOf(0.845, 0.531)
    val DECK_OPEN = doubleArrayOf(0.954, 0.388)
    val DECK_HOME = doubleArrayOf(1.0, 0.378)
    /** A switcher without a single card closes again after this time (emptySwitcherDismissDelay). */
    const val EMPTY_DECK = 0.2
    /** The picture of an app fades into the app itself, with [ease] (SBCrossfadeView). */
    const val SWAP = 0.35
    val HOME_SCALE = doubleArrayOf(0.88, 0.7)
    /** The home screen while a finger pulls on it. */
    val HOME_PULL = doubleArrayOf(0.86, 0.15)
    val HOME_ALPHA = doubleArrayOf(1.0, 0.23)
    val BLUR = doubleArrayOf(0.776, 0.574)
    val DIM = doubleArrayOf(1.0, 0.314)
    val WALL = doubleArrayOf(1.3, 0.75)

    fun clamp01(x: Double) = min(1.0, max(0.0, x))
    fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t
    /** How far something goes when it is pulled [x] beyond its end; it never goes further than [range]. */
    fun rubber(x: Double, range: Double) = (1 - 1 / (x * 0.55 / range + 1)) * range
    /** How large the home screen of the height [H] is while a finger has pulled on it for [ty] points. */
    fun give(H: Double, ty: Double): Double {
        val x = ty / (H / 2)
        return if (x < 0) max(0.0, 1 - rubber(-x, 0.145)) else min(1.1, 1 + rubber(x, 0.145))
    }

    /** cubic-bezier(x1, y1, x2, y2) */
    private fun bezier(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        var lo = 0.0
        var hi = 1.0
        var t = x
        repeat(24) {
            val u = 1 - t
            if (3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t < x) lo = t else hi = t
            t = (lo + hi) / 2
        }
        val u = 1 - t
        return 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t
    }

    fun ease(x: Double) = bezier(0.25, 0.1, 0.25, 1.0, x)
    fun easeInOut(x: Double) = bezier(0.42, 0.0, 0.58, 1.0, x)
}

/** An icon on the home screen: left edge, centre height and size. */
class IconBox(val left: Double, val cy: Double, val size: Double) {
    val cx get() = left + size / 2
}

/**
 * Where the card is when the finger, which was at [x0] as the gesture began, has taken it along by ([dx], [ty]);
 * up is negative. On the home screen ([home]) no card hangs on the finger, but the others stand as if there were one.
 */
class Pull(H: Double, x0: Double, dx: Double, ty: Double, home: Boolean = false) {
    private val whole = if (home) 0.51 * H else 0.7 * H
    val linear = max(0.0, 1 + ty / whole)
    val s = if (home) small(linear) else scale(linear)
    val cx = Ios.W / 2 + dx + if (home) 0.0 else (1 - s) * (x0 - Ios.W / 2)
    val cy = H / 2 + (whole - H / 2) * ty / whole

    private companion object {
        /** Below the smallest card and beyond the full one there is only a rubber band. */
        fun scale(linear: Double) = when {
            linear < 0.4 -> 0.4 - Ios.rubber(0.4 - linear, 0.4)
            linear > 1.0 -> 1 + Ios.rubber(linear - 1, 0.05)
            else -> linear
        }

        /** A card that comes in over the home screen is never as large as the screen. */
        fun small(linear: Double) = when {
            linear < 0.7 -> 0.7 - Ios.rubber(0.7 - linear, 0.15)
            linear > 0.88 -> 0.88 + Ios.rubber((if (linear > 1) 1 + Ios.rubber(linear - 1, 0.05) else linear) - 0.88, 0.06)
            else -> linear
        }
    }
}

/**
 * The app as a card. Its container is a plain rectangle; inside it the picture is bent by three rows
 * (top, middle, bottom) that run at their own speeds, which gives the shape that is sucked into the icon.
 */
class CardMotion(private val H: Double) {
    val cx = Spr(Ios.W / 2)
    val cy = Spr(H / 2)
    /** Width of the container / 402. */
    val s = Spr(1.0)
    /** 0 = the content of a full screen, 1 = the square content of an icon. */
    val b = Spr(0.0)
    val corner = Spr(Ios.CORNER)
    val rows = arrayOf(Spr(0.0), Spr(0.0), Spr(0.0))
    var icon = IconBox(Ios.W / 2 - 32, H / 2, 64.0)
        private set
    private var toIcon = false
    private var cornerIn = -1.0
    private var cornerTo = Ios.CORNER
    private var injected = false
    /** Nothing has moved yet: the first step of the finger is taken at once. */
    private var resting = true

    private val springs = arrayOf(cx, cy, s, b, corner, rows[0], rows[1], rows[2])

    val w get() = Ios.W * s.x
    val content get() = H - (H - Ios.W) * b.x
    val h get() = content * s.x
    val left get() = cx.x - w / 2
    val top get() = cy.x - h / 2
    val bent get() = rows.any { abs(it.x) > 1e-4 }

    /** The icon picture on top of the card. */
    val iconAlpha
        get() = if (toIcon) 1 - Ios.ease((0.75 - b.x) / 0.35) else 1 - Ios.ease((0.85 - b.x) / 0.45)

    private fun side(i: IconBox): Double {
        val g = max(-1.0, min(1.0, (i.cy - H / 2) / (H / 2)))
        return if (g < 0) g * 0.75 else g
    }

    private fun rowResponse(base: Double, v: Double, g: Double, sign: Double): Double {
        val e = if (g < 0) 1 - sqrt(1 - v) else sqrt(v)
        return base * (1 + 0.5 * g * sign - e * g * sign)
    }

    private fun tuneRows(damping: Double, response: Double, sign: Double) {
        val g = side(icon)
        for (i in 0..2) rows[i].tune(damping, rowResponse(response, i / 2.0, g, sign))
    }

    fun full() {
        cx.snap(Ios.W / 2); cy.snap(H / 2); s.snap(1.0); b.snap(0.0); corner.snap(Ios.CORNER)
        rows.forEach { it.snap(0.0) }
        toIcon = false
        cornerIn = -1.0
        resting = true
    }

    /** From the icon to the full screen. */
    fun open(from: IconBox) {
        icon = from
        cx.snap(from.cx); cy.snap(from.cy); s.snap(from.size / Ios.W); b.snap(1.0); corner.snap(Ios.ICON_CORNER)
        rows.forEach { it.snap(1.0) }
        openOn()
    }

    /** The rest of an opening; also used when a finger let go of a card that was still opening. */
    private fun openOn() {
        toIcon = false
        resting = false
        for (q in springs) q.tune(Ios.OPEN[0], Ios.OPEN[1])
        tuneRows(Ios.OPEN[0], Ios.OPEN[1], -1.0)
        cx.aim(Ios.W / 2); cy.aim(H / 2); s.aim(1.0); b.aim(0.0)
        rows.forEach { it.aim(0.0) }
        corner.aim(Ios.W / 2)
        cornerIn = 0.015
        cornerTo = Ios.CORNER
    }

    fun pull(p: Pull) {
        if (toIcon || b.to != 0.0 || cornerIn >= 0) {
            // caught in flight: the content opens up again while the card follows the finger
            toIcon = false
            b.tune(Ios.OPEN[0], Ios.OPEN[1]).aim(0.0)
            tuneRows(Ios.OPEN[0], Ios.OPEN[1], -1.0)
            rows.forEach { it.aim(0.0) }
            corner.tune(Ios.OPEN[0], Ios.OPEN[1]).aim(Ios.CORNER)
            cornerIn = -1.0
        }
        if (resting) { cx.snap(p.cx); cy.snap(p.cy); s.snap(p.s) } else { cx.follow(p.cx); cy.follow(p.cy); s.follow(p.s) }
        resting = false
    }

    /** Let go with the speed ([vx], [vy]) of the finger, in points per second: into the icon. */
    fun home(to: IconBox, vx: Double, vy: Double) {
        icon = to
        toIcon = true
        resting = false
        val p = (to.cy - 102) / (H - 102)
        val flick = 1.4 * vy / H
        injected = flick != 0.0 && abs(s.v / flick) < 0.15
        if (injected) {
            s.v = max(-10.0, min(10.0, flick))
            if (abs(vx) > abs(cx.v)) cx.v = vx
            cy.v = 0.3 * vy
        }
        val layout = 0.8 * Ios.lerp(0.425, 0.375, p) * (1 - 0.3 * Ios.clamp01((-vy - 3000) / 2000))
        val place = 0.8 * Ios.lerp(0.45, 0.55, p) * (1 + 0.2 * Ios.clamp01((abs(vx) - 1000) / 3000))
        val bounce = Ios.lerp(0.8, 0.86, p)
        cx.tune(bounce, place).aim(to.cx)
        cy.tune(bounce, place).aim(to.cy)
        s.tune(0.84, 0.44).aim(to.size / Ios.W)
        b.tune(1.1, layout).aim(1.0)
        tuneRows(1.1, layout, 1.0)
        rows.forEach { it.aim(1.0) }
        corner.tune(1.1, layout).aim(Ios.W / 2)
        cornerIn = 0.13
        cornerTo = Ios.ICON_CORNER
    }

    /** Without an icon on the page the card fades away in the middle of the screen. */
    fun homeWithoutIcon(vx: Double, vy: Double) = home(IconBox(Ios.W / 2 - 32, H * 0.45, 64.0), vx, vy)

    fun back() {
        for (q in arrayOf(cx, cy, s)) q.tune(Ios.BACK[0], Ios.BACK[1])
        cx.aim(Ios.W / 2); cy.aim(H / 2); s.aim(1.0)
    }

    /** Takes over the height and size of another card, and how fast they change. */
    fun at(y: Spr, scale: Spr) {
        cy.x = y.x; cy.v = y.v
        s.x = scale.x; s.v = scale.v
    }

    fun toDeck(x: Double, y: Double, scale: Double) {
        for (q in arrayOf(cx, cy, s)) q.tune(Ios.TO_DECK[0], Ios.TO_DECK[1])
        cx.aim(x); cy.aim(y); s.aim(scale)
    }

    fun step(dt: Double) {
        if (cornerIn >= 0) {
            if (dt >= cornerIn) {
                corner.step(cornerIn)
                corner.aim(cornerTo)
                corner.step(dt - cornerIn)
                cornerIn = -1.0
            } else {
                corner.step(dt)
                cornerIn -= dt
            }
        } else corner.step(dt)
        for (q in springs) if (q !== corner) q.step(dt)
    }

    /** Has the card arrived, as far as an eye can tell? */
    val settled
        get() = cx.near(0.4, 12.0) && cy.near(0.4, 12.0) && s.near(0.0012, 0.03) && b.near(0.004, 0.08) &&
            rows.all { it.near(0.004, 0.08) }

    /**
     * The numbers of the bend for drawing: a point (u, v) of the content, 0..1, ends up at
     * left + w * x(u, v), top + h * y(v), linear between the three rows.
     */
    fun bend(out: Bend) {
        val a = icon.size / Ios.W
        val m = a / 0.4
        out.grow = (1 - (1 - m) * b.x) / (1 - (1 - a) * b.x)
        out.q = icon.left / Ios.W
        out.d = (icon.left - Ios.W / 2) / Ios.W
        out.p0 = rows[0].x
        out.p1 = rows[1].x
        out.p2 = rows[2].x
    }
}

class Bend {
    var grow = 1.0
    var q = 0.0
    var d = 0.0
    var p0 = 0.0
    var p1 = 0.0
    var p2 = 0.0

    fun row(v: Double) = if (v < 0.5) p0 + (p1 - p0) * v * 2 else p1 + (p2 - p1) * (v * 2 - 1)

    fun x(u: Double, v: Double): Double {
        val p = row(v)
        val c = 0.5 + 0.6 * d * p1
        return c + (u + 0.6 * (q - u) * p - c) * grow - 0.4 * d * (grow - 1)
    }

    fun y(v: Double) = 0.5 + (v + 0.6 * (0.5 - v) * row(v) - 0.5) * grow
}

/** What is behind the card: the home screen, its blur and dimming, the wallpaper, the status bar. */
class BackMotion {
    val scale = Spr(1.0)
    val alpha = Spr(1.0)
    val blur = Spr(0.0)
    val dim = Spr(0.0)
    val wall = Spr(1.0)
    private val all = arrayOf(scale, alpha, blur, dim, wall)
    private var bar0 = 1.0
    private var bar1 = 1.0
    private var barT = 0.0
    private var barFor = 0.35
    /** Nothing has moved yet behind the full app. */
    private var resting = false

    /** The status bar of the home screen; the one of the app is part of its picture. */
    var bar = 1.0
        private set

    private fun tune() {
        scale.tune(Ios.HOME_SCALE[0], Ios.HOME_SCALE[1])
        alpha.tune(Ios.HOME_ALPHA[0], Ios.HOME_ALPHA[1])
        blur.tune(Ios.BLUR[0], Ios.BLUR[1])
        dim.tune(Ios.DIM[0], Ios.DIM[1])
        wall.tune(Ios.WALL[0], Ios.WALL[1])
    }

    private fun barTo(v: Double, wait: Double, time: Double = 0.35) {
        if (v == bar1) return
        bar0 = bar
        bar1 = v
        barT = -wait
        barFor = time
    }

    fun home() {
        tune()
        scale.snap(1.0); alpha.snap(1.0); blur.snap(0.0); dim.snap(0.0); wall.snap(1.0)
        bar = 1.0; bar0 = 1.0; bar1 = 1.0; barT = 1.0
        resting = false
    }

    /** Behind an app: receded, blurred and dark. */
    fun behindApp() {
        tune()
        scale.snap(0.88); alpha.snap(0.95); blur.snap(20.0); dim.snap(0.5); wall.snap(1.0)
        bar = 0.0; bar0 = 0.0; bar1 = 0.0; barT = 1.0
        resting = true
    }

    fun toApp() {
        tune()
        resting = false
        scale.aim(0.88); alpha.aim(0.95); blur.aim(20.0); dim.aim(0.5); wall.aim(1.0)
        // blur and status bar are a little ahead of the card in every recording
        blur.step(0.007)
        barTo(0.0, -0.012)
    }

    /** The finger pulls the card. The first step is taken at once, then each part has its own spring. */
    fun pull(p: Pull) {
        tune()
        scale.aim(0.88)
        wall.aim(1.0)
        val a = 1 - 0.05 * p.linear
        val r = 20 * max(0.5, p.s)
        val d = 0.5 * max(0.4, p.s)
        if (resting) { alpha.snap(a); blur.snap(r); dim.snap(d) } else { alpha.aim(a); blur.aim(r); dim.aim(d) }
        resting = false
        barTo(0.0, 0.0)
    }

    /** A finger pulls on the home screen itself, which shrinks to [size]; the [first] step is taken at once. */
    fun give(size: Double, first: Boolean) {
        if (first) scale.snap(size) else scale.tune(Ios.HOME_PULL[0], Ios.HOME_PULL[1]).aim(size)
    }

    /** Over the home screen the cards come in, or they go again; its size stays with the finger. */
    fun cards(inside: Boolean) {
        alpha.aim(if (inside) 0.6 else 1.0); blur.aim(if (inside) 12.0 else 0.0)
        dim.aim(if (inside) 0.25 else 0.0); wall.aim(if (inside) 1.1 else 1.0)
    }

    fun toHome() {
        tune()
        resting = false
        scale.aim(1.0); alpha.aim(1.0); blur.aim(0.0); dim.aim(0.0); wall.aim(1.0)
        barTo(1.0, 0.072)
    }

    fun toDeck() {
        tune()
        resting = false
        scale.aim(0.95); alpha.aim(0.6); blur.aim(12.0); dim.aim(0.25); wall.aim(1.1)
        barTo(0.0, 0.0)
    }

    /** Into a switcher that has no cards ([open]), and out of it again. */
    fun empty(open: Boolean) {
        if (open) barTo(0.0, 0.0, 0.2) else barTo(1.0, 0.0, 0.8)
        if (open) toDeck() else toHome()
    }

    fun step(dt: Double) {
        for (q in all) q.step(dt)
        if (bar != bar1) {
            barT += dt
            bar = Ios.lerp(bar0, bar1, Ios.easeInOut(barT / barFor))
        }
    }

    val radius get() = max(0.0, blur.x)
    val settled get() = scale.near(0.0008, 0.02) && blur.near(0.15, 4.0) && dim.near(0.004, 0.1) && bar == bar1
}

enum class Goal { HOME, SWITCHER, STAY, OLDER, NEWER }

/**
 * Decides what the bottom swipe means, as SpringBoard does it: it looks at the finger once for every
 * touch event and once more for every frame of the screen. Its limits are millimetres, so [mm] is
 * the number of points per millimetre of the glass. A finger that has not moved for [rest] seconds
 * is taken as resting: the glass of an iPhone goes on reporting it, Android is silent then.
 */
class Judge(private val H: Double, private val mm: Double, private val rest: Double = 0.05) {
    /** Time, x and y of the finger; the first one is the touch itself. */
    private val t = ArrayList<DoubleArray>()
    /** The gesture began on the home screen. */
    var home = false
        private set
    /** There is a sample that has not been looked at. */
    private var fresh = false
    /** Time of the finger at the last look, and the clock at that moment. */
    private var stamp = 0.0
    private var clock = 0.0
    private var lastY = 0.0
    /** The way that started the gesture; it does not count. */
    private var lostX = 0.0
    private var lostY = 0.0
    /** The finger's place when the gesture began, and what of its way sideways the cards do not follow. */
    private var x0 = 0.0
    private var slack = 0.0
    private var lastX = 0.0
    /** The speed that means home; it gets harder to reach when the finger was slow. */
    private var fling = 0.0
    private var avg = 0.0
    private var dip = false
    private var still = 0.0
    private var knocked = false
    private var knock = false
    /** The last sample of the glass, how many were made up since, and what was known before them. */
    private var real = 0.0
    private var made = 0
    private var before: Known? = null

    private class Known(val fling: Double, val dip: Boolean, val cardsIn: Boolean, val pausedAt: Double)

    /** How often the finger was looked at since the gesture began. */
    var looks = 0
        private set
    val begun get() = looks > 0
    /** Travel of the finger (up is negative) when the other cards came in last; NaN before. */
    var pausedAt = Double.NaN
        private set
    /** The cards of the other apps are beside the one under the finger. */
    var cardsIn = false
        private set
    var vx = 0.0
        private set
    var vy = 0.0
        private set
    var goal = Goal.STAY
        private set

    /** The way of the finger since the gesture began. */
    val tx get() = if (begun) wayX - lostX else 0.0
    val ty get() = if (begun) wayY - lostY else 0.0
    /** When the finger was where it is taken to be. */
    val time get() = stamp
    /** Where the card is now; the others know another way up, [y]. */
    fun place(y: Double = ty) = Pull(H, x0, tx - slack, y, home)
    /** The whole way since the touch. */
    val wayX get() = t.last()[1] - t.first()[1]
    val wayY get() = t.last()[2] - t.first()[2]

    fun start(time: Double, x: Double, y: Double, home: Boolean = false) {
        t.clear()
        t.add(doubleArrayOf(time, x, y))
        this.home = home
        fresh = true
        looks = 0
        stamp = time; clock = time; real = time
        lastY = y
        fling = FLING * mm
        avg = 0.0; dip = false; still = 0.0; pausedAt = Double.NaN
        vx = 0.0; vy = 0.0
        goal = Goal.STAY
        cardsIn = false
        knocked = false; knock = false
        made = 0
        before = null
    }

    /** The mean of the speeds between the samples of the last [span] seconds, one pair more than fits. */
    private fun speed(span: Double, now: Double, axis: Int): Double {
        val n = t.size
        if (n < 2) return 0.0
        var k = 0
        while (k < n) {
            k++
            if (now - t[n - k][0] >= span) break
        }
        k = min(k, n - 1)
        var sum = 0.0
        for (i in 0 until k) {
            val a = t[n - 2 - i]
            val b = t[n - 1 - i]
            sum += (b[axis] - a[axis]) / (b[0] - a[0])
        }
        return sum / k
    }

    /** How far up the finger goes home without any speed. */
    val far
        get() = when {
            home -> Double.MAX_VALUE
            pausedAt.isNaN() -> 0.6 * H
            else -> max(0.4 * H, min(0.8 * H, 100 - pausedAt)) - (if (cardsIn) 0.0 else 50.0)
        }

    /** The card is still so large that the others need no way to get beside it. */
    val flat get() = !home && (1 - place().s) * Ios.W < 0.75 * Ios.GAP

    private val up get() = H - t.last()[2] >= 10 * mm
    private val paused get() = dip || still > 0.1

    private fun judge(): Goal {
        val x = t.last()[1]
        val y = t.last()[2]
        val pause = abs(fling)
        val g = when {
            vy < min(fling, -204 * mm) -> Goal.HOME
            vy < fling && vy < -0.5 * abs(vx) -> Goal.HOME
            -ty > far -> Goal.HOME
            abs(vx) > ARC * mm && abs(vy) < 0.5 * abs(vx) ->
                if (y + 0.15 * vy > H - 21 * mm || abs(ty) < 9 * mm) sideways(vx, x) else Goal.SWITCHER
            abs(tx) > 17 * mm && abs(ty) < 9 * mm -> sideways(tx, x)
            abs(vx) < pause && abs(vy) < pause -> Goal.SWITCHER
            vy > pause && abs(tx) < 17 * mm && abs(vx) <= abs(vy) -> Goal.STAY
            vy > 51 * mm || abs(ty) < 21 * mm -> if (abs(tx) < 10 * mm) Goal.STAY else sideways(vx, x)
            else -> Goal.SWITCHER
        }
        return if ((g == Goal.HOME || g == Goal.SWITCHER) && !up) Goal.STAY else g
    }

    /** To the right comes the app used before; turning back a quarter of the screen means staying. */
    private fun sideways(dir: Double, x: Double): Goal {
        val moved = x - t.first()[1]
        if (dir > 0 && moved < -Ios.W / 4 || dir < 0 && moved > Ios.W / 4) return Goal.STAY
        return if (dir > 0) Goal.OLDER else Goal.NEWER
    }

    /** A new place of the finger; the next [frame] looks at it. */
    fun move(time: Double, x: Double, y: Double) {
        // the end of a pause must not look like a jump
        while (made > 0 && time - t.last()[0] < 0.016) { t.removeAt(t.size - 1); made-- }
        made = 0
        if (time - t.last()[0] < 0.001) return
        t.add(doubleArrayOf(time, x, y))
        if (t.size > 256) t.removeAt(1)
        real = time
        fresh = true
    }

    /** The first five points only start the gesture; sideways nothing of the first step counts. */
    private fun begin() {
        val step = abs(t.last()[2] - lastY)
        lastY = t.last()[2]
        if (hypot(wayX, wayY) < SLOP) return
        lostX = wayX
        lostY = if (step < SLOP) wayY else max(-SLOP, min(SLOP, wayY))
        x0 = t.last()[1]
        slack = 0.0; lastX = 0.0
        looks = 1
        stamp = t.last()[0]
        measure(stamp)
        avg = speed(LONG, stamp, 2)
        goal = judge()
        gather()
    }

    private fun measure(at: Double) {
        vx = speed(SHORT, at, 1)
        vy = speed(SHORT, at, 2)
    }

    /** What SpringBoard works out for a touch event; [moved] is false when only time has passed. */
    private fun look(at: Double, moved: Boolean) {
        looks++
        // on the home screen only the way to the right counts, from the place furthest left
        if (home && !cardsIn) lostX = min(lostX, wayX)
        measure(at)
        if (-ty > far) { dip = false; avg = 0.0 }
        val a = speed(LONG, at, 2)
        // a finger that brakes hard is about to stop: the other cards may come
        if (moved && looks > 4 && up && !dip && (a - avg) / (at - stamp) > 2000) dip = true
        avg = a
        if (moved) stamp = at
        goal = judge()
        val slow = goal == Goal.SWITCHER && abs(vx) < 27 * mm && abs(vy) < 27 * mm
        fling = when {
            dip -> -134 * mm
            slow -> Ios.lerp(fling, -134 * mm, 0.2)
            else -> Ios.lerp(fling, FLING * mm, 1.0 / 7)
        }
        goal = judge()
        gather()
        // the faster the finger flies up, the less it takes the cards sideways, until the others are in
        if (pausedAt.isNaN()) slack += (tx - lastX) * 0.7 * min(1.0, max(0.0, -vy) / 6000)
        lastX = tx
    }

    /** The other cards come in, or go again when the finger is so high that it can only mean home. */
    private fun gather() {
        val high = -ty > far
        if (high) still = 0.0
        val was = cardsIn
        if (was && !knocked && goal == Goal.SWITCHER && abs(vx) < 51 * mm && abs(vy) < 51 * mm) knock()
        val wanted = was || paused || goal == Goal.OLDER || goal == Goal.NEWER ||
            goal != Goal.HOME && abs(tx) > Ios.GAP / place().s
        cardsIn = wanted && if (home) up || tx >= Ios.GAP else !high
        if (cardsIn == was) return
        if (cardsIn) pausedAt = ty else knocked = false
        if (cardsIn && !flat && !knocked && abs(vx) < ARC * mm) knock()
    }

    private fun knock() {
        knocked = true
        knock = true
    }

    /** Once per frame of the screen while the finger is down. True when the phone should knock softly. */
    fun frame(now: Double, dt: Double): Boolean {
        if (t.isEmpty()) return false
        val at = t.last()[0] + now - clock
        if (!fresh && begun && at - real > rest) {
            t.add(doubleArrayOf(at, t.last()[1], t.last()[2]))
            made++
            fresh = true
        }
        if (fresh) {
            take()
            clock = now
            if (made == 0) before = Known(fling, dip, cardsIn, pausedAt)
        }
        if (looks > 1) {
            val time = t.last()[0] + now - clock
            if (goal == Goal.STAY || goal == Goal.HOME) still = 0.0
            else if (goal == Goal.SWITCHER && max(abs(speed(SHORT, time, 1)), abs(speed(SHORT, time, 2))) < 3.33 * mm) still += dt
            if (!cardsIn && paused) look(time, false)
        }
        return knock.also { knock = false }
    }

    private fun take() {
        fresh = false
        if (begun) look(t.last()[0], true) else begin()
    }

    /** The finger left at [time]. A lift that comes late is not taken for a stop. */
    fun end(time: Double, x: Double, y: Double): Goal {
        if (made > 0 && time - real <= 0.1) {
            repeat(made) { t.removeAt(t.size - 1) }
            before?.let { fling = it.fling; dip = it.dip; cardsIn = it.cardsIn; pausedAt = it.pausedAt }
        }
        made = 0
        if (fresh) take()
        // the lift is one more sample, mostly at the place of the last one
        if (time - t.last()[0] >= 0.001) t.add(doubleArrayOf(time, x, y))
        if (!begun) begin()
        if (begun) { measure(t.last()[0]); goal = judge() }
        return goal
    }

    private companion object {
        /** Points until a touch is a gesture. */
        const val SLOP = 5.0
        const val SHORT = 1.0 / 24
        const val LONG = 0.25
        const val FLING = -51.0
        const val ARC = 208.0
    }
}

/** The app switcher: cards in a deck. [n] cards, the newest has index 0. */
object DeckShape {
    private const val B = 8.5
    private const val STEP = 0.123
    private const val A = -28.0
    private const val SCALE = 0.7
    private val MIN = ln((Ios.W * (1 - SCALE) / 2 - A) / Ios.W) / B
    /** Where a card comes to rest when it is the one looked at. */
    const val FRONT = 1.277

    fun depth(p: Double) = MIN + STEP * p
    private fun k(depth: Double) = 1 + 0.12 * depth
    fun scale(p: Double) = SCALE * k(depth(p))
    fun left(p: Double): Double {
        val z = depth(p)
        return Ios.W / 2 + k(z) * (Ios.W * exp(B * z) + A - Ios.W / 2)
    }

    fun centreX(p: Double) = left(p) + scale(p) * Ios.W / 2
    fun centreY(H: Double) = H / 2 - 0.01 * H

    fun alpha(p: Double, i: Double) = if (i < 0.5) 1.0 else 1 - Ios.clamp01(8 * (-depth(p) - 0.41))
    fun black(p: Double, i: Double) = if (i < 0.5) 0.0 else Ios.clamp01(-depth(p) - 0.152)
    fun frost(p: Double, i: Double) = if (i < 0.5) 0.0 else Ios.clamp01(1.3 * (-depth(p) - 0.152))
    fun head(p: Double) = 1 - Ios.clamp01(4.5 * (-depth(p) - 0.285))
    fun title(p: Double, i: Double): Double {
        val z = -depth(p)
        return (if (i < 0.5) 1.0 else 1 - Ios.clamp01(8.12 * (z - 0.1415))) * Ios.clamp01(40 * (z - 0.023))
    }

    /**
     * The position whose card has its left edge at [x]. As in iOS this leaves the perspective out and only
     * takes it off roughly, for the card at [near]: that is why a held card slips by a point or so.
     */
    fun at(x: Double, near: Double): Double {
        val w = x + Ios.W / 2 * SCALE * (k(depth(near)) - 1)
        val a = A + 1
        val z = if (w > a) ln((w - A) / Ios.W) / B else ln(1 / Ios.W) / B + (w - a) / Ios.W
        return (z - MIN) / STEP
    }

    /** Where the deck stands (position of the newest card) when it opens from an app. */
    fun start(n: Int) = when {
        n > 2 -> FRONT
        n == 2 -> 1.0
        else -> 0.0
    }

    /** Where a throw that would run out at [free] ends: the nearest place of rest that lies ahead of it. */
    fun rest(free: Double, speed: Double, end: Double): Double {
        if (end <= 0) return 0.0
        var best = 0.0
        var d = end
        for (i in 0..end.roundToInt()) {
            val r = FRONT + i
            if (abs(r - free) < d && (r - free) * speed >= 0) { d = abs(r - free); best = r }
        }
        return min(end, best)
    }
}

/**
 * The row of cards under the finger. In iOS the finger moves an ordinary scroll view; the held card gets the
 * scroll view's way as its own way on the screen, and the row goes where that card then belongs. Checked
 * against the numbers of SBDeckSwitcherModifier itself (tools/gesture-check).
 */
class DeckRow {
    /** The position of the newest card; see [DeckShape]. */
    var pos = 0.0
    /** The position of the newest card when the oldest one is in the middle. */
    var end = 0.0

    private var way = REST
    private var to = 0.0
    private val spring = Spr(0.0)
    val moving get() = way != REST

    // the scroll view: where the pan began and where it is now, held back beyond the two ends
    private var fingerFrom = 0.0
    private var from = 0.0
    private var scroll = 0.0

    // the held card: its place, the finger and the scroll view when it was taken
    private var card = 0.0
    private var cardAt = 0.0
    private var fingerAt = 0.0
    private var scrollAt = 0.0
    private var into = 0.0
    private var slip = 0.0

    // speeds in cards per second
    private var mark = 0.0
    private var markAt = Long.MIN_VALUE / 2
    private var last = 0.0
    private var v0 = 0.0
    private var v1 = 0.0
    private var x1 = 0.0
    private var at1 = 0L
    private var f0 = 0.0
    private var f1 = 0.0

    fun place(p: Double) {
        pos = p
        way = REST
        markAt = Long.MIN_VALUE / 2
    }

    /** A finger is down: whatever moves stops. True when something did. */
    fun stop(now: Long): Boolean {
        val was = moving
        if (was) { way = REST; note(now) }
        return was
    }

    private fun note(now: Long) { mark = pos; markAt = now; last = 0.0 }

    /** The finger at [x] has begun to move the row; [index] is the card under it. */
    fun grab(x: Double, index: Double, now: Long) {
        way = REST
        fingerFrom = x
        from = when {
            pos < 0 -> -slack(-pos)
            pos > end -> end + slack(pos - end)
            else -> pos
        }
        scroll = pos
        slip = 0.0
        x1 = x; at1 = now
        f0 = 0.0; f1 = 0.0; v0 = 0.0; v1 = 0.0
        take(x, index)
        move(x, along(), now)
    }

    /** The finger goes on to [x]. [newer] is the card that has run under it by now, NaN when it is still the same. */
    fun drag(x: Double, index: Double, newer: Double, now: Long) {
        val q = from + (x - fingerFrom) / Ios.W
        scroll = when {
            q < 0 -> -band(-q)
            q > end -> end + band(q - end)
            else -> q
        }
        card = index
        var p = along()
        if (!newer.isNaN()) {
            take(x, newer)
            val r = along()
            slip += r - p
            p = r
        }
        move(x, p, now)
    }

    private fun take(x: Double, index: Double) {
        card = index
        cardAt = pos - index
        fingerAt = x
        scrollAt = scroll
        into = x - DeckShape.left(cardAt)
    }

    private fun along(): Double {
        val near = scroll - card
        val left = fingerAt + (scroll - scrollAt) * Ios.W - into * DeckShape.scale(near) / DeckShape.scale(cardAt)
        return DeckShape.at(left, near) + card
    }

    private fun move(x: Double, p: Double, now: Long) {
        val next = if (end < 1) scroll else p - slip
        // the finger's own speed, and the row's over at least 9 ms; the row's counts when both go the same way
        val ms = now - at1
        if (ms > 0) { f0 = f1; f1 = (x - x1) / Ios.W / (ms / 1000.0); x1 = x; at1 = now }
        val finger = 0.75 * f0 + 0.25 * f1
        val dt = (now - markAt) / 1000.0
        val row = if (dt > 0.009 && dt < 5) (next - mark) / dt else if (dt < 0.2) last else 0.0
        if (dt > 0.009) { mark = next; markAt = now; last = row }
        v0 = v1
        v1 = if (row * finger > 0) row else finger
        pos = next
    }

    /** The finger is off: three parts of the speed before the last one and one part of the last. */
    fun letGo(now: Long) {
        val v = if (now - at1 > STILL) 0.0 else 0.75 * v0 + 0.25 * v1
        val free = pos + v * REACH
        when {
            pos < 0 || pos > end -> {
                // let go outside: back at ten times the distance per second
                val edge = if (pos < 0) 0.0 else end
                back(edge, 2 * PI / 10, v - 10 * (pos - edge))
            }
            else -> {
                way = SLOWING
                to = if (free < 0 || free > end) free else DeckShape.rest(free, v, end)
            }
        }
    }

    /** A spring takes the row to [edge]. */
    fun back(edge: Double, response: Double, speed: Double = 0.0) {
        way = SPRING
        spring.snap(pos)
        spring.v = speed
        spring.tune(1.0, response).aim(edge)
    }

    /** True while the row moves by itself. */
    fun step(dt: Double, now: Long): Boolean {
        if (way == SLOWING) {
            pos = to + (pos - to) * exp(-SLOW * dt)
            val edge = if (to < 0) 0.0 else if (to > end) end else to
            if (edge != to && (pos - edge) * (to - edge) > 0) {
                // over the end: a spring takes over with the speed the row has there
                val late = -ln((pos - to) / (edge - to)) / SLOW
                pos = edge
                back(edge, 2 * PI / 12.9, SLOW * (to - edge))
                spring.step(late)
                pos = spring.x
            } else if (abs(pos - to) < 0.0008) { pos = to; way = REST }
        } else if (way == SPRING) {
            spring.step(dt)
            pos = spring.x
            if (spring.near(0.0008, 0.01)) { pos = spring.to; way = REST }
        }
        if (!moving) return false
        note(now)
        return true
    }

    private companion object {
        const val REST = 0
        const val SLOWING = 1
        const val SPRING = 2
        /** The scroll view keeps .993 of its speed every millisecond. */
        val SLOW = -1000 * ln(0.993)
        const val REACH = 0.993 / (1 - 0.993) / 1000
        /** A finger that has not moved for so long (ms) throws nothing. */
        const val STILL = 50
        private const val RUBBER = 0.55
        fun band(q: Double) = 1 - 1 / (q * RUBBER + 1)
        fun slack(y: Double) = (1 / (1 - min(y, 0.9)) - 1) / RUBBER
    }
}

/** The cards of the other apps while the finger holds the front one: older ones left of it, newer ones right. */
class SideMotion(private val H: Double) {
    private val older = Spr(0.0)
    private val newer = Spr(0.0)
    val y = Spr(H / 2)
    val s = Spr(1.0)
    val alpha = Spr(1.0)
    private val all = arrayOf(older, newer, y, s)
    /** Runs from 0 to 1 whenever they come in or go away. */
    private val turn = Spr(1.0)
    private var inside = false
    /** They have been on the screen in this gesture. */
    private var known = false

    /** Centre of the [k]th older card, or of the -[k]th newer one. */
    fun x(k: Int) = if (k > 0) older.x - (k - 1) * STEP * s.x else newer.x - (k + 1) * STEP * s.x
    fun vx(k: Int) = if (k > 0) older.v - (k - 1) * STEP * s.v else newer.v - (k + 1) * STEP * s.v

    /** Out of sight at both sides of a full app. */
    fun full() {
        park(1.0)
        alpha.snap(1.0)
        turn.snap(1.0)
        inside = false
        known = false
    }

    private fun park(z: Double) {
        older.snap(-z * EDGE); newer.snap(Ios.W + z * EDGE); y.snap(H / 2); s.snap(z)
    }

    /** The finger has moved, or it rests and [j] has made up its mind. */
    fun pull(j: Judge) {
        val q = j.place(travel(j))
        alpha.snap(1.0)
        if (j.cardsIn != inside) {
            inside = j.cardsIn
            if (!j.flat) {
                turn.snap(0.0)
                turn.tune(0.845, 0.531).aim(1.0)
                if (inside && !known && !j.home) {
                    // only their way in from the side is seen, the size is right from the start
                    older.snap(older.x + j.tx); newer.snap(newer.x + j.tx); y.snap(q.cy); s.snap(q.s)
                }
            }
            known = known || inside
        }
        val near = inside || j.flat
        val z = if (near) q.s else max(0.8, j.place().s)
        val a = if (near) q.cx - STEP * z else -z * EDGE
        val b = if (near) q.cx + STEP * z else Ios.W + z * EDGE
        val h = if (near) q.cy else H / 2
        when {
            // the longer they are in the faster they follow
            !turn.near(0.002, 0.02) -> {
                val r = if (inside) 1 - (1 - turn.x) * (1 - min(1.0, abs(j.tx) / Ios.W)) else 0.0
                for (p in all) p.tune(Ios.FLY_IN[0], Ios.lerp(Ios.FLY_IN[1], Ios.TRACK[1], r))
                older.aim(a); newer.aim(b); y.aim(h); s.aim(z)
            }
            inside -> { older.follow(a); newer.follow(b); y.follow(h); s.follow(z) }
            else -> { older.snap(a); newer.snap(b); y.snap(h); s.snap(z) }
        }
    }

    /** Their heights and size have their own rubber band, softer than that of the front card. */
    private fun travel(j: Judge): Double {
        if (j.home) return j.ty
        val y0 = 100 - j.far
        val y1 = if (j.pausedAt.isNaN()) y0 else min(j.pausedAt, y0)
        if (j.ty >= y1) return j.ty
        val range = j.far + y1
        if (range <= 0) return j.ty
        val n = min(1.0, (y1 - j.ty) / range)
        val soft = y1 - 0.25 * range * (1 - (2 * n - 1) * (2 * n - 1))
        return Ios.lerp(soft, j.ty, min(1.0, abs(j.tx) / (Ios.W / 4)))
    }

    private fun go(spring: DoubleArray, a: Double, b: Double) {
        for (p in all) p.tune(spring[0], spring[1])
        older.aim(a); newer.aim(b); y.aim(H / 2); s.aim(1.0)
        turn.snap(1.0)
    }

    /** With the front card, which becomes the full app again. */
    fun back() = go(Ios.BACK, -EDGE, Ios.W + EDGE)

    /** Away and out of sight while the front card flies into its icon. */
    fun home() {
        go(Ios.FLY_HOME, -EDGE, Ios.W + EDGE)
        alpha.tune(Ios.FADE_HOME[0], Ios.FADE_HOME[1]).aim(0.0)
    }

    /** The app [d] places away becomes the full one: +1 the older neighbour, -1 the newer one. */
    fun slide(d: Int) = go(Ios.SLIDE, Ios.W / 2 + (d - 1) * STEP, Ios.W / 2 + (d + 1) * STEP)

    /** The [d]th of them has become the full screen. */
    fun arrived(d: Int) = abs(x(d) - Ios.W / 2) < 0.4 && abs(vx(d)) < 12 && y.near(0.4, 12.0) && s.near(0.0012, 0.03)

    /** After [slide] was stopped by a finger: the neighbours of the new front card. The old one is at [cx]. */
    fun shift(d: Int, cx: Double, v: Double) {
        if (d > 0) {
            older.x = x(2); older.v = vx(2)
            newer.x = cx; newer.v = v
        } else {
            newer.x = x(-2); newer.v = vx(-2)
            older.x = cx; older.v = v
        }
    }

    fun step(dt: Double) {
        for (p in all) p.step(dt)
        alpha.step(dt)
        turn.step(dt)
    }

    private companion object {
        const val STEP = Ios.W + Ios.GAP
        /** From the middle of a card out of sight to the edge of the screen. */
        const val EDGE = Ios.W / 2 + Ios.GAP
    }
}
