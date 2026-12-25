package com.therafsh.dlauncher

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings

/**
 * HyperOS puts its three buttons back whenever the home app is not Xiaomi's own. While [EdgeService]
 * gives the gestures these buttons are not needed; this hides them again. It needs a permission that
 * only adb can give, once: from a computer, or from the phone itself ([SetupService]):
 *
 *     adb shell pm grant com.therafsh.dlauncher android.permission.WRITE_SECURE_SETTINGS
 */
class NavKeeper(private val c: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val writes = ArrayDeque<Long>()
    private var pause = MINUTE
    private var restUntil = 0L
    /** The user may want to have them all the same. */
    var wanted = Prefs.noButtons
        set(v) {
            if (field == v) return
            field = v
            if (!v && isHome()) buttons(c) else apply()
        }
    private val again = Runnable { apply() }
    private val watch = object : ContentObserver(main) {
        override fun onChange(self: Boolean, uri: Uri?) = apply()
    }

    fun start() {
        if (!isXiaomi(c)) return
        c.contentResolver.registerContentObserver(Settings.Global.getUriFor(FULL), false, watch)
        c.contentResolver.registerContentObserver(Settings.Secure.getUriFor(MODE), false, watch)
        apply()
    }

    /** Without the service nobody hears a swipe: the buttons come back. */
    fun stop() {
        c.contentResolver.unregisterContentObserver(watch)
        main.removeCallbacks(again)
        if (isHome()) buttons(c)
    }

    fun isHome() = isHome(c)

    fun apply() {
        if (!wanted || !isXiaomi(c) || !allowed(c) || !isHome()) return
        val r = c.contentResolver
        if (Settings.Secure.getInt(r, MODE, -1) == 2 && Settings.Global.getInt(r, FULL, -1) == 1) return
        // Never fight with the system: after eight writes in a minute comes a pause, each one twice as long as
        // the last. But never give up either: nobody else would hide the buttons again.
        val now = SystemClock.elapsedRealtime()
        if (now < restUntil) return
        if (now - maxOf(restUntil, writes.lastOrNull() ?: 0L) > 10 * MINUTE) pause = MINUTE
        while (writes.isNotEmpty() && now - writes.first() > MINUTE) writes.removeFirst()
        if (writes.size >= 8) {
            restUntil = now + pause
            main.removeCallbacks(again)
            main.postDelayed(again, pause + 100)
            Edge.log("the phone wants its buttons: next try in ${pause / 1000} s")
            pause = (pause * 2).coerceAtMost(60 * MINUTE)
            return
        }
        try {
            if (Settings.Secure.getInt(r, MODE, -1) != 2) {
                writes.addLast(now)
                Settings.Secure.putInt(r, MODE, 2)
            }
            if (Settings.Global.getInt(r, FULL, -1) != 1) {
                writes.addLast(now)
                Settings.Global.putInt(r, FULL, 1)
            }
        } catch (e: Exception) {
            Edge.log("cannot hide the buttons: $e")
        }
    }

    companion object {
        private const val MINUTE = 60_000L
        const val FULL = "force_fsg_nav_bar"
        const val MODE = "navigation_mode"
        private const val LIST = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES

        /** Only Xiaomi's systems have this setting. */
        fun isXiaomi(c: Context) = Settings.Global.getString(c.contentResolver, FULL) != null

        fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

        fun isHome(c: Context) = c.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName == c.packageName

        /** Is the gesture service switched on in the settings of the phone? */
        fun serviceOn(c: Context): Boolean {
            val on = Settings.Secure.getString(c.contentResolver, LIST) ?: return false
            return on.split(':').any { it.startsWith(c.packageName + "/") }
        }

        /** Switches the gesture service on or off without the phone's page for it; only when [allowed]. */
        fun service(c: Context, on: Boolean) {
            if (on == serviceOn(c)) return
            val others = Settings.Secure.getString(c.contentResolver, LIST).orEmpty().split(':').filter { it.isNotEmpty() && !it.startsWith(c.packageName + "/") }
            val own = ComponentName(c, EdgeService::class.java).flattenToString()
            Settings.Secure.putString(c.contentResolver, LIST, (if (on) others + own else others).joinToString(":"))
        }

        /** Off the phone's list and back on it: the cure when Android has cut the service off, see [EdgeService]. */
        fun renew(c: Context) {
            if (!allowed(c) || !serviceOn(c)) return
            Prefs.renewing = true
            service(c, false)
            Handler(Looper.getMainLooper()).postDelayed({ putBack(c) }, 800)
        }

        /** Also when the launcher starts, in case it was stopped in between. */
        fun putBack(c: Context) {
            if (!Prefs.renewing || !allowed(c)) return
            service(c, true)
            Prefs.renewing = false
        }

        fun buttons(c: Context) {
            if (!isXiaomi(c) || !allowed(c)) return
            try {
                if (Settings.Global.getInt(c.contentResolver, FULL, 0) != 0) Settings.Global.putInt(c.contentResolver, FULL, 0)
            } catch (e: Exception) {
                Edge.log("cannot show the buttons: $e")
            }
        }
    }
}
