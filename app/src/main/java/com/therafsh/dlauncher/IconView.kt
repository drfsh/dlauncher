package com.therafsh.dlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

interface IconHost {
    val editing: Boolean
    fun onIconClick(v: IconView)
    /** A finger rests on it: its menu may open soon. */
    fun onIconHeld(v: IconView)
    fun onIconLongPress(v: IconView)
    fun onIconLift(v: IconView, rawX: Float, rawY: Float)
    fun onIconDrag(v: IconView, rawX: Float, rawY: Float)
    fun onIconDrop(v: IconView, rawX: Float, rawY: Float)
    fun onBadgeClick(v: IconView)
}

/** One clock for every jiggling icon: the three SpringBoard loops, each icon with its own phases. */
object Jiggle {
    var time = 0f
        private set
    private val views = LinkedHashSet<IconView>()
    private val tick: (Float) -> Unit = { dt ->
        time += dt
        for (v in views) v.invalidate()
    }

    fun add(v: IconView) {
        if (views.add(v) && views.size == 1) Motion.addTicker(tick)
    }

    fun remove(v: IconView) {
        if (views.remove(v) && views.isEmpty()) Motion.removeTicker(tick)
    }

    /** Autoreversing CABasicAnimation from..to with half period [half] and curve (0.36, 0, 0.63, 1). */
    fun loop(phase: Float, half: Float, from: Float, to: Float): Float {
        val period = 2f * half
        val local = ((time + phase) % period + period) % period
        val u = if (local < half) local / half else 2f - local / half
        return from + (to - from) * Ease.JIGGLE.at(u)
    }
}

/**
 * An app or folder icon with its label. Position is driven by springs on translationX/Y
 * (layout stays at 0,0), so every move — reflow, drop, page change — is an iOS spring.
 */
class IconView(c: Context, val m: Metrics, private val host: IconHost) : View(c) {
    var item: Item? = null
        private set
    var app: AppInfo? = null
        private set
    var folderApps: List<AppInfo> = emptyList()
        private set
    var inDock = false
    var inFolder = false
    /** How large the icon is to be seen, as a share of its own size, on the way into a folder and out of it. */
    var shown = 1f
        set(v) {
            val a = app
            if (a != null && a.iconFor(m.icon * v) !== a.iconFor(m.icon * field)) invalidate()
            field = v
        }
    private var text = ""

    val posX = Spring(0f, IosSpec.REFLOW.first, IosSpec.REFLOW.second).also { it.onUpdate = { v -> translationX = v } }
    val posY = Spring(0f, IosSpec.REFLOW.first, IosSpec.REFLOW.second).also { it.onUpdate = { v -> translationY = v } }
    /** Lift / drop / shrink-into-folder scale, about the icon centre. */
    val scale = Spring(1f, IosSpec.UIKIT_DEFAULT.first, IosSpec.UIKIT_DEFAULT.second).also {
        it.precision = 0.001f
        it.onUpdate = { v -> scaleX = v; scaleY = v }
    }
    /** The label hides while the icon is being dragged. */
    var showLabel = true
        set(v) {
            field = v
            invalidate()
        }
    /** Labels in a folder appear while it opens. */
    var labelAlpha = 1f
        set(v) {
            if (field != v) invalidate()
            field = v
        }
    /** The icon of a folder that is open: only its label stays on the home screen. */
    var hollow = false
        set(v) {
            field = v
            invalidate()
        }
    /** The same while its long-press menu shows the icon. */
    private var lent = false
        set(v) {
            field = v
            invalidate()
        }

    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    /** The colour behind the point [x], [y] of the parent, for the label's shadow; without it there is none. */
    var ground: ((Float, Float) -> Int)? = null

