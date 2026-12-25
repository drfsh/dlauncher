package com.therafsh.dlauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * An open folder, moving as SpringBoard moves it (measured frame by frame, see docs/ios26-springboard-spec.md).
 * The glass panel grows out of the folder icon (305.7 × 353 pt) on the spring (1.0, 0.34). Its icons go from their
 * places in the mini grid to their own places *inside* the panel while the panel grows, so on the screen their way
 * is the product of the two. Corner, glass and labels change from the closed icon's look to the open one's with a
 * crossfade of their own, and the home screen behind blurs (9 pt) and darkens (25%) on a livelier spring. Pages of
 * nine scroll sideways inside the panel.
 */
class FolderView(private val act: MainActivity, private val home: Home) : FrameLayout(act), Workspace.Listener {
    var folder: FolderItem? = null
        private set
    var isOpen = false
        private set
    private var icon: IconView? = null
    private val m = home.m
    val grid = Workspace(act)
    private val views = HashMap<String, IconView>()
    private val title = EditText(act)

    // the flight: 0 closed, 1 open
    private val progress = Spring(0f, IosSpec.FOLDER.first, IosSpec.FOLDER.second).apply { precision = 0.0004f }
    private val veil = Spring(0f, IosSpec.FOLDER_VEIL.first, IosSpec.FOLDER_VEIL.second).apply { precision = 0.0004f }
    /** From the closed icon's look to the open panel's. */
    private var fade = 0f
    private var fadeFrom = 0f
    private var clock = 0f
    private var flying = false
    private val fly: (Float) -> Unit = { dt -> step(dt) }
    private val titleTween = Tween { title.alpha = it }

    /** The panel as part of the home screen behind it, for [MainActivity]; null while no folder shows. */
    val pane: FolderPane? get() = if (visibility == View.VISIBLE) glass else null
    val glass = if (Saver.deepGlass) FolderPane() else null
    /** How blurred the home screen is behind the folder, in points. */
    val blur: Float
        get() = if (visibility == View.VISIBLE) (IosSpec.FOLDER_BLUR_MIN + (IosSpec.FOLDER_BACKDROP.blur - IosSpec.FOLDER_BLUR_MIN) * veil.value).coerceAtLeast(0f) else 0f

    private val k = m.folderW / Ui.pt(IosSpec.FOLDER_W)
    private val pad = m.folderPad
    private val rowPitch = Ui.pt(IosSpec.ROW_PITCH) * k
    private val final = RectF(m.folderLeft, m.folderTop, m.folderLeft + m.folderW, m.folderTop + m.folderH)
    private val iconRect = RectF()
    private val panel = RectF()
    /** The panel's corner radius, in the open panel's own measure. */
    private var corner = m.folderCorner
    private val path = Path()
    private val plain = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val tmp = FloatArray(2)

