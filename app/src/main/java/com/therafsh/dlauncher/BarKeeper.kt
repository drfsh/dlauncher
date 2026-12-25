package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.content.Context
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.IOException

/**
 * Takes the phone's own signs out of its status bar and gives them back, without a computer: the phone's adb listens on
 * Wi-Fi too ("Wireless debugging"), and dLauncher, paired with it once, gives it the command itself. The phone forgets the
 * command when it restarts, so it is given again as soon as there is Wi-Fi. Wireless debugging is on only for that moment,
 * unless it was on before.
 *
 * It lives in the gesture process, which also keeps what it has to remember.
 */
@TargetApi(34)
class BarKeeper(private val s: EdgeService, private val wm: WindowManager) {
    companion object {
        // how it stands, for the settings page
        const val UNPAIRED = 0
        const val READY = 1
        const val WORKING = 2
        const val NO_WIFI = 3
        const val FAILED = 4
        /** Android asks whether wireless debugging is allowed on this network. */
        const val ASKING = 5
        /** It was paired, but Android has forgotten it. */
        const val FORGOTTEN = 6
        /** Paired, but the phone did not give everything that was asked for. */
        const val REFUSED = 7

        fun mustPair(state: Int?) = state == null || state == UNPAIRED || state == FORGOTTEN

        /** How long Android remembers who is paired, in ms; 0 is for ever. It counts from the pairing, not from the last use. */
        private const val MEMORY = "adb_allowed_connection_time"
        private const val WEEK = 7 * 24 * 3600_000L

        fun forGood(c: Context) = Settings.Global.getString(c.contentResolver, MEMORY) == "0"

        fun forGood(c: Context, on: Boolean) = try {
            Settings.Global.putString(c.contentResolver, MEMORY, if (on) "0" else null)
        } catch (e: Exception) {
            Edge.log("memory of adb: $e")
            false
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("adb").also { it.start() }
    private val work = Handler(thread.looper)
    private val f = s.getSharedPreferences("bar", Context.MODE_PRIVATE)
    private val nets = s.getSystemService(ConnectivityManager::class.java)
    private val adb = AdbHere(s, work, f)

    private var paired: Boolean
        get() = f.getBoolean("paired", false)
        set(v) = f.edit().putBoolean("paired", v).apply()

    /** The user wants the phone's signs gone, while our bar is on. */
    private var want: Boolean
        get() = f.getBoolean("want", false)
        set(v) = f.edit().putBoolean("want", v).apply()

    /** Since which start of the phone its signs are gone. */
    private var done: Int
        get() = f.getInt("done", -1)
        set(v) = f.edit().putInt("done", v).apply()

    private val boot get() = Settings.Global.getInt(s.contentResolver, Settings.Global.BOOT_COUNT, 0)

    @Volatile private var top = false
    /**
     * Somebody else had wireless debugging on: only then can the phone's page for it have made dLauncher unknown. No app is
     * told of that, so it is tried out, see [check].
     */
    private var doubt: Boolean
        get() = f.getBoolean("doubt", false)
        set(v) = f.edit().putBoolean("doubt", v).apply()
    private var askedAt = 0L

    var state = if (paired) READY else if (f.contains("paired")) FORGOTTEN else UNPAIRED
        private set(v) {
            field = v
            main.post { s.tellBar() }
        }

    fun start(topOn: Boolean) {
        top = topOn
        work.post {
            adb.off()
            if (adb.wireless) doubt = true
        }
        nets.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), waves, work)
        s.contentResolver.registerContentObserver(Settings.Global.getUriFor(AdbHere.WIRELESS), false, allowed)
    }

    fun stop() {
        endPairing()
        try { nets.unregisterNetworkCallback(waves) } catch (e: Exception) { }
        s.contentResolver.unregisterContentObserver(allowed)
        work.post { adb.off() }
        thread.quitSafely()
    }

    /** The switch in the settings. */
    fun set(on: Boolean) {
        work.post {
            want = on
            // a command from a computer may have been there meanwhile: it is given in any case
            done = if (on) -1 else boot
            askedAt = 0
            apply()
        }
    }

    /** Our own bar has come or gone: without it the phone needs its signs. */
    fun top(on: Boolean) {
        if (top == on) return
        top = on
        work.post { apply() }
    }

