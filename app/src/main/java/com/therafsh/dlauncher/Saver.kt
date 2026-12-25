package com.therafsh.dlauncher

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * "Save Battery": what dLauncher leaves out so that the phone has less to work out. Off by default, because the iPhone's
 * look is the aim. Each process has one of its own: the launcher's follows [Prefs], the gesture process hears of it through
 * [Link.CONFIG], and both ask the phone themselves whether its Battery Saver is on.
 */
object Saver {
    const val OFF = 0
    const val ON = 1
    /** Together with the phone's own Battery Saver. */
    const val WITH_PHONE = 2

    /** No blur behind apps, folders, search, menus, Control Center and notifications. */
    const val BLUR = 1
    /** Simple surfaces in the place of liquid glass. */
    const val GLASS = 2
    /** Not more than about 60 pictures a second for what moves, also on a faster screen. */
    const val RATE = 4
    /** Motion takes three quarters of its time, so there is less of it to draw. */
    const val SHORT = 8
    /** The bars of the music in the island stand still. */
    const val MUSIC = 16
    const val ALL = BLUR or GLASS or RATE or SHORT or MUSIC

    @Volatile
    private var active = 0
    private var mode = OFF
    private var parts = ALL

    val noBlur get() = active and BLUR != 0
    val noGlass get() = active and GLASS != 0
    val capped get() = active and RATE != 0
    val stillMusic get() = active and MUSIC != 0
    /** What the time of all motion is multiplied by. */
    val pace get() = if (active and SHORT != 0) 0.75f else 1f
    /** Changes with what the launcher's views are built for. */
    val stamp get() = active and (BLUR or GLASS or RATE)

    fun read(c: Context) = set(c, Prefs.saver, Prefs.saverParts)

    /** True when something is different now. */
    fun set(c: Context, mode: Int, parts: Int): Boolean {
        this.mode = mode
        this.parts = parts
        return look(c)
    }

    /** The phone's Battery Saver may have come or gone. */
    fun look(c: Context): Boolean {
        val on = mode == ON || mode == WITH_PHONE && c.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val now = if (on) parts else 0
        if (now == active) return false
        active = now
        return true
    }

    /**
     * Is a picture at [now] one too many after the one at [last] (nanoseconds, 0: there was none)? On a screen with 120 a
     * second every other one is, with 90 none: half of them would be too few.
     */
    fun early(now: Long, last: Long) = capped && last != 0L && now - last < 10_000_000L

    /** Real glass with a blur in it, for what lies over the live home screen. */
    val deepGlass get() = Build.VERSION.SDK_INT >= 33 && !noGlass && !noBlur
}
