package com.therafsh.dlauncher

import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.text.Editable
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min

/**
 * The App Library, the page after the last home page, in the places SpringBoard gives everything on an
 * iPhone 17 (points; heights count from the first icon row, 90 pt there):
 * - a pinned glass field, 350 × 48, with pods scrolling under it: 164.3 pt squares of glass, three apps and
 *   a mini grid of four more;
 * - a tap on the mini grid opens the category ([Shelf]): the pods step back to 80% while the four small icons fly
 *   to the corners of a page of all its apps;
 * - a tap on the field turns the page into a list of all apps ([Finder]).
 */
class AppLibrary(private val act: MainActivity, private val home: Home) : FrameLayout(act) {
    private val m = home.m
    /** Top of the first icon row. */
    private val row1 = m.gridTop
    private val dark = Ui.isDark(act)

    class Pod(val title: String, val apps: List<AppInfo>, val allLarge: Boolean) {
        /** There are more apps than the pod shows, so its fourth place is a mini grid that opens. */
        val opens get() = !allLarge && apps.size > 4
    }

    private var data: List<Pod> = emptyList()

    /** 0: the pods, 1: the list of all apps, with the keyboard. */
    private val search = Spring(0f, IosSpec.LIBRARY_SEARCH.first, IosSpec.LIBRARY_SEARCH.second).apply {
        precision = 0.001f
        onUpdate = { searchMoved(it) }
    }
    private var searching = false
    private val tmp = FloatArray(2)

    /** Pods, list and field; steps back as one behind an open category. */
    private val page = object : FrameLayout(act) {
        // still pictures know no blur: they do without the pods behind the list
        override fun drawChild(c: Canvas, child: View, time: Long) =
            !(HomeShots.still && child === podScroll && search.value > 0.5f) && super.drawChild(c, child, time)
    }.apply { clipChildren = false }
    private val podScroll = Scroller()
    private val pods = PodGrid()
    private val finder = Finder()
    private val bar = Bar()
    private val shelf = Shelf()
    private val edge = if (Saver.deepGlass) ScrollEdge(GlassLook.FIELD) else null

    init {
        clipChildren = false
        val fill = LayoutParams.MATCH_PARENT
        barsMoved()
        podScroll.addView(pods, LayoutParams(fill, LayoutParams.WRAP_CONTENT))
        podScroll.moved = { underBar() }
        page.addView(podScroll, LayoutParams(fill, fill))
        page.addView(finder, LayoutParams(fill, fill))
        page.addView(bar, LayoutParams(fill, (row1 + Ui.pt(72f)).toInt()))
        addView(page, LayoutParams(fill, fill))
        addView(shelf, LayoutParams(fill, fill))
        finder.visibility = View.GONE
        shelf.visibility = View.GONE
        page.pivotX = m.width / 2f
        page.pivotY = m.height / 2f
    }

    fun barsMoved() = podScroll.setPadding(0, (row1 + Ui.pt(80f)).toInt(), 0, m.insetBottom + Ui.pt(24f).toInt())

    // ---- content ---------------------------------------------------------------------------------

    fun refresh() {
        val all = Apps.sorted()
        val out = ArrayList<Pod>()
        val sugg = Apps.suggestions(4)
        if (sugg.isNotEmpty()) out.add(Pod("Suggestions", sugg, true))
        val recent = all.sortedByDescending { it.installed }.take(4)
        if (recent.isNotEmpty()) out.add(Pod("Recently Added", recent, true))
        val groups = LinkedHashMap<String, ArrayList<AppInfo>>()
        for (a in all) groups.getOrPut(categoryOf(a)) { ArrayList() }.add(a)
        // in each pod the apps used last come first, as on the iPhone; the open category is in order of the alphabet
        val used = Apps.recent.withIndex().associate { it.value to it.index }
        groups.entries.sortedByDescending { it.value.size }.forEach { (t, apps) ->
            out.add(Pod(t, apps.sortedBy { used[it.key] ?: Int.MAX_VALUE }, false))
        }
        shelf.leave()
        data = out
        pods.requestLayout()
        pods.invalidate()
        finder.fill()
    }

    private fun categoryOf(a: AppInfo): String = when (a.category) {
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> "Entertainment"
        ApplicationInfo.CATEGORY_IMAGE -> "Creativity"
        ApplicationInfo.CATEGORY_SOCIAL -> "Social"
        ApplicationInfo.CATEGORY_NEWS -> "Information & Reading"
        ApplicationInfo.CATEGORY_MAPS -> "Travel"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity & Finance"
        else -> if (a.isSystem) "Utilities" else "Other"
    }

    // ---- states ----------------------------------------------------------------------------------

    /** Back to the pods at once when the library is left. */
    fun reset() {
        if (shelf.visibility == View.VISIBLE) shelf.leave()
        if (searching || search.value > 0f) {
            endSearch()
            search.snapTo(0f)
        }
    }

