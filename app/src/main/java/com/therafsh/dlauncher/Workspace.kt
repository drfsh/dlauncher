package com.therafsh.dlauncher

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The paged home screen. Every icon of every page is a child, placed by translation at
 * page × width + its cell, and the pages scroll with scrollX — so a drag can carry an icon
 * across pages without reparenting. The App Library is the extra page after the last one.
 *
 * Paging follows UIScrollView: finger tracking with the 0.55 rubber band at the ends, then the
 * target page from the projected position (fast deceleration, 0.099 s) and a snap with the
 * measured spring (0.88, 0.39) that carries the finger's velocity.
 */
class Workspace(c: Context) : FrameLayout(c) {
    interface Listener {
        fun onScroll(x: Float, pageF: Float)
        fun onScrollActive(active: Boolean)
        fun onPull(dy: Float)
        fun onPullEnd(dy: Float, vy: Float)
        fun onEmptyLongPress(x: Float, y: Float)
        fun onEmptyTap()
    }

    var listener: Listener? = null
    var pageCount = 1
        set(v) {
            field = v.coerceAtLeast(1)
            if (!dragging && !scroll.isRunning) snapToPage(currentPage.coerceAtMost(maxPage), false)
        }
    var hasLibrary = true
    var pullEnabled = true
    var scrollEnabled = true

    val maxPage: Int get() = pageCount - 1 + if (hasLibrary) 1 else 0
    val pageW: Float get() = width.toFloat().coerceAtLeast(1f)
    val pageF: Float get() = scroll.value / pageW

    /** The page the workspace is on or snapping to. */
    var currentPage = 0
        private set

    val scroll = Spring(0f, IosSpec.PAGE_SNAP.first, IosSpec.PAGE_SNAP.second).apply {
        onUpdate = { applyScroll(it) }
    }

    private val slop = ViewConfiguration.get(c).scaledTouchSlop.toFloat()
    /** Below this release speed (px/s) a drag is a slow release, not a flick. */
    private val flick = Ui.pt(100f)
    private var vt: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var startScroll = 0f
    private var startPage = 0
    private var dragging = false
    private var pulling = false
    private var emptyDown = false
    private var longPressed = false
    private var active = false

    private val emptyLongPress = Runnable {
        if (emptyDown && !dragging && !pulling) {
            longPressed = true
            listener?.onEmptyLongPress(downX, downY)
        }
    }

    init {
        clipChildren = false
        clipToPadding = false
        isMotionEventSplittingEnabled = false
    }

    private fun applyScroll(x: Float) {
        scrollTo(x.roundToInt(), 0)
        listener?.onScroll(x, x / pageW)
        if (!scroll.isRunning && !dragging) setActive(false)
    }

    private fun setActive(a: Boolean) {
        if (a != active) {
            active = a
            listener?.onScrollActive(a)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        snapToPage(currentPage, false)
    }

    fun snapToPage(page: Int, animate: Boolean = true, velocity: Float = 0f) {
        currentPage = page.coerceIn(0, maxPage)
        val target = currentPage * pageW
        if (animate) {
            setActive(true)
            scroll.animateTo(target, velocity) { setActive(false) }
        } else {
            scroll.snapTo(target)
        }
    }

    // ---- driving the scroll from outside (App Library, drag-to-edge) ---------------------------

    /** Finger moved by [dx] pixels (positive = content right). */
    fun dragTo(rawDx: Float) {
        val raw = startScroll - rawDx
        val max = maxPage * pageW
        val shown = when {
            raw < 0f -> Ui.rubber(raw, pageW, IosSpec.RUBBER_BAND)
            raw > max -> max + Ui.rubber(raw - max, pageW, IosSpec.RUBBER_BAND)
            else -> raw
        }
        scroll.snapTo(shown)
    }

    fun beginDrag() {
        scroll.halt()
        startScroll = scroll.value
        startPage = currentPage
        dragging = true
        setActive(true)
    }

    /**
     * Release with the finger's velocity in px/s (positive = finger moving right).
     * Paging like UIScrollView: any flick turns the page in its direction; a slow release
     * settles on the nearest page. Never more than one page from where the drag began.
     */
    fun endDrag(fingerVx: Float) {
        dragging = false
        val v = -fingerVx
        val pos = scroll.value
        var page = pos / pageW
        if (v > flick) page += 0.5f else if (v < -flick) page -= 0.5f
        var target = page.roundToInt()
        target = target.coerceIn(startPage - 1, startPage + 1).coerceIn(0, maxPage)
        currentPage = target
        setActive(true)
        scroll.animateTo(target * pageW, v) { setActive(false) }
    }

    // ---- touch ---------------------------------------------------------------------------------

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                track(e, true)
                downX = e.rawX
                downY = e.rawY
                lastX = e.rawX
                dragging = false
                pulling = false
                emptyDown = false
                // catching a moving page stops it, like UIScrollView
                if (scroll.isRunning && abs(scroll.velocity) > 50f) {
                    beginDrag()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                track(e, false)
                return decide(e)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> recycle()
        }
        return false
    }

    /** Starts a page drag or a Spotlight pull once the finger has clearly chosen a direction. */
    private fun decide(e: MotionEvent): Boolean {
        if (dragging || pulling) return true
        val dx = e.rawX - downX
        val dy = e.rawY - downY
        if (scrollEnabled && abs(dx) > slop && abs(dx) > abs(dy) * 1.1f) {
            removeCallbacks(emptyLongPress)
            // the content starts at the slop, without a jump, but keeps everything past it
            downX += if (dx > 0) slop else -slop
            beginDrag()
            dragTo(e.rawX - downX)
            return true
        }
        if (pullEnabled && dy > slop && dy > abs(dx) && pageF < pageCount - 0.5f) {
            removeCallbacks(emptyLongPress)
            downY += slop
            pulling = true
            listener?.onPull(e.rawY - downY)
            return true
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                track(e, true)
                downX = e.rawX
                downY = e.rawY
                if (!dragging) {
                    emptyDown = true
                    longPressed = false
                    postDelayed(emptyLongPress, IosSpec.LONG_PRESS_MS)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                track(e, false)
                if (!dragging && !pulling) {
                    if (longPressed) return true
                    if (!decide(e)) return true
                }
                if (dragging) dragTo(e.rawX - downX)
                else if (pulling) listener?.onPull(e.rawY - downY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(emptyLongPress)
                val t = vt
                t?.computeCurrentVelocity(1000)
                val vx = t?.xVelocity ?: 0f
                val vy = t?.yVelocity ?: 0f
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when {
                    dragging -> {
                        if (up) dragTo(e.rawX - downX)
                        endDrag(if (up) vx else 0f)
                    }
                    pulling -> listener?.onPullEnd(e.rawY - downY, vy)
                    emptyDown && !longPressed && e.actionMasked == MotionEvent.ACTION_UP -> listener?.onEmptyTap()
                }
                dragging = false
                pulling = false
                emptyDown = false
                recycle()
                return true
            }
        }
        return true
    }

    private fun track(e: MotionEvent, reset: Boolean) {
        if (reset || vt == null) {
            vt?.recycle()
            vt = VelocityTracker.obtain()
        }
        // raw coordinates: the content itself moves under the finger
        val ev = MotionEvent.obtain(e)
        ev.setLocation(e.rawX, e.rawY)
        vt?.addMovement(ev)
        ev.recycle()
    }

    private fun recycle() {
        vt?.recycle()
        vt = null
    }

    /** Is [v] (a child) on the page that is showing? */
    fun isOnScreen(v: View): Boolean {
        val x = v.translationX - scrollX
        return x + v.width > 0 && x < width
    }
}
