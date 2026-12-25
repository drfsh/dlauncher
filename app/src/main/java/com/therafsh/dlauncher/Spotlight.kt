package com.therafsh.dlauncher

import android.app.ActivityOptions
import android.app.SearchManager
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Spotlight, moving as SpringBoard moves it (measured frame by frame):
 * - a tap on the Search pill: its glass becomes the 386 × 48 pt field above the keyboard on the spring (0.8, 0.47).
 *   The backdrop has turned after 45 ms; suggestions fade in from 0.12 to 0.32 s and come down 24 pt;
 * - a pull anywhere on the home screen: the finger is tracked with (0.92, 0.08), the backdrop turns over the first 75%
 *   of 150 pt, the content appears from 10%, the pill stretches. Past 75 pt it opens on the same spring;
 * - closing, the field goes back into the pill, the content is gone after 0.1 s.
 */
class Spotlight(private val act: MainActivity) : FrameLayout(act), IconHost {
    var isOpen = false
        private set
    override val editing = false
    private val m = act.home.m
    private val row1 = m.gridTop
    private val dark = Ui.isDark(act)

    private enum class Phase { PULL, TAP, LET_GO, SHUT }
    private var phase = Phase.PULL
    /** The finger's way down, 1 = 150 pt. */
    private val pull = Spring(0f, IosSpec.SPOTLIGHT_TRACK.first, IosSpec.SPOTLIGHT_TRACK.second).apply { precision = 0.001f }
    /** From the pill (0) to the field (1). */
    private val morph = Spring(0f, IosSpec.SPOTLIGHT.first, IosSpec.SPOTLIGHT.second).apply { precision = 0.0006f }
    /** The backdrop on its way out. */
    private val curtain = Spring(0f, IosSpec.SPOTLIGHT.first, IosSpec.SPOTLIGHT.second).apply { precision = 0.001f }
    /** The field's lower edge: just above the keyboard. */
    private val low = Spring(0f, 1f, 0.3f)
    /** Rows of icons on the plate. */
    private val rows = Spring(1f, 1f, 0.35f).apply { precision = 0.002f }
    private var clock = 0f
    private var running = false
    private val ticker: (Float) -> Unit = { dt -> step(dt) }

    /** How far the home screen behind has turned into the backdrop. */
    var veil = 0f
        private set
    private var veilFrom = 0f
    private var content = 0f
    private var contentFrom = 0f
    /** The pill's own label. */
    private var label = 1f

    private val pullDistance = Ui.pt(IosSpec.PULL_BLUR_DISTANCE)
    /** The keyboard is on its way, so its height from last time counts. */
    private var expecting = false

    val glass = if (Saver.deepGlass) SpotlightPane() else null
    /** Plate and field as part of the home screen behind them, for [MainActivity]; null while Spotlight is away. */
    val pane: Pane? get() = if (visibility == View.VISIBLE && Wallpaper.sharp != null) glass else null

    private val field = RectF()
    private val plate = RectF()
    private val path = Path()
    private val plain = Paint(Paint.ANTI_ALIAS_FLAG)
    private val plainGlass = Glass(this)
    private val scroll = ScrollView(act)
    private val board = Board()
    private val inside = Inside()

