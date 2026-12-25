package com.therafsh.dlauncher

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SystemClock

/** The words between the launcher and the gesture process ([EdgeService]). */
object Link {
    // to the launcher
    const val HELLO = 1
    /** The app may start now. arg1: 1 when the stage covers the screen, 0 when there is no stage; arg2: 1 when it was thrown away before. */
    const val STARTED = 2
    /** The card lies on its icon; answer [DRAWN] when the live home screen is on the display. */
    const val LANDED = 3
    /** Swipe up on the home screen: close what is open, or back to page one. */
    const val PEEL = 4
    /** [OPEN] was heard: [STARTED] follows with the first picture on the screen. */
    const val HEARD = 5
    /** The answer to [SNAP], with the picture unless something was in the way. arg1: 1 when the strip at the top has left its mark in it. */
    const val SNAPPED = 6
    /** The service runs, but Android does not talk to it any more. */
    const val CUT = 7
    /** A finger pulls on the home screen itself. arg1: how large it shall be, 100000 is the full size; arg2: when (ms). */
    const val PULLED = 8
    /** The finger is gone. arg1: the size to come back from, 0 for the one it has; arg2: when (ms). */
    const val LET_GO = 9
    /** arg1: 1 when the phone's own status bar shows nothing, 0 when its signs are there. */
    const val BARE = 10
    /** arg1: how it stands with the way to the phone's adb, see [BarKeeper]. */
    const val BAR = 27

    // to the gesture process
    const val WALL = 11
    const val HOME = 12
    /** A finger is on something that opens an app. */
    const val PRESS = 13
    const val RELEASE = 14
    const val OPEN = 15
    /** The app did not start, or it started without the stage. */
    const val CANCEL = 16
    /** arg1: 1 when the home screen is in front, 0 when it is not, 2 when it cannot be seen any more. */
    const val STATE = 17
    const val DRAWN = 18
    /** A finger is on the live home screen. */
    const val TOUCHED = 19
    const val CONFIG = 20
    /** The home button, a key or another app asked for the home screen. */
    const val KEY = 21
    /** The launcher shows nothing but the phone's wallpaper: take a picture. */
    const val SNAP = 22
    /** The icon pack in use, "mark" as [IconPack.mark] has it. arg1: 1 when its pictures have to be chosen anew. */
    const val ICONS = 23
    /** A finger is on an app, "key", that may be opened now: its pictures should be ready then. */
    const val SOON = 24
    /** Has the phone's own status bar changed? The answer is [BARE], if it has. */
    const val LOOK = 25
    /** arg1: 1 when the phone's own signs shall go, 0 when they shall come back, 2 and 3 the same, but pair with the phone's adb first;
     * 4: pair and set everything up; 5 and 6: [SetupService] has done that, with 6 the signs are gone too; 7: are we still paired? */
    const val SIGNS = 26
    /** Another size or place for the island, while a finger is still choosing it; [CONFIG] tells it for good. */
    const val SHAPE = 28

    /** Marks the home intent that a swipe sends: the launcher stays as it is. */
    const val SWIPE = "dlauncher.swipe"
}

/** The launcher's end of the line; lives on its main thread. */
object Gestures {
    private val main = Handler(Looper.getMainLooper())
    private var out: Messenger? = null
    private var start: ((Boolean, Boolean) -> Unit)? = null
    private var pressed = false
    private var owed = false
    var act: MainActivity? = null

    /** The gesture process is there and takes over opening and closing. */
    val on get() = out != null

    /** Are the phone's own signs gone from its status bar? Null: not known. */
    var bare: Boolean? = null
        private set

