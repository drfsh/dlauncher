package com.therafsh.dlauncher

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** A page in the iOS inset-grouped style. It is built anew whenever something on it has changed. */
abstract class TablePage : Activity() {
    protected lateinit var root: LinearLayout
    protected var page: ScrollView? = null
    protected var dark = false
    protected val bg get() = if (dark) Color.BLACK else 0xFFF2F2F7.toInt()
    protected val cell get() = if (dark) 0xFF1C1C1E.toInt() else Color.WHITE
    protected val label get() = if (dark) Color.WHITE else Color.BLACK
    protected val secondary get() = if (dark) 0x99EBEBF5.toInt() else 0x993C3C43.toInt()
    protected val sep get() = if (dark) 0xFF38383A.toInt() else 0xFFC6C6C8.toInt()

    /** The text runs from the right. The app is always laid out from the left, so the page has to turn itself round. */
    protected open val rtl get() = false
    protected val near get() = if (rtl) Gravity.RIGHT else Gravity.LEFT
    protected val far get() = if (rtl) Gravity.LEFT else Gravity.RIGHT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        Ui.init(this)
        dark = Ui.isDark(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (!dark) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        build()
    }

    protected abstract fun content()

    protected fun build() {
        // a choice builds the page anew; it stays where it was
        val at = page?.scrollY ?: 0
        val scroll = ScrollView(this).apply { setBackgroundColor(bg) }
        page = scroll
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.px(8f), 0, Ui.px(40f))
        }
        scroll.addView(root)
        scroll.fitsSystemWindows = true
        setContentView(scroll)
        content()
        if (at > 0) scroll.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                scroll.scrollTo(0, at)
            }
        })
    }

    private var left = false

    override fun onPause() {
        super.onPause()
        left = true
    }

    /** Back from the system's settings: a switch may have changed. */
    override fun onResume() {
        super.onResume()
        if (left) build()
        left = false
    }

    protected fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    protected inner class Group(val box: LinearLayout) {
        fun add(v: View) {
            if (box.childCount > 0) box.addView(View(this@TablePage).apply { setBackgroundColor(sep) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).also { if (rtl) it.rightMargin = Ui.px(16f) else it.leftMargin = Ui.px(16f) })
            box.addView(v)
        }

        fun row(title: String, color: Int, onClick: () -> Unit) = add(cellView(title, color, null, onClick))

        fun check(title: String, on: Boolean, onClick: () -> Unit) =
            add(cellView(title, label, if (on) text("✓", 17f, Ui.BLUE, Letters.SEMIBOLD) else null, onClick))

        /** Leads to another page; [state] says in a word how things stand there. */
        fun link(title: String, state: String, color: Int, onClick: () -> Unit) =
            add(cellView(title, label, text("$state  ›", 17f, color, Letters.REGULAR), onClick))

        fun switch(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
            val f = FrameLayout(this@TablePage).apply { minimumHeight = Ui.px(48f) }
            f.addView(text(title, 17f, label, Letters.REGULAR), at(near, 16f))
            val s = Switch(this@TablePage).apply {
                isChecked = on
                setOnCheckedChangeListener { _, c -> onChange(c) }
            }
            f.addView(s, at(far, 12f))
            add(f)
        }
    }

    protected fun Group.slider(title: String, min: Int, max: Int, value: Int, onChange: (Int, Boolean) -> Unit) {
        val at = value.coerceIn(min, max)
        val says = text("$at", 17f, secondary, Letters.REGULAR)
        val bar = SeekBar(this@TablePage).apply {
            this.max = max - min
            progress = at - min
            progressTintList = ColorStateList.valueOf(Ui.BLUE)
            thumbTintList = ColorStateList.valueOf(Ui.BLUE)
            contentDescription = title
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var held = false
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                    says.text = "${p + min}"
                    onChange(p + min, !held)
                }
                override fun onStartTrackingTouch(s: SeekBar) { held = true }
                override fun onStopTrackingTouch(s: SeekBar) {
                    held = false
                    onChange(s.progress + min, true)
                }
            })
        }
        // one step at a time, for what a finger on the bar is too large for
        fun step(sign: String, by: Int) = text(sign, 24f, Ui.BLUE, Letters.REGULAR).apply {
            gravity = Gravity.CENTER
            background = pressed()
            contentDescription = "$title $sign"
            setOnClickListener { bar.progress += by }
        }
        val f = LinearLayout(this@TablePage).apply { orientation = LinearLayout.VERTICAL }
        f.addView(FrameLayout(this@TablePage).apply {
            addView(text(title, 17f, label, Letters.REGULAR), at(near, 16f))
            addView(says, at(far, 16f))
        }, LinearLayout.LayoutParams(-1, Ui.px(40f)))
        f.addView(LinearLayout(this@TablePage).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(step("−", -1), LinearLayout.LayoutParams(Ui.px(48f), -1))
            addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
            addView(step("+", 1), LinearLayout.LayoutParams(Ui.px(48f), -1))
        }, LinearLayout.LayoutParams(-1, Ui.px(44f)))
        add(f)
    }

    /** In the middle of a row, [margin] from its [side]. */
    protected fun at(side: Int, margin: Float) = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or side).also {
        if (side == Gravity.LEFT) it.leftMargin = Ui.px(margin) else it.rightMargin = Ui.px(margin)
    }

    /** Returns the first view of the group, to scroll to. */
    protected fun group(header: String?, footer: String?, body: Group.() -> Unit): View {
        val first = if (header != null) text(header, 13f, secondary, Letters.REGULAR).apply {
            if (rtl) setPadding(Ui.px(20f), Ui.px(22f), Ui.px(36f), Ui.px(6f)) else setPadding(Ui.px(36f), Ui.px(22f), Ui.px(20f), Ui.px(6f))
        } else View(this)
        root.addView(first, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (header != null) -2 else Ui.px(22f)))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(cell)
                cornerRadius = Ui.dp(12f)
            }
            clipToOutline = true
        }
        root.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
            it.leftMargin = Ui.px(16f)
            it.rightMargin = Ui.px(16f)
        })
        Group(box).body()
        if (footer != null) root.addView(text(footer, 13f, secondary, Letters.REGULAR).apply { setPadding(Ui.px(36f), Ui.px(8f), Ui.px(36f), 0) })
        return first
    }

    private fun cellView(title: String, color: Int, accessory: View?, onClick: () -> Unit): View {
        val f = FrameLayout(this).apply {
            minimumHeight = Ui.px(48f)
            background = pressed()
            setOnClickListener { onClick() }
        }
        f.addView(text(title, 17f, color, Letters.REGULAR), at(near, 16f))
        if (accessory != null) f.addView(accessory, at(far, 16f))
        return f
    }

    protected fun pressed() = Ui.pressable(if (dark) 0xFF3A3A3C.toInt() else 0xFFD1D1D6.toInt())

    protected fun text(s: String, size: Float, color: Int, weight: Int) = TextView(this).apply {
        text = if (rtl) turned(s) else s
        setTextColor(color)
        Letters.set(this, size, weight, resources.displayMetrics.scaledDensity)
    }

    /** Lines with Persian in them run from the right even when they begin with a Latin word; the others stay as they are. */
    private fun turned(s: String) = s.lines().joinToString("\n") { l -> if (l.any { it in '\u0600'..'\u06FF' }) "\u200F$l" else l }
}