    init {
        setWillNotDraw(false)
        visibility = View.GONE
        clipChildren = false
        val fill = LayoutParams.MATCH_PARENT
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.isFillViewport = true
        scroll.addView(board, LayoutParams(fill, LayoutParams.WRAP_CONTENT))
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> show() }
        addView(scroll, LayoutParams(fill, fill))
        addView(inside, LayoutParams(Ui.pt(IosSpec.FIELD_W).toInt(), Ui.pt(IosSpec.FIELD_H).toInt()))
        setOnApplyWindowInsetsListener { _, insets ->
            val h = insets.getInsets(WindowInsets.Type.ime()).bottom
            if (h > 0) {
                expecting = false
                if (Prefs.keyboard != h) Prefs.keyboard = h
            }
            if (isOpen && !expecting) settle(h)
            insets
        }
    }

    // ---- in and out ------------------------------------------------------------------------------

    /** Lays the suggestions out while nothing moves: the first picture of a pull has enough to do without that. */
    fun prepare() {
        if (visibility == View.VISIBLE || board.ready) return
        board.fill()
        visibility = View.INVISIBLE
    }

    private fun ensureShown() {
        if (visibility == View.VISIBLE) return
        val ready = board.ready
        visibility = View.VISIBLE
        board.more = false
        rows.snapTo(1f)
        if (!ready) board.fill()
        scroll.scrollTo(0, 0)
        requestApplyInsets()
    }

    /** Finger pulling down by [dy] pixels from the home screen. */
    fun drag(dy: Float) {
        ensureShown()
        phase = Phase.PULL
        val raw = dy / pullDistance
        val p = if (raw <= 1f) raw.coerceAtLeast(0f) else 1f + Ui.rubber(raw - 1f, 1f, IosSpec.RUBBER_BAND)
        pull.set(IosSpec.SPOTLIGHT_TRACK.first, IosSpec.SPOTLIGHT_TRACK.second).animateTo(p)
        run()
    }

    fun release(dy: Float, vy: Float) {
        if (dy > Ui.pt(IosSpec.PULL_ACTIVATION) || vy > Ui.pt(600f)) open()
        else {
            pull.set(IosSpec.SPOTLIGHT.first, IosSpec.SPOTLIGHT.second).animateTo(0f)
            run()
        }
    }

    fun open() {
        if (isOpen) return
        val pulled = visibility == View.VISIBLE && phase == Phase.PULL
        ensureShown()
        isOpen = true
        depart(if (pulled) Phase.LET_GO else Phase.TAP)
        pull.halt()
        morph.animateTo(1f)
        expecting = Prefs.keyboard > 0
        low.snapTo(bottomFor(if (expecting) Prefs.keyboard else 0))
        postDelayed({
            // no keyboard on the screen after all
            if (isOpen && expecting) {
                expecting = false
                settle(rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0)
            }
        }, 900)
        inside.focus(true)
        run()
    }

    fun close(animate: Boolean = true) {
        if (!isOpen && visibility != View.VISIBLE) return
        isOpen = false
        inside.focus(false)
        if (!animate) {
            gone()
            return
        }
        depart(Phase.SHUT)
        pull.set(IosSpec.SPOTLIGHT.first, IosSpec.SPOTLIGHT.second).animateTo(0f)
        morph.animateTo(0f)
        curtain.snapTo(1f)
        curtain.wait = 0.016f
        curtain.animateTo(0f)
        run()
    }

    private fun depart(to: Phase) {
        phase = to
        clock = 0f
        veilFrom = veil
        contentFrom = content
    }

    private fun gone() {
        if (running) Motion.removeTicker(ticker)
        running = false
        phase = Phase.PULL
        pull.snapTo(0f)
        morph.snapTo(0f)
        curtain.halt()
        veil = 0f
        content = 0f
        visibility = View.GONE
        inside.query.setText("")
        act.spotlightMoved()
        act.home.indicator.alpha = 1f
        // the launcher is usually behind the app by now and draws nothing by itself
        act.shots.changed()
    }

    private fun run() {
        if (!running) {
            running = true
            // after the springs in every frame, so everything moves at once
            Motion.addTicker(ticker)
        }
        show()
    }

    private fun step(dt: Float) {
        clock += dt
        when (phase) {
            Phase.PULL -> {
                veil = Ui.clamp01(pull.value / IosSpec.PULL_BLUR_END)
                content = Ui.progress(pull.value, IosSpec.PULL_CONTENT_FADE_START, 1f)
                label = 1f
            }
            Phase.TAP -> {
                veil = Ui.lerp(veilFrom, 1f, Ease.DEFAULT.at(clock / 0.045f))
                content = Ui.lerp(contentFrom, 1f, Ease.OUT.at((clock - 0.12f) / 0.2f))
                label = 1f - Ui.clamp01(clock / 0.11f)
            }
            Phase.LET_GO -> {
                veil = Ui.lerp(veilFrom, 1f, Ui.clamp01(morph.value))
                content = Ui.lerp(contentFrom, 1f, Ui.clamp01(morph.value))
                label = 1f - Ui.clamp01(clock / 0.11f)
            }
            Phase.SHUT -> {
                veil = veilFrom * Ui.clamp01(curtain.value)
                content = contentFrom * (1f - Ui.clamp01((clock - 0.02f) / 0.09f))
                label = 1f - Ui.clamp01(morph.value)
            }
        }
        val moving = clock < 0.35f || pull.isRunning || morph.isRunning || curtain.isRunning || low.isRunning || rows.isRunning
        // a finger that rests holds what it has pulled
        val held = phase == Phase.PULL && pull.target > 0f
        if (moving) show()
        else if (isOpen || held) {
            show()
            Motion.removeTicker(ticker)
            running = false
        } else gone()
    }

    private fun bottomFor(keyboard: Int) = m.height - max(keyboard.toFloat(), m.insetBottom + Ui.pt(8f)) - Ui.pt(IosSpec.FIELD_GAP)

    private fun settle(keyboard: Int) {
        val y = bottomFor(keyboard)
        if (low.target == y) return
        low.animateTo(y)
        run()
    }

    /** Puts everything where it belongs at this moment. */
    private fun show() {
        if (visibility != View.VISIBLE) return
        // the pill, stretched by the pull, on its way to the field
        val q = Ui.clamp01(pull.value / 0.5f)
        val pw = Ui.pt(IosSpec.PILL_W) * (1f + (IosSpec.PULL_AFFORDANCE_MAX_SX - 1f) * q)
        val ph = Ui.pt(IosSpec.PILL_H) * (1f + (IosSpec.PULL_AFFORDANCE_MAX_SY - 1f) * q)
        val py = m.pillTop + m.pillH / 2f - Ui.pt(IosSpec.PULL_AFFORDANCE_MAX_OFFSET) * q
        val f = morph.value
        val w = Ui.lerp(pw, Ui.pt(IosSpec.FIELD_W), f)
        val h = Ui.lerp(ph, Ui.pt(IosSpec.FIELD_H), f)
        val y = Ui.lerp(py, low.value - Ui.pt(IosSpec.FIELD_H) / 2f, f)
        field.set((m.width - w) / 2f, y - h / 2f, (m.width + w) / 2f, y + h / 2f)
        val slide = -Ui.pt(IosSpec.SPOTLIGHT_SLIDE) * (1f - Ui.clamp01(if (phase == Phase.PULL || phase == Phase.LET_GO) max(pull.value, f) else f))
        scroll.translationY = slide
        scroll.alpha = content
        val room = (field.top - Ui.pt(8f)).toInt().coerceAtLeast(1)
        if (isOpen && !morph.isRunning && !low.isRunning && scroll.paddingBottom != m.height - room) scroll.setPadding(0, 0, 0, m.height - room)
        plate.setEmpty()
        if (board.icons.isNotEmpty()) {
            val top = row1 + Ui.pt(IosSpec.PLATE_TOP) + slide - scroll.scrollY
            plate.set(Ui.pt(IosSpec.PLATE_SIDE), top, m.width - Ui.pt(IosSpec.PLATE_SIDE), top + Ui.pt(IosSpec.PLATE_H + IosSpec.PLATE_ROW * (rows.value - 1f)))
        }
        inside.place(f)
        board.showRows()
        glass?.set(field, f, plate, content, veil, dark)
        act.spotlightMoved()
        act.home.indicator.alpha = 0f
        invalidate()
    }

    /** How dark the home screen is behind it without the glass; what is not blurred has to be darker. */
    val plainShade get() = if (Saver.noBlur) 0.8f else 0.45f

    override fun onDraw(c: Canvas) {
        if (pane == null) {
            // no shaders, or no picture of the wallpaper: shade, plate and field as simple layers
            if (!HomeShots.still) c.drawColor(Ui.withAlpha(Color.BLACK, plainShade * veil))
            Ui.continuous(plate, Ui.pt(IosSpec.PLATE_CORNER), path)
            // sharp icons must not show through it
            plain.color = if (Saver.noBlur) Ui.withAlpha(0xFF3A3A3E.toInt(), 0.96f * content) else Ui.withAlpha(Color.WHITE, 0.12f * content)
            if (!plate.isEmpty) c.drawPath(path, plain)
            path.reset()
            path.addRoundRect(field, field.height() / 2f, field.height() / 2f, Path.Direction.CW)
            plainGlass.draw(c, path, field)
            plain.color = Ui.withAlpha(Color.BLACK, 0.45f * Ui.clamp01(morph.value))
            c.drawPath(path, plain)
        }
        // the pill's own content grows with its glass until it has faded
        if (label > 0f) {
            val s = field.height() / Ui.pt(IosSpec.PILL_H)
            val left = Ui.lerp((m.width - Ui.pt(IosSpec.PILL_W) * s) / 2f, field.left, Ui.clamp01(morph.value))
            c.save()
            c.translate(left, field.top)
            c.scale(s, s)
            act.home.indicator.drawLabel(c, 0f, Ui.pt(IosSpec.PILL_H) / 2f, label)
            c.restore()
        }
    }

    // ---- the field -------------------------------------------------------------------------------

    /** Magnifier, text and microphone at their size in the open field; small and faint while that is still the pill. */
    private inner class Inside : FrameLayout(act) {
        val query = EditText(act)
        private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            Letters.set(this, 17f)
        }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x24FFFFFF }
        private val r = RectF()
        private val textX = Ui.pt(41.7f)
        private val voice = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        private val hears = voice.resolveActivity(act.packageManager) != null

        init {
            setWillNotDraw(false)
            query.apply {
                setTextColor(Color.WHITE)
                Letters.set(this, 17f)
                background = null
                // no line under the word being typed, as on the iPhone
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                isSingleLine = true
                includeFontPadding = false
                imeOptions = EditorInfo.IME_ACTION_GO
                setPadding(0, 0, 0, 0)
                gravity = Gravity.CENTER_VERTICAL
                isFocusableInTouchMode = false
                isFocusable = false
                setOnEditorActionListener { _, _, _ -> openFirst(); true }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        this@Inside.invalidate()
                        if (this@Spotlight.visibility == View.VISIBLE) {
                            board.fill()
                            show()
                        }
                    }
                })
            }
            addView(query, LayoutParams((Ui.pt(IosSpec.FIELD_W - 48f) - textX).toInt(), LayoutParams.MATCH_PARENT).also { it.leftMargin = textX.toInt() })
        }

        fun place(f: Float) {
            alpha = Ui.clamp01(f)
            val s = (field.width() / Ui.pt(IosSpec.FIELD_W)).coerceAtLeast(0.01f)
            pivotX = 0f
            pivotY = 0f
            scaleX = s
            scaleY = s
            translationX = field.left
            translationY = field.centerY() - Ui.pt(IosSpec.FIELD_H) / 2f * s
        }

        fun focus(on: Boolean) {
            val ime = act.getSystemService(InputMethodManager::class.java)
            if (on) {
                query.isFocusable = true
                query.isFocusableInTouchMode = true
                query.requestFocus()
                post { ime?.showSoftInput(query, 0) }
            } else {
                ime?.hideSoftInputFromWindow(windowToken, 0)
                query.clearFocus()
                query.isFocusableInTouchMode = false
                query.isFocusable = false
            }
        }

        override fun onDraw(c: Canvas) {
            val cy = height / 2f
            val base = cy - (text.ascent() + text.descent()) / 2f
            val typed = query.text?.toString().orEmpty()
            Glyphs.draw(c, Glyph.SEARCH, Ui.pt(21.6f), cy - Ui.pt(0.4f), Ui.pt(20f), glyph)
            val endX = width - Ui.pt(27.7f)
            if (typed.isEmpty()) {
                text.alpha = 60
                c.drawText("Search", textX, base, text)
                if (hears) Glyphs.draw(c, Glyph.MIC, endX, cy, Ui.pt(18f), glyph)
                return
            }
            Glyphs.draw(c, Glyph.CLEAR, endX, cy, Ui.pt(17f), glyph)
            // the rest of the best match, and what the keyboard's button will do with it
            val best = board.best ?: return
            if (!best.label.startsWith(typed, ignoreCase = true)) return
            val x = textX + text.measureText(typed)
            val rest = best.label.substring(typed.length)
            val will = " — Open"
            val w = text.measureText(rest) + text.measureText(will)
            if (x + w > endX - Ui.pt(16f)) return
            r.set(x, cy - Ui.pt(10f), x + w + Ui.pt(5f), cy + Ui.pt(10f))
            c.drawRoundRect(r, Ui.pt(5f), Ui.pt(5f), chip)
            text.alpha = 255
            c.drawText(rest, x, base, text)
            text.alpha = 100
            c.drawText(will, x + text.measureText(rest), base, text)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP && e.x > width - Ui.pt(48f)) {
                if (!query.text.isNullOrEmpty()) query.setText("")
                else if (hears) try {
                    @Suppress("DEPRECATION")
                    act.startActivityForResult(voice, VOICE)
                } catch (_: Exception) { }
            } else if (e.actionMasked == MotionEvent.ACTION_UP && isOpen) act.getSystemService(InputMethodManager::class.java)?.showSoftInput(query, 0)
            return true
        }
    }

    /** What the phone's speech recognition understood. */
    fun heard(words: String) {
        if (visibility != View.VISIBLE) open()
        inside.query.setText(words)
        inside.query.setSelection(inside.query.length())
    }

    // ---- suggestions and results -----------------------------------------------------------------

    private inner class Board : FrameLayout(act) {
        val icons = ArrayList<IconView>()
        /** The app that Enter opens. */
        var best: AppInfo? = null
            private set
        var more = false
        private var asked = ""
        private var shown = emptyList<AppInfo>()
        /** The suggestions of now are in their places. */
        val ready get() = asked.isEmpty() && shown.isNotEmpty() && shown == Apps.suggestions(2 * m.cols)
        private var webY = 0f
        private var webDown = false
        private var plateDown = false
        private val r = RectF()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
        private val line = Paint().apply { color = 0x40FFFFFF }
        private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            Letters.set(this, 15f, Letters.SEMIBOLD)
        }
        private val row = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            Letters.set(this, 17f, Letters.SEMIBOLD)
        }
        private val browser: AppInfo? by lazy {
            val pkg = act.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), 0)?.activityInfo?.packageName
            Apps.sorted().firstOrNull { it.pkg == pkg }
        }

        init {
            setWillNotDraw(false)
            clipChildren = false
        }

        /** Shows suggestions, or what was found for the text in the field. */
        fun fill() {
            asked = inside.query.text?.toString()?.trim().orEmpty()
            val found = if (asked.isEmpty()) Apps.suggestions(2 * m.cols) else Apps.search(asked).take(2 * m.cols)
            shown = found
            best = if (asked.isEmpty()) null else found.firstOrNull()
            for (v in icons) removeView(v)
            icons.clear()
            val step = (m.width - 2 * Ui.pt(IosSpec.PLATE_ICON_X) - m.icon) / (m.cols - 1).coerceAtLeast(1)
            found.forEachIndexed { i, a ->
                val v = IconView(act, m, this@Spotlight).also { it.nameToo = true }
                v.bindApp(AppItem(a.key), a)
                addView(v)
                v.moveTo(
                    Ui.pt(IosSpec.PLATE_ICON_X) + (i % m.cols) * step + m.icon / 2f - m.cellW / 2f,
                    row1 + Ui.pt(IosSpec.PLATE_ICON_Y + (i / m.cols) * IosSpec.PLATE_ROW) - m.badgeRoom, false,
                )
                icons.add(v)
            }
            if (asked.isEmpty()) rows.animateTo(if (more && found.size > m.cols) 2f else 1f) else rows.snapTo(max(1f, ((found.size + m.cols - 1) / m.cols).toFloat()))
            webY = if (asked.isEmpty()) 0f else if (found.isEmpty()) row1 - Ui.pt(39f) else row1 + Ui.pt(IosSpec.PLATE_TOP + IosSpec.PLATE_H + IosSpec.PLATE_ROW * (rows.value - 1f))
            if (visibility == View.VISIBLE) showRows()
            requestLayout()
            invalidate()
        }

        /** The second row comes and goes with the plate. */
        fun showRows() {
            for (i in icons.indices) {
                val a = Ui.clamp01(rows.value - i / m.cols)
                icons[i].alpha = a
                icons[i].visibility = if (a > 0f) View.VISIBLE else View.INVISIBLE
            }
        }

        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, h)
            val need = if (webY > 0f) webY + Ui.pt(120f) else row1 + Ui.pt(IosSpec.PLATE_TOP + IosSpec.PLATE_H + IosSpec.PLATE_ROW)
            setMeasuredDimension(measuredWidth, max(measuredHeight, need.toInt()))
        }

        override fun onDraw(c: Canvas) {
            val x = Ui.pt(16.7f)
            val end = m.width - Ui.pt(16.3f)
            if (icons.isNotEmpty()) {
                val y = row1 - Ui.pt(1.3f)
                head.alpha = if (dark) 163 else 255
                c.drawText(if (asked.isEmpty()) "Siri Suggestions" else "Top Hit", x, y, head)
                if (asked.isEmpty() && icons.size > m.cols) {
                    head.alpha = 168
                    head.textAlign = Paint.Align.RIGHT
                    c.drawText(if (more) "Show Less" else "Show More", end, y, head)
                    head.textAlign = Paint.Align.LEFT
                }
                if (best != null) {
                    // the one that Enter opens has a frame
                    val v = icons[0]
                    val s = m.icon + Ui.pt(6f)
                    Ui.squircle(v.posX.value + (m.cellW - s) / 2f, v.posY.value + m.badgeRoom - Ui.pt(3f), s, path)
                    paint.color = 0x73FFFFFF
                    c.drawPath(path, paint)
                    paint.color = Color.WHITE
                }
            }
            if (asked.isEmpty()) return
            head.alpha = if (dark) 163 else 255
            c.drawText("Suggestions", x, webY + Ui.pt(37.5f), head)
            c.drawRect(x, webY + Ui.pt(48f), end, webY + Ui.pt(48f) + max(1f, Ui.pt(0.5f)), line)
            val cy = webY + Ui.pt(77f)
            if (webDown && !HomeShots.still) c.drawRect(0f, cy - Ui.pt(28f), width.toFloat(), cy + Ui.pt(28f), line)
            val b = browser
            r.set(x, cy - Ui.pt(13f), x + Ui.pt(26f), cy + Ui.pt(13f))
            if (b != null) c.drawBitmap(b.icon, null, r, paint) else Glyphs.draw(c, Glyph.SEARCH, r.centerX(), cy, Ui.pt(22f), paint)
            paint.style = Paint.Style.FILL
            val l = TextUtils.ellipsize(asked, row, end - x - Ui.pt(80f), TextUtils.TruncateAt.END)
            c.drawText(l, 0, l.length, Ui.pt(57.3f), cy - (row.ascent() + row.descent()) / 2f, row)
            paint.alpha = 200
            Glyphs.draw(c, Glyph.ARROW, end - Ui.pt(9.9f), cy, Ui.pt(12.3f), paint)
            paint.style = Paint.Style.FILL
            paint.alpha = 255
        }

        private fun onWeb(y: Float) = asked.isNotEmpty() && abs(y - webY - Ui.pt(77f)) < Ui.pt(28f)

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    webDown = onWeb(e.y)
                    // between the icons nothing happens
                    plateDown = plate.contains(e.x, e.y - scroll.scrollY)
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    webDown = false
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    if (webDown && onWeb(e.y)) webSearch(asked)
                    else if (asked.isEmpty() && icons.size > m.cols && e.y < row1 + Ui.pt(8f) && e.x > m.width - Ui.pt(120f)) {
                        more = !more
                        rows.animateTo(if (more) 2f else 1f)
                        this@Spotlight.run()
                    } else if (!plateDown && !webDown) close()
                    webDown = false
                    invalidate()
                }
            }
            return true
        }
    }

    private fun openFirst() {
        val q = inside.query.text?.toString()?.trim().orEmpty()
        if (q.isEmpty()) return
        val v = board.icons.firstOrNull()
        if (board.best != null && v != null) onIconClick(v) else webSearch(q)
    }

    private fun webSearch(q: String) {
        try {
            act.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Edge.noIcon(ActivityOptions.makeBasic()).toBundle())
            postDelayed({ close(false) }, 350)
        } catch (_: Exception) { }
    }

    // ---- the icons on the plate ------------------------------------------------------------------

    override fun onIconClick(v: IconView) {
        val a = v.app ?: return
        val b = v.iconBounds()
        if (Apps.launch(v, a, Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))) {
            act.onAppLaunched()
            postDelayed({ close(false) }, 350)
        }
    }
    override fun onIconHeld(v: IconView) {}
    override fun onIconLongPress(v: IconView) {}
    override fun onIconLift(v: IconView, rawX: Float, rawY: Float) {}
    override fun onIconDrag(v: IconView, rawX: Float, rawY: Float) {}
    override fun onIconDrop(v: IconView, rawX: Float, rawY: Float) {}
    override fun onBadgeClick(v: IconView) {}

    /** On its way out it is out of the way: the home screen can be used at once. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean = (isOpen || e.actionMasked != MotionEvent.ACTION_DOWN) && super.dispatchTouchEvent(e)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && !field.contains(e.x, e.y)) close()
        return true
    }

    companion object {
        const val VOICE = 71
    }
}