    /** Back: an open category or the list closes. */
    fun closeOne(): Boolean = when {
        shelf.open -> { shelf.close(); true }
        searching -> { endSearch(); true }
        else -> false
    }

    /** The page has moved sideways. */
    fun shifted() = underBar()

    private fun startSearch() {
        if (searching) return
        searching = true
        finder.start()
        bar.focus(true)
        search.animateTo(1f)
    }

    private fun endSearch() {
        searching = false
        bar.focus(false)
        search.animateTo(0f)
    }

    private fun searchMoved(s: Float) {
        finder.visibility = if (s > 0.002f) View.VISIBLE else View.GONE
        finder.alpha = Ui.clamp01(s)
        bar.place()
        act.setLibrarySearch(Ui.clamp01(s))
        underBar()
    }

    /** What happens to the pods on their way: blurred and darkened behind the list, bent by the field they pass under. */
    private fun underBar() {
        val s = search.value
        val r = (Ui.pt(IosSpec.LIBRARY_SEARCH_BLUR * s) - 0.5f) / 0.57735f
        // not blurred they would be in the way of the list
        podScroll.alpha = if (Saver.noBlur) 1f - Ui.clamp01(s) else 1f
        podScroll.setRenderEffect(when {
            r >= 1f && !Saver.noBlur -> {
                val d = 1f - IosSpec.LIBRARY_SEARCH_DIM * s
                RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setScale(d, d, d, 1f) }),
                    RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL))
            }
            bends -> {
                Ui.offsetIn(this, act.scene, tmp)
                edge?.effect(bar.field, row1 + Ui.pt(48f), row1 + Ui.pt(66f), tmp[0], dark)
            }
            else -> null
        })
        bar.invalidate()
    }

    /** The field is drawn together with the pods under it, by [edge]. */
    private val bends get() = edge != null && !HomeShots.still && podScroll.scrollY > 0 && search.value <= 0f && Wallpaper.mist != null

    /** The icons on the screen now, for apps that close into them. */
    fun spots(out: Spots) = when {
        search.value > 0.5f -> finder.spots(out)
        shelf.open -> shelf.spots(out)
        else -> pods.spots(out)
    }

    private fun launch(from: View, a: AppInfo, r: RectF) {
        if (!Apps.launch(from, a, Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))) return
        opened = searching
        act.onAppLaunched()
    }

    /** An app was opened from the list. */
    private var opened = false

    /** An app covers the screen: as on the iPhone the list it came from is closed when the user returns; a category stays open. */
    fun covered() {
        if (!opened) return
        opened = false
        if (searching) endSearch()
        search.snapTo(0f)
        act.shots.take()
    }

    /** The keyboard goes when the list is dragged or a menu opens over it, as on iOS. */
    private fun hideKeys() {
        if (searching) act.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    /** The long-press menu of an app that [p] is on; [r] in its view. */
    private fun menu(p: Press, a: AppInfo, r: RectF) {
        hideKeys()
        Ui.offsetIn(p.v, act.scene, tmp)
        val at = RectF(r).apply { offset(tmp[0], tmp[1]) }
        val actions = ArrayList(home.quickActions(p.v, a, r))
        if (a.key !in home.layout.placedKeys()) actions.add(MenuAction("Add to Home Screen", Glyph.APPS) { home.addApp(a.key) })
        actions.add(MenuAction("App Info", Glyph.INFO) { Apps.openInfo(p.v, a) })
        if (!a.isSystem) actions.add(MenuAction("Delete App", Glyph.MINUS, destructive = true) { Apps.uninstall(act, a) })
        ContextMenu.show(act, Held(at, p.grown, { icon(it, a, at.centerX(), at.centerY(), at.width()) }) { p.lend(it) }, null, actions)
    }

    // ---- shared pieces ---------------------------------------------------------------------------

    private class Scroller(c: android.content.Context) : ScrollView(c) {
        var moved: (() -> Unit)? = null
        /** The finger has begun to move the content. */
        var dragged: (() -> Unit)? = null
        private var held = false

        init {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
        }
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) held = true
            else if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) held = false
            return super.dispatchTouchEvent(e)
        }

        override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) {
            super.onScrollChanged(l, t, ol, ot)
            moved?.invoke()
            if (held) {
                held = false
                dragged?.invoke()
            }
        }
    }

    private fun Scroller() = Scroller(act)

    /** The names under pods and icons, each with its own shadow. */
    private inner class Names {
        private val paint = words(IosSpec.LABEL_SP, Letters.REGULAR, centred = true)
        private val all = HashMap<String, Label>()
        operator fun get(text: String, room: Float) = all.getOrPut(text) { Label(paint) }.set(text, room)
    }

    private fun words(size: Float, weight: Int, centred: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        Letters.set(this, size, weight)
        if (centred) textAlign = Paint.Align.CENTER
    }

    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val from = Rect()
    private val to = RectF()

    /** An app's icon with its middle at [x], [y]; the [i]th of those that [press] watches. */
    private fun icon(c: Canvas, a: AppInfo, x: Float, y: Float, size: Float, alpha: Float = 1f, press: Press? = null, i: Int = -1) {
        if (HomeShots.bare || alpha <= 0f) return
        val touched = press != null && press.of == i && !HomeShots.still
        if (touched && press!!.lent) return
        art.alpha = (255 * Ui.clamp01(alpha)).toInt()
        val light = if (touched) (255 * press!!.light + 0.5f).toInt() else 255
        art.colorFilter = if (light < 255) LightingColorFilter(Color.rgb(light, light, light), 0) else null
        from.set(0, 0, a.icon.width, a.icon.height)
        val h = size / 2f * if (touched) press!!.grown else 1f
        to.set(x - h, y - h, x + h, y + h)
        c.drawBitmap(a.icon, from, to, art)
    }

    /**
     * Taps and long presses on the numbered things a view draws; -1 is the space between them. [who] is the app of one that
     * has a menu, [menu] opens it.
     */
    private inner class Press(val v: View, private val at: (Float, Float) -> Int, private val who: (Int) -> AppInfo?, private val menu: (Int) -> Unit, private val tap: (Int) -> Unit) {
        /** The one under the finger. */
        var on = -1
            private set
        /** The one whose icon [grown] and [light] are about; it settles after the finger has gone. */
        var of = -1
            private set
        var grown = 1f
            private set
        var light = 1f
            private set
        /** The menu shows its icon. */
        var lent = false
            private set
        private var down = false
        private var x = 0f
        private var y = 0f
        private val slop = ViewConfiguration.get(act).scaledTouchSlop
        private val shine = Tween { light = it; v.invalidate() }.also { it.snap(1f) }
        private val rest = Hold({ who(of)?.let { home.ask(it) } }, { grown = it; v.invalidate() }, {
            leave()
            v.parent?.requestDisallowInterceptTouchEvent(true)
        }) {
            down = false
            Ui.thump(v)
            menu(of)
        }

        fun lend(on: Boolean) {
            lent = on
            v.invalidate()
        }

        /** As bright as before. */
        private fun leave() {
            if (on < 0) return
            on = -1
            shine.start(1f, IosSpec.PRESS_RELEASE_MS, Ease.IN_OUT)
        }

        fun touch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.x
                    y = e.y
                    down = true
                    on = at(x, y)
                    rest.leave()
                    of = on
                    if (on >= 0) {
                        shine.snap(IosSpec.PRESS_MULTIPLY)
                        who(on)?.let {
                            Gestures.press(it)
                            rest.down()
                        }
                    }
                }
                MotionEvent.ACTION_MOVE -> if (down && hypot(e.x - x, e.y - y) > slop) {
                    down = false
                    leave()
                    rest.cancel()
                }
                MotionEvent.ACTION_UP -> if (down) {
                    down = false
                    leave()
                    if (!rest.up() && at(e.x, e.y) == of) tap(of)
                }
                MotionEvent.ACTION_CANCEL -> {
                    down = false
                    leave()
                    rest.cancel()
                }
            }
            return true
        }
    }

    // ---- the search field ------------------------------------------------------------------------

    private inner class Bar : FrameLayout(act) {
        val field = RectF()
        private val path = Path()
        private val glass = Glass(this, GlassLook.FIELD)
        private val deepGlass = Glass(this, GlassLook.LIST_FIELD)
        private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val name = words(20f, Letters.REGULAR)
        private val cancel = words(17f, Letters.REGULAR)
        val query = EditText(act)

        init {
            setWillNotDraw(false)
            query.apply {
                setTextColor(Color.WHITE)
                Letters.set(this, 20f)
                background = null
                // no line under the word being typed, as on the iPhone
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                isSingleLine = true
                includeFontPadding = false
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, 0)
                visibility = View.INVISIBLE
                // focusable only while searching, so the window never hands it focus (and a keyboard) by itself
                isFocusableInTouchMode = false
                isFocusable = false
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        this@Bar.invalidate()
                        finder.fill()
                    }
                })
            }
            addView(query, LayoutParams(Ui.pt(222f).toInt(), Ui.pt(48f).toInt()).also {
                it.leftMargin = Ui.pt(72f).toInt()
                it.topMargin = row1.toInt()
            })
            place()
        }

        fun focus(on: Boolean) {
            val ime = act.getSystemService(InputMethodManager::class.java)
            if (on) {
                query.visibility = View.VISIBLE
                query.isFocusable = true
                query.isFocusableInTouchMode = true
                query.requestFocus()
                ime?.showSoftInput(query, 0)
            } else {
                query.setText("")
                query.clearFocus()
                query.isFocusableInTouchMode = false
                query.isFocusable = false
                query.visibility = View.INVISIBLE
                ime?.hideSoftInputFromWindow(windowToken, 0)
            }
        }

        fun place() {
            field.set(Ui.pt(26f), row1, m.width - Ui.pt(Ui.lerp(26f, 95f, search.value)), row1 + Ui.pt(48f))
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val s = search.value
            path.reset()
            path.addRoundRect(field, field.height() / 2f, field.height() / 2f, Path.Direction.CW)
            if (!bends) glass.draw(c, path, field)
            if (s > 0f) deepGlass.draw(c, path, field, alpha = Ui.clamp01(s))
            // magnifier and name stand in the middle together; while searching they go left
            val title = "App Library"
            val left = Ui.lerp((m.width - Ui.pt(28f) - name.measureText(title)) / 2f, Ui.pt(44f), s)
            Glyphs.draw(c, Glyph.SEARCH, left + Ui.pt(8.1f), field.centerY() - Ui.pt(0.5f), Ui.pt(21f), glyph)
            if (query.text.isNullOrEmpty()) c.drawText(title, left + Ui.pt(28f), field.centerY() - (name.ascent() + name.descent()) / 2f, name)
            if (s > 0f) c.drawText("Cancel", Ui.lerp(m.width.toFloat(), m.width - Ui.pt(79f), s), field.centerY() - (cancel.ascent() + cancel.descent()) / 2f, cancel)
        }

        private var down = false

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // beside the field the pods take the touch
                    down = field.contains(e.x, e.y) || searching && e.y > field.top && e.y < field.bottom
                    return down
                }
                MotionEvent.ACTION_UP -> if (down) {
                    if (field.contains(e.x, e.y)) startSearch() else if (searching && e.x > field.right) endSearch()
                }
            }
            return down
        }
    }

    // ---- the pods --------------------------------------------------------------------------------

    /** All pods in one drawn view. */
    private inner class PodGrid : View(act) {
        private val x0 = (m.width - Ui.pt(IosSpec.SCREEN_W)) / 2f
        private val side = Ui.pt(IosSpec.POD)
        private val pitch = Ui.pt(IosSpec.POD_PITCH)
        private val pad = Ui.pt(12f)
        private val stride = Ui.pt(76.17f)
        private val big = Ui.pt(IosSpec.ICON)
        val mini = Ui.pt(26f)
        private val glass = Glass(this, GlassLook.POD)
        private val path = Path()
        private val r = RectF()
        private val names = Names()
        /** The pod whose small icons are out in the open category. */
        var away = -1
            set(v) {
                field = v
                invalidate()
            }
        private val press: Press = Press(this, { x, y -> hit(x, y) }, { app(it) }, { openMenu(it) }) { i -> tapped(i) }

        private fun openMenu(i: Int) {
            spot(i / 4, i % 4, r)
            app(i)?.let { menu(press, it, r) }
        }

        override fun onMeasure(w: Int, h: Int) {
            val rows = ceil(data.size / 2f).toInt()
            setMeasuredDimension(MeasureSpec.getSize(w), (rows * pitch).toInt())
        }

        private fun podRect(i: Int, out: RectF) {
            val x = x0 + Ui.pt(if (i % 2 == 0) 26.33f else 211.33f)
            val y = (i / 2) * pitch
            out.set(x, y, x + side, y + side)
        }

        /** The place of big icon [k] in pod [i]. */
        private fun spot(i: Int, k: Int, out: RectF) {
            podRect(i, out)
            val x = out.left + pad + (k % 2) * stride
            val y = out.top + pad + (k / 2) * stride
            out.set(x, y, x + big, y + big)
        }

        /** The middle of small icon [j] in pod [i]. */
        fun miniAt(i: Int, j: Int, out: FloatArray) {
            spot(i, 3, r)
            out[0] = r.left + Ui.pt(3f) + mini / 2f + (j % 2) * Ui.pt(32f)
            out[1] = r.top + Ui.pt(3f) + mini / 2f + (j / 2) * Ui.pt(32f)
        }

        private fun app(i: Int): AppInfo? {
            val p = data.getOrNull(i / 4) ?: return null
            return if (i % 4 == 3 && p.opens) null else p.apps.getOrNull(i % 4)
        }

        override fun onDraw(c: Canvas) {
            val at = FloatArray(2)
            Ui.offsetIn(this, act.scene, tmp)
            val sx = tmp[0]
            val sy = tmp[1]
            data.forEachIndexed { i, p ->
                podRect(i, r)
                val x = r.centerX()
                val y = r.bottom + Ui.pt(16.4f)
                Ui.continuous(r, Ui.pt(IosSpec.POD_CORNER), path)
                glass.draw(c, path, r, radius = Ui.pt(IosSpec.POD_CORNER))
                names[p.title, side].draw(c, x, y, Wallpaper.at(sx + x, sy + y - Ui.pt(4f)))
                for (k in 0 until 4) {
                    if (k == 3 && p.opens) {
                        if (i != away) for (j in 0 until min(4, p.apps.size - 3)) {
                            miniAt(i, j, at)
                            icon(c, p.apps[3 + j], at[0], at[1], mini, 1f, press, i * 4 + 3)
                        }
                    } else if (k < p.apps.size) {
                        spot(i, k, r)
                        icon(c, p.apps[k], r.centerX(), r.centerY(), big, 1f, press, i * 4 + k)
                    }
                }
            }
        }

        fun spots(out: Spots) {
            val at = FloatArray(2)
            Ui.offsetIn(this, act.scene, at)
            // later pods first: an app is in "Suggestions" and in its own category; the upper one counts
            for (i in data.indices.reversed()) for (k in 0 until 4) {
                val a = app(i * 4 + k) ?: continue
                spot(i, k, r)
                if (at[1] + r.bottom > 0 && at[1] + r.top < m.height) out.add(a.key, at[0] + r.left, at[1] + r.top, big)
            }
        }

        private fun hit(x: Float, y: Float): Int {
            for (i in data.indices) {
                podRect(i, r)
                if (!r.contains(x, y)) continue
                val k = ((x - r.left - pad) / stride).toInt().coerceIn(0, 1) + 2 * ((y - r.top - pad) / stride).toInt().coerceIn(0, 1)
                return if (k < data[i].apps.size) i * 4 + k else -1
            }
            return -1
        }

        private fun tapped(i: Int) {
            if (i < 0) return
            val a = app(i)
            if (a == null) shelf.show(i / 4)
            else {
                spot(i / 4, i % 4, r)
                launch(this, a, r)
            }
        }

        override fun onTouchEvent(e: MotionEvent) = press.touch(e)
    }

    // ---- an open category ------------------------------------------------------------------------

    /**
     * All apps of one category. SpringBoard's numbers: the page grows from the size of the mini grid (26 / 64) on
     * (1.0, 0.5), while inside it every icon goes from the mini grid's middle, at a tenth of its size, to its place on
     * (1.0, 0.4). The icons in the four corners are the four small icons instead, and change their pictures on the way.
     */
    private inner class Shelf : FrameLayout(act) {
        var open = false
            private set
        private var pod: Pod? = null
        private var index = -1
        private var apps: List<AppInfo> = emptyList()
        private val scroll = Scroller()
        private val sheet = Sheet()
        private val small = words(17f, Letters.SEMIBOLD, centred = true)
        private val edge = if (Saver.deepGlass) ScrollEdge(null) else null

        // the flight: everything 0 closed, 1 open
        private val zoom = Spr(0.0).tune(IosSpec.LIBRARY_POD.first.toDouble(), IosSpec.LIBRARY_POD.second.toDouble())
        private var zoomWait = 0f
        private var ways = emptyArray<Spr>()
        private var waits = FloatArray(0)
        private var clock = 0f
        private var flying = false
        private var back = 1f
        private var backFrom = 1f
        private var title = 0f
        private var titleFrom = 0f
        private var face = 0f
        private var faceFrom = 0f
        private val fly: (Float) -> Unit = { dt -> step(dt) }

        // places, in the sheet
        private val cols = m.cols
        private val first = row1 + Ui.pt(181.33f)
        private val pitch = Ui.pt(IosSpec.ROW_PITCH)
        private var startX = FloatArray(0)
        private var startY = FloatArray(0)
        /** Which of the four small icons an icon is on its way from, or -1. */
        private var cell = IntArray(0)
        private var firstRow = 0
        private var lastRow = 0
        /** The mini grid's middle on the screen, and the point of the page that lies on it when closed. */
        private var gridX = 0f
        private var gridY = 0f
        private var midX = 0f
        private var midY = 0f

        init {
            setWillNotDraw(false)
            clipChildren = false
            scroll.addView(sheet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            scroll.moved = {
                if (!flying) soften()
                sheet.invalidate()
                invalidate()
            }
            addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        private fun x(i: Int) = m.sideInset + (i % cols) * m.colPitch + m.icon / 2f
        private fun y(i: Int) = first + (i / cols) * pitch + m.icon / 2f

        fun show(i: Int) {
            if (open) return
            if (visibility == View.VISIBLE && i != index) leave()
            if (visibility != View.VISIBLE) {
                val p = data.getOrNull(i) ?: return
                index = i
                pod = p
                val keys = p.apps.mapTo(HashSet()) { it.key }
                apps = Apps.sorted().filter { it.key in keys }
                ways = Array(apps.size) { Spr(0.0).tune(IosSpec.LIBRARY_POD_ICON.first.toDouble(), IosSpec.LIBRARY_POD_ICON.second.toDouble()) }
                waits = FloatArray(apps.size)
                zoom.snap(0.0)
                back = 1f
                title = 0f
                face = 0f
                scroll.scrollTo(0, 0)
                sheet.requestLayout()
                visibility = View.VISIBLE
                pods.away = i
            }
            open = true
            depart()
        }

        fun close() {
            if (!open) return
            open = false
            scroll.stopNestedScroll()
            scroll.smoothScrollBy(0, 0)
            depart()
        }

        private fun depart() {
            plan()
            clock = 0f
            backFrom = back
            titleFrom = title
            faceFrom = face
            val target = if (open) 1.0 else 0.0
            zoom.aim(target)
            zoomWait = if (open) 0f else IosSpec.LIBRARY_POD_CLOSE_WAIT_S
            for (w in ways) w.aim(target)
            if (!flying) {
                flying = true
                Motion.addTicker(fly)
            }
            scroll.setRenderEffect(null)
            place()
        }

        /** Where every icon comes from, and when it starts. */
        private fun plan() {
            val n = apps.size
            val sy = scroll.scrollY.toFloat()
            val rows = (n + cols - 1) / cols
            // the rows that can be seen
            firstRow = ceil((sy + m.insetTop - first - m.icon) / pitch).toInt().coerceIn(0, rows - 1)
            lastRow = ((sy + m.height - first) / pitch).toInt().coerceIn(firstRow, rows - 1)
            Ui.offsetIn(pods, this@AppLibrary, tmp)
            val ox = tmp[0]
            val oy = tmp[1]
            pods.miniAt(index, 0, tmp)
            val g0 = tmp.copyOf()
            pods.miniAt(index, 3, tmp)
            gridX = ox + (g0[0] + tmp[0]) / 2f
            gridY = oy + (g0[1] + tmp[1]) / 2f
            midX = m.width / 2f
            midY = first + (firstRow + lastRow) / 2f * pitch + Ui.pt(IosSpec.ICON_VIEW_H) / 2f - sy
            val s0 = pods.mini / m.icon
            startX = FloatArray(n) { midX }
            startY = FloatArray(n) { midY + sy }
            cell = IntArray(n) { -1 }
            val minis = min(4, (pod?.apps?.size ?: 0) - 3)
            // the corners of what can be seen
            val a = firstRow * cols
            val z = lastRow * cols
            var last = z + cols - 1
            if (last >= n) last = if (z - 1 > a + cols - 1) z - 1 else n - 1
            val corners = intArrayOf(a, min(a + cols - 1, n - 1), z, last)
            for (j in 0 until minis) {
                val i = corners[j]
                if (cell[i] >= 0) continue
                cell[i] = j
                pods.miniAt(index, j, tmp)
                startX[i] = midX + (ox + tmp[0] - gridX) / s0
                startY[i] = midY + sy + (oy + tmp[1] - gridY) / s0
            }
            // the furthest from the middle opens first and closes last
            var near = Float.MAX_VALUE
            var far = 0f
            val d = FloatArray(n) { i -> hypot(x(i) - midX, y(i) - midY - sy) }
            for (i in a..min(z + cols - 1, n - 1)) {
                near = min(near, d[i])
                far = maxOf(far, d[i])
            }
            for (i in 0 until n) {
                val t = if (far - near < 1f) 0f else ((d[i] - near) / (far - near)).coerceIn(0f, 1f)
                waits[i] = IosSpec.LIBRARY_POD_STAGGER_S * if (open) 1f - t else t
            }
        }

        private fun step(dt: Float) {
            clock += dt
            fun go(s: Spr, wait: Float) {
                if (clock > wait) s.step(min(dt, clock - wait).toDouble())
            }
            go(zoom, zoomWait)
            for (i in ways.indices) go(ways[i], waits[i])
            back = if (open) Ui.lerp(backFrom, 0f, Ease.IN.at(clock / 0.2f)) else Ui.lerp(backFrom, 1f, Ease.IN.at((clock - 0.1f) / 0.2f))
            title = if (open) Ui.lerp(titleFrom, 1f, Ease.IN.at((clock - 0.1f) / 0.3f)) else Ui.lerp(titleFrom, 0f, Ease.OUT.at(clock / 0.2f))
            face = Ui.lerp(faceFrom, if (open) 1f else 0f, Ease.IN.at(clock / 0.2f))
            val moving = clock < 0.42f || !zoom.near(0.0004, 0.01) || ways.any { !it.near(0.0004, 0.01) }
            if (moving) {
                place()
                return
            }
            Motion.removeTicker(fly)
            flying = false
            if (open) {
                zoom.snap(1.0)
                for (w in ways) w.snap(1.0)
                place()
                soften()
            } else leave()
        }

        /** Gone at once. */
        fun leave() {
            if (flying) Motion.removeTicker(fly)
            flying = false
            open = false
            visibility = View.GONE
            pods.away = -1
            index = -1
            page.scaleX = 1f
            page.scaleY = 1f
            page.alpha = 1f
        }

        private fun place() {
            val p = zoom.x.toFloat()
            val s0 = pods.mini / m.icon
            val s = Ui.lerp(s0, 1f, p)
            scroll.pivotX = 0f
            scroll.pivotY = 0f
            scroll.scaleX = s
            scroll.scaleY = s
            scroll.translationX = (gridX - s0 * midX) * (1f - p)
            scroll.translationY = (gridY - s0 * midY) * (1f - p)
            page.scaleX = 1f - IosSpec.LIBRARY_POD_BACK * p
            page.scaleY = page.scaleX
            page.alpha = Ui.clamp01(back)
            sheet.invalidate()
            invalidate()
        }

        /** Scrolled icons blur under the status bar. */
        private fun soften() {
            val e = edge
            scroll.setRenderEffect(if (e == null || scroll.scrollY <= 0) null else e.effect(null, m.insetTop + Ui.pt(20f), m.insetTop + Ui.pt(56f), 0f, dark))
        }

        fun spots(out: Spots) {
            val sy = scroll.scrollY
            for (i in apps.indices) {
                val y = y(i) - m.icon / 2f - sy
                if (y > -m.icon && y < m.height) out.add(apps[i].key, x(i) - m.icon / 2f, y, m.icon)
            }
        }

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            // once the big title has gone, a small one stands in the bar
            val t = Ui.progress(scroll.scrollY.toFloat(), first - Ui.pt(80f) - row1, first - Ui.pt(56f) - row1) * title
            if (t > 0f) {
                small.alpha = (255 * t).toInt()
                c.drawText(pod?.title ?: "", m.width / 2f, m.insetTop + Ui.pt(22f) - (small.ascent() + small.descent()) / 2f, small)
            }
        }

        // a category on its way back is out of the way
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (!open && e.actionMasked == MotionEvent.ACTION_DOWN) return false
            // no turning of pages from here
            if (e.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
            return super.dispatchTouchEvent(e)
        }

        private inner class Sheet : View(act) {
            private val name = words(34f, Letters.BOLD)
            private val names = Names()
            private val press: Press = Press(this, { x, y -> hit(x, y) }, { apps.getOrNull(it) }, { openMenu(it) }) { i ->
                if (i < 0) close() else launch(this, apps[i], rect(i))
            }

            private fun openMenu(i: Int) = menu(press, apps[i], rect(i))

            private fun rect(i: Int) = RectF(x(i) - m.icon / 2f, y(i) - m.icon / 2f, x(i) + m.icon / 2f, y(i) + m.icon / 2f)

            private fun hit(px: Float, py: Float): Int {
                val col = ((px - x(0) + m.colPitch / 2f) / m.colPitch).toInt()
                val row = ((py - first) / pitch).toInt()
                if (py < first || px < x(0) - m.colPitch / 2f || col !in 0 until cols) return -1
                val i = row * cols + col
                return if (i < apps.size && abs(px - x(i)) < m.icon * 0.6f && py - y(i) < m.icon / 2f + Ui.pt(16f)) i else -1
            }

            override fun onMeasure(w: Int, h: Int) {
                val rows = (apps.size + cols - 1) / cols
                setMeasuredDimension(MeasureSpec.getSize(w), (first + rows * pitch + m.insetBottom + Ui.pt(24f)).toInt())
            }

            override fun onDraw(c: Canvas) {
                val p = pod ?: return
                if (title > 0f) {
                    // a long name gets smaller rather than cut off
                    val room = m.width - Ui.pt(60f)
                    Letters.set(name, 34f, Letters.BOLD)
                    name.textSize *= (0.99f * room / name.measureText(p.title)).coerceIn(0.6f, 1f)
                    name.alpha = (255 * Ui.clamp01(title)).toInt()
                    c.drawText(TextUtils.ellipsize(p.title, name, room, TextUtils.TruncateAt.END).toString(), Ui.pt(30f), first - Ui.pt(46f), name)
                }
                for (i in apps.indices) {
                    if (flying && (i / cols < firstRow || i / cols > lastRow)) continue
                    val q = if (flying) ways[i].x.toFloat() else 1f
                    val x = if (flying) Ui.lerp(startX[i], x(i), q) else x(i)
                    val y = if (flying) Ui.lerp(startY[i], y(i), q) else y(i)
                    val j = if (flying) cell[i] else -1
                    val size = if (j >= 0) 1f else 0.1f + 0.9f * q
                    val alpha = Ui.clamp01(if (j >= 0) face else q)
                    c.save()
                    c.translate(x, y)
                    c.scale(size, size)
                    if (j >= 0) icon(c, p.apps[3 + j], 0f, 0f, m.icon, 1f - face)
                    icon(c, apps[i], 0f, 0f, m.icon, alpha, press, i)
                    if (Prefs.labels) {
                        val base = m.icon / 2f + m.labelBase
                        names[apps[i].label, m.cellW - Ui.pt(6f)].draw(c, 0f, base, Wallpaper.at(x(i), y(i) + base - scroll.scrollY), alpha)
                    }
                    c.restore()
                }
            }

            override fun onTouchEvent(e: MotionEvent) = press.touch(e)
        }
    }

    // ---- the list of all apps --------------------------------------------------------------------

    private inner class Finder : FrameLayout(act) {
        private val scroll = Scroller()
        private val rows = Rows()
        private val letters = words(11f, Letters.SEMIBOLD, centred = true)
        private var apps: List<AppInfo> = emptyList()
        private val edge = if (Saver.deepGlass) ScrollEdge(null) else null
        private val index = ('A'..'Z').map { it.toString() } + "#"
        private val all get() = bar.query.text.isNullOrBlank()

        init {
            setWillNotDraw(false)
            scroll.addView(rows, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            pad(0)
            scroll.moved = {
                scroll.setRenderEffect(if (edge == null || scroll.scrollY <= 0) null else edge.effect(null, row1 - Ui.pt(28f), row1 + Ui.pt(66f), 0f, dark))
            }
            scroll.dragged = { hideKeys() }
            setOnApplyWindowInsetsListener { _, i ->
                pad(i.getInsets(WindowInsets.Type.ime()).bottom)
                i
            }
        }

        private fun pad(keyboard: Int) = scroll.setPadding(0, (row1 + Ui.pt(72f)).toInt(), 0, maxOf(keyboard, m.insetBottom) + Ui.pt(10f).toInt())

        fun start() {
            fill()
            scroll.scrollTo(0, 0)
            requestApplyInsets()
        }

        fun fill() {
            if (!searching) return
            val q = bar.query.text?.toString()?.trim().orEmpty()
            apps = if (q.isEmpty()) Apps.sorted() else Apps.search(q)
            rows.requestLayout()
            rows.invalidate()
            invalidate()
        }

        private fun letterY(i: Int) = row1 + Ui.pt(93.7f + 13.8f * i)

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            if (!all) return
            for (i in index.indices) c.drawText(index[i], m.width - Ui.pt(7.4f), letterY(i) - (letters.ascent() + letters.descent()) / 2f, letters)
        }

        private var picking = -1

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
            return e.actionMasked == MotionEvent.ACTION_DOWN && all && e.x > m.width - Ui.pt(24f) && e.y > row1 + Ui.pt(80f)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                val i = ((e.y - letterY(0)) / Ui.pt(13.8f) + 0.5f).toInt().coerceIn(0, index.size - 1)
                if (i != picking && all) {
                    picking = i
                    Ui.tick(this)
                    // the first app of that letter, or of the next one that has any
                    val at = apps.indexOfFirst { a ->
                        val l = a.label.take(1).uppercase()
                        if (i == index.size - 1) l !in index else l in index && l >= index[i]
                    }
                    if (at >= 0) scroll.scrollTo(0, (at * rows.rowH).toInt())
                }
            } else picking = -1
            return true
        }

        fun spots(out: Spots) {
            Ui.offsetIn(rows, act.scene, tmp)
            for (i in apps.indices) {
                val y = tmp[1] + i * rows.rowH + Ui.pt(12f)
                if (y > 0 && y < m.height) out.add(apps[i].key, tmp[0] + Ui.pt(26f), y, Ui.pt(48f))
            }
        }

        private inner class Rows : View(act) {
            val rowH = Ui.pt(72f)
            private val size = Ui.pt(48f)
            private val text = words(17f, Letters.REGULAR)
            private val line = Paint().apply { color = 0x21FFFFFF }
            private val seen = Rect()
            private val press: Press = Press(this, { _, y -> (y / rowH).toInt().let { if (it in apps.indices) it else -1 } }, { apps.getOrNull(it) }, { openMenu(it) }) { i ->
                if (i >= 0) launch(this, apps[i], rect(i))
            }

            private fun openMenu(i: Int) = menu(press, apps[i], rect(i))

            private fun rect(i: Int) = RectF(Ui.pt(26f), i * rowH + (rowH - size) / 2f, Ui.pt(26f) + size, i * rowH + (rowH + size) / 2f)

            override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (apps.size * rowH).toInt())

            override fun onDraw(c: Canvas) {
                c.getClipBounds(seen)
                val a = (seen.top / rowH).toInt().coerceAtLeast(0)
                val z = min(apps.size - 1, (seen.bottom / rowH).toInt())
                for (i in a..z) {
                    val y = i * rowH
                    if (press.on == i && !HomeShots.still) c.drawRect(0f, y, width.toFloat(), y + rowH, line)
                    icon(c, apps[i], Ui.pt(26f) + size / 2f, y + rowH / 2f, size, 1f, press, i)
                    val l = TextUtils.ellipsize(apps[i].label, text, width - Ui.pt(90.3f + 36f), TextUtils.TruncateAt.END)
                    c.drawText(l, 0, l.length, Ui.pt(90.3f), y + rowH / 2f - (text.ascent() + text.descent()) / 2f, text)
                    c.drawRect(Ui.pt(90.3f), y + rowH - Ui.pt(1f), width - Ui.pt(30.7f), y + rowH, line)
                }
            }

            override fun onTouchEvent(e: MotionEvent) = press.touch(e)
        }
    }
}
