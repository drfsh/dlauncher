package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout

/** What the [Curtain] shows. All lengths are points, all times seconds. */
interface Sheet {
    /** The finger has begun to pull it in. */
    fun begin()

    /** The finger is at [y] and has gone [way] down since it touched the screen. */
    fun pull(y: Float, way: Float)

    /** It has let go, [v] points a second fast. */
    fun release(v: Float)

    /** A finger on the open page. */
    fun touch(e: MotionEvent, v: VelocityTracker)

    /** Goes away by itself. */
    fun close()

    /** Moves on; is there more to come? */
    fun step(dt: Double): Boolean

    /** It cannot be seen any more. */
    val gone: Boolean

    fun draw(c: Canvas)

    /** Something it shows has changed: the notifications, a switch, the player. */
    fun changed()

    /** The picture of the screen behind it is there, and the blurred one. */
    fun behind()

    fun end()
}

/** The window for a page that is pulled down from the top. It is not there at all as long as there is no finger. */
@TargetApi(33)
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Curtain(private val bar: TopBar) : FrameLayout(bar.s) {
    enum class Page { NONE, CONTROL, NOTICE }

    var page = Page.NONE
        private set
    private var sheet: Sheet? = null
    private val control by lazy { ControlPage(bar, this) }
    private val notice by lazy { NoticePage(bar, this) }

    /** The screen as it was when the finger came, and blurred for the glass. */
    var pic: Pic? = null
        private set
    var soft: Pic? = null
        private set
    /** For how long [pic] has been there. */
    var since = 0.0
        private set
    private var asked = 0
    private var held = false
    /** The finger, and how far the page still is behind one that was heard late. */
    private var at = 0f
    private var way = 0f
    private val lag = Spr(0.0).tune(1.0, 0.3)
    private val plain = Paint()
    private val still = object : View(bar.s) {
        override fun onDraw(c: Canvas) {
            plain.shader = pic?.shader ?: return
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), plain)
        }
    }
    private val back = SoftFrame(bar.s).also { it.addView(still, LayoutParams(-1, -1)) }
    private val front = object : View(bar.s) {
        override fun onDraw(c: Canvas) {
            sheet?.draw(c)
        }
    }

    init {
        visibility = GONE
        addView(back, LayoutParams(-1, -1))
        addView(front, LayoutParams(-1, -1))
    }

    private val pace = Pace()
    private val beat = Beat({ bar.slow }) { dt ->
        val q = sheet
        if (q == null) false else {
            if (Edge.paces) pace.add(System.nanoTime(), page.name)
            if (pic != null) since += dt
            if (held && lag.x > 0.5) {
                lag.step(dt)
                q.pull(at - lag.x.toFloat(), way - lag.x.toFloat())
            }
            val more = q.step(dt)
            if (q.gone && !held) {
                hide()
                false
            } else {
                front.invalidate()
                (more || held || pic != null && since < 0.3).also { if (!it && Edge.paces) pace.tell(bar.s.fastest()) }
            }
        }
    }

    fun run() = beat.run()

    fun invalidateAll() {
        if (page == Page.NONE) return
        sheet?.changed()
        run()
    }

    fun notices() {
        if (page == Page.NOTICE) invalidateAll()
    }

    /** A finger is on the edge and will bring [p]: everything that takes its time is done now. */
    fun prepare(p: Page) {
        if (page != Page.NONE) return
        val mine = ++asked
        pic = null
        soft = null
        since = 0.0
        bar.resize(this, bar.h, true)
        visibility = VISIBLE
        // without a picture the page is only darker, see ControlPage
        if (bar.s.secret || Saver.noBlur) return
        bar.s.shootDisplay(p) { q ->
            if (q == null || mine != asked) return@shootDisplay
            pic = q
            still.invalidate()
            sheet?.behind()
            if (page != Page.NONE) run()
            bar.s.work.post {
                val f = Behind(null, q).soft(bar.w, bar.h, ControlPage.BLUR, 8)
                post {
                    if (mine == asked) {
                        soft = f
                        sheet?.behind()
                        if (page != Page.NONE) run()
                    }
                }
            }
        }
    }

    /** It was only a tap. */
    fun forget() {
        if (page == Page.NONE) hide()
    }

    /** [late]: the way that the finger has gone before it was heard. */
    fun begin(p: Page, late: Float = 0f) {
        lag.snap(late.toDouble())
        lag.aim(0.0)
        page = p
        sheet = if (p == Page.CONTROL) control else notice
        back.visibility = if (p == Page.CONTROL) VISIBLE else GONE
        held = true
        bar.crown.sheet = p == Page.NOTICE
        sheet?.begin()
        run()
    }

    fun pull(y: Float, down: Float) {
        at = y
        way = down
        sheet?.pull(y - lag.x.toFloat(), down - lag.x.toFloat())
        run()
    }

    fun release(v: Float) {
        Edge.log("$page let go at ${at.toInt()}, ${v.toInt()} a second")
        held = false
        lag.snap(0.0)
        sheet?.release(v)
        run()
    }

    fun close() {
        Edge.log("$page closes")
        bar.sweep()
        held = false
        lag.snap(0.0)
        sheet?.close()
        run()
    }

    fun hide() {
        bar.sweep()
        asked++
        beat.stop()
        if (Edge.paces) pace.tell(bar.s.fastest())
        sheet?.end()
        sheet = null
        page = Page.NONE
        held = false
        bar.crown.sheet = false
        bar.crown.along()
        back.cover(null)
        back.alpha = 1f
        visibility = GONE
        bar.resize(this, bar.h, false)
        bar.hold(false)
        pic = null
        soft = null
    }

    /** The screen behind, [sigma] pixels blurred, [seen] of it. */
    fun behind(sigma: Float, seen: Float) {
        if (pic == null) {
            back.visibility = INVISIBLE
            return
        }
        back.visibility = VISIBLE
        back.alpha = seen
        back.cover { c, s ->
            val a = s.faint(sigma)
            if (a < 1f) s.sharp(c)
            if (a > 0f) s.blurred(c, a)
        }
    }

    // ---- fingers on the open page ---------------------------------------------------------------------

    private var speed: VelocityTracker? = null

    override fun onTouchEvent(e: MotionEvent) = touch(e)

    /** Also what the strip at the top hears while a page is open. */
    fun touch(e: MotionEvent): Boolean {
        val q = sheet ?: return true
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            requestUnbufferedDispatch(e)
            speed?.recycle()
            speed = VelocityTracker.obtain()
            held = true
        }
        val v = speed ?: return true
        // it forgets everything when it hears that a touch has been taken away
        if (e.actionMasked != MotionEvent.ACTION_CANCEL) v.addMovement(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) held = false
        q.touch(e, v)
        if (!held) {
            v.recycle()
            speed = null
        }
        run()
        return true
    }

    companion object {
        val INK = Color.rgb(17, 17, 17)
    }
}