    fun receive(m: Message) {
        when (m.what) {
            Link.HELLO -> {
                out = m.replyTo
                Guard.there()
                config()
                if (Prefs.paired != 0) {
                    send(Link.SIGNS, 4 + Prefs.paired)
                    Prefs.paired = 0
                }
                Apps.tellPack()
                front(act?.isFront == true)
                act?.shots?.wall()
                act?.shots?.take()
                act?.copy?.check()
            }
            Link.HEARD -> if (start != null) {
                main.removeCallbacks(late)
                main.postDelayed(late, 700)
            }
            Link.STARTED -> go(m.arg1 == 1, m.arg2 == 1)
            Link.LANDED -> {
                owed = true
                drawn()
            }
            Link.PEEL -> act?.home?.closeOne()
            Link.PULLED -> act?.pulled(m.arg1 / 1e5, m.arg2 / 1e3)
            Link.LET_GO -> act?.letGo(m.arg1 / 1e5, m.arg2 / 1e3)
            Link.SNAPPED -> act?.copy?.taken(m.data.picture("shot"), m.arg1 == 1)
            Link.BARE -> bare = m.arg1 == 1
            Link.BAR -> bar = m.arg1
        }
    }

    /** How it stands with the way to the phone's adb, see [BarKeeper]; null: there is none. */
    var bar: Int? = null
        private set

    fun signs(hide: Boolean) = send(Link.SIGNS, if (hide) 1 else 0)

    fun pair(hide: Boolean) = send(Link.SIGNS, if (hide) 2 else 3)

    /** Pairs, and lets the phone give everything that dLauncher needs. */
    fun setUp() = send(Link.SIGNS, 4)

    /** Asks whether the phone's adb still knows dLauncher; the answer changes [bar]. */
    fun check() = send(Link.SIGNS, 7)

    fun look() = send(Link.LOOK)

    /**
     * Switches the gesture service off. Without it nobody draws the iPhone's signs, so the phone gets its own back first; that
     * takes a moment, and Wi-Fi. [then] hears whether they are there.
     */
    fun leave(c: Context, then: (Boolean) -> Unit) {
        val end = SystemClock.uptimeMillis() + 12_000
        val hidden = bare == true
        fun off() {
            NavKeeper.service(c, false)
            if (NavKeeper.isHome(c)) NavKeeper.buttons(c)
            then(!hidden || bare == false)
        }
        if (!hidden || BarKeeper.mustPair(bar)) return off()
        config(false)
        val wait = object : Runnable {
            override fun run() {
                if (bare == false || out == null || SystemClock.uptimeMillis() > end || bar == BarKeeper.NO_WIFI) return off()
                look()
                main.postDelayed(this, 300)
            }
        }
        main.postDelayed(wait, 300)
    }

    fun lost() {
        out = null
        bare = null
        bar = null
        go(false)
        act?.letGo(1.0, 0.0)
    }

    fun send(what: Int, arg: Int = 0, fill: (Bundle.() -> Unit)? = null) {
        val o = out ?: return
        val m = Message.obtain(null, what, arg, 0)
        if (fill != null) m.data = Bundle().apply(fill)
        try {
            o.send(m)
        } catch (e: RemoteException) {
            lost()
        }
    }

    fun config(top: Boolean = Prefs.top) = send(Link.CONFIG) {
        putFloat("slow", Prefs.slowmo)
        putInt("saver", Prefs.saver)
        putInt("saverParts", Prefs.saverParts)
        putBoolean("top", top)
        putBoolean("island", Prefs.island)
        Prefs.shape.put(this)
        putBoolean("backHint", Prefs.backHint)
        putBoolean("buttons", !Prefs.noButtons)
        putBoolean("closing", Prefs.closing)
        putBoolean("percent", Prefs.percent)
    }

    /** The island follows the finger that chooses its size. */
    fun shape(q: Shape) = send(Link.SHAPE) { q.put(this) }

    /** [anew]: other apps are there now, so the same pack can give other pictures. */
    fun icons(mark: String, anew: Boolean) = send(Link.ICONS, if (anew) 1 else 0) { putString("mark", mark) }

    fun front(on: Boolean) {
        send(Link.STATE, if (on) 1 else 0)
        if (on) drawn()
    }

    fun covered() = send(Link.STATE, 2)

    /** The stage waits on its last frame until the home screen under it has been drawn. */
    private fun drawn() {
        val a = act ?: return
        if (!owed || !a.isFront) return
        owed = false
        a.scene.viewTreeObserver.registerFrameCommitCallback { main.post { send(Link.DRAWN) } }
        a.scene.invalidate()
    }