    init {
        setWillNotDraw(false)
        visibility = View.GONE
        clipChildren = false
        grid.hasLibrary = false
        grid.pullEnabled = false
        grid.listener = this
        // the other pages end at the panel's edge
        grid.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, m.folderW.toInt(), m.folderH.toInt(), corner)
        }
        grid.clipToOutline = true
        addView(grid, LayoutParams(m.folderW.toInt(), m.folderH.toInt()).also {
            it.leftMargin = m.folderLeft.toInt()
            it.topMargin = m.folderTop.toInt()
        })
        title.apply {
            setTextColor(Color.WHITE)
            Letters.set(this, IosSpec.FOLDER_TITLE_SP, Letters.BOLD)
            gravity = Gravity.CENTER
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(Ui.pt(20f).toInt(), 0, Ui.pt(20f).toInt(), 0)
            isFocusableInTouchMode = false
            isFocusable = false
            setOnClickListener { if (home.editing && !hasFocus()) startRename() }
            setOnEditorActionListener { _, _, _ -> stopRename(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val f = folder ?: return
                    val t = s?.toString()?.trim().orEmpty()
                    if (t.isNotEmpty() && t != f.title) {
                        f.title = t
                        home.views[f]?.let { home.bind(it, f) }
                    }
                }
            })
        }
        val th = Ui.pt(IosSpec.FOLDER_TITLE_H).toInt()
        addView(title, LayoutParams(Ui.pt(320f).coerceAtMost(m.width.toFloat()).toInt(), th, Gravity.CENTER_HORIZONTAL).also {
            it.topMargin = (m.folderTop - Ui.pt(IosSpec.FOLDER_TITLE_GAP) - th).toInt()
        })
        title.alpha = 0f
    }

    fun open(f: FolderItem, from: IconView, rename: Boolean = false) {
        if (parent == null) act.overlay.addView(this, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // another folder is still on its way back
        if (icon != null && icon !== from) gone()
        val fresh = icon == null
        folder = f
        icon = from
        isOpen = true
        visibility = View.VISIBLE
        title.setText(f.title)
        setEditing(home.editing)
        if (fresh || views.isEmpty()) {
            bindIcons()
            grid.pageCount = pageCount()
            grid.snapToPage(0, false)
        }
        place(false, null)
        from.hollow = true
        measureFrom()
        if (fresh) {
            progress.snapTo(0f)
            veil.snapTo(0f)
            fade = 0f
        }
        titleTween.start(1f, IosSpec.FOLDER_TITLE_IN_MS, Ease.IN, IosSpec.FOLDER_TITLE_IN_DELAY_MS)
        depart(1f)
        if (rename) post { startRename() }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        stopRename()
        measureFrom()
        titleTween.start(0f, IosSpec.FOLDER_TITLE_OUT_MS, Ease.OUT)
        depart(0f)
    }

    // ---- the flight -------------------------------------------------------------------------------

    private fun depart(to: Float) {
        clock = 0f
        fadeFrom = fade
        trace = Log.isLoggable("dl.folder", Log.VERBOSE)
        progress.animateTo(to)
        veil.wait = IosSpec.FOLDER_VEIL_WAIT_S
        veil.animateTo(to)
        if (!flying) {
            flying = true
            // after the springs in every frame, so everything below moves at once
            Motion.addTicker(fly)
        }
        show()
    }

    private fun step(dt: Float) {
        clock += dt
        fade = if (isOpen) Ui.lerp(fadeFrom, 1f, Ease.DEFAULT.at(clock / IosSpec.FOLDER_CROSSFADE_S)) else fadeFrom * (1f - IosSpec.table(IosSpec.FOLDER_CLOSE_FADE, clock))
        if (progress.isRunning || veil.isRunning || clock < 0.4f) {
            show()
            return
        }
        flying = false
        Motion.removeTicker(fly)
        if (isOpen) {
            fade = 1f
            show()
        } else gone()
    }

    /** Closed: the icon on the home screen takes over. */
    private fun gone() {
        if (flying) {
            flying = false
            Motion.removeTicker(fly)
        }
        progress.snapTo(0f)
        veil.snapTo(0f)
        fade = 0f
        titleTween.snap(0f)
        visibility = View.GONE
        icon?.hollow = false
        icon = null
        folder = null
        for (v in views.values) grid.removeView(v)
        views.clear()
        act.folderMoved()
    }

    /** The home screen has made all its icons anew: the folder now belongs to another one, which has to be empty, too. */
    fun follow() {
        if (icon == null) return
        val v = home.views[folder ?: return]
        icon = v
        v?.hollow = true
        if (v == null) {
            isOpen = false
            gone()
        }
    }

    /** Puts everything where it belongs at this moment. */
    private fun show() {
        val p = progress.value
        panel.set(
            Ui.lerp(iconRect.left, final.left, p), Ui.lerp(iconRect.top, final.top, p),
            Ui.lerp(iconRect.right, final.right, p), Ui.lerp(iconRect.bottom, final.bottom, p),
        )
        grid.pivotX = 0f
        grid.pivotY = 0f
        grid.scaleX = panel.width() / final.width()
        grid.scaleY = panel.height() / final.height()
        // by the layout's numbers: in the first frame nothing has been laid out yet
        grid.translationX = panel.left - m.folderLeft.toInt()
        grid.translationY = panel.top - m.folderTop.toInt()

        // inside the panel, in its own measure: from the mini grid to the icon's place
        val sx = iconRect.width() / final.width()
        val sy = iconRect.height() / final.height()
        val f = m.icon / Ui.pt(IosSpec.ICON)
        val mini = Ui.pt(IosSpec.MINI_ICON) * f
        val pitch = Ui.pt(IosSpec.MINI_PITCH) * f
        val first = Ui.pt(IosSpec.MINI_GRID_INSET) * f + mini / 2f
        val keys = folder?.keys
        for ((key, v) in views) {
            v.labelAlpha = fade
            val i = keys?.indexOf(key) ?: -1
            val x1 = v.posX.value
            val y1 = v.posY.value
            if (p == 1f || i < 0 || i / 9 != grid.currentPage) {
                v.translationX = x1
                v.translationY = y1
                v.scaleX = v.scale.value
                v.scaleY = v.scale.value
                v.shown = 1f
                continue
            }
            val j = i % 9
            // of the icon's middle
            val cx = x1 + m.cellW / 2f - grid.scrollX
            val cy = y1 + m.badgeRoom + m.icon / 2f
            v.translationX = x1 + ((first + (j % 3) * pitch) / sx - cx) * (1f - p)
            v.translationY = y1 + ((first + (j / 3) * pitch) / sy - cy) * (1f - p)
            v.scaleX = v.scale.value * Ui.lerp(mini / m.icon / sx, 1f, p)
            v.scaleY = v.scale.value * Ui.lerp(mini / m.icon / sy, 1f, p)
            v.shown = v.scaleX * grid.scaleX
        }
        corner = Ui.lerp(m.icon * IosSpec.ICON_CORNER / sx, m.folderCorner, fade)
        grid.invalidateOutline()
        val g = glass
        if (g != null) {
            val s = Ui.ptScale
            // at the closed icon's look the glass is measured alike in both directions, as that icon's own is: they change over unseen
            val high = Ui.lerp(final.width() * panel.height() / panel.width(), final.height(), fade)
            g.set(panel, final.width() / s, high / s, corner / s, sx, fade, tint() * veil.value.coerceIn(0f, 1f), Ui.isDark(context), icon?.inDock == true)
        }
        act.folderMoved()
        invalidate()
        if (trace) views[keys?.firstOrNull() ?: ""]?.let { v ->
            val w = m.icon * v.scaleX * grid.scaleX
            Log.v("dl.folder", "%d %.4f p=%.4f fade=%.4f blur=%.3f title=%.3f panel=%.1f,%.1f,%.1f,%.1f icon=%.1f,%.1f,%.1f,%.1f from=%.1f,%.1f".format(
                if (isOpen) 1 else 0, clock, p, fade, blur, title.alpha, panel.left, panel.top, panel.width(), panel.height(),
                panel.left + (v.translationX + m.cellW / 2f) * grid.scaleX - w / 2f, panel.top + (v.translationY + m.badgeRoom + m.icon / 2f) * grid.scaleY - m.icon * v.scaleY * grid.scaleY / 2f,
                w, m.icon * v.scaleY * grid.scaleY, iconRect.left, iconRect.top))
        }
    }

    /** `adb shell setprop log.tag.dl.folder VERBOSE` writes the numbers of every frame into the log. */
    private var trace = false

    /** The home screen behind it without the glass: what is not blurred has to be darker, or the folder's name cannot be read. */
    val plainShade get() = if (Saver.noBlur) 0xBE000000.toInt() else IosSpec.FOLDER_BACKDROP.tint

    private fun tint() = Color.alpha(IosSpec.FOLDER_BACKDROP.tint) / 255f

    /** What the panel's glass makes of the wallpaper's colour [c]. */
    private fun onPanel(c: Int): Int {
        if (c == 0) return 0
        fun f(v: Int) = (v * 0.78f + 29f).toInt().coerceIn(0, 255)
        return Color.rgb(f(Color.red(c)), f(Color.green(c)), f(Color.blue(c)))
    }

    private fun pageCount() = ceil((folder?.keys?.size ?: 0) / 9f).toInt().coerceAtLeast(1)

    private fun bindIcons() {
        for (v in views.values) grid.removeView(v)
        views.clear()
        val f = folder ?: return
        for (key in f.keys) {
            val v = IconView(act, m, home)
            v.inFolder = true
            v.ground = { x, y -> onPanel(Wallpaper.at(m.folderLeft + x % m.folderW, m.folderTop + y)) }
            v.bindApp(AppItem(key), Apps[key])
            grid.addView(v)
            views[key] = v
            v.labelAlpha = fade
            if (home.editing) {
                v.setJiggle(true)
                v.setBadge(true, false)
            }
        }
    }

    /** Lays the folder's icons out in pages of 3 × 3, leaving a hole at [gap] for a dragged icon. */
    fun place(animate: Boolean, gap: Int?) {
        val f = folder ?: return
        val order = ArrayList<String?>(f.keys)
        if (gap != null) order.add(gap.coerceIn(0, order.size), null)
        order.forEachIndexed { i, key ->
            val v = key?.let { views[it] } ?: return@forEachIndexed
            val page = i / 9
            val j = i % 9
            val x = page * m.folderW + pad + (j % 3) * m.colPitch + m.icon / 2f - m.cellW / 2f
            val y = pad + (j / 3) * rowPitch - m.badgeRoom
            v.moveTo(x, y, animate)
        }
        val pages = ceil(order.size / 9f).toInt().coerceAtLeast(1)
        if (grid.pageCount != pages) grid.pageCount = pages
        invalidate()
    }

    fun refresh() {
        if (!isOpen) return
        val f = folder ?: return
        f.keys.retainAll { Apps[it] != null }
        bindIcons()
        place(false, null)
    }

    fun forget(v: IconView) {
        views.entries.removeAll { it.value === v }
    }

    fun adopt(v: IconView) {
        val key = (v.item as? AppItem)?.key ?: return
        views[key] = v
        v.inFolder = true
    }

    /** "Remove from Home Screen" on an app inside the folder: it stays in the App Library. */
    fun remove(key: String) {
        val f = folder ?: return
        f.keys.remove(key)
        views.remove(key)?.let { v -> grid.removeView(v) }
        home.views[f]?.let { home.bind(it, f) }
        place(true, null)
        if (f.keys.isEmpty()) {
            close()
            home.removeItem(f)
        }
        home.save()
        home.library.refresh()
    }

    fun setEditing(on: Boolean) {
        for (v in views.values) {
            v.setJiggle(on)
            v.setBadge(on)
        }
        title.background = if (on) titleField() else null
        if (!on) stopRename()
    }

    private fun titleField() = object : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x24FFFFFF }
        override fun draw(c: Canvas) {
            val r = RectF(bounds)
            c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, p)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun startRename() {
        title.isFocusable = true
        title.isFocusableInTouchMode = true
        title.requestFocus()
        title.selectAll()
        act.getSystemService(InputMethodManager::class.java)?.showSoftInput(title, 0)
    }

    private fun stopRename() {
        if (title.hasFocus()) {
            act.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(title.windowToken, 0)
            title.clearFocus()
            home.save()
        }
        title.isFocusableInTouchMode = false
        title.isFocusable = false
    }

    private fun measureFrom() {
        val ic = icon ?: return
        ic.iconPosIn(act.scene, tmp)
        iconRect.set(tmp[0], tmp[1], tmp[0] + m.icon, tmp[1] + m.icon)
    }

    override fun onDraw(canvas: Canvas) {
        val p = progress.value
        if (glass == null) {
            // before Android 13, or with Save Battery: shade and panel as simple layers over the home screen
            plain.color = Ui.withAlpha(plainShade, Color.alpha(plainShade) / 255f * Ui.clamp01(veil.value))
            // for a picture [HomeShots] puts it under the icons
            if (!HomeShots.still) canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), plain)
            Ui.continuous(panel, Ui.lerp(m.icon * IosSpec.ICON_CORNER, m.folderCorner, fade), path)
            // sharp icons must not show through it
            plain.color = if (Saver.noBlur) Color.argb((0xF0 * Ui.clamp01(fade)).toInt().coerceAtLeast(0x24), 0x5C, 0x5C, 0x62) else 0x24FFFFFF
            canvas.drawPath(path, plain)
            plain.style = Paint.Style.STROKE
            plain.strokeWidth = Ui.pt(0.7f)
            plain.color = 0x80FFFFFF.toInt()
            canvas.drawPath(path, plain)
            plain.style = Paint.Style.FILL
        }
        val pages = grid.pageCount
        if (pages > 1 && p > 0.5f) {
            val d = Ui.pt(IosSpec.DOT)
            val pitch = Ui.pt(IosSpec.DOT_PITCH)
            var x = final.centerX() - (pages - 1) * pitch / 2f
            val y = final.bottom - Ui.pt(16f)
            for (i in 0 until pages) {
                val near = (1f - abs(grid.pageF - i)).coerceIn(0f, 1f)
                dot.alpha = (255 * Ui.progress(p, 0.5f, 1f) * Ui.lerp(IosSpec.DOT_ALPHA, 1f, near)).toInt()
                canvas.drawCircle(x, y, d / 2f, dot)
                x += pitch
            }
        }
    }

    fun spots(out: Spots) {
        val keys = folder?.keys ?: return
        for ((key, v) in views) {
            if (keys.indexOf(key) / 9 != grid.currentPage) continue
            v.iconPosIn(act.scene, tmp)
            out.add(key, tmp[0], tmp[1], m.icon)
        }
    }

    fun panelRect(out: RectF) {
        out.set(final)
    }

    /** Insertion index for a dragged icon centred at (cx, cy) in scene coordinates. */
    fun indexAt(cx: Float, cy: Float): Int {
        val f = folder ?: return 0
        val col = ((cx - final.left - pad - m.icon / 2f) / m.colPitch).roundToInt().coerceIn(0, 2)
        val row = ((cy - final.top - pad - m.icon / 2f) / rowPitch).roundToInt().coerceIn(0, 2)
        return (grid.currentPage * 9 + row * 3 + col).coerceIn(0, f.keys.size)
    }

    /** On its way back the folder is out of the way: the home screen can be used at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean = (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) && super.dispatchTouchEvent(e)

    // taps outside the panel close the folder
    private var downOutside = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downOutside = !final.contains(e.x, e.y)
            MotionEvent.ACTION_UP -> {
                if (downOutside && !final.contains(e.x, e.y)) {
                    if (title.hasFocus()) stopRename() else close()
                }
                downOutside = false
            }
        }
        return true
    }

    // ---- grid callbacks --------------------------------------------------------------------------
    override fun onScroll(x: Float, pageF: Float) = invalidate()
    override fun onScrollActive(active: Boolean) {}
    override fun onPull(dy: Float) {}
    override fun onPullEnd(dy: Float, vy: Float) {}
    override fun onEmptyLongPress(x: Float, y: Float) {
        if (!home.editing) home.setEditing(true)
    }
    override fun onEmptyTap() {
        if (title.hasFocus()) stopRename() else if (home.editing) home.setEditing(false)
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
}
