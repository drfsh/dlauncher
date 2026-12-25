package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.text.TextPaint
import android.view.View

/**
 * Draws the launcher's glass and blur once, hidden below the wallpaper, soon after the start. The graphics
 * driver builds a program for each kind of drawing when it first meets it: without this the first folder,
 * the first search and the first menu would stumble. [Stage.warm] does the same for the other process.
 */
@TargetApi(33)
@SuppressLint("ViewConstructor")
class Rehearsal(act: MainActivity, private val done: () -> Unit) : View(act) {
    /** With the home screen that is there now: other drawings need other programs. */
    private val soft = Soft(act.stage)
    private val folder = FolderPane()
    private val search = SpotlightPane()
    private val menu by lazy { MenuPane(act.surroundings(), width, height, Ui.isDark(act), IosSpec.MENU_BACKDROP) }
    private val steps = ArrayList<(Canvas) -> Unit>()
    private var next = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val dark = Ui.isDark(act)
        // a width of the filter each up to 3 points, then those of each halving of the picture
        for (pt in floatArrayOf(0.31f, 0.43f, 0.56f, 0.68f, 0.76f, 0.94f, 1.17f, 1.41f, 1.65f, 1.89f, 2.14f, 2.38f, 2.63f, 2.87f, 3.6f, 4.4f, 4.6f, 5.2f, 5.7f, 6f, 7f, 8f, 9f, 10f, 11f, 12f, 14f, 16f, 18f, 20f, 22f, 24f, 26f, 28f, 29.5f)) steps.add { c ->
            soft.blur(Ui.pt(pt))
            soft.blurred(c)
            if (pt < 1f) soft.sharp(c)
        }
        for ((i, pt) in floatArrayOf(0f, 1.2f, 3f, 6f, 9f).withIndex()) steps.add { c ->
            val w = width / 4f
            folder.set(RectF(w, w, 3 * w, 3 * w), 300f, 300f, 38f, 0.2f, i / 4f, 0.05f * i, dark)
            folder.draw(c, soft, Ui.pt(pt))
        }
        for ((i, pt) in floatArrayOf(0f, 0.5f, 2f, 4f, 12f, 29.5f).withIndex()) steps.add { c ->
            val w = width / 8f
            search.set(RectF(w, 4 * w, 7 * w, 5 * w), i / 5f, RectF(w, w, 7 * w, 3 * w), i / 5f, i / 5f, dark)
            search.draw(c, soft, Ui.pt(pt))
        }
        for (i in 0..3) steps.add { c ->
            menu.room(RectF(Ui.pt(76f), height / 2f - Ui.pt(94f), Ui.pt(326f), height / 2f + Ui.pt(94f)), width, height)
            menu.set(width / 2f, height / 2f, 250f, 188f, 0.4f + 0.2f * i, 30f, i / 3f, i / 3f)
            menu.draw(c, soft)
        }
    }

    /** It rests while a finger is down: that one has the graphics for itself. */
    var busy = true
        set(on) {
            if (field == on) return
            field = on
            if (on) invalidate()
        }

    override fun onDraw(c: Canvas) {
        if (!busy || Wallpaper.sharp == null) return
        if (next >= steps.size) {
            soft.end()
            menu.done()
            post(done)
            return
        }
        soft.begin(width, height, 0)
        steps[next++](c)
        details(c, next)
        postInvalidateOnAnimation()
    }

    private val rows = RenderNode("rows")
    private val still = RenderNode("still")
    private val pale = RenderNode("pale")
    private val layer = RenderNode("layer")
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; Letters.set(this, 17f) }
    private val path = Path()
    private val iconSize = act.home.m.icon
    private val icon = Apps.sorted().firstOrNull()?.icon
    /** What an app itself offers in its menu: a small sign, or a face in a circle. */
    private val marks = listOfNotNull(Mark(InsetDrawable(ColorDrawable(Color.WHITE), 0.35f)), icon?.let { Mark(BitmapDrawable(act.resources, it)) })
    private val pressed = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()

    private fun signs(c: Canvas) {
        for ((i, g) in Glyph.values().withIndex()) Glyphs.draw(c, g, Ui.pt(30f + 24f * i), Ui.pt(20f), Ui.pt(18f), ink)
        c.drawText("Search", Ui.pt(20f), Ui.pt(60f), text)
        ink.style = Paint.Style.FILL
        c.drawRoundRect(Ui.pt(20f), Ui.pt(70f), Ui.pt(120f), Ui.pt(90f), Ui.pt(5f), Ui.pt(5f), ink)
        c.drawCircle(Ui.pt(150f), Ui.pt(80f), Ui.pt(9f), ink)
        marks.forEachIndexed { i, m -> m.draw(c, Ui.pt(180f + 24f * i), Ui.pt(80f), Color.WHITE) }
    }

    /** What lies on the glass, in the window and once more in a layer, for which the driver wants programs of their own. */
    private fun details(c: Canvas, n: Int) {
        val faint = n % 2 == 1
        ink.alpha = if (faint) 120 else 255
        text.alpha = ink.alpha
        for (r in arrayOf(rows, still, pale)) {
            r.setPosition(0, 0, Ui.pt(300f).toInt(), Ui.pt(120f).toInt())
            signs(r.beginRecording())
            r.endRecording()
        }
        val r = (Ui.pt(BLURS[n % BLURS.size]) - 0.5f) / 0.57735f
        rows.setRenderEffect(if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL))
        rows.setUseCompositingLayer(faint, null)
        rows.alpha = if (n % 3 == 0) 1f else 0.6f
        pale.alpha = 0.4f
        details(c, n, faint)
        layer.setPosition(0, 0, width, height)
        layer.setUseCompositingLayer(true, null)
        details(layer.beginRecording(), n, faint)
        layer.endRecording()
        c.drawRenderNode(layer)
    }

    /** Signs and letters, the rows of a menu coming out of a blur, the lifted icon and its shadow, one under a finger. */
    private fun details(c: Canvas, n: Int, faint: Boolean) {
        val size = SIZES[n % SIZES.size]
        // on whole pixels, and below between them
        c.drawRenderNode(pale)
        c.save()
        c.translate(Ui.pt(20f), Ui.pt(100f))
        c.scale(size, size)
        signs(c)
        c.drawRenderNode(pale)
        Ui.continuous(0f, Ui.pt(130f), Ui.pt(250f), Ui.pt(100f), Ui.pt(IosSpec.MENU_CORNER), path)
        c.save()
        c.clipPath(path)
        c.translate(0f, Ui.pt(120f))
        c.drawRenderNode(still)
        c.drawRenderNode(rows)
        c.restore()
        place.set(0f, 0f, iconSize, iconSize)
        place.offset(Ui.pt(100f), Ui.pt(300f))
        Ui.squircle(place.left, place.top, place.width(), path)
        c.save()
        c.clipOutPath(path)
        LiftShade.draw(c, place, if (faint) 0.08f else 0.28f)
        c.restore()
        icon?.let {
            pressed.colorFilter = LightingColorFilter(if (faint) 0xFFB3B3B3.toInt() else 0xFFE0E0E0.toInt(), 0)
            place.set(Ui.pt(200f), Ui.pt(300f), Ui.pt(264f), Ui.pt(364f))
            c.drawBitmap(it, null, place, pressed)
        }
        c.restore()
    }

    companion object {
        /** In points: one for each width of the filter, for the rows of a menu. */
        private val BLURS = floatArrayOf(0f, 0.31f, 0.43f, 0.56f, 0.68f, 0.81f, 0.93f, 1.05f, 1.18f, 1.3f, 1.43f, 2f, 2.6f, 3.2f, IosSpec.MENU_SOFT)
        /** The lines of a small sign are thinner than a pixel. */
        private val SIZES = floatArrayOf(1f, 0.83f, 0.2f)
        /** The programs last as long as the process. */
        var over = Build.VERSION.SDK_INT < 33
    }
}
