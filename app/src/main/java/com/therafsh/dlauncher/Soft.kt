package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Something as large as the screen that is to be seen blurred, or with pieces of glass in it.
 *
 * A [RenderEffect] on all of it makes the graphics chip go over every pixel of the screen several times, and a phone
 * cannot do that 120 times a second. Here the blurred picture is worked out from a quarter or a sixteenth of the pixels,
 * which cannot be told from the other way, and glass only where there is some. What does not change from one
 * picture to the next is kept.
 */
class Soft(private val scene: SoftFrame) {
    private class Part(name: String) {
        val node = RenderNode(name)
        val at = Rect()
        /** What it was made for; anything else means that it has to be made again. */
        var state = -1L
    }

    private val low = Part("low")
    /** [low] once more, for where it does not hide everything. */
    private val thin = Part("thin").also { it.node.setHasOverlappingRendering(false) }
    private val parts = Array(2) { Part("part $it") }
    private var w = 0
    private var h = 0
    /** Counts the changes of what is drawn: pictures of an older one are of no use. */
    private var age = 0L
    private var of = 0
    private var n = 1
    private var sigma = -1f
    private var before: RenderEffect? = null

    /** Has to come first in every picture; [sign] changes with what [scene] draws. */
    fun begin(w: Int, h: Int, sign: Int) {
        if (w == this.w && h == this.h && sign == of) return
        this.w = w
        this.h = h
        of = sign
        age++
    }

    /** Nothing is needed any more: the graphics memory can go. */
    fun end() {
        for (p in arrayOf(low, thin, *parts)) {
            p.node.setRenderEffect(null)
            p.node.discardDisplayList()
            p.state = -1L
        }
        sigma = -1f
        before = null
    }

    fun sharp(c: Canvas) = scene.plain(c)

    /** The same in two steps: what lies at the back, and what lies in front of it. */
    fun ground(c: Canvas) = scene.ground(c)

    fun front(c: Canvas) = scene.front(c)