    private val label = Label(TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        Letters.set(this, IosSpec.LABEL_SP, unit = m.labelSize / IosSpec.LABEL_SP)
        textAlign = Paint.Align.CENTER
    })
    private val glass = Glass(this, GlassLook.FOLDER)
    private val iconRect = RectF()
    private val tmpRect = RectF()
    private val path = Path()
    private val src = android.graphics.Rect()

    // press: multiply white 0.6 on touch, back to 1 over 0.3 s (0.42, 0, 0.58, 1)
    private var pressMul = 1f
    private val pressTween = Tween { pressMul = it; invalidate() }.also { it.snap(1f) }

    /** A finger rests on the icon: its picture grows, not its label. */
    private var grown = 1f
    private val hold = Hold({ host.onIconHeld(this) }, { grown = it; invalidate() }, {
        Gestures.release()
        parent?.requestDisallowInterceptTouchEvent(true)
        setPressed(false, true)
    }, { host.onIconLongPress(this) })

    // jiggle phases (random begin offsets in 0..1 s, like SpringBoard)
    private val ph = FloatArray(3) { (Math.random() * 100).toInt() / 100f }
    var jiggling = false
        private set

    private val badge = Spring(0f, IosSpec.BADGE.first, IosSpec.BADGE.second).apply {
        precision = 0.002f
        onUpdate = { invalidate() }
    }
    var badgeVisible = false
        private set

    // folder forming under a dragged icon
    private var hover = 0f
    private val hoverTween = Tween { hover = it; invalidate() }.also { it.snap(0f) }
    private var blinkAlpha = 1f
    private val blinkTween = Tween { blinkAlpha = it; invalidate() }.also { it.snap(1f) }

    init {
        layoutParams = android.view.ViewGroup.LayoutParams(m.cellW.toInt(), m.cellH.toInt())
    }

    fun bindApp(it: AppItem, info: AppInfo?) {
        item = it
        app = info
        folderApps = emptyList()
        setText(info?.label ?: "")
        contentDescription = info?.label
        invalidate()
    }

    fun bindFolder(f: FolderItem, apps: List<AppInfo>) {
        item = f
        app = null
        folderApps = apps
        setText(f.title)
        contentDescription = f.title
        invalidate()
    }

    private fun setText(t: String) {
        text = t
        label.set(t, m.cellW - Ui.pt(6f))
    }

    fun moveTo(x: Float, y: Float, animate: Boolean, velocityX: Float = 0f, velocityY: Float = 0f) {
        if (animate) {
            posX.animateTo(x, velocityX)
            posY.animateTo(y, velocityY)
        } else {
            posX.snapTo(x)
            posY.snapTo(y)
        }
    }

    fun setJiggle(on: Boolean) {
        if (on == jiggling) return
        jiggling = on
        if (on) Jiggle.add(this) else Jiggle.remove(this)
        invalidate()
    }

    /** The minus badge; folders have none, as on iOS. */
    fun setBadge(on: Boolean, animate: Boolean = true) {
        badgeVisible = on && item !is FolderItem
        if (animate) badge.animateTo(if (badgeVisible) 1f else 0f) else badge.snapTo(if (badgeVisible) 1f else 0f)
    }

    fun setFolderHover(on: Boolean) {
        hoverTween.start(if (on) 1f else 0f, IosSpec.FOLDER_HOVER_MS, Ease.IN_OUT)
    }

    /** The two quick blinks before a folder opens under a dragged icon. */
    fun blink(times: Int = 2) {
        if (times <= 0) return
        blinkTween.start(IosSpec.FOLDER_BLINK_ALPHA, IosSpec.FOLDER_BLINK_MS) {
            blinkTween.start(1f, IosSpec.FOLDER_BLINK_MS) { blink(times - 1) }
        }
    }

    fun setPressed(on: Boolean, animate: Boolean) {
        if (on) pressTween.snap(IosSpec.PRESS_MULTIPLY)
        else if (animate) pressTween.start(1f, IosSpec.PRESS_RELEASE_MS, Ease.IN_OUT)
        else pressTween.snap(1f)
    }

    /** Icon square in this view's coordinates. */
    fun iconBounds(out: RectF = RectF()): RectF {
        val l = (width - m.icon) / 2f
        out.set(l, m.badgeRoom, l + m.icon, m.badgeRoom + m.icon)
        return out
    }

    /** The icon square's top-left in [ancestor] coordinates (translations and scrolls included). */
    fun iconPosIn(ancestor: View?, out: FloatArray) {
        Ui.offsetIn(this, ancestor, out)
        out[0] += (width - m.icon) / 2f
        out[1] += m.badgeRoom
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pivotX = w / 2f
        pivotY = m.badgeRoom + m.icon / 2f
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Jiggle.remove(this)
        hold.leave()
        pressTween.stop()
        hoverTween.stop()
        blinkTween.stop()
    }

    override fun onDraw(canvas: Canvas) {
        if (HomeShots.still && canvas.quickReject(-m.icon, -m.icon, width + m.icon, height + m.icon)) return
        iconBounds(iconRect)
        val cx = width / 2f
        val cy = m.badgeRoom + Ui.pt(IosSpec.ICON_VIEW_H) / 2f * (m.icon / Ui.pt(IosSpec.ICON))
        canvas.save()
        if (jiggling) {
            val rot = Jiggle.loop(ph[0], IosSpec.JIGGLE_ROT_HALF_S, -IosSpec.JIGGLE_ROT_RAD, IosSpec.JIGGLE_ROT_RAD)
            val jx = Jiggle.loop(ph[1], IosSpec.JIGGLE_X_HALF_S, IosSpec.JIGGLE_X_PT, -IosSpec.JIGGLE_X_PT)
            val jy = Jiggle.loop(ph[2], IosSpec.JIGGLE_Y_HALF_S, IosSpec.JIGGLE_Y_PT, -IosSpec.JIGGLE_Y_PT)
            canvas.translate(Ui.pt(jx), Ui.pt(jy))
            canvas.rotate(Math.toDegrees(rot.toDouble()).toFloat(), cx, cy)
        }
        val iconAlpha = Ui.lerp(1f, IosSpec.FOLDER_HOVER_ICON_ALPHA, hover) * blinkAlpha
        if (hover > 0.001f) drawHoverMaterial(canvas)
        if (!hollow && (!lent || HomeShots.still)) {
            val g = if (HomeShots.still) 1f else grown
            if (g != 1f) {
                canvas.save()
                canvas.scale(g, g, iconRect.centerX(), iconRect.centerY())
            }
            drawIcon(canvas, iconAlpha)
            if (g != 1f) canvas.restore()
        }
        if (!inDock && showLabel && Prefs.labels) {
            val la = (1f - hover).coerceIn(0f, 1f) * labelAlpha
            if (la > 0f) {
                val baseline = iconRect.bottom + m.labelBase
                val g = ground
                label.draw(canvas, cx, baseline, if (g == null) Color.BLACK else g(posX.target + cx, posY.target + baseline - Ui.pt(4f)), la)
            }
        }
        val b = badge.value
        if (b > 0.01f) drawBadge(canvas, b)
        canvas.restore()
    }

    private fun drawIcon(canvas: Canvas, alpha: Float) {
        val a = app
        if (folderApps.isNotEmpty() || item is FolderItem) drawFolder(canvas, alpha)
        else if (a != null) drawApp(canvas, a.iconFor(m.icon * shown), alpha)
    }

    /** For the menu that opens out of it. */
    fun held(scene: View): Held {
        val at = FloatArray(2)
        Ui.offsetIn(this, scene, at)
        val b = iconBounds().apply { offset(at[0], at[1]) }
        return Held(b, grown, { c ->
            c.save()
            c.translate(at[0], at[1])
            iconBounds(iconRect)
            drawIcon(c, 1f)
            c.restore()
        }) { lent = it }
    }

    private fun light() = if (HomeShots.still) 255 else (pressMul * 255).toInt().coerceIn(0, 255)

    private fun drawApp(canvas: Canvas, bmp: Bitmap, alpha: Float) {
        if (HomeShots.bare) return
        val mul = light()
        iconPaint.colorFilter = if (mul < 255) LightingColorFilter(Color.rgb(mul, mul, mul), 0) else null
        iconPaint.alpha = (255 * alpha).toInt()
        src.set(0, 0, bmp.width, bmp.height)
        canvas.drawBitmap(bmp, src, iconRect, iconPaint)
    }

    private fun drawFolder(canvas: Canvas, alpha: Float) {
        Ui.squircle(iconRect.left, iconRect.top, m.icon, path)
        glass.draw(canvas, path, iconRect, alpha = alpha, rimAlpha = 0.6f, radius = m.icon * IosSpec.ICON_CORNER)
        val k = m.icon / Ui.pt(IosSpec.ICON)
        val inset = Ui.pt(IosSpec.MINI_GRID_INSET) * k
        val mini = Ui.pt(IosSpec.MINI_ICON) * k
        val pitch = Ui.pt(IosSpec.MINI_PITCH) * k
        if (HomeShots.bare) return
        val mul = light()
        iconPaint.colorFilter = if (mul < 255) LightingColorFilter(Color.rgb(mul, mul, mul), 0) else null
        iconPaint.alpha = (255 * alpha).toInt()
        for (i in 0 until minOf(9, folderApps.size)) {
            val bmp = folderApps[i].iconFor(mini)
            val x = iconRect.left + inset + (i % 3) * pitch
            val y = iconRect.top + inset + (i / 3) * pitch
            tmpRect.set(x, y, x + mini, y + mini)
            src.set(0, 0, bmp.width, bmp.height)
            canvas.drawBitmap(bmp, src, tmpRect, iconPaint)
        }
        if (mul < 255) {
            shade.color = Color.BLACK
            shade.alpha = 255 - mul
            canvas.drawPath(path, shade)
        }
    }

    /** Where the small icons of a folder are, in this view. */
    fun miniIcons(use: (String, Float, Float, Float) -> Unit) {
        val r = iconBounds()
        val k = m.icon / Ui.pt(IosSpec.ICON)
        for (i in 0 until minOf(9, folderApps.size)) {
            val x = r.left + (Ui.pt(IosSpec.MINI_GRID_INSET) + (i % 3) * Ui.pt(IosSpec.MINI_PITCH)) * k
            val y = r.top + (Ui.pt(IosSpec.MINI_GRID_INSET) + (i / 3) * Ui.pt(IosSpec.MINI_PITCH)) * k
            use(folderApps[i].key, x, y, Ui.pt(IosSpec.MINI_ICON) * k)
        }
    }

    /** Folder material growing behind the target icon: scale 0.8333 -> 1, fading in. */
    private fun drawHoverMaterial(canvas: Canvas) {
        val s = Ui.lerp(IosSpec.FOLDER_HOVER_MATERIAL_FROM, 1f, hover) * 1.2f
        val size = m.icon * s
        val l = iconRect.centerX() - size / 2f
        val t = iconRect.centerY() - size / 2f
        Ui.squircle(l, t, size, path)
        tmpRect.set(l, t, l + size, t + size)
        glass.draw(canvas, path, tmpRect, alpha = hover, rimAlpha = 0.6f * hover, radius = size * IosSpec.ICON_CORNER)
    }

    /** Where the view lies on the screen; its badge takes its colour from the wallpaper there. */
    private val place = FloatArray(2)

    private fun drawBadge(canvas: Canvas, s: Float) {
        val r = Ui.pt(IosSpec.BADGE_SIZE) / 2f
        val bx = iconRect.left + Ui.pt(IosSpec.BADGE_OFFSET) + r
        val by = iconRect.top + Ui.pt(IosSpec.BADGE_OFFSET) + r
        Ui.offsetIn(this, rootView, place)
        val seen = Wallpaper.badge(place[0] + bx, place[1] + by)
        val fill = if (seen != 0) seen else if (Ui.isDark(context)) 0xFF7A7D8A.toInt() else 0xFFE6ECEF.toInt()
        canvas.save()
        canvas.translate(bx, by)
        canvas.scale(s, s)
        shade.color = fill
        canvas.drawCircle(0f, 0f, r, shade)
        canvas.drawCircle(0f, 0f, r - Ui.pt(0.5f), BadgeRim.paint())
        // the sign burns the badge's own colour: only its strong parts are left
        fun burnt(v: Int) = (255f - (255 - v) / 0.3f - 76.5f).roundToInt().coerceIn(0, 255)
        shade.color = Color.rgb(burnt(Color.red(fill)), burnt(Color.green(fill)), burnt(Color.blue(fill)))
        val hw = Ui.pt(6.2f)
        val hh = Ui.pt(0.88f)
        tmpRect.set(-hw, -hh, hw, hh)
        canvas.drawRoundRect(tmpRect, hh, hh, shade)
        canvas.restore()
    }

    // ---- touch --------------------------------------------------------------------------------

    private val slop = ViewConfiguration.get(c).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    /** On the iPhone's home screen only the picture of an icon can be touched, not the name below it. */
    var nameToo = false
    private var lifted = false
    private var onBadge = false
    private var handedOff = false

    /** Edit mode: a short rest is enough to pick the icon up. */
    private val pickUp = Runnable {
        if (!moved) lift()
    }

    private fun lift() {
        lifted = true
        handedOff = true
        hold.leave()
        parent?.requestDisallowInterceptTouchEvent(true)
        setPressed(false, false)
        host.onIconLift(this, lastRawX, lastRawY)
    }
    private var lastRawX = 0f
    private var lastRawY = 0f

    private fun hitBadge(x: Float, y: Float): Boolean {
        if (!badgeVisible) return false
        iconBounds(iconRect)
        val r = Ui.pt(IosSpec.BADGE_SIZE) / 2f
        val bx = iconRect.left + Ui.pt(IosSpec.BADGE_OFFSET) + r
        val by = iconRect.top + Ui.pt(IosSpec.BADGE_OFFSET) + r
        return hypot(x - bx, y - by) < r + Ui.pt(10f)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                lastRawX = e.rawX
                lastRawY = e.rawY
                handedOff = false
                moved = false
                lifted = false
                hold.leave()
                onBadge = hitBadge(e.x, e.y)
                if (onBadge) return true
                if (!nameToo) {
                    iconBounds(iconRect)
                    if (!iconRect.contains(e.x, e.y)) return false
                }
                if (host.editing) postDelayed(pickUp, IosSpec.EDIT_LIFT_DELAY_MS)
                else {
                    app?.let { Gestures.press(it) }
                    setPressed(true, false)
                    hold.down()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastRawX = e.rawX
                lastRawY = e.rawY
                if (onBadge || handedOff) return true
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (!moved && hypot(dx, dy) > slop) {
                    moved = true
                    Gestures.release()
                    removeCallbacks(pickUp)
                    if (!lifted) setPressed(false, true)
                    // an icon that was held (its menu may be there) becomes a drag when it moves, as on iOS
                    if (hold.certain && !lifted && !host.editing) lift() else hold.cancel()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(pickUp)
                if (handedOff) return true
                if (onBadge) {
                    if (hitBadge(e.x, e.y)) host.onBadgeClick(this)
                    return true
                }
                setPressed(false, true)
                if (!moved && !hold.up()) host.onIconClick(this)
                lifted = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(pickUp)
                hold.cancel()
                lifted = false
                if (!handedOff) setPressed(false, true)
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    fun isTouchMoving(rawX: Float, rawY: Float) = abs(rawX - downX) > slop || abs(rawY - downY) > slop
}

/** The light edge of the minus badges, brightest at the top left and the bottom right. */
private object BadgeRim {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun paint(): Paint {
        if (paint.shader == null) {
            paint.strokeWidth = Ui.pt(1f)
            val on = 0x59FFFFFF
            val half = 0x38FFFFFF
            val off = 0x00FFFFFF
            paint.shader = SweepGradient(0f, 0f, intArrayOf(half, on, half, off, half, on, half, off, half), null)
        }
        return paint
    }
}
