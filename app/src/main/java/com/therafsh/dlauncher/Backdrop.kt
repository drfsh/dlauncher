package com.therafsh.dlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.min

/**
 * What lies behind the cards: wallpaper and home screen, receding, blurred and dimmed as one.
 * The home screen comes as two pictures, with and without app icons, so the icon that is on its
 * way can be left out.
 */
class Backdrop(private val w: Int, private val h: Int, private val work: Handler) {
    /**
     * A picture and a copy of half its size. The blurred layer is no larger than that, and reading the large
     * pictures for every frame was a good part of what the graphics chip had to do.
     */
    private inner class Sheet {
        var full: Bitmap? = null
            set(v) {
                if (field === v) return
                field = v
                half = null
                stale = true
                if (v != null) work.post {
                    val b = try { halve(v) } catch (e: Exception) { null }
                    main.post { if (field === v) { half = b; stale = true } }
                }
            }
        private var half: Bitmap? = null
        fun get(low: Boolean) = if (low) half ?: full else full

        private fun halve(b: Bitmap): Bitmap {
            val p = Picture()
            p.beginRecording(w / LOW, h / LOW).drawBitmap(b, null, RectF(0f, 0f, (w / LOW).toFloat(), (h / LOW).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            p.endRecording()
            return Bitmap.createBitmap(p, w / LOW, h / LOW, Bitmap.Config.HARDWARE)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val wallSheet = Sheet()
    private val behindSheet = Sheet()
    private val homeSheet = Sheet()
    private val bareSheet = Sheet()

    var wall by wallSheet::full
    /** Replaces the wallpaper while a folder or Spotlight is open: the blurred home screen behind it. */
    var behind by behindSheet::full
    var home by homeSheet::full
    var bare by bareSheet::full
    /** Where an icon is missing because it flies. The soft edge of the icon lies a little outside of its square. */
    var hole: RectF? = null
        set(v) {
            field = v?.let { RectF(it.left - LOW, it.top - LOW, it.right + LOW, it.bottom + LOW) }
        }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val full = RectF(0f, 0f, w.toFloat(), h.toFloat())
    /** Fades as one picture: by default each thing in a node would fade by itself. */
    private val soft = RenderNode("backdrop").apply { setHasOverlappingRendering(true) }
    private val cx = w / 2f
    private val cy = h / 2f

    private fun scene(c: Canvas, m: BackMotion, low: Boolean) {
        c.save()
        val z = m.wall.x.toFloat()
        c.scale(z, z, cx, cy)
        paint.alpha = 255
        val b = behindSheet.get(low) ?: wallSheet.get(low)
        if (b != null) c.drawBitmap(b, null, full, paint) else c.drawColor(Color.BLACK)
        c.restore()
        val s = m.scale.x.toFloat()
        paint.alpha = (Ios.clamp01(m.alpha.x) * 255).toInt()
        val front = homeSheet.get(low) ?: return
        c.save()
        c.scale(s, s, cx, cy)
        val gap = hole
        val rest = bareSheet.get(low)
        if (gap != null && rest != null) {
            c.save()
            c.clipOutRect(gap)
            c.drawBitmap(front, null, full, paint)
            c.restore()
            c.save()
            c.clipRect(gap)
            c.drawBitmap(rest, null, full, paint)
            c.restore()
        } else c.drawBitmap(front, null, full, paint)
        c.restore()
    }

    /** The blurred layer has to be drawn anew, whatever it shows. */
    private var stale = true
    private var wasHole: RectF? = null
    private val was = DoubleArray(4)
    private val now = DoubleArray(4)

    fun forget() {
        stale = true
    }

    /** While the cards move over a background at rest, its blurred picture stays as it is. */
    private fun moved(m: BackMotion): Boolean {
        now[0] = m.wall.x; now[1] = m.scale.x; now[2] = m.alpha.x; now[3] = m.radius
        val same = !stale && soft.hasDisplayList() && hole == wasHole && now.indices.all { abs(now[it] - was[it]) < STILL[it] }
        if (same) return false
        now.copyInto(was)
        wasHole = hole
        stale = false
        return true
    }

    fun draw(c: Canvas, m: BackMotion, pt: Float) {
        // the springs of the blur go on: the stage waits for them
        val r = if (Saver.noBlur) 0f else m.radius.toFloat()
        // the blurred layer fades in over the first point of its radius, as in SpringBoard
        if (r < 1f) scene(c, m, false)
        if (r > 0.02f) {
            if (moved(m)) {
                soft.setPosition(0, 0, w / LOW, h / LOW)
                val q = soft.beginRecording()
                q.scale(1f / LOW, 1f / LOW)
                scene(q, m, true)
                soft.endRecording()
                val radius = ((r * pt / LOW - 0.5f) / 0.57735f).coerceAtLeast(0f)
                soft.setRenderEffect(if (radius > 0.05f) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) else null)
            }
            soft.alpha = min(1f, r)
            c.save()
            c.scale(w / (w / LOW).toFloat(), h / (h / LOW).toFloat())
            c.drawRenderNode(soft)
            c.restore()
        }
        // what is not blurred has to be darker to stay behind the cards
        val d = min(0.8, Ios.clamp01(m.dim.x) + if (Saver.noBlur) 0.012 * m.radius else 0.0)
        if (d > 0.002) c.drawColor(Color.argb((d * 255).toInt(), 0, 0, 0))
    }

    private companion object {
        /** The blurred layer is drawn at half size; with 2.5 points of blur nobody can tell. */
        const val LOW = 2
        /** Smaller changes of wallpaper, home screen, its alpha and the blur than these are not to be seen: a tenth of a pixel, half a step of colour. */
        val STILL = doubleArrayOf(0.0001, 0.0001, 0.002, 0.02)
    }
}
