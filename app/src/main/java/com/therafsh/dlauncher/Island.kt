package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RenderEffect
import android.graphics.Shader
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/** The strip over the status bar: it hears the pulls from the top edge, and the island lives in it, with the signs beside it. */
@TargetApi(33)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Crown(private val bar: TopBar) : View(bar.s) {
    private enum class Shows { NOTHING, POWER, MUSIC }

    private val pt = bar.pt
    private var shows = Shows.NOTHING
    /** Its width, and how much of what it shows can be seen. */
    private val wide = Spr(TopBar.WIDE.toDouble()).tune(0.816, 0.512)
    private val clear = Spr(0.0).tune(1.0, 0.25)
    private val press = Spr(0.0).tune(0.694, 0.85)
    /** How much of the island itself is there. */
    private val body = Spr(0.0).tune(0.8, 0.4)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    /** Where it is right now, pixels. */
    val seen: RectF get() = if (box.isEmpty) bar.rest else box
    private val path = Path()
    private var charge: Array<Words>? = null
    private var time = 0.0
    /** How wide it will be when it has come to rest, points. */
    val reach get() = wide.to.toFloat()

    /** How much of the signs is there, and how black they are, left and right. */
    private val there = Spr(0.0).tune(1.0, 0.3)
    private val black = arrayOf(Spr(0.0).tune(1.0, 0.3), Spr(0.0).tune(1.0, 0.3))
    /** Somebody listens or looks: a dot in the island. */
    private val dot = Spr(0.0).tune(1.0, 0.3)
    private var dye = 0
    /** On the lock screen the name of the network stands in the place of the time. */
    private val named = Spr(0.0).tune(1.0, 0.3)
    private val place = StatusLine.Place()

    private val moving = arrayOf(clear, press, body, there, black[0], black[1], dot, named)
    private val beat = Beat({ bar.slow }) { dt ->
        time += dt
        wide.step(dt)
        for (q in moving) q.step(dt)
        invalidate()
        !(wide.near(0.05) && moving.all { it.near(0.003) })
    }

    /** The bars of the music move a few times a second, no more: the strip is there all the time. */
    private val dance = object : Runnable {
        override fun run() {
            removeCallbacks(this)
            if (shows != Shows.MUSIC || !bar.player.playing || !bar.on || !isAttachedToWindow || Saver.stillMusic) return
            time += STEP / 1000.0
            invalidate()
            postDelayed(this, STEP)
        }
    }

    private fun show(s: Shows) {
        shows = s
        wide.aim(when (s) {
            Shows.NOTHING -> bar.shape.w
            // on the iPhone 252 and 212
            Shows.POWER -> maxOf(bar.shape.w + 126.5f, 200f)
            Shows.MUSIC -> bar.shape.w + 86.5f
        }.coerceAtMost(402f - 2 * TopBar.EDGE).toDouble())
        bar.paint()
        clear.aim(if (s == Shows.NOTHING) 0.0 else 1.0)
        if (s != Shows.NOTHING) clear.x = minOf(clear.x, 0.3)
        beat.run()
        dance.run()
    }

    /** The settings have changed something about the island. */
    fun worn() {
        body.aim(if (bar.isle) 1.0 else 0.0)
        region()
        if (bar.isle) {
            show(shows)
            music()
        } else show(Shows.NOTHING)
        told()
    }

    /** A strip that is higher than the status bar takes the finger only from what is under the island, not from the app beside it. */
    private fun region() = post {
        val r = bar.rest
        rootSurfaceControl?.setTouchableRegion(if (bar.strip <= bar.band) null else Region(0, 0, bar.w, bar.band).also {
            it.op(Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()), Region.Op.UNION)
        })
    }

    private val over = Runnable { if (shows == Shows.POWER) show(if (bar.player.playing) Shows.MUSIC else Shows.NOTHING) }

    /** The cable is in, the battery has [percent]. */
    fun charge(percent: Int) {
        if (!bar.isle) return
        val size = 14.5f * fit
        charge = arrayOf(Words("Charging", size, Letters.SEMIBOLD, 90 * pt), Words("$percent%", size, Letters.SEMIBOLD, 60 * pt))
        show(Shows.POWER)
        removeCallbacks(over)
        postDelayed(over, 3500)
    }

    /** What it shows is smaller in a lower island. */
    private val fit get() = (bar.shape.h / TopBar.HIGH).coerceIn(0.55f, 1.2f)

    private val quiet = Runnable { if (shows == Shows.MUSIC && !bar.player.playing) show(Shows.NOTHING) }

    /** The lock screen, or an app over it, is in front: there the island shows nothing. [now]: nobody has seen the signs yet. */
    fun lock(on: Boolean, name: Boolean, now: Boolean) {
        named.aim(if (name) 1.0 else 0.0)
        if (now) named.snap(named.to)
        if (!on) music() else if (shows != Shows.NOTHING) show(Shows.NOTHING)
        beat.run()
    }

    /** [Saver] has changed. */
    fun saver() {
        dance.run()
        invalidate()
    }

    /** The player says something new. */
    fun music() {
        removeCallbacks(quiet)
        if (bar.guard || !bar.isle) return
        if (bar.player.playing) {
            if (shows == Shows.NOTHING) show(Shows.MUSIC) else dance.run()
        } else if (shows == Shows.MUSIC) {
            // a pause can be short
            postDelayed(quiet, if (bar.player.on == null) 0L else 4000L)
        }
        invalidate()
    }

    fun calm() {
        press.aim(0.0)
        beat.run()
    }

    // ---- the signs ----------------------------------------------------------------------------------------

    /** While the stage draws them in its pictures ours must not be seen over it. */
    var covered = false
        set(v) {
            field = v
            invalidate()
        }
    /** There is no status bar now: the app in front uses the whole screen, or a panel of the phone lies over everything. */
    var full = false
        set(v) {
            if (field == v) return
            field = v
            aim()
        }
    /** Notification Center comes or goes: it has signs of its own. When it has gone ours are back at once. */
    var sheet = false
        set(v) {
            if (field == v) return
            field = v
            aim(if (v) 0.3 else 0.13)
        }

    // what Control Center does with them
    private var drop = 0f
    private var mine = true
    private var left = 1f
    private var pale = 0f

    fun aim(time: Double = 0.3) {
        there.tune(1.0, time).aim(if (bar.ours && !full && !sheet) 1.0 else 0.0)
        beat.run()
    }

    /** Black signs or white ones, on each side; [now]: at once, for nobody sees them yet. */
    fun tone(blackLeft: Boolean, blackRight: Boolean, now: Boolean) {
        black[0].aim(if (blackLeft) 1.0 else 0.0)
        black[1].aim(if (blackRight) 1.0 else 0.0)
        if (now) for (q in black) q.snap(q.to)
        beat.run()
    }

    /** How black the right signs are, for the page that takes them along. */
    val dark get() = black[1].x.toFloat()

    /**
     * Control Center comes with the finger. The right signs go down with it, [drop] points so far; as long as they fit in this
     * strip they are drawn here ([mine]). Of the time [left] is left, and all signs turn white ([pale]).
     */
    fun along(drop: Float = 0f, mine: Boolean = true, left: Float = 1f, pale: Float = 0f) {
        if (drop == this.drop && mine == this.mine && left == this.left && pale == this.pale) return
        this.drop = drop
        this.mine = mine
        this.left = left
        this.pale = pale
        invalidate()
    }

    /** Something in [Signals] is different. */
    fun told() {
        val c = if (!bar.ours) 0 else if (bar.signals.sees) GREEN else if (bar.signals.hears) ORANGE else 0
        if (c != 0) dye = c
        dot.aim(if (c == 0) 0.0 else 1.0)
        beat.run()
        invalidate()
    }

    private fun signs(c: Canvas) {
        val a = Ui.clamp01(there.x.toFloat())
        if (covered || a < 0.004f) return
        val now = bar.signals.now
        bar.beside(place, wide.x.toFloat())
        val y = bar.mid
        val l = black[0].x.toFloat() * (1 - pale)
        val r = black[1].x.toFloat() * (1 - pale)
        c.save()
        c.scale(pt, pt)
        val n = Ui.clamp01(named.x.toFloat())
        bar.line.time(c, now, place, y, l, a * left * (1 - n))
        bar.line.carrier(c, now, y, l, a * left * n, place.time)
        if (mine) bar.line.right(c, now, place, y + drop, r, a)
        c.restore()
    }

    override fun onVisibilityChanged(v: View, visibility: Int) {
        super.onVisibilityChanged(v, visibility)
        if (visibility == VISIBLE) dance.run()
    }

    override fun onDraw(c: Canvas) {
        if (bar.ducked) return Proof.draw(c, Proof.stripX(width), Proof.STRIP_Y)
        val k = 1f + 0.06f * press.x.toFloat()
        val r = bar.rest
        val there = body.x.toFloat().coerceAtLeast(0f)
        val ww = wide.x.toFloat() * pt * (1f + 0.03f * press.x.toFloat()) * there
        val hh = r.height() * k * there
        val xm = bar.centre(wide.x.toFloat())
        // it cannot leave the screen, nor the strip
        val top = maxOf(0f, r.centerY() - hh / 2)
        box.set(xm - ww / 2, top, xm + ww / 2, minOf(height.toFloat(), top + hh))
        signs(c)
        if (there < 0.01f) return
        ink.color = Color.BLACK
        c.drawRoundRect(box, box.height() / 2, box.height() / 2, ink)
        if (dot.x > 0.004) {
            ink.color = dye
            ink.alpha = (255 * Ui.clamp01(dot.x.toFloat())).toInt()
            c.drawCircle(xm + minOf(21f, bar.shape.w / 2 - 9) * pt, r.centerY(), 3 * pt * there, ink)
        }
        val a = Ui.clamp01(clear.x.toFloat())
        if (a <= 0f || shows == Shows.NOTHING) return
        c.save()
        c.clipRect(box)
        val y = r.centerY()
        val pt = pt * fit
        if (shows == Shows.POWER) charge?.let {
            it[0].draw(c, box.left + 15 * pt, y, a)
            it[1].draw(c, box.right - 15 * pt - it[1].wide, y, a, GREEN)
            bar.glyph(c, R.drawable.glyph_bolt, box.right - 15 * pt - it[1].wide - 9 * pt, y, 17 * pt, GREEN, a)
        } else {
            val s = 24 * pt
            val x = box.left + 8 * pt
            path.reset()
            Ui.continuous(x, y - s / 2, s, s, 6.5f * pt, path)
            val art = bar.player.art
            c.save()
            c.clipPath(path)
            ink.color = Color.rgb(60, 60, 64)
            ink.alpha = (255 * a).toInt()
            c.drawRect(x, y - s / 2, x + s, y + s / 2, ink)
            if (art != null) {
                val side = minOf(art.width, art.height)
                src.set((art.width - side) / 2, (art.height - side) / 2, (art.width + side) / 2, (art.height + side) / 2)
                dst.set(x, y - s / 2, x + s, y + s / 2)
                c.drawBitmap(art, src, dst, ink)
            }
            c.restore()
            ink.color = Color.WHITE
            ink.alpha = (230 * a).toInt()
            for (i in 0 until 5) {
                val beatNow = if (!bar.player.playing) 0.0 else if (Saver.stillMusic) 0.7 else 0.5 + 0.5 * sin(time * (6.1 + 1.7 * i) + i * 1.9)
                val tall = (3.4f + 11f * beatNow.toFloat() * SHAPE[i]) * pt
                val bx = box.right - (28.5f - i * 4.3f) * pt
                c.drawRoundRect(bx, y - tall / 2, bx + 2.5f * pt, y + tall / 2, 1.25f * pt, 1.25f * pt, ink)
            }
        }
        c.restore()
    }

    private val src = Rect()
    private val dst = RectF()

    // ---- fingers ------------------------------------------------------------------------------------------

    private enum class Finger { NONE, LATE, WAIT, PULL, PAGE, DEAD }

    private var finger = Finger.NONE
    /** An app was still on its way home when the finger came. */
    private var late = false
    private var x0 = 0f
    private var y0 = 0f
    private var last = 0f
    private var speed: VelocityTracker? = null

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (finger == Finger.PAGE && e.actionMasked != MotionEvent.ACTION_DOWN) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE) last = e.rawY
            else if (e.actionMasked == MotionEvent.ACTION_CANCEL && last - y0 > ControlPage.SLACK * pt) bar.lost()
            return bar.curtain.touch(e)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestUnbufferedDispatch(e)
                x0 = e.rawX
                y0 = e.rawY
                last = y0
                if (bar.curtain.page != Curtain.Page.NONE) {
                    finger = Finger.PAGE
                    return bar.curtain.touch(e)
                }
                bar.notSoon()
                if (bar.s.shut) {
                    finger = Finger.DEAD
                    return true
                }
                speed?.recycle()
                speed = VelocityTracker.obtain().also { it.addMovement(e) }
                late = bar.s.busy
                if (late) {
                    finger = Finger.LATE
                    return true
                }
                finger = Finger.WAIT
                if (onIsland(e)) {
                    press.aim(1.0)
                    beat.run()
                }
                bar.curtain.prepare(page())
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                last = e.rawY
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                if (dy > 1f && finger != Finger.DEAD) bar.hold(true)
                if (finger == Finger.LATE && !bar.s.busy) {
                    finger = Finger.WAIT
                    bar.curtain.prepare(page())
                }
                if (finger == Finger.WAIT) {
                    if (dy > ControlPage.SLACK * pt && dy > abs(dx)) {
                        finger = Finger.PULL
                        calm()
                        bar.banner.hide()
                        bar.curtain.begin(page(), if (late) dy / pt else 0f)
                    } else if (abs(dx) > 16 * pt) {
                        finger = Finger.DEAD
                        calm()
                        bar.curtain.forget()
                        bar.hold(false)
                    }
                }
                if (finger == Finger.PULL) bar.curtain.pull(e.rawY / pt, dy / pt)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val up = e.actionMasked == MotionEvent.ACTION_UP
                val was = finger
                finger = Finger.NONE
                calm()
                // a tracker forgets everything when it hears that a touch has been taken away
                if (up) speed?.addMovement(e)
                speed?.computeCurrentVelocity(1000)
                var v = (speed?.yVelocity ?: 0f) / pt
                speed?.recycle()
                speed = null
                val dy = (if (up) e.rawY else last) - y0
                val down = dy > ControlPage.SLACK * pt && dy > abs(e.rawX - x0)
                // Android only takes a touch away that has come down quickly: it goes on without the finger
                val taken = !up && down
                if (taken) {
                    bar.lost()
                    v = maxOf(v, 900f)
                }
                if (was == Finger.PULL) {
                    // a busy phone may tell nothing between the first step and the last one, and that is no finger that rests
                    if (up && e.rawY - last > ControlPage.SLACK * pt) {
                        bar.curtain.pull(e.rawY / pt, dy / pt)
                        v = maxOf(v, 1000f * dy / pt / maxOf(1L, e.eventTime - e.downTime))
                    }
                    bar.curtain.release(if (up || taken) v else 0f)
                } else if (was == Finger.LATE || was == Finger.WAIT) {
                    if (was == Finger.WAIT) bar.curtain.forget()
                    // it can be over before there was a single move, and then the tracker knows no speed
                    v = maxOf(v, 1000f * dy / pt / maxOf(1L, e.eventTime - e.downTime))
                    if (down && v > 200f) bar.soon(page(), v)
                    else {
                        bar.hold(false)
                        if (up && was == Finger.WAIT && !down) tap(e)
                    }
                }
            }
        }
        return true
    }

    private fun page() = if (x0 > bar.base.right) Curtain.Page.CONTROL else Curtain.Page.NOTICE

    private fun onIsland(e: MotionEvent) = bar.isle && e.rawX > box.left && e.rawX < box.right && e.rawY < box.bottom + 4 * pt

    private fun tap(e: MotionEvent) {
        if (onIsland(e)) {
            if (shows == Shows.MUSIC) bar.openPlayer()
            return
        }
        // an app that uses the whole screen may have something up there
        val x = e.rawX
        val ms = e.eventTime - e.downTime
        if (full) postDelayed({ bar.s.tap(x, bar.strip + 3f, ms) }, 60)
    }

    private companion object {
        /** Milliseconds between two pictures of the music's bars. Each one costs the phone some work for as long as the music plays. */
        const val STEP = 160L
        val GREEN = Color.rgb(48, 209, 88)
        val ORANGE = Color.rgb(255, 146, 48)
        val SHAPE = floatArrayOf(0.6f, 0.9f, 1f, 0.75f, 0.5f)
    }
}