    private val waves = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) {
            // adb looks for the network itself, and needs a moment more
            work.postDelayed({ apply() }, 2000)
        }
    }

    /** Android has asked, and the user has allowed it; or somebody else has switched it on. */
    private val allowed = object : ContentObserver(work) {
        override fun onChange(self: Boolean) {
            if (!adb.wireless) return
            if (!adb.ours) doubt = true
            if (state != ASKING) return
            state = READY
            apply()
            check()
            adb.off()
        }
    }

    /** Gives the command if the phone is not yet as it should be. On the thread for it. */
    private fun apply() {
        val hide = want && top
        if (!paired || pairing.on) return
        if (hide == (done == boot)) {
            state = READY
            return
        }
        if (!NavKeeper.allowed(s)) return
        if (!adb.wifi()) {
            state = NO_WIFI
            return
        }
        if (refused()) return
        state = WORKING
        ask(if (hide) Access.BAR_OFF else Access.BAR_BACK) {
            done = if (hide) boot else -1
            Edge.log("the phone's own signs ${if (hide) "sent away" else "called back"}")
        }
        main.post { s.lookSoon(300) }
    }

    /** It was asked on this network, or one like it, and not allowed. */
    private fun refused() = !adb.wireless && askedAt != 0L && SystemClock.elapsedRealtime() - askedAt < 15 * 60_000

    /** Gives [command] to the phone's adb, which is there only for that moment. */
    private fun ask(command: String, then: () -> Unit) {
        try {
            if (!adb.on()) {
                askedAt = SystemClock.elapsedRealtime()
                state = ASKING
                // whoever switches it on much later means something else
                work.postDelayed({ if (state == ASKING) adb.leave() }, 60_000)
                return
            }
            val answer = adb.run(command)
            if (answer.isNotBlank()) throw IOException(answer.trim())
            then()
            askedAt = 0
            state = READY
            doubt = adb.wireless && !adb.ours
        } catch (e: NotPaired) {
            Edge.log("adb does not know us any more")
            paired = false
            doubt = false
            state = FORGOTTEN
        } catch (e: Exception) {
            Edge.log("adb: $e")
            state = FAILED
        }
        adb.off()
    }

    private var checked = 0L

    /** The settings page is there: is dLauncher still paired? Only asked if that can have changed since the last time. */
    fun look() { work.post { check() } }

    private fun check() {
        if (!paired || pairing.on || state == ASKING) return
        val at = f.getLong("at", 0)
        val old = at != 0L && !forGood(s) && System.currentTimeMillis() - at > WEEK
        if (!doubt && !old || !NavKeeper.allowed(s) || !adb.wifi() || refused()) return
        val now = SystemClock.elapsedRealtime()
        if (checked != 0L && now - checked < 3000) return
        checked = now
        val before = state
        ask("true") { Edge.log("still paired") }
        // no answer says nothing about the pairing
        if (state == FAILED || state == READY) state = before
    }

    // ---- pairing ------------------------------------------------------------------------------------------------

    private var pad: Pad? = null
    /** After the pairing: shall the phone's signs go, and shall dLauncher get everything that it needs? */
    @Volatile private var wish = true
    @Volatile private var all = false
    private val late = Runnable { endPairing() }
    private val pairing = Pairing(adb, work, { there -> if (there) (pad ?: Pad().also { pad = it; it.show() }) else pad?.hide() }, ::answer)

    /**
     * The settings page opens the phone's page for it. As soon as the phone shows its code, the pad for the digits comes; it
     * takes no focus, for the phone drops the code when its page is left. Afterwards the phone's signs go or come, as [hide] says.
     * On the main thread.
     */
    fun pair(hide: Boolean, all: Boolean = false) {
        endPairing()
        wish = hide
        this.all = all
        main.postDelayed(late, 5 * 60_000)
        work.post { adb.on() }
        pairing.start()
    }

    /** The same, and then everything that needs the phone's adb is given, see [Access.grants]. */
    fun setUp(hide: Boolean) = pair(hide, true)

    private fun endPairing() {
        main.removeCallbacks(late)
        pad?.hide()
        if (!pairing.on) return
        pairing.stop()
        work.post { adb.off() }
    }

    private fun answer(e: Exception?) {
        val p = pad
        if (e != null) {
            // the phone goes on showing its code after a wrong one
            p?.again(if (e is WrongCode) "Wrong code, type it again" else "Did not work, type it again")
            return
        }
        // the commands first: wireless debugging is on already
        pairing.stop()
        main.removeCallbacks(late)
        p?.say("Paired ✓")
        main.postDelayed({ p?.hide() }, 1200)
        work.post {
            known(wish)
            val fine = !all || try {
                adb.setUp(false)
                true
            } catch (e: Exception) {
                Edge.log("setup: $e")
                false
            }
            main.post { s.given() }
            apply()
            if (!fine) state = REFUSED
            adb.off()
        }
    }

    /** dLauncher is paired. The command for the signs is given in any case: nobody knows what was there before. */
    private fun known(hide: Boolean) {
        f.edit().putBoolean("paired", true).putLong("at", System.currentTimeMillis()).commit()
        doubt = false
        want = hide
        done = if (hide) -1 else boot
        state = READY
    }

    /** The setup without the gesture service ([SetupService]) has done it, in the launcher's process. */
    fun pairedThere(hide: Boolean, hidden: Boolean) {
        work.post {
            known(hide)
            done = if (hidden) boot else -1
            apply()
        }
    }

    /** Six digits, at the top of the screen: the phone shows its code in the middle, or on some phones at the bottom. */
    private inner class Pad {
        private var busy = false
        private var typed = ""
        private val title = words("Type the code that the phone shows", 15f, 0xCCFFFFFF.toInt(), Letters.REGULAR)
        private val digits = words("", 28f, Color.WHITE, Letters.SEMIBOLD)
        private val box = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(0xF21C1C1E.toInt(), Ui.dp(26f))
            setPadding(Ui.px(12f), Ui.px(12f), Ui.px(12f), Ui.px(12f))
            addView(title)
            addView(digits)
            for (line in listOf("12345", "67890")) addView(LinearLayout(s).apply {
                for (d in line) addView(key(d.toString()) { type(d) }, LinearLayout.LayoutParams(0, Ui.px(46f), 1f).also { it.setMargins(Ui.px(3f), Ui.px(3f), Ui.px(3f), Ui.px(3f)) })
            })
            addView(LinearLayout(s).apply {
                for ((name, does) in listOf<Pair<String, () -> Unit>>("Cancel" to { endPairing() }, "Delete" to { if (!busy) { typed = typed.dropLast(1); draw() } }))
                    addView(words(name, 17f, Ui.BLUE, Letters.REGULAR).apply { setOnClickListener { does() } }, LinearLayout.LayoutParams(0, Ui.px(44f), 1f))
            })
        }

        private fun words(t: String, size: Float, color: Int, weight: Int) = TextView(s).apply {
            text = t
            gravity = Gravity.CENTER
            setTextColor(color)
            Letters.set(this, size, weight, resources.displayMetrics.scaledDensity)
        }

        private fun key(t: String, does: () -> Unit) = words(t, 22f, Color.WHITE, Letters.REGULAR).apply {
            background = GradientDrawable().apply {
                setColor(0xFF48484A.toInt())
                cornerRadius = Ui.dp(12f)
            }
            setOnClickListener {
                Ui.tick(this)
                does()
            }
        }

        private fun draw() { digits.text = typed.padEnd(6, '–').toCharArray().joinToString(" ") }

        private fun type(d: Char) {
            if (busy || typed.length == 6) return
            typed += d
            draw()
            if (typed.length < 6) return
            busy = true
            title.text = "Pairing…"
            pairing.code(typed)
        }

        fun say(t: String) { title.text = t }

        fun again(t: String) {
            busy = false
            typed = ""
            draw()
            say(t)
        }

        fun show() {
            draw()
            wm.addView(box, s.params(s.resources.displayMetrics.widthPixels.coerceAtMost(Ui.px(420f)) - Ui.px(20f), WindowManager.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL, true, "code").apply { y = Ui.px(52f) })
        }

        fun hide() {
            if (pad === this) pad = null
            try { wm.removeView(box) } catch (e: Exception) { }
        }
    }
}
