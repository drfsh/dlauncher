package com.therafsh.dlauncher

import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * What the phone has to allow dLauncher: why, how it is switched on and how it is switched off again. Two of these things
 * Android takes only from a computer; their commands stand here, made for this phone, to copy or to send. The page follows
 * what is done on the computer: a permission that has come or gone is marked within a second.
 */
class SetupActivity : TablePage() {
    override val rtl get() = Prefs.guide == "fa"

    private lateinit var words: Resources
    private val main = Handler(Looper.getMainLooper())
    private var seen = ""

    /** Every command on the page with its title, to be sent. */
    private val commands = ArrayList<Pair<String, String>>()

    private fun t(id: Int) = words.getString(id)

    override fun content() {
        words = createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(Prefs.guide)) }).resources
        seen = Access.state(this)
        commands.clear()

        root.addView(FrameLayout(this).apply {
            addView(text("‹ " + t(R.string.setup_back), 17f, Ui.BLUE, Letters.REGULAR).apply {
                setPadding(Ui.px(8f), Ui.px(8f), Ui.px(8f), Ui.px(8f))
                setOnClickListener { finish() }
            }, at(near, 8f))
            addView(languages(), at(far, 16f))
        })
        root.addView(text(t(R.string.setup_title), 34f, label, Letters.BOLD).apply { setPadding(Ui.px(20f), Ui.px(6f), Ui.px(20f), Ui.px(8f)) })
        root.addView(text(t(R.string.setup_intro), 15f, secondary, Letters.REGULAR).apply {
            setPadding(Ui.px(20f), 0, Ui.px(20f), 0)
            airy()
        })

        onThePhone()
        withAComputer()
    }

    private fun onThePhone() = group(t(R.string.setup_phone), t(R.string.setup_phone_note)) {
        val xiaomi = NavKeeper.isXiaomi(this@SetupActivity)
        access(R.string.setup_service, if (xiaomi) R.string.setup_service_why_xiaomi else R.string.setup_service_why, NavKeeper.serviceOn(this@SetupActivity)) { Access.openService(this@SetupActivity) }
        val isHome = NavKeeper.isHome(this@SetupActivity)
        access(R.string.setup_home, R.string.setup_home_why, isHome) {
            val role = getSystemService(RoleManager::class.java)
            if (isHome || role == null) Access.openHome(this@SetupActivity)
            else @Suppress("DEPRECATION") startActivityForResult(role.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
        }
        if (xiaomi) access(R.string.setup_autostart, R.string.setup_autostart_why, Access.autostart(this@SetupActivity)) { Access.openAutostart(this@SetupActivity) }
        if (Access.topPossible) {
            access(R.string.setup_notices, R.string.setup_notices_why, Notices.granted(this@SetupActivity), Prefs.top) { Access.openNotices(this@SetupActivity) }
            access(R.string.setup_system, R.string.setup_system_why, android.provider.Settings.System.canWrite(this@SetupActivity), Prefs.top) { Access.openSystem(this@SetupActivity) }
        }
        row(t(R.string.setup_info), Ui.BLUE) { Access.openInfo(this@SetupActivity) }
    }

    private fun withAComputer() {
        val xiaomi = NavKeeper.isXiaomi(this)
        group(t(R.string.setup_computer), t(R.string.setup_once) + if (Access.barPossible) " " + t(R.string.setup_once_bar) else "") {
            val there = Access.developer(this@SetupActivity)
            val steps = t(if (xiaomi) R.string.setup_steps_xiaomi else R.string.setup_steps)
            add(text(if (there) steps else steps + "\n\n" + t(R.string.setup_no_developer), 15f, label, Letters.REGULAR).apply {
                setPadding(Ui.px(16f), Ui.px(12f), Ui.px(16f), Ui.px(12f))
                airy()
            })
            row(t(if (there) R.string.setup_developer else R.string.setup_about), Ui.BLUE) { Access.openDeveloper(this@SetupActivity) }
        }
        if (xiaomi) permission(R.string.setup_buttons, R.string.setup_buttons_why, R.string.setup_buttons_off, Access.BUTTONS, true)
        else if (Access.topPossible) permission(R.string.setup_popups, R.string.setup_popups_why, R.string.setup_popups_off, Access.BUTTONS, Prefs.top)
        permission(R.string.setup_closing, R.string.setup_closing_why, R.string.setup_closing_off, Access.CLOSING, true)
        if (Access.barPossible) bar()

        group(null, null) {
            add(padded(text(t(R.string.setup_all), 17f, label, Letters.SEMIBOLD)))
            command(t(R.string.setup_all_on), t(R.string.setup_all_on_note), Access.allOn(this@SetupActivity), null)
            val old = Access.oldHome(this@SetupActivity)?.first ?: "Android"
            command(words.getString(R.string.setup_all_off, old), t(R.string.setup_all_off_note), Access.allOff(this@SetupActivity), null)
        }
        group(null, t(R.string.setup_path)) { row(t(R.string.setup_send), Ui.BLUE) { send() } }
    }

    /** One thing that is switched on a page of the phone. [on] is null when nobody but the phone knows. */
    private fun Group.access(title: Int, why: Int, on: Boolean?, needed: Boolean = true, open: () -> Unit) {
        val state = t(if (on == null) R.string.setup_open else if (on) R.string.setup_on else R.string.setup_off)
        add(padded(line(text(t(title), 17f, label, Letters.REGULAR), text("$state  ›", 15f, color(on, needed), Letters.REGULAR)), reason(why)).apply {
            background = pressed()
            setOnClickListener { open() }
        })
    }

    /** One permission from the computer, with its two commands. */
    private fun permission(title: Int, why: Int, off: Int, permission: String, needed: Boolean) = group(null, null) {
        val on = Access.given(this@SetupActivity, permission)
        val state = t(if (on) R.string.setup_given else R.string.setup_not_given)
        add(padded(line(text(t(title), 17f, label, Letters.SEMIBOLD), text(state, 15f, color(on, needed), Letters.REGULAR)), reason(why)))
        command(t(R.string.setup_turn_on), null, Access.on(this@SetupActivity, permission), t(title))
        command(t(R.string.setup_turn_off), t(off), Access.off(this@SetupActivity, permission), t(title))
    }

    /** The phone's own status bar: not a permission, but something that only a computer can switch off and on. */
    private fun bar() = group(null, null) {
        val on = Gestures.bare
        val state = t(if (on == true) R.string.setup_on else R.string.setup_off)
        add(padded(line(text(t(R.string.setup_bar), 17f, label, Letters.SEMIBOLD), text(state, 15f, color(on, Prefs.top), Letters.REGULAR)), reason(R.string.setup_bar_why)))
        command(t(R.string.setup_turn_on), t(R.string.setup_bar_note), Access.barOn(), t(R.string.setup_bar))
        command(t(R.string.setup_turn_off), t(R.string.setup_bar_off), Access.barBack(), t(R.string.setup_bar))
    }

    /** A command for the computer; a tap anywhere copies it. [of]: what it is for, when its title does not say it. */
    private fun Group.command(title: String, note: String?, command: String, of: String?) {
        commands += (if (of == null) title else "$of: $title") to command
        val copy = text(t(R.string.setup_copy), 15f, Ui.BLUE, Letters.REGULAR)
        val code = TextView(this@SetupActivity).apply {
            text = command
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.dp(11.5f))
            setTextColor(label)
            breakStrategy = Layout.BREAK_STRATEGY_SIMPLE
            hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
            background = Ui.rounded(if (dark) 0xFF2C2C2E.toInt() else 0xFFF2F2F7.toInt(), Ui.dp(8f))
            setPadding(Ui.px(10f), Ui.px(8f), Ui.px(10f), Ui.px(8f))
        }
        val views = arrayListOf<View>(line(text(title, 15f, label, Letters.MEDIUM), copy), code)
        if (note != null) views += text(note, 13f, secondary, Letters.REGULAR).apply { airy() }
        add(padded(*views.toTypedArray()).apply {
            background = pressed()
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", command))
                copy.text = t(R.string.setup_copied)
                copy.postDelayed({ copy.text = t(R.string.setup_copy) }, 1600)
            }
        })
    }

    private fun send() {
        val all = commands.joinToString("\n\n", "dLauncher adb\n\n") { (title, command) -> "$title\n$command" }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, all), null))
    }

    // ---- pieces ---------------------------------------------------------------------------------------------

    private fun color(on: Boolean?, needed: Boolean) = if (on == true) Ui.GREEN else if (on == false && needed) Ui.RED else secondary

    private fun reason(id: Int) = text(t(id), 13f, secondary, Letters.REGULAR).apply { airy() }

    private fun TextView.airy() = setLineSpacing(Ui.dp(if (rtl) 3f else 2f), 1f)

    /** [title] takes the room that [end] leaves, so a long one goes on in a second line. */
    private fun line(title: View, end: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val wide = LinearLayout.LayoutParams(0, -2, 1f)
        val narrow = LinearLayout.LayoutParams(-2, -2).also { if (rtl) it.rightMargin = Ui.px(12f) else it.leftMargin = Ui.px(12f) }
        if (rtl) {
            addView(end, narrow)
            addView(title, wide)
        } else {
            addView(title, wide)
            addView(end, narrow)
        }
    }

    private fun padded(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.px(16f), Ui.px(11f), Ui.px(16f), Ui.px(12f))
        views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(-1, -2).also { if (i > 0) it.topMargin = Ui.px(5f) }) }
    }

    private fun languages() = LinearLayout(this).apply {
        background = Ui.rounded(if (dark) 0xFF1C1C1E.toInt() else 0xFFE3E3E8.toInt(), Ui.dp(9f))
        setPadding(Ui.px(2f), Ui.px(2f), Ui.px(2f), Ui.px(2f))
        for ((k, name) in listOf("fa" to "فارسی", "en" to "English")) {
            val on = k == Prefs.guide
            addView(text(name, 13f, label, if (on) Letters.SEMIBOLD else Letters.MEDIUM).apply {
                gravity = Gravity.CENTER
                if (on) background = Ui.rounded(if (dark) 0xFF636366.toInt() else 0xFFFFFFFF.toInt(), Ui.dp(7f))
                setOnClickListener {
                    Prefs.guide = k
                    build()
                }
            }, LinearLayout.LayoutParams(Ui.px(68f), Ui.px(28f)))
        }
    }

    // ---- what happens on the computer meanwhile ---------------------------------------------------------------

    private val look = object : Runnable {
        override fun run() {
            Gestures.look()
            if (Access.state(this@SetupActivity) != seen) {
                // the gesture service hides the buttons as soon as it may
                Gestures.config()
                build()
            }
            main.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
        main.post(look)
    }

    override fun onPause() {
        main.removeCallbacks(look)
        super.onPause()
    }
}