    /** How strong the blur is, in pixels of the screen; [first] is done to the picture before that. */
    fun blur(s: Float, first: RenderEffect? = null) {
        val m = when {
            s >= 12f -> 4
            s >= 2f -> 2
            else -> 1
        }
        // what was not drawn in one picture has lost what was recorded in it
        if (m != n || low.state != age || !low.node.hasDisplayList()) {
            n = m
            low.state = age
            low.node.setPosition(0, 0, w / n, h / n)
            val q = low.node.beginRecording()
            q.scale((w / n) / w.toFloat(), (h / n) / h.toFloat())
            sharp(q)
            low.node.endRecording()
            sigma = -1f
        }
        if (abs(s - sigma) < 0.02f && first === before) return
        sigma = s
        before = first
        // making a picture smaller and larger again blurs it a little, too
        val v = if (n == 1) s else sqrt(max(0f, s * s - n * n / 6f - 0.25f)) / n
        val r = (v - 0.5f) / 0.57735f
        val blur = if (r < 0.2f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
        low.node.setRenderEffect(if (first == null) blur else if (blur == null) first else RenderEffect.createChainEffect(blur, first))
    }

    /**
     * The same for a blur that never gets quite down to nothing. The iPhone shows none of it below a radius of a point;
     * here the last of it fades, or the sharp picture would jump into view when hardly anything moves any more.
     * The result is how much of the blurred picture is to be seen over the sharp one.
     */
    fun faint(s: Float): Float {
        val seen = Ui.progress(s, Ui.pt(IosSpec.BLUR_SEEN.first), Ui.pt(IosSpec.BLUR_SEEN.second))
        if (seen > 0f) blur(s)
        return seen
    }

    /** All of it, as [blur] has made it. */
    fun blurred(c: Canvas) {
        c.save()
        c.scale(w / (w / n).toFloat(), h / (h / n).toFloat())
        c.drawRenderNode(low.node)
        c.restore()
    }

    /** The same, [seen] of it. */
    fun blurred(c: Canvas, seen: Float) {
        if (seen >= 1f) return blurred(c)
        val state = age * 16 + n
        if (thin.state != state || !thin.node.hasDisplayList()) {
            thin.state = state
            thin.node.setPosition(0, 0, w, h)
            blurred(thin.node.beginRecording())
            thin.node.endRecording()
        }
        thin.node.alpha = seen
        c.drawRenderNode(thin.node)
    }

    /**
     * One of two pieces of the screen, [area], gone through a shader. That one gets the place of its own upper left
     * corner on the screen, and the picture there, sharp or as [blur] has made it. [seen] is the opacity of it all.
     */
    fun piece(i: Int, c: Canvas, area: Rect, soft: Boolean, seen: Float = 1f, effect: (x: Float, y: Float) -> RenderEffect) {
        val p = parts[i]
        val state = age * 16 + if (soft) n else 0
        if (p.state != state || p.at != area || !p.node.hasDisplayList()) {
            p.state = state
            p.at.set(area)
            p.node.setPosition(area)
            val q = p.node.beginRecording()
            q.translate(-area.left.toFloat(), -area.top.toFloat())
            if (soft) blurred(q) else sharp(q)
            p.node.endRecording()
        }
        p.node.setRenderEffect(effect(area.left.toFloat(), area.top.toFloat()))
        p.node.alpha = seen
        c.drawRenderNode(p.node)
    }

    companion object {
        /**
         * The whole pixels in which [r] and [more] round it lie, on a [w] × [h] screen. Android keeps a piece in a
         * texture whose sides are multiples of 64: one that fills it to the edge would need a graphics program of its own.
         */
        fun around(r: RectF, more: Float, w: Int, h: Int, out: Rect) {
            out.set(floor(r.left - more).toInt(), floor(r.top - more).toInt(), ceil(r.right + more).toInt(), ceil(r.bottom + more).toInt())
            if (!out.intersect(0, 0, w, h)) out.set(0, 0, 1, 1)
            if (out.width() % 64 == 0) if (out.left > 0) out.left-- else out.right++
            if (out.height() % 64 == 0) if (out.top > 0) out.top-- else out.bottom++
        }
    }
}

/** A part of the screen that something can lie over: a menu, a folder, the search. */
@SuppressLint("ViewConstructor")
class SoftFrame(context: Context) : FrameLayout(context) {
    /** Draws the children in its own way, by means of [Soft]; null: as they are. */
    private var cover: ((Canvas, Soft) -> Unit)? = null
    private val soft = Soft(this)
    /** Never to be seen. A child only gets its changes drawn when its parent draws it, and the kept pictures do not. */
    private val feed = RenderNode("feed")

    /** What is in it, as it is. */
    fun plain(c: Canvas) = super.dispatchDraw(c)

    /** The same without the last child, and that one alone. */
    fun ground(c: Canvas) {
        for (i in 0 until childCount - 1) one(c, i)
    }

    fun front(c: Canvas) = one(c, childCount - 1)

    private fun one(c: Canvas, i: Int) {
        val v = getChildAt(i) ?: return
        if (v.visibility == VISIBLE) drawChild(c, v, drawingTime)
    }

    /** Has to be called whenever the cover looks different. */
    fun cover(draw: ((Canvas, Soft) -> Unit)?) {
        if (draw == null && cover == null) return
        cover = draw
        if (draw == null) soft.end()
        invalidate()
    }

    override fun dispatchDraw(c: Canvas) {
        val draw = cover
        if (draw == null || !c.isHardwareAccelerated || width == 0) {
            super.dispatchDraw(c)
            return
        }
        feed.setPosition(0, 0, width, height)
        super.dispatchDraw(feed.beginRecording())
        feed.endRecording()
        var sign = childCount
        for (i in 0 until childCount) sign = sign * 31 + System.identityHashCode(getChildAt(i)) * 8 + getChildAt(i).visibility
        soft.begin(width, height, sign)
        draw(c, soft)
    }
}