/** A new notification: a card of glass that comes out from behind the island. */
@TargetApi(33)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Banner(private val bar: TopBar) : View(bar.s) {
    private val pt = bar.pt
    private var note: Notice? = null
    private var title = Words("", 15f, Letters.SEMIBOLD, 1f)
    private var text: Words? = null
    private var ago = Words("", 13f, Letters.REGULAR, 1f)
    private var tall = 0f
    /** Its upper edge at rest. */
    private val top get() = (if (bar.isle) maxOf(bar.rest.bottom, bar.base.bottom) else bar.base.bottom) / pt + 8.2f

    private val sx = Spr(1.0)
    private val sy = Spr(1.0)
    private val mid = Spr(0.0)
    private val seen = Spr(0.0)
    private val fog = Spr(0.0)
    /** The finger pushes it up. */
    private var push = 0f
    private var out = false
    private var dark = false
    private var back: Pic? = null
    private var asked = 0

    init { visibility = GONE }

    private val pace = Pace()
    private val beat = Beat({ bar.slow }) { dt ->
        if (Edge.paces) pace.add(System.nanoTime(), "BANNER")
        for (q in arrayOf(sx, sy, mid, seen, fog)) q.step(dt)
        val r = if (Saver.noBlur) 0f else (fog.x.toFloat() * pt - 0.5f) / 0.57735f
        setRenderEffect(if (r > 0.6f) RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL) else null)
        invalidate()
        if (out && seen.x < 0.01) {
            hide()
            false
        } else !(sx.near(0.0005) && sy.near(0.0005) && mid.near(0.02) && seen.near(0.004) && fog.near(0.02)).also { if (it && Edge.paces) pace.tell(bar.s.fastest()) }
    }

    fun show(n: Notice) {
        val fresh = note == null || out
        note = n
        dark = Ui.isDark(bar.s)
        val ink = if (dark) Color.WHITE else Curtain.INK
        ago = Words(TopBar.ago(bar.s, n.time), 13f, Letters.REGULAR, 90 * pt, color = ink)
        title = Words(n.title, 15f, Letters.SEMIBOLD, (RIGHT - TEXT) * pt - ago.wide - 8 * pt, color = ink)
        text = if (n.text.isEmpty()) null else Words(n.text, 15f, Letters.REGULAR, (RIGHT - TEXT) * pt, 2, ink, 18 * pt)
        tall = 41.5f + 18f * (text?.lines ?: 0)
        bar.icon(n)
        removeCallbacks(over)
        postDelayed(over, 5200)
        if (!fresh) {
            // its upper edge stays where it is
            mid.aim((top + tall / 2).toDouble())
            bar.resize(this, ((top + tall + ROOM) * pt).toInt(), true)
            region()
            beat.run()
            return
        }
        val mine = ++asked
        back = null
        // by then it may be the next one that comes
        look(mine) { if (note != null) come() }
        // without a picture it comes all the same
        postDelayed({ if (mine == asked && visibility != VISIBLE && note != null) come() }, 260)
    }

    private fun come() {
        if (visibility == VISIBLE && !out) return
        out = false
        push = 0f
        sx.snap(0.2)
        sy.snap(0.3)
        mid.snap(-35.0)
        seen.snap(0.0)
        fog.snap(16.0)
        sx.tune(0.698, 0.728).aim(1.0)
        sy.tune(0.623, 0.487).aim(1.0)
        mid.tune(0.633, 0.628).aim((top + tall / 2).toDouble())
        seen.tune(0.7, 0.5).aim(1.0)
        fog.tune(0.7, 0.5).aim(0.0)
        bar.resize(this, ((top + tall + ROOM) * pt).toInt(), true)
        visibility = VISIBLE
        region()
        beat.run()
    }

    /** Only the card itself takes the finger from the app. */
    private fun region() = post {
        rootSurfaceControl?.setTouchableRegion(Region((LEFT * pt).toInt(), (top * pt).toInt(), ((LEFT + WIDE) * pt).toInt(), ((top + tall) * pt).toInt()))
    }

    private val over = Runnable { leave(0f) }

    /** Back behind the island. */
    private fun leave(v: Float) {
        if (visibility != VISIBLE || out) return
        out = true
        sx.tune(1.0, 0.28).aim(0.3)
        sy.tune(1.0, 0.28).aim(0.3)
        mid.tune(1.0, 0.28).aim(-20.0)
        mid.x += push
        mid.v = v.toDouble()
        push = 0f
        seen.tune(1.0, 0.22).aim(0.0)
        fog.tune(1.0, 0.25).aim(14.0)
        beat.run()
    }

    fun hide() {
        asked++
        removeCallbacks(over)
        beat.stop()
        note = null
        out = false
        back = null
        setRenderEffect(null)
        if (visibility == VISIBLE) {
            visibility = GONE
            bar.resize(this, 1, true)
        }
    }

    /** What it shows was taken back, or its icon has come. */
    fun changed() {
        val n = note ?: return
        if (Notices.list.none { it.key == n.key }) leave(0f) else invalidate()
    }

    /** The app goes on under the glass: a new picture of it from time to time. */
    private fun look(mine: Int, done: (() -> Unit)? = null) {
        if (Saver.noBlur) {
            back = null
            done?.invoke()
            return
        }
        val hh = ((top + 77.5f + 40) * pt).toInt()
        bar.s.shootUnder { q ->
            if (mine != asked) return@shootUnder
            if (q == null) {
                done?.invoke()
                return@shootUnder
            }
            bar.s.work.post {
                val p = q.soft(bar.w, bar.h, 3.5f, 4, hh)
                post {
                    if (mine == asked) {
                        back = p
                        invalidate()
                        done?.invoke()
                        postDelayed({ if (mine == asked && !out) look(mine) }, 380)
                    }
                }
            }
        }
    }

    private val glass = PictureGlass()
    private val halo = Halo()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val n = note ?: return
        val a = Ui.clamp01(seen.x.toFloat())
        val kx = sx.x.toFloat()
        val ky = sy.x.toFloat()
        val x = (LEFT + WIDE / 2) * pt
        val y = (mid.x.toFloat() + push) * pt
        r.set(x - WIDE / 2 * pt * kx, y - tall / 2 * pt * ky, x + WIDE / 2 * pt * kx, y + tall / 2 * pt * ky)
        val far = ROOM * pt
        c.drawRect(r.left - far, r.top - far, r.right + far, r.bottom + far, halo.paint(r, CORNER, pt * kx, pt * ky, (if (dark) 0.3f else 0.16f) * a, 9f, 6f))
        val b = back
        if (b != null) c.drawRect(r.left - 2, r.top - 2, r.right + 2, r.bottom + 2,
            glass.paint(b.shader, r, CORNER, if (dark) GlassLook.BANNER_DARK else GlassLook.BANNER_LIGHT, a, sx = pt * kx, sy = pt * ky))
        else {
            fill.color = if (dark) Color.argb((235 * a).toInt(), 44, 44, 48) else Color.argb((235 * a).toInt(), 245, 245, 248)
            c.drawPath(Ui.continuous(r, CORNER * pt * ky, path), fill)
        }
        c.save()
        c.translate(x, y)
        c.scale(kx, ky)
        c.translate(-WIDE / 2 * pt, -tall / 2 * pt)
        bar.picture(c, n, 13.9f * pt, tall / 2 * pt - 19 * pt, 38 * pt, a)
        val ty = 20.7f * pt
        title.draw(c, TEXT * pt, ty, a)
        ago.draw(c, RIGHT * pt - ago.wide, ty + 0.3f * pt, a * 0.55f)
        text?.draw(c, TEXT * pt, ty + 18 * pt, a)
        c.restore()
    }

    private var y0 = 0f
    private var moved = false
    private var speed: VelocityTracker? = null

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                y0 = e.rawY
                moved = false
                speed = VelocityTracker.obtain().also { it.addMovement(e) }
                removeCallbacks(over)
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                val d = (e.rawY - y0) / pt
                if (abs(d) > 6) moved = true
                if (moved && !out) {
                    push = if (d < 0) d else Ui.rubber(d, 60f)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speed?.addMovement(e)
                speed?.computeCurrentVelocity(1000)
                val v = (speed?.yVelocity ?: 0f) / pt
                speed?.recycle()
                speed = null
                val n = note
                when {
                    out || n == null -> {}
                    moved && (push < -18 || v < -300) -> leave(v)
                    moved || e.actionMasked == MotionEvent.ACTION_CANCEL -> {
                        mid.x += push
                        push = 0f
                        beat.run()
                        postDelayed(over, 3500)
                    }
                    else -> {
                        leave(0f)
                        bar.open(n)
                    }
                }
            }
        }
        return true
    }

    private companion object {
        /** Points: the card, and in it where the words begin and the time ends. */
        const val LEFT = 8.4f
        const val WIDE = 385.2f
        const val CORNER = 27f
        /** For the shadow, and for the moment when it goes a little too far. */
        const val ROOM = 30f
        const val TEXT = 64.1f
        const val RIGHT = 367.6f
    }
}