    /** A finger is on something that opens an app, on [a] if that is known already. */
    fun press(a: AppInfo? = null) {
        if (!on) return
        if (a != null) send(Link.SOON) { putString("key", a.key) }
        if (pressed) return
        pressed = true
        act?.shots?.fresh()
        send(Link.PRESS)
    }

    fun release() {
        if (!pressed) return
        pressed = false
        send(Link.RELEASE)
    }

    /**
     * Opens [a] out of [from] (screen pixels) on the stage; [go] starts the app as soon as the stage
     * covers the screen, or at once with the plain animation when nobody answers. It also hears whether the app was
     * thrown out of the switcher and has to begin with its first page.
     */
    fun open(a: AppInfo, from: Rect, go: (Boolean, Boolean) -> Unit): Boolean {
        val shots = act?.shots
        if (!on || shots == null) return false
        start = go
        pressed = false
        shots.fresh()
        shots.whenSent {
            send(Link.OPEN) {
                putString("key", a.key)
                putIntArray("from", intArrayOf(from.left, from.top, from.right, from.bottom))
            }
        }
        // it is alive, or [lost] would have been called: when the phone is busy a late zoom is better than none
        main.postDelayed(late, 400)
        return true
    }

    private val late = Runnable {
        if (start != null) {
            send(Link.CANCEL)
            go(false)
        }
    }

    private fun go(staged: Boolean, fresh: Boolean = false) {
        main.removeCallbacks(late)
        val s = start ?: return
        start = null
        s(staged, fresh)
    }
}

/**
 * The launcher's eye on the gesture service. When its process has ended, Android starts it again, but later and later, and
 * HyperOS only if this app may start by itself (Autostart). The phone would then have neither buttons nor gestures. Off the
 * list of services and back on it, the service starts in any case; and if even that does not help, the buttons come back.
 */
object Guard {
    private val main = Handler(Looper.getMainLooper())
    private var c: Context? = null
    private var tries = 0

    /** There is no line to the service: the phone gets [grace] ms to start it itself. */
    fun missing(context: Context, grace: Long) {
        c = context.applicationContext
        main.removeCallbacks(calm)
        main.removeCallbacks(look)
        main.postDelayed(look, grace)
    }

    fun there() {
        main.removeCallbacks(look)
        main.removeCallbacks(calm)
        main.postDelayed(calm, 60_000)
    }

    /** It has come to stay. */
    private val calm = Runnable { tries = 0 }

    private val look = object : Runnable {
        override fun run() {
            val c = c ?: return
            if (Gestures.on || !NavKeeper.serviceOn(c) || !NavKeeper.allowed(c) || !NavKeeper.isHome(c)) return
            tries++
            Edge.log("the service is on the phone's list but not there, try $tries")
            if (tries > 1) {
                NavKeeper.buttons(c)
                Popups.back(c)
            }
            NavKeeper.renew(c)
            // 10, 20, 40 ... seconds, at most ten minutes
            main.postDelayed(this, (10_000L shl (tries - 1).coerceAtMost(6)).coerceAtMost(600_000L))
        }
    }
}

/** A picture sent by the other process. */
fun Bundle.picture(key: String): Bitmap? {
    val q = if (Build.VERSION.SDK_INT >= 33) getParcelable(key, HardwareBuffer::class.java) else {
        @Suppress("DEPRECATION")
        getParcelable(key) as? HardwareBuffer
    } ?: return null
    return Bitmap.wrapHardwareBuffer(q, null).also { q.close() }
}

/** What [EdgeService] binds to; it also keeps the launcher in memory. */
class HomeLink : Service() {
    private val inbox = Messenger(Handler(Looper.getMainLooper()) {
        // this one has to work without the home screen too
        if (it.what == Link.CUT) NavKeeper.renew(applicationContext) else Gestures.receive(it)
        true
    })

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        if (!NavKeeper.serviceOn(this)) Popups.back(this)
    }

    override fun onBind(i: Intent?): IBinder = inbox.binder

    override fun onUnbind(i: Intent?): Boolean {
        Gestures.lost()
        Guard.missing(this, 5000)
        return false
    }
}
